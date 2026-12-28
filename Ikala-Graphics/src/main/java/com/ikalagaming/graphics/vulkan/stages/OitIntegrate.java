package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.OitVolume;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VoxelOitMath;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;

/**
 * Sums what {@link OitSplat} added to each tile's slices front to back into how much light gets
 * through each slice, the image {@link TranslucentRender} reads its weights from, and clears the
 * buffer for the next frame, see {@code oit_integrate.comp} and {@link VoxelOitMath}. Notes each
 * tile's zero slice too, for {@link OitCullDepth}. Does nothing on frames that don't weight by the
 * volume.
 */
@Slf4j
public class OitIntegrate implements RenderStage {

    /** The shader to run. */
    @NonNull private final ShaderVulkan shader;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /**
     * Set up the stage.
     *
     * @param shader The integration compute shader.
     */
    public OitIntegrate(@NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing the transparency integration");
        compute.create(
                state,
                shader,
                ShaderBindings.OitVolume.INTEGRATE_PUSH_CONSTANTS_SIZE,
                state.oitVolume.getIntegrateSetLayout());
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
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final int width = Math.min(sceneTarget.width(), state.realSize.width());
        final int height = Math.min(sceneTarget.height(), state.realSize.height());
        if (!frameData.voxelTransparency || width <= 0 || height <= 0) {
            return;
        }
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final OitVolume volume = state.oitVolume;
        final int tilesX = VoxelOitMath.tiles(width);
        final int tilesY = VoxelOitMath.tiles(height);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // After this frame's splats, and an earlier frame's reads of the image
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);

            compute.bind(commandBuffer);
            compute.bindSets(commandBuffer, 0, volume.getIntegrateSet());
            ByteBuffer constants =
                    stack.calloc(ShaderBindings.OitVolume.INTEGRATE_PUSH_CONSTANTS_SIZE);
            constants.putLong(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_EXTINCTION_OFFSET,
                    volume.getExtinction().deviceAddress);
            constants.putInt(ShaderBindings.OitVolume.PUSH_CONSTANT_TILES_OFFSET, tilesX);
            constants.putInt(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_TILES_OFFSET + Integer.BYTES, tilesY);
            constants.putLong(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_ZERO_SLICES_OFFSET,
                    volume.getZeroSlices().deviceAddress);
            compute.push(commandBuffer, constants);
            final int groupSize = ShaderBindings.OitVolume.WORKGROUP_SIZE;
            vkCmdDispatch(
                    commandBuffer,
                    (tilesX + groupSize - 1) / groupSize,
                    (tilesY + groupSize - 1) / groupSize,
                    1);

            // The transparent stage and the resolve read the image, the cull depth the zero slices
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
        }
    }
}
