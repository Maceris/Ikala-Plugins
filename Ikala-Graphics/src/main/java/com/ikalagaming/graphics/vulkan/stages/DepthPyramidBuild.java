package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.DepthPyramid;
import com.ikalagaming.graphics.vulkan.DepthPyramidMath;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

/**
 * Builds the depth pyramid from what the early scene draws left in the depth buffer, one level at a
 * time, for the late culling pass to test against. Skipped on frames that keep the pyramid they
 * have, like while the observer is frozen, see {@link PerFrameData#buildPyramid}.
 */
@Slf4j
public class DepthPyramidBuild implements RenderStage {

    /** The shader to run. */
    @NonNull private final ShaderVulkan shader;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /**
     * Set up the stage.
     *
     * @param shader The depth pyramid compute shader.
     */
    public DepthPyramidBuild(@NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing the depth pyramid build");
        compute.create(
                state,
                shader,
                ShaderBindings.DepthPyramid.PUSH_CONSTANTS_SIZE,
                state.depthPyramid.getBuildSetLayout(),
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
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        if (!frameData.buildPyramid) {
            return;
        }
        final DepthPyramid pyramid = state.depthPyramid;
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final int width = pyramid.getDepthWidth();
        final int height = pyramid.getDepthHeight();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // An earlier frame's culling may still be reading it
            computeBarrier(
                    commandBuffer,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT | VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);

            compute.bind(commandBuffer);
            compute.bindSets(commandBuffer, 1, state.bindlessTextures.getDescriptorSet());
            ByteBuffer constants = stack.calloc(ShaderBindings.DepthPyramid.PUSH_CONSTANTS_SIZE);
            constants.putInt(
                    ShaderBindings.DepthPyramid.PUSH_CONSTANT_DEPTH_INDEX_OFFSET,
                    frameData.gBuffer.depth().bindlessIndex);

            final int levels = pyramid.getLevels();
            for (int level = 0; level < levels; ++level) {
                final int sourceWidth =
                        level == 0 ? width : DepthPyramidMath.levelSize(width, level - 1);
                final int sourceHeight =
                        level == 0 ? height : DepthPyramidMath.levelSize(height, level - 1);
                final int levelWidth = DepthPyramidMath.levelSize(width, level);
                final int levelHeight = DepthPyramidMath.levelSize(height, level);
                constants.putInt(
                        ShaderBindings.DepthPyramid.PUSH_CONSTANT_SOURCE_SIZE_OFFSET, sourceWidth);
                constants.putInt(
                        ShaderBindings.DepthPyramid.PUSH_CONSTANT_SOURCE_SIZE_OFFSET
                                + Integer.BYTES,
                        sourceHeight);
                constants.putInt(
                        ShaderBindings.DepthPyramid.PUSH_CONSTANT_DESTINATION_SIZE_OFFSET,
                        levelWidth);
                constants.putInt(
                        ShaderBindings.DepthPyramid.PUSH_CONSTANT_DESTINATION_SIZE_OFFSET
                                + Integer.BYTES,
                        levelHeight);
                constants.putInt(ShaderBindings.DepthPyramid.PUSH_CONSTANT_LEVEL_OFFSET, level);
                compute.push(commandBuffer, constants);
                compute.bindSets(commandBuffer, 0, pyramid.getBuildSet(level));
                final int groupSize = ShaderBindings.DepthPyramid.WORKGROUP_SIZE;
                vkCmdDispatch(
                        commandBuffer,
                        (levelWidth + groupSize - 1) / groupSize,
                        (levelHeight + groupSize - 1) / groupSize,
                        1);
                // The next level reads this one, and after the last, culling reads them all
                computeBarrier(
                        commandBuffer,
                        VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                        VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
            }
        }
    }

    /**
     * Order compute work against earlier compute work.
     *
     * @param commandBuffer The command buffer.
     * @param srcAccess The source VkAccessFlags2.
     * @param dstAccess The destination VkAccessFlags2.
     */
    private static void computeBarrier(
            @NonNull VkCommandBuffer commandBuffer, long srcAccess, long dstAccess) {
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                srcAccess,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                dstAccess);
    }
}
