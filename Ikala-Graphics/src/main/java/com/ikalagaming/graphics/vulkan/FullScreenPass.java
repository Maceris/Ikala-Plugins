package com.ikalagaming.graphics.vulkan;

import static org.lwjgl.vulkan.VK13.*;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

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
        // Matches the QuadMesh layout: positions, then texture coordinates
        final GraphicsPipelineBuilder builder =
                new GraphicsPipelineBuilder(shader, pipelineLayout)
                        .vertices((3 + 2) * Float.BYTES)
                        .attribute(0, VK_FORMAT_R32G32B32_SFLOAT, 0)
                        .attribute(1, VK_FORMAT_R32G32_SFLOAT, 3 * Float.BYTES)
                        .depth(depthOnly, depthOnly, VK_COMPARE_OP_ALWAYS);
        if (depthOnly) {
            builder.depthFormat(PipelineManagerVulkan.DEPTH_FORMAT);
        } else {
            builder.colorFormats(colorFormats);
        }
        if (blend != null) {
            builder.blend(blend.source(), blend.destination());
        }
        return builder.create(state);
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
