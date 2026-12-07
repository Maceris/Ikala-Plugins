package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import javax.annotation.Nullable;

/**
 * Pipelines and draws for stages that run a fragment shader over the whole screen with a {@link
 * QuadMesh}, like lighting, tone mapping and resolves.
 */
public final class FullScreenPass {

    /**
     * How a pass's output is blended onto what the target holds.
     *
     * @param source The VkBlendFactor for the shader's output.
     * @param destination The VkBlendFactor for what the target holds.
     */
    public record Blend(int source, int destination) {}

    /**
     * Create a pipeline that draws a quad mesh over the screen.
     *
     * @param state The Vulkan state.
     * @param shader The vertex and fragment shaders.
     * @param pipelineLayout The VkPipelineLayout.
     * @param colorFormat The VkFormat of the one color target.
     * @param blend How to blend the output onto the target, or null to replace it.
     * @return The VkPipeline.
     */
    public static long createPipeline(
            @NonNull VulkanState state,
            @NonNull ShaderVulkan shader,
            long pipelineLayout,
            int colorFormat,
            @Nullable Blend blend) {
        return create(state, shader, pipelineLayout, new int[] {colorFormat}, blend);
    }

    /**
     * Create a pipeline that draws a quad mesh over the screen into several color targets, each
     * blended the same way.
     *
     * @param state The Vulkan state.
     * @param shader The vertex and fragment shaders.
     * @param pipelineLayout The VkPipelineLayout.
     * @param colorFormats The VkFormat of each color target, in attachment order.
     * @param blend How to blend the outputs onto the targets, or null to replace them.
     * @return The VkPipeline.
     */
    public static long createPipeline(
            @NonNull VulkanState state,
            @NonNull ShaderVulkan shader,
            long pipelineLayout,
            int @NonNull [] colorFormats,
            @Nullable Blend blend) {
        return create(state, shader, pipelineLayout, colorFormats, blend);
    }

    /**
     * Create a pipeline that draws a quad mesh over the screen into only a {@link
     * PipelineManagerVulkan#DEPTH_FORMAT} depth target, writing whatever depth the fragment shader
     * gives, with no test.
     *
     * @param state The Vulkan state.
     * @param shader The vertex and fragment shaders.
     * @param pipelineLayout The VkPipelineLayout.
     * @return The VkPipeline.
     */
    public static long createDepthPipeline(
            @NonNull VulkanState state, @NonNull ShaderVulkan shader, long pipelineLayout) {
        return create(state, shader, pipelineLayout, new int[] {VK_FORMAT_UNDEFINED}, null);
    }

    /**
     * Create a pipeline that draws a quad mesh over the screen.
     *
     * @param state The Vulkan state.
     * @param shader The vertex and fragment shaders.
     * @param pipelineLayout The VkPipelineLayout.
     * @param colorFormats The VkFormat of each color target, or one VK_FORMAT_UNDEFINED to write
     *     only depth.
     * @param blend How to blend the outputs onto the color targets, or null to replace them.
     * @return The VkPipeline.
     */
    private static long create(
            @NonNull VulkanState state,
            @NonNull ShaderVulkan shader,
            long pipelineLayout,
            int @NonNull [] colorFormats,
            @Nullable Blend blend) {
        final boolean depthOnly = colorFormats[0] == VK_FORMAT_UNDEFINED;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);

            // Matches the QuadMesh layout: positions, then texture coordinates
            VkVertexInputAttributeDescription.Buffer vertexAttributes =
                    VkVertexInputAttributeDescription.calloc(2, stack);
            vertexAttributes
                    .get(0)
                    .binding(0)
                    .location(0)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(0);
            vertexAttributes
                    .get(1)
                    .binding(0)
                    .location(1)
                    .format(VK_FORMAT_R32G32_SFLOAT)
                    .offset(3 * Float.BYTES);
            VkVertexInputBindingDescription.Buffer vertexBindings =
                    VkVertexInputBindingDescription.calloc(1, stack);
            vertexBindings
                    .get(0)
                    .binding(0)
                    .stride((3 + 2) * Float.BYTES)
                    .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
            VkPipelineVertexInputStateCreateInfo vertexInputState =
                    VkPipelineVertexInputStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .pVertexBindingDescriptions(vertexBindings)
                            .pVertexAttributeDescriptions(vertexAttributes);

            VkPipelineInputAssemblyStateCreateInfo inputAssemblyState =
                    VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
            VkPipelineViewportStateCreateInfo viewportState =
                    VkPipelineViewportStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .viewportCount(1)
                            .scissorCount(1);
            VkPipelineDynamicStateCreateInfo dynamicState =
                    VkPipelineDynamicStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .pDynamicStates(
                                    stack.ints(
                                            VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
            VkPipelineRenderingCreateInfo renderingCreateInfo =
                    VkPipelineRenderingCreateInfo.calloc(stack).sType$Default();
            if (depthOnly) {
                renderingCreateInfo.depthAttachmentFormat(PipelineManagerVulkan.DEPTH_FORMAT);
            } else {
                renderingCreateInfo.pColorAttachmentFormats(stack.ints(colorFormats));
            }
            VkPipelineDepthStencilStateCreateInfo depthStencilState =
                    VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .depthTestEnable(depthOnly)
                            .depthWriteEnable(depthOnly)
                            .depthCompareOp(VK_COMPARE_OP_ALWAYS);

            VkPipelineColorBlendAttachmentState.Buffer blendAttachments =
                    VkPipelineColorBlendAttachmentState.calloc(colorFormats.length, stack);
            for (int i = 0; i < colorFormats.length; ++i) {
                blendAttachments
                        .get(i)
                        .blendEnable(blend != null)
                        .colorWriteMask(
                                VK_COLOR_COMPONENT_R_BIT
                                        | VK_COLOR_COMPONENT_G_BIT
                                        | VK_COLOR_COMPONENT_B_BIT
                                        | VK_COLOR_COMPONENT_A_BIT);
                if (blend != null) {
                    blendAttachments
                            .get(i)
                            .srcColorBlendFactor(blend.source())
                            .dstColorBlendFactor(blend.destination())
                            .colorBlendOp(VK_BLEND_OP_ADD)
                            .srcAlphaBlendFactor(blend.source())
                            .dstAlphaBlendFactor(blend.destination())
                            .alphaBlendOp(VK_BLEND_OP_ADD);
                }
            }
            VkPipelineColorBlendStateCreateInfo colorBlendState =
                    VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default();
            if (!depthOnly) {
                colorBlendState.pAttachments(blendAttachments);
            }
            VkPipelineRasterizationStateCreateInfo rasterizationState =
                    VkPipelineRasterizationStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .polygonMode(VK_POLYGON_MODE_FILL)
                            .cullMode(VK_CULL_MODE_NONE)
                            .lineWidth(1.0f);
            VkPipelineMultisampleStateCreateInfo multisampleState =
                    VkPipelineMultisampleStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkGraphicsPipelineCreateInfo.Buffer pipelineCreateInfos =
                    VkGraphicsPipelineCreateInfo.calloc(1, stack);
            pipelineCreateInfos
                    .get(0)
                    .sType$Default()
                    .pNext(renderingCreateInfo)
                    .stageCount(shader.shaderModules.length)
                    .pStages(shader.shaderStages)
                    .pVertexInputState(vertexInputState)
                    .pInputAssemblyState(inputAssemblyState)
                    .pViewportState(viewportState)
                    .pRasterizationState(rasterizationState)
                    .pMultisampleState(multisampleState)
                    .pColorBlendState(colorBlendState)
                    .pDepthStencilState(depthStencilState)
                    .pDynamicState(dynamicState)
                    .layout(pipelineLayout)
                    .renderPass(VK_NULL_HANDLE);
            checkError(
                    vkCreateGraphicsPipelines(
                            state.device.logical,
                            VK_NULL_HANDLE,
                            pipelineCreateInfos,
                            null,
                            longOutput));
            return longOutput.get(0);
        }
    }

    /**
     * Set the viewport and scissor to an area from the top left, and draw the quad over it. The
     * pipeline and its descriptor sets must already be bound, inside a rendering block.
     *
     * @param commandBuffer The command buffer.
     * @param quadMesh The quad.
     * @param width The width of the area, in pixels.
     * @param height The height of the area, in pixels.
     * @param stack The stack to allocate on.
     */
    public static void draw(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull QuadMesh quadMesh,
            int width,
            int height,
            @NonNull MemoryStack stack) {
        Commands.viewport(commandBuffer, 0, 0, width, height);
        Commands.scissor(commandBuffer, 0, 0, width, height);
        Commands.bindVertexBuffer(commandBuffer, 0, quadMesh.vertexBuffer().buffer, 0);
        vkCmdBindIndexBuffer(commandBuffer, quadMesh.indexBuffer().buffer, 0, VK_INDEX_TYPE_UINT32);
        vkCmdDrawIndexed(commandBuffer, QuadMesh.INDEX_COUNT, 1, 0, 0, 0);
    }

    private FullScreenPass() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
