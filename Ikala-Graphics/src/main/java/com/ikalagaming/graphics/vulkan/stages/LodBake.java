package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.LodBakes;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * Bakes level of detail clusters' appearance into their tiles, see {@link LodBakes}: a budget of
 * tiles a frame, before anything draws. No tile reads another, so they bake in any order.
 */
@Slf4j
public class LodBake implements RenderStage {

    /** The most texels baked in a frame, though a frame always bakes at least one tile. */
    private static final long TEXELS_PER_FRAME = 1L << 22;

    /** Where the address of the baked texels' records is in the push constants. */
    private static final int TEXELS_OFFSET = 0;

    /** Where the source materials' address is in the push constants. */
    private static final int SOURCES_OFFSET = Long.BYTES;

    /** Where the splats' address is in the push constants. */
    private static final int SPLATS_OFFSET = 2 * Long.BYTES;

    /** Where the source indices' address is in the push constants. */
    private static final int SOURCE_INDICES_OFFSET = 3 * Long.BYTES;

    /** Where the tile's corner is in the push constants. */
    private static final int ORIGIN_OFFSET = 4 * Long.BYTES;

    /** Where the tile's size is in the push constants. */
    private static final int EXTENT_OFFSET = ORIGIN_OFFSET + 2 * Integer.BYTES;

    /** Where whether the tile emits light is in the push constants. */
    private static final int EMITTING_OFFSET = EXTENT_OFFSET + 2 * Integer.BYTES;

    /** Where the tile's count of splats is in the push constants. */
    private static final int SPLAT_COUNT_OFFSET = EMITTING_OFFSET + Integer.BYTES;

    /** Where whether the bake is indexed is in the push constants. */
    private static final int INDEXED_OFFSET = SPLAT_COUNT_OFFSET + Integer.BYTES;

    /** The size of the push constants. */
    private static final int CONSTANTS_SIZE = INDEXED_OFFSET + Integer.BYTES;

    /** Threads in a workgroup, see lod_bake.comp. */
    private static final int GROUP = 64;

    /** The bake shader. */
    @NonNull private final ShaderVulkan shader;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /**
     * Set up the stage.
     *
     * @param shader The bake compute shader.
     */
    public LodBake(@NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing level of detail bakes");
        compute.create(
                state,
                shader,
                CONSTANTS_SIZE,
                state.lodBakes.getSetLayout(state),
                state.bindlessTextures.getDescriptorSetLayout());
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        compute.destroy(state);
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final LodBakes bakes = state.lodBakes;
        if (bakes == null || !bakes.hasJobs()) {
            return;
        }
        final List<LodBakes.Job> jobs = bakes.take(state, TEXELS_PER_FRAME);
        if (jobs.isEmpty()) {
            return;
        }
        final long[] offsets = new long[jobs.size() * LodBakes.OFFSETS];
        final SharedBuffer buffer = bakes.write(state.frameIndex, state, jobs, offsets);
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Earlier frames sample the pages, maybe where tiles given back are written again
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
            compute.bind(commandBuffer);
            final ByteBuffer constants = stack.calloc(CONSTANTS_SIZE);
            for (int i = 0; i < jobs.size(); ++i) {
                final LodBakes.Job job = jobs.get(i);
                compute.bindSets(
                        commandBuffer,
                        0,
                        bakes.setOf(job),
                        state.bindlessTextures.getDescriptorSet());
                final int at = i * LodBakes.OFFSETS;
                constants.putLong(TEXELS_OFFSET, buffer.deviceAddress + offsets[at + 1]);
                constants.putLong(SOURCES_OFFSET, buffer.deviceAddress + offsets[at]);
                constants.putLong(SPLATS_OFFSET, buffer.deviceAddress + offsets[at + 2]);
                constants.putLong(SOURCE_INDICES_OFFSET, buffer.deviceAddress + offsets[at + 3]);
                constants.putInt(ORIGIN_OFFSET, job.tile().x());
                constants.putInt(ORIGIN_OFFSET + Integer.BYTES, job.tile().y());
                constants.putInt(EXTENT_OFFSET, job.tile().width());
                constants.putInt(EXTENT_OFFSET + Integer.BYTES, job.tile().height());
                constants.putInt(EMITTING_OFFSET, job.baked().emissive() ? 1 : 0);
                constants.putInt(SPLAT_COUNT_OFFSET, job.baked().splatCount());
                constants.putInt(INDEXED_OFFSET, job.baked().indexed() ? 1 : 0);
                compute.push(commandBuffer, constants);
                final int texels = job.tile().texels();
                vkCmdDispatch(commandBuffer, (texels + GROUP - 1) / GROUP, 1, 1);
            }
            // What was baked is drawn this frame
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
        }
    }
}
