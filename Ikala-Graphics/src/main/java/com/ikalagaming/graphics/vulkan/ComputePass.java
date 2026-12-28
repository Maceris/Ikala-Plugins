package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_PIPELINE_BIND_POINT_COMPUTE;
import static org.lwjgl.vulkan.VK10.VK_SHADER_STAGE_COMPUTE_BIT;
import static org.lwjgl.vulkan.VK10.vkCmdBindPipeline;
import static org.lwjgl.vulkan.VK10.vkCmdPushConstants;
import static org.lwjgl.vulkan.VK10.vkCreateComputePipelines;
import static org.lwjgl.vulkan.VK10.vkCreatePipelineLayout;
import static org.lwjgl.vulkan.VK10.vkDestroyPipeline;
import static org.lwjgl.vulkan.VK10.vkDestroyPipelineLayout;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * A compute pipeline and its layout, which has one range of push constants, from the start. Making
 * it allocates; recording with it doesn't.
 */
public final class ComputePass {

    /** VkPipelineLayout, VK_NULL_HANDLE until made. */
    private long layout = VK_NULL_HANDLE;

    /** VkPipeline, VK_NULL_HANDLE until made. */
    private long pipeline = VK_NULL_HANDLE;

    /** Whether the layout is another pass's, which destroys it. */
    private boolean layoutShared;

    /**
     * Make the pipeline and its layout.
     *
     * @param state The Vulkan state.
     * @param shader The shader, whose first module is used.
     * @param constantsSize The size of the push constants in bytes.
     * @param setLayouts The descriptor set layouts, in order; none if everything is passed by
     *     device address.
     */
    public void create(
            @NonNull VulkanState state,
            @NonNull ShaderVulkan shader,
            int constantsSize,
            long @NonNull ... setLayouts) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.callocLong(1);
            final VkPushConstantRange.Buffer ranges = VkPushConstantRange.calloc(1, stack);
            ranges.get(0).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(constantsSize);
            final VkPipelineLayoutCreateInfo info =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pPushConstantRanges(ranges);
            if (setLayouts.length > 0) {
                info.pSetLayouts(stack.longs(setLayouts));
            }
            checkError(vkCreatePipelineLayout(state.device.logical, info, null, out));
            layout = out.get(0);
            layoutShared = false;
        }
        createPipeline(state, shader);
    }

    /**
     * Make the pipeline with another pass's layout, which must outlive this one. Sets and constants
     * given to either stay for the other.
     *
     * @param state The Vulkan state.
     * @param shader The shader, whose first module is used.
     * @param owner The pass with the layout.
     */
    public void createSharing(
            @NonNull VulkanState state, @NonNull ShaderVulkan shader, @NonNull ComputePass owner) {
        layout = owner.layout;
        layoutShared = true;
        createPipeline(state, shader);
    }

    /**
     * Make the pipeline, once there is a layout.
     *
     * @param state The Vulkan state.
     * @param shader The shader.
     */
    private void createPipeline(@NonNull VulkanState state, @NonNull ShaderVulkan shader) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.callocLong(1);
            final VkComputePipelineCreateInfo.Buffer infos =
                    VkComputePipelineCreateInfo.calloc(1, stack);
            infos.get(0).sType$Default().stage(shader.shaderStages.get(0)).layout(layout);
            checkError(
                    vkCreateComputePipelines(
                            state.device.logical, VK_NULL_HANDLE, infos, null, out));
            pipeline = out.get(0);
        }
    }

    /**
     * Whether the pipeline is made.
     *
     * @return True from making it until destroying it.
     */
    public boolean isCreated() {
        return pipeline != VK_NULL_HANDLE;
    }

    /**
     * Destroy the pipeline, and the layout unless it is another pass's. Does nothing if they aren't
     * made. They can be made again after.
     *
     * @param state The Vulkan state.
     */
    public void destroy(@NonNull VulkanState state) {
        vkDestroyPipeline(state.device.logical, pipeline, null);
        pipeline = VK_NULL_HANDLE;
        if (!layoutShared) {
            vkDestroyPipelineLayout(state.device.logical, layout, null);
        }
        layout = VK_NULL_HANDLE;
    }

    /**
     * Bind the pipeline.
     *
     * @param commandBuffer The command buffer.
     */
    public void bind(@NonNull VkCommandBuffer commandBuffer) {
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
    }

    /**
     * Bind one descriptor set.
     *
     * @param commandBuffer The command buffer.
     * @param index Which set it is.
     * @param set The set.
     */
    public void bindSets(@NonNull VkCommandBuffer commandBuffer, int index, long set) {
        Commands.bindDescriptorSets(
                commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, layout, index, set);
    }

    /**
     * Bind two descriptor sets.
     *
     * @param commandBuffer The command buffer.
     * @param firstIndex Which set the first is.
     * @param first The first set.
     * @param second The set after it.
     */
    public void bindSets(
            @NonNull VkCommandBuffer commandBuffer, int firstIndex, long first, long second) {
        Commands.bindDescriptorSets(
                commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, layout, firstIndex, first, second);
    }

    /**
     * Bind several descriptor sets.
     *
     * @param commandBuffer The command buffer.
     * @param firstIndex Which set the first is.
     * @param sets The sets, in order.
     */
    public void bindSets(
            @NonNull VkCommandBuffer commandBuffer, int firstIndex, long @NonNull [] sets) {
        Commands.bindDescriptorSets(
                commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, layout, firstIndex, sets);
    }

    /**
     * Set the push constants from their start.
     *
     * @param commandBuffer The command buffer.
     * @param constants The constants, of which what remains is pushed.
     */
    public void push(@NonNull VkCommandBuffer commandBuffer, @NonNull ByteBuffer constants) {
        vkCmdPushConstants(commandBuffer, layout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
    }
}
