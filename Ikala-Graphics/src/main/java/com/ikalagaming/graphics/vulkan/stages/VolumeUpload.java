package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.Sections;
import com.ikalagaming.graphics.graph.CoarseBricks;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;
import com.ikalagaming.graphics.graph.VolumeMaterials;
import com.ikalagaming.graphics.graph.VolumeMath;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.TextureRegistry;
import com.ikalagaming.graphics.vulkan.ToneMapMath;
import com.ikalagaming.graphics.vulkan.VolumeBricks;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the volume bricks up to date, see {@link VolumeBricks}: copies the next bricks the bake
 * workers voxelized into their slots, the texels into the atlas by compute, since it stays in the
 * general layout, and writes the frame's list of bricks to draw, for {@link VolumeSplat} and {@link
 * VolumeColor}.
 *
 * <p>Also publishes the materials' colors for the workers to voxelize with (see {@link
 * VolumeMaterials}), whenever the materials change.
 */
@Slf4j
public class VolumeUpload implements RenderStage {

    /** The most bricks copied in a frame. */
    private static final int MAX_BRICKS = 256;

    /** Where the upload buffer's address is in the push constants. */
    private static final int UPLOADS_OFFSET = 0;

    /** Where the count of bricks is in the push constants. */
    private static final int COUNT_OFFSET = Long.BYTES;

    /** Where the word the bricks' blocks start at is in the push constants. */
    private static final int BLOCKS_WORD_OFFSET = COUNT_OFFSET + Integer.BYTES;

    /** Where how many words a brick's blocks take is in the push constants. */
    private static final int BLOCK_WORDS_OFFSET = BLOCKS_WORD_OFFSET + Integer.BYTES;

    /** The size of the push constants: the upload buffer's address, then three counts. */
    private static final int CONSTANTS_SIZE = BLOCK_WORDS_OFFSET + Integer.BYTES;

    /** Threads in a workgroup, see volume_upload.comp. */
    private static final int GROUP = 64;

    /** Workgroups a brick takes: a thread a voxel. */
    private static final int GROUPS_PER_BRICK =
            VolumeMath.BRICK * VolumeMath.BRICK * VolumeMath.BRICK / GROUP;

    /** The upload shader. */
    @NonNull private final ShaderVulkan shader;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /** The materials the published colors were taken from, to notice when they change. */
    private final List<Material> published = new ArrayList<>();

    /** Which snapshot of the materials was published last. */
    private int version;

    /**
     * Set up the stage.
     *
     * @param shader The upload compute shader.
     */
    public VolumeUpload(@NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing volume uploads");
        compute.create(state, shader, CONSTANTS_SIZE, state.volumeBricks.getSetLayout());
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        compute.destroy(state);
        published.clear();
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final VolumeBricks bricks = state.volumeBricks;
        if (state.sections == null || scene == null) {
            bricks.writeDraws(state.frameIndex, state, VolumeBricks.Members.NONE, new Vector3d());
            return;
        }
        publishMaterials(state, scene.getMaterialCache());
        // The nearest sections first, while the atlas is full; far ones as coarse bricks, by how
        // big a voxel is on screen. m11 is 1 / tan(fov / 2), negative with Vulkan's y flip
        final double pixelsPerMeter =
                Math.abs(scene.getObserver().getProjectionMatrix().m11())
                        * sceneTarget.height()
                        / 2.0;
        bricks.rebalance(scene.getCamera().getPosition(), pixelsPerMeter);
        final List<VolumeBricks.Upload> uploads = bricks.takeUploads(MAX_BRICKS);
        upload(state, uploads);
        // Bricks standing in for meshes off the GPU stand in for them in the occupancy volume and
        // the shadow maps too, which draw them again where a new one came in
        for (int i = 0; i < uploads.size(); ++i) {
            final VolumeBricks.Upload upload = uploads.get(i);
            if (upload.position().level() > 0) {
                // A coarse brick, far past the occupancy volume, stands in for all its sections
                if (state.shadowInvalidation != null) {
                    final double size = Sections.SECTION_SIZE;
                    final double span = size * CoarseBricks.span(upload.position().level());
                    final double[] min = {
                        upload.position().x() * size,
                        upload.position().y() * size,
                        upload.position().z() * size
                    };
                    state.shadowInvalidation.add(
                            min, new double[] {min[0] + span, min[1] + span, min[2] + span});
                }
                continue;
            }
            if (!state.sections.bricksStandIn(upload.position())) {
                continue;
            }
            if (state.occupancy != null) {
                state.occupancy.brickArrived(upload.position());
            }
            if (state.shadowInvalidation != null) {
                final double size = Sections.SECTION_SIZE;
                state.shadowInvalidation.addSection(
                        new Vector3d(
                                upload.position().x() * size,
                                upload.position().y() * size,
                                upload.position().z() * size));
            }
        }
        bricks.writeDraws(
                state.frameIndex,
                state,
                GraphicsManager.getSettings().volumeDistance <= 0
                        ? VolumeBricks.Members.NONE
                        : state.sections.getVolumeSections(),
                scene.getCamera().getPosition());
    }

    /**
     * Record copying bricks into their slots, after earlier frames' walks are done reading the
     * slots and before this frame's.
     *
     * @param state The Vulkan state.
     * @param uploads The bricks.
     */
    private void upload(@NonNull VulkanState state, @NonNull List<VolumeBricks.Upload> uploads) {
        if (uploads.isEmpty()) {
            return;
        }
        final VolumeBricks bricks = state.volumeBricks;
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final SharedBuffer buffer = bricks.writeUploads(state.frameIndex, state, uploads);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT);
            compute.bind(commandBuffer);
            compute.bindSets(commandBuffer, 0, bricks.getSet());
            final ByteBuffer constants = stack.calloc(CONSTANTS_SIZE);
            constants.putLong(UPLOADS_OFFSET, buffer.deviceAddress);
            constants.putInt(COUNT_OFFSET, uploads.size());
            constants.putInt(
                    BLOCKS_WORD_OFFSET,
                    (int) (VolumeBricks.blocksOffset(uploads.size()) / Integer.BYTES));
            constants.putInt(BLOCK_WORDS_OFFSET, VolumeBricks.STAGED_SIZE / Integer.BYTES);
            compute.push(commandBuffer, constants);
            vkCmdDispatch(commandBuffer, uploads.size() * GROUPS_PER_BRICK, 1, 1);
            bricks.recordCopies(commandBuffer, buffer, uploads, stack);
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
        }
    }

    /**
     * Publish the materials' colors, if any material changed since they last were: each one's
     * texture's average where it has one, as the texture's smallest mip, else its base color.
     *
     * @param state The Vulkan state.
     * @param cache The scene's materials.
     */
    private void publishMaterials(@NonNull VulkanState state, @NonNull MaterialCache cache) {
        final int count = cache.getMaterialCount();
        boolean changed = count != published.size();
        for (int i = 0; i < count && !changed; ++i) {
            changed = cache.getMaterial(i) != published.get(i);
        }
        if (!changed) {
            return;
        }
        published.clear();
        final TextureRegistry textures = state.textureRegistry;
        final float[] colors = new float[count * VolumeMaterials.VALUES];
        for (int i = 0; i < count; ++i) {
            final Material material = cache.getMaterial(i);
            published.add(material);
            final float[] average = textures.average(material.getTexture());
            final int base = i * VolumeMaterials.VALUES;
            if (average != null) {
                System.arraycopy(average, 0, colors, base, VolumeMaterials.VALUES);
            } else {
                final Vector4fc color = material.getBaseColor();
                colors[base] = ToneMapMath.decode(color.x());
                colors[base + 1] = ToneMapMath.decode(color.y());
                colors[base + 2] = ToneMapMath.decode(color.z());
                colors[base + 3] = color.w();
            }
        }
        ++version;
        state.sections.publishMaterials(new VolumeMaterials(colors, version));
    }
}
