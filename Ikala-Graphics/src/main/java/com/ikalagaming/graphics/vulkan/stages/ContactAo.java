package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.GraphicsSettings;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.FullScreenPass;
import com.ikalagaming.graphics.vulkan.GBuffer;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.PipelineManagerVulkan;
import com.ikalagaming.graphics.vulkan.QuadMesh;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Works out contact ambient occlusion at half resolution from the g-buffer's depth and normals,
 * into {@link PerFrameData#contactAo}, for the light stage to dim light from all around with, see
 * {@code contact_ao.frag}. Skipped when {@link GraphicsSettings#contactAo} is off. Leaves the
 * target in the read only layout.
 */
@Slf4j
public class ContactAo implements RenderStage {

    /** The occlusion shaders. */
    @NonNull private final ShaderVulkan shader;

    /** A mesh for rendering onto. */
    @NonNull private final QuadMesh quadMesh;

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipeline;

    /**
     * Set up the stage.
     *
     * @param shader The occlusion shaders.
     * @param quadMesh The mesh to draw over the screen.
     */
    public ContactAo(@NonNull ShaderVulkan shader, @NonNull QuadMesh quadMesh) {
        this.shader = shader;
        this.quadMesh = quadMesh;
        pipelineLayout = VK_NULL_HANDLE;
        pipeline = VK_NULL_HANDLE;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing contact ambient occlusion");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer pushConstantRanges = VkPushConstantRange.calloc(1, stack);
            pushConstantRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(ShaderBindings.ContactAo.PUSH_CONSTANTS_SIZE);
            VkPipelineLayoutCreateInfo layoutInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(
                                    stack.longs(state.bindlessTextures.getDescriptorSetLayout()))
                            .pPushConstantRanges(pushConstantRanges);
            checkError(vkCreatePipelineLayout(state.device.logical, layoutInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);
        }
        pipeline =
                FullScreenPass.createPipeline(
                        state,
                        shader,
                        pipelineLayout,
                        PipelineManagerVulkan.CONTACT_AO_FORMAT,
                        null);
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        vkDestroyPipeline(state.device.logical, pipeline, null);
        pipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final GraphicsSettings settings = GraphicsManager.getSettings();
        final int width = Math.min(sceneTarget.width(), state.realSize.width());
        final int height = Math.min(sceneTarget.height(), state.realSize.height());
        frameData.contactAoWritten = scene != null && settings.contactAo && width > 0 && height > 0;
        if (!frameData.contactAoWritten) {
            return;
        }
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final int halfWidth = (width + 1) / 2;
        final int halfHeight = (height + 1) / 2;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Last read by this frame slot's light stage, a frame or more ago
            Commands.imageBarrier(
                    commandBuffer,
                    frameData.contactAo.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkRenderingAttachmentInfo.Buffer colorAttachments =
                    VkRenderingAttachmentInfo.calloc(1, stack);
            colorAttachments
                    .get(0)
                    .sType$Default()
                    .imageView(frameData.contactAo.view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            VkRenderingInfo renderingInfo =
                    Commands.renderArea(
                                    VkRenderingInfo.calloc(stack).sType$Default(),
                                    halfWidth,
                                    halfHeight)
                            .layerCount(1)
                            .pColorAttachments(colorAttachments);
            vkCmdBeginRendering(commandBuffer, renderingInfo);
            vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            Commands.bindDescriptorSets(
                    commandBuffer,
                    VK_PIPELINE_BIND_POINT_GRAPHICS,
                    pipelineLayout,
                    0,
                    state.bindlessTextures.getDescriptorSet());
            final ByteBuffer constants = stack.calloc(ShaderBindings.ContactAo.PUSH_CONSTANTS_SIZE);
            scene.getProjection()
                    .getInverseJitteredProjectionMatrix()
                    .get(ShaderBindings.ContactAo.PUSH_CONSTANT_INV_PROJECTION_OFFSET, constants);
            final GBuffer gBuffer = frameData.gBuffer;
            constants.putInt(
                    ShaderBindings.ContactAo.PUSH_CONSTANT_DEPTH_INDEX_OFFSET,
                    gBuffer.depth().bindlessIndex);
            constants.putInt(
                    ShaderBindings.ContactAo.PUSH_CONSTANT_NORMAL_INDEX_OFFSET,
                    gBuffer.textures()[GBuffer.NORMAL].bindlessIndex);
            constants.putInt(ShaderBindings.ContactAo.PUSH_CONSTANT_SIZE_OFFSET, width);
            constants.putInt(
                    ShaderBindings.ContactAo.PUSH_CONSTANT_SIZE_OFFSET + Integer.BYTES, height);
            constants.putFloat(
                    ShaderBindings.ContactAo.PUSH_CONSTANT_RADIUS_OFFSET,
                    (float) settings.contactAoRadius);
            constants.putInt(
                    ShaderBindings.ContactAo.PUSH_CONSTANT_FRAME_OFFSET, (int) state.frameNumber);
            constants.putInt(
                    ShaderBindings.ContactAo.PUSH_CONSTANT_MOTION_INDEX_OFFSET,
                    settings.motionVectors ? gBuffer.textures()[GBuffer.MOTION].bindlessIndex : -1);
            vkCmdPushConstants(
                    commandBuffer, pipelineLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, constants);
            FullScreenPass.draw(commandBuffer, quadMesh, halfWidth, halfHeight, stack);
            vkCmdEndRendering(commandBuffer);

            // The light stage reads it
            Commands.imageBarrier(
                    commandBuffer,
                    frameData.contactAo.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        }
    }
}
