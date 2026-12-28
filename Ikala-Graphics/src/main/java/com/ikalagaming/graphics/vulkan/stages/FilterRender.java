package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.*;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.DescriptorSets;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

/**
 * Runs a post-processing filter over the lit scene, from the pre-filter image to the final image.
 * Unlike OpenGL, filters can also read the g-buffer through the bindless texture array, along with
 * the camera matrices, which helps with screen space effects. See the default filter shader for the
 * inputs. There is a pipeline for each {@link FilterView}, so the debug views can be swapped in
 * without rebuilding anything.
 */
@Slf4j
public class FilterRender implements RenderStage {

    /** The shader for each view. */
    @NonNull private final Map<FilterView, ShaderVulkan> shaders;

    /** What to show, picks the pipeline we render with. */
    @NonNull @Getter @Setter private FilterView view;

    /** A mesh for rendering onto. */
    @NonNull private final QuadMesh quadMesh;

    /** A descriptor set for each frame in flight. */
    private final DescriptorSets sets = new DescriptorSets();

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline pointer for each view, by ordinal. VK_NULL_HANDLE if not set up. */
    private final long[] pipelines;

    /**
     * The VkImageView of the screen texture each frame's descriptor set points at, so we can
     * rewrite them when the images are recreated after a resize.
     */
    private final long[] writtenViews;

    /**
     * Set up the filter render stage.
     *
     * @param shaders The shader for each view, which must include every view.
     * @param quadMesh The mesh to render onto.
     */
    public FilterRender(
            final @NonNull Map<FilterView, ShaderVulkan> shaders,
            final @NonNull QuadMesh quadMesh) {
        for (FilterView filterView : FilterView.values()) {
            if (!shaders.containsKey(filterView)) {
                throw new IllegalArgumentException("Missing filter shader for " + filterView);
            }
        }
        this.shaders = new EnumMap<>(shaders);
        this.view = FilterView.DEFAULT;
        this.quadMesh = quadMesh;
        this.pipelineLayout = VK_NULL_HANDLE;
        this.pipelines = new long[FilterView.values().length];
        Arrays.fill(pipelines, VK_NULL_HANDLE);
        this.writtenViews = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
    }

    @Override
    public void initialize(@NonNull VulkanState vulkanState) {
        log.debug("Initializing filter render");
        createPipelineLayout(vulkanState);
        for (FilterView filterView : FilterView.values()) {
            pipelines[filterView.ordinal()] = createPipeline(vulkanState, shaders.get(filterView));
        }
    }

    @Override
    public void cleanup(@NonNull VulkanState vulkanState) {
        Arrays.fill(writtenViews, VK_NULL_HANDLE);
        for (int i = 0; i < pipelines.length; i++) {
            vkDestroyPipeline(vulkanState.device.logical, pipelines[i], null);
            pipelines[i] = VK_NULL_HANDLE;
        }
        vkDestroyPipelineLayout(vulkanState.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
        sets.destroy(vulkanState);
    }

    /**
     * What to show for a scene: its own view if it has one, like a preview showing roughness, else
     * this stage's.
     *
     * @param scene The scene drawn.
     * @return The view.
     */
    private FilterView shownView(Scene scene) {
        final FilterView own = scene == null ? null : scene.getFilterView();
        return own == null ? view : own;
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState vulkanState,
            RenderConfig renderConfig) {
        final VkCommandBuffer commandBuffer =
                vulkanState.commandBuffersGraphics[vulkanState.frameIndex];
        final PerFrameData frameData = vulkanState.perFrameData[vulkanState.frameIndex];
        final TextureInfoVulkan source = frameData.preFilterTexture;
        final TextureInfoVulkan target = frameData.finalTexture;
        final boolean hasScene = renderConfig.world();

        final int width = Math.min(sceneTarget.width(), vulkanState.realSize.width());
        final int height = Math.min(sceneTarget.height(), vulkanState.realSize.height());

        updateUniforms(scene, vulkanState, frameData, width, height, hasScene);
        updateScreenTexture(vulkanState, source);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (!hasScene) {
                // Like OpenGL, the filter sees a cleared image if nothing rendered to it
                clearSource(commandBuffer, source, stack);
            }

            final long barriers = Commands.imageBarriers(stack, 2);
            if (hasScene) {
                Commands.putImageBarrier(
                        Commands.barrierAt(barriers, 0),
                        source.texture,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                        VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
            }
            // Last used by the blit to the swapchain, a frame or more ago
            Commands.putImageBarrier(
                    Commands.barrierAt(barriers, hasScene ? 1 : 0),
                    target.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            Commands.pipelineImageBarriers(commandBuffer, barriers, hasScene ? 2 : 1, stack);

            // Cleared to transparent black and alpha blended, like OpenGL
            VkRenderingAttachmentInfo.Buffer colorAttachments =
                    VkRenderingAttachmentInfo.calloc(1, stack);
            colorAttachments
                    .get(0)
                    .sType$Default()
                    .imageView(target.view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            VkRenderingInfo renderingInfo =
                    Commands.renderArea(
                                    VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                            .layerCount(1)
                            .pColorAttachments(colorAttachments);
            vkCmdBeginRendering(commandBuffer, renderingInfo);

            if (width > 0 && height > 0) {
                vkCmdBindPipeline(
                        commandBuffer,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        pipelines[shownView(scene).ordinal()]);

                Commands.viewport(commandBuffer, 0, 0, width, height);
                Commands.scissor(commandBuffer, 0, 0, width, height);

                Commands.bindDescriptorSets(
                        commandBuffer,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        pipelineLayout,
                        0,
                        sets.get(vulkanState.frameIndex),
                        vulkanState.bindlessTextures.getDescriptorSet());
                Commands.bindVertexBuffer(commandBuffer, 0, quadMesh.vertexBuffer().buffer, 0);
                vkCmdBindIndexBuffer(
                        commandBuffer, quadMesh.indexBuffer().buffer, 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(commandBuffer, QuadMesh.INDEX_COUNT, 1, 0, 0, 0);
            }

            vkCmdEndRendering(commandBuffer);
        }
    }

    /**
     * Clear the source image and leave it ready to sample, for when nothing rendered to it.
     *
     * @param commandBuffer The command buffer to record into.
     * @param source The pre-filter image.
     * @param stack The stack to allocate on.
     */
    private static void clearSource(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull TextureInfoVulkan source,
            @NonNull MemoryStack stack) {
        final long barrier = Commands.imageBarriers(stack, 1);
        Commands.putImageBarrier(
                Commands.barrierAt(barrier, 0),
                source.texture,
                VK_IMAGE_ASPECT_COLOR_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_NONE,
                VK_PIPELINE_STAGE_2_CLEAR_BIT,
                VK_ACCESS_2_TRANSFER_WRITE_BIT,
                VK_IMAGE_LAYOUT_UNDEFINED,
                VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        Commands.pipelineImageBarriers(commandBuffer, barrier, 1, stack);

        VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack);
        range.get(0).aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
        vkCmdClearColorImage(
                commandBuffer,
                source.texture,
                VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                VkClearColorValue.calloc(stack),
                range);

        Commands.putImageBarrier(
                Commands.barrierAt(barrier, 0),
                source.texture,
                VK_IMAGE_ASPECT_COLOR_BIT,
                VK_PIPELINE_STAGE_2_CLEAR_BIT,
                VK_ACCESS_2_TRANSFER_WRITE_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        Commands.pipelineImageBarriers(commandBuffer, barrier, 1, stack);
    }

    /**
     * Write the uniforms for the current frame.
     *
     * @param scene The scene.
     * @param state The Vulkan state.
     * @param frameData The data for the current frame.
     * @param width The width of the screen in pixels.
     * @param height The height of the screen in pixels.
     * @param hasScene Whether the scene stage drew the g-buffer this frame.
     */
    private static void updateUniforms(
            @NonNull Scene scene,
            @NonNull VulkanState state,
            @NonNull PerFrameData frameData,
            int width,
            int height,
            boolean hasScene) {
        ByteBuffer uniformData =
                frameData.filterUniforms.mapped(ShaderBindings.Filter.UNIFORMS_BUFFER_SIZE);

        scene.getProjection()
                .getProjectionMatrix()
                .get(ShaderBindings.Filter.PROJECTION_MATRIX_OFFSET, uniformData);
        scene.getProjection()
                .getInverseProjectionMatrix()
                .get(ShaderBindings.Filter.INVERSE_PROJECTION_MATRIX_OFFSET, uniformData);
        scene.getCamera()
                .getViewMatrix()
                .get(ShaderBindings.Filter.VIEW_MATRIX_OFFSET, uniformData);
        scene.getCamera()
                .getInvViewMatrix()
                .get(ShaderBindings.Filter.INVERSE_VIEW_MATRIX_OFFSET, uniformData);

        uniformData.putFloat(ShaderBindings.Filter.SCREEN_SIZE_OFFSET, width);
        uniformData.putFloat(ShaderBindings.Filter.SCREEN_SIZE_OFFSET + Float.BYTES, height);
        uniformData.putFloat(
                ShaderBindings.Filter.UV_SCALE_OFFSET, (float) width / state.realSize.width());
        uniformData.putFloat(
                ShaderBindings.Filter.UV_SCALE_OFFSET + Float.BYTES,
                (float) height / state.realSize.height());

        uniformData.putInt(ShaderBindings.Filter.HAS_GBUFFER_OFFSET, hasScene ? 1 : 0);
        TextureInfoVulkan[] gBuffer = frameData.gBuffer.textures();
        // Filters see the textures up to the material index
        for (int i = 0; i <= GBuffer.MATERIAL; i++) {
            uniformData.putInt(
                    ShaderBindings.Filter.BASE_COLOR_INDEX_OFFSET + i * Integer.BYTES,
                    gBuffer[i].bindlessIndex);
        }
        uniformData.putInt(
                ShaderBindings.Filter.DEPTH_INDEX_OFFSET, frameData.gBuffer.depth().bindlessIndex);
        uniformData.putLong(
                ShaderBindings.Filter.MATERIALS_ADDRESS_OFFSET,
                frameData.materials == null ? 0 : frameData.materials.deviceAddress);
    }

    /**
     * Point this frame's descriptor set at the screen texture, if it changed since we last wrote
     * it. This frame's set is not in use by the GPU, so it can be updated directly.
     *
     * @param state The Vulkan state.
     * @param source The pre-filter image.
     */
    private void updateScreenTexture(
            @NonNull VulkanState state, @NonNull TextureInfoVulkan source) {
        if (writtenViews[state.frameIndex] == source.view) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack);
            imageInfo
                    .get(0)
                    .imageLayout(VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL)
                    .imageView(source.view)
                    .sampler(source.sampler);
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(1, stack);
            writes.get(0)
                    .sType$Default()
                    .dstSet(sets.get(state.frameIndex))
                    .dstBinding(ShaderBindings.Filter.SCREEN_TEXTURE)
                    .descriptorCount(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .pImageInfo(imageInfo);
            vkUpdateDescriptorSets(state.device.logical, writes, null);
        }
        writtenViews[state.frameIndex] = source.view;
    }

    private void createPipelineLayout(@NonNull VulkanState state) {
        sets.binding(
                        ShaderBindings.Filter.SCREEN_TEXTURE,
                        VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                        VK_SHADER_STAGE_FRAGMENT_BIT)
                .binding(
                        ShaderBindings.Filter.UNIFORMS_BINDING,
                        VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT)
                .create(state);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPipelineLayoutCreateInfo pipelineLayoutCreateInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(
                                    stack.longs(
                                            sets.getLayout(),
                                            state.bindlessTextures.getDescriptorSetLayout()));
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical, pipelineLayoutCreateInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);
        }
        // The uniform buffers never change, so write them once. The screen texture is written
        // when rendering, since it changes when the window grows.
        for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
            sets.write(
                    state,
                    i,
                    ShaderBindings.Filter.UNIFORMS_BINDING,
                    VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                    state.perFrameData[i].filterUniforms.buffer);
        }
    }

    /**
     * Create a pipeline that runs the given filter shader.
     *
     * @param state The Vulkan state.
     * @param shader The filter shader.
     * @return The VkPipeline.
     */
    private long createPipeline(@NonNull VulkanState state, @NonNull ShaderVulkan shader) {
        // OpenGL alpha blends onto the cleared back buffer, for the alpha channel too
        return FullScreenPass.createPipeline(
                state,
                shader,
                pipelineLayout,
                PipelineManagerVulkan.SCREEN_FORMAT,
                new FullScreenPass.Blend(
                        VK_BLEND_FACTOR_SRC_ALPHA, VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA));
    }
}
