package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.vulkan.BloomChain;
import com.ikalagaming.graphics.vulkan.BloomMath;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.TextureInfoVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Blurs the scene color down and back up the bloom chain, see {@code bloom.comp} and {@link
 * BloomChain}, for the tone map to blend in. Part of the tone map stage, recorded before it draws.
 */
@Slf4j
public class Bloom {

    /** The shader to run. */
    @NonNull private final ShaderVulkan shader;

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipeline;

    /**
     * Set up the pass.
     *
     * @param shader The bloom compute shader.
     */
    public Bloom(@NonNull ShaderVulkan shader) {
        this.shader = shader;
        pipelineLayout = VK_NULL_HANDLE;
        pipeline = VK_NULL_HANDLE;
    }

    /**
     * Create the pipeline.
     *
     * @param state The Vulkan state, with its bloom chain.
     */
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing bloom");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer pushConstantRanges = VkPushConstantRange.calloc(1, stack);
            pushConstantRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT)
                    .offset(0)
                    .size(ShaderBindings.Bloom.PUSH_CONSTANTS_SIZE);
            VkPipelineLayoutCreateInfo layoutInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(
                                    stack.longs(
                                            state.bloomChain.getPassSetLayout(),
                                            state.bindlessTextures.getDescriptorSetLayout()))
                            .pPushConstantRanges(pushConstantRanges);
            checkError(vkCreatePipelineLayout(state.device.logical, layoutInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);

            VkComputePipelineCreateInfo.Buffer pipelineInfos =
                    VkComputePipelineCreateInfo.calloc(1, stack);
            pipelineInfos
                    .get(0)
                    .sType$Default()
                    .stage(shader.shaderStages.get(0))
                    .layout(pipelineLayout);
            checkError(
                    vkCreateComputePipelines(
                            state.device.logical, VK_NULL_HANDLE, pipelineInfos, null, longOutput));
            pipeline = longOutput.get(0);
        }
    }

    /**
     * Destroy the pipeline.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        vkDestroyPipeline(state.device.logical, pipeline, null);
        pipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
    }

    /**
     * How many levels a scene of a size is blurred through, no more than the chain holds.
     *
     * @param state The Vulkan state, with its bloom chain.
     * @param width The scene's width in use.
     * @param height The scene's height in use.
     * @return The level count, 0 for none.
     */
    public static int levels(@NonNull VulkanState state, int width, int height) {
        return Math.min(state.bloomChain.getImageLevels(), BloomMath.levelCount(width, height));
    }

    /**
     * Record the passes, outside a render pass. The source must be readable by compute shaders.
     * Afterward, level 0 of the chain holds every level's blur summed, readable by fragment
     * shaders.
     *
     * @param commandBuffer The command buffer.
     * @param state The Vulkan state.
     * @param source The scene color.
     * @param width The scene's width in use.
     * @param height The scene's height in use.
     * @return How many levels were summed, 0 if it didn't run.
     */
    public int record(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull TextureInfoVulkan source,
            int width,
            int height) {
        final BloomChain chain = state.bloomChain;
        final int levels = levels(state, width, height);
        if (levels == 0) {
            return 0;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // An earlier frame's tone map may still be reading it
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            Commands.bindDescriptorSets(
                    commandBuffer,
                    VK_PIPELINE_BIND_POINT_COMPUTE,
                    pipelineLayout,
                    1,
                    state.bindlessTextures.getDescriptorSet());
            ByteBuffer constants = stack.calloc(ShaderBindings.Bloom.PUSH_CONSTANTS_SIZE);
            constants.putInt(
                    ShaderBindings.Bloom.PUSH_CONSTANT_SCENE_COLOR_INDEX_OFFSET,
                    source.bindlessIndex);

            pass(
                    commandBuffer,
                    chain,
                    constants,
                    ShaderBindings.Bloom.MODE_FIRST,
                    0,
                    width,
                    height,
                    width,
                    height,
                    stack);
            for (int level = 1; level < levels; ++level) {
                pass(
                        commandBuffer,
                        chain,
                        constants,
                        ShaderBindings.Bloom.MODE_DOWN,
                        level,
                        BloomMath.levelSize(width, level - 1),
                        BloomMath.levelSize(height, level - 1),
                        width,
                        height,
                        stack);
            }
            for (int level = levels - 2; level >= 0; --level) {
                pass(
                        commandBuffer,
                        chain,
                        constants,
                        ShaderBindings.Bloom.MODE_UP,
                        level,
                        BloomMath.levelSize(width, level + 1),
                        BloomMath.levelSize(height, level + 1),
                        width,
                        height,
                        stack);
            }
            // The tone map reads level 0
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
        }
        return levels;
    }

    /**
     * Record one pass, writing one level, and a barrier so the next pass can read it.
     *
     * @param commandBuffer The command buffer.
     * @param chain The bloom chain.
     * @param constants The push constants, with the scene color's slot already in them.
     * @param mode What the pass does.
     * @param level The level written.
     * @param sourceWidth The width in use of what is read.
     * @param sourceHeight The height in use of what is read.
     * @param width The scene's width in use.
     * @param height The scene's height in use.
     * @param stack The stack to allocate on.
     */
    private void pass(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull BloomChain chain,
            @NonNull ByteBuffer constants,
            int mode,
            int level,
            int sourceWidth,
            int sourceHeight,
            int width,
            int height,
            @NonNull MemoryStack stack) {
        final int levelWidth = BloomMath.levelSize(width, level);
        final int levelHeight = BloomMath.levelSize(height, level);
        constants.putInt(ShaderBindings.Bloom.PUSH_CONSTANT_SOURCE_SIZE_OFFSET, sourceWidth);
        constants.putInt(
                ShaderBindings.Bloom.PUSH_CONSTANT_SOURCE_SIZE_OFFSET + Integer.BYTES,
                sourceHeight);
        constants.putInt(ShaderBindings.Bloom.PUSH_CONSTANT_DESTINATION_SIZE_OFFSET, levelWidth);
        constants.putInt(
                ShaderBindings.Bloom.PUSH_CONSTANT_DESTINATION_SIZE_OFFSET + Integer.BYTES,
                levelHeight);
        constants.putInt(ShaderBindings.Bloom.PUSH_CONSTANT_LEVEL_OFFSET, level);
        constants.putInt(ShaderBindings.Bloom.PUSH_CONSTANT_MODE_OFFSET, mode);
        vkCmdPushConstants(
                commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
        Commands.bindDescriptorSets(
                commandBuffer,
                VK_PIPELINE_BIND_POINT_COMPUTE,
                pipelineLayout,
                0,
                chain.getPassSet(level));
        final int groupSize = ShaderBindings.Bloom.WORKGROUP_SIZE;
        vkCmdDispatch(
                commandBuffer,
                (levelWidth + groupSize - 1) / groupSize,
                (levelHeight + groupSize - 1) / groupSize,
                1);
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
    }
}
