package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.lights.AmbientLight;
import com.ikalagaming.graphics.scene.lights.DirectionalLight;
import com.ikalagaming.graphics.vulkan.*;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.DescriptorSets;
import com.ikalagaming.graphics.vulkan.GraphicsPipelineBuilder;

import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Draws the skybox behind the lit scene. The skybox is drawn at the far plane and depth tested
 * against the g-buffer depth, so it only shows where the scene didn't draw anything. OpenGL gets
 * the same result by having the light pass write depth where there is geometry.
 */
@Slf4j
public class SkyboxRender implements RenderStage {

    /** The cameras view matrix, without the translation. */
    private final Matrix4f viewMatrix;

    /** The shader to use for rendering. */
    @NonNull @Setter private ShaderVulkan shader;

    /** The model to use for the skybox. */
    private final SkyboxModel skybox;

    /** A descriptor set for each frame in flight. */
    private final DescriptorSets sets = new DescriptorSets();

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipeline;

    /**
     * Set up the skybox render stage.
     *
     * @param shader The shader to use for rendering.
     * @param skybox The model to use for drawing the skybox.
     */
    public SkyboxRender(final @NonNull ShaderVulkan shader, @NonNull SkyboxModel skybox) {
        viewMatrix = new Matrix4f();
        this.shader = shader;
        this.skybox = skybox;
        this.pipelineLayout = VK_NULL_HANDLE;
        this.pipeline = VK_NULL_HANDLE;
    }

    @Override
    public void initialize(@NonNull VulkanState vulkanState) {
        log.debug("Initializing skybox render");
        createPipelineLayout(vulkanState);
        pipeline = createPipeline(vulkanState);
    }

    @Override
    public void cleanup(@NonNull VulkanState vulkanState) {
        vkDestroyPipeline(vulkanState.device.logical, pipeline, null);
        pipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(vulkanState.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
        sets.destroy(vulkanState);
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
        final boolean hasScene = renderConfig.world();
        // Linear light, like the light stage, tone mapped after
        final TextureInfoVulkan target = frameData.sceneColor;
        final TextureInfoVulkan depth = frameData.gBuffer.depth();

        updateUniforms(scene, vulkanState, frameData);

        final int width = Math.min(sceneTarget.width(), vulkanState.realSize.width());
        final int height = Math.min(sceneTarget.height(), vulkanState.realSize.height());

        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long barriers = Commands.imageBarriers(stack, 2);
            final int depthLayout;
            if (hasScene) {
                // The light stage rendered to the target, and the depth is already read only
                Commands.putImageBarrier(
                        Commands.barrierAt(barriers, 0),
                        target.texture,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT
                                | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
                depthLayout = VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL;
            } else {
                // Nothing drew this frame, so start both from scratch
                Commands.putImageBarrier(
                        Commands.barrierAt(barriers, 0),
                        target.texture,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT
                                | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                        VK_ACCESS_2_NONE,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT
                                | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_IMAGE_LAYOUT_UNDEFINED,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
                Commands.putImageBarrier(
                        Commands.barrierAt(barriers, 1),
                        depth.texture,
                        VK_IMAGE_ASPECT_DEPTH_BIT,
                        VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                                | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                        VK_ACCESS_2_NONE,
                        VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                                | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                        VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT
                                | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                        VK_IMAGE_LAYOUT_UNDEFINED,
                        VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL);
                depthLayout = VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL;
            }
            Commands.pipelineImageBarriers(commandBuffer, barriers, hasScene ? 1 : 2, stack);

            VkRenderingAttachmentInfo.Buffer colorAttachments =
                    VkRenderingAttachmentInfo.calloc(1, stack);
            colorAttachments
                    .get(0)
                    .sType$Default()
                    .imageView(target.view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .loadOp(hasScene ? VK_ATTACHMENT_LOAD_OP_LOAD : VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            // Read only, the depth stays as the scene left it for filters to use
            VkRenderingAttachmentInfo depthAttachment =
                    VkRenderingAttachmentInfo.calloc(stack)
                            .sType$Default()
                            .imageView(depth.view)
                            .imageLayout(depthLayout)
                            .loadOp(
                                    hasScene
                                            ? VK_ATTACHMENT_LOAD_OP_LOAD
                                            : VK_ATTACHMENT_LOAD_OP_CLEAR)
                            .storeOp(
                                    hasScene
                                            ? VK_ATTACHMENT_STORE_OP_NONE
                                            : VK_ATTACHMENT_STORE_OP_DONT_CARE);
            depthAttachment.clearValue().depthStencil().depth(1.0f);

            VkRenderingInfo renderingInfo =
                    Commands.renderArea(
                                    VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                            .layerCount(1)
                            .pColorAttachments(colorAttachments)
                            .pDepthAttachment(depthAttachment);
            vkCmdBeginRendering(commandBuffer, renderingInfo);

            if (width > 0 && height > 0) {
                vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);

                // A negative height flips y so the projection matrices work the same as in OpenGL
                Commands.viewport(commandBuffer, 0, height, width, -height);
                Commands.scissor(commandBuffer, 0, 0, width, height);

                vkCmdBindDescriptorSets(
                        commandBuffer,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        pipelineLayout,
                        0,
                        stack.longs(
                                sets.get(vulkanState.frameIndex),
                                vulkanState.bindlessTextures.getDescriptorSet(),
                                vulkanState.environment.getSet(),
                                vulkanState.fogVolume.getReadSet()),
                        null);
                Commands.bindVertexBuffer(commandBuffer, 0, skybox.getVertexBuffer().buffer, 0);
                vkCmdBindIndexBuffer(
                        commandBuffer, skybox.getIndexBuffer().buffer, 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(commandBuffer, SkyboxModel.VERTEX_COUNT, 1, 0, 0, 0);
            }

            vkCmdEndRendering(commandBuffer);
        }
    }

    /**
     * Write the uniforms for the current frame.
     *
     * @param scene The scene.
     * @param state The Vulkan state.
     * @param frameData The data for the current frame.
     */
    private void updateUniforms(
            @NonNull Scene scene, @NonNull VulkanState state, @NonNull PerFrameData frameData) {
        ByteBuffer uniformData =
                frameData.skyboxUniforms.mapped(ShaderBindings.Skybox.UNIFORMS_BUFFER_SIZE);

        scene.getProjection()
                .getJitteredProjectionMatrix()
                .get(ShaderBindings.Skybox.PROJECTION_MATRIX_OFFSET, uniformData);
        // The skybox moves with the camera, so only the rotation matters
        viewMatrix.set(scene.getCamera().getViewMatrix());
        viewMatrix.m30(0);
        viewMatrix.m31(0);
        viewMatrix.m32(0);
        viewMatrix.get(ShaderBindings.Skybox.VIEW_MATRIX_OFFSET, uniformData);
        scene.getSkyboxDiffuse().get(ShaderBindings.Skybox.DIFFUSE_OFFSET, uniformData);

        TextureHandle texture = scene.getSkyboxTexture();
        final boolean hasTexture = state.textureRegistry.isValid(texture);
        uniformData.putInt(ShaderBindings.Skybox.HAS_TEXTURE_OFFSET, hasTexture ? 1 : 0);
        uniformData.putInt(
                ShaderBindings.Skybox.TEXTURE_INDEX_OFFSET,
                state.textureRegistry.slotOrDefault(texture));

        // The physical sky, from the table the environment update filled this frame
        final PhysicalSky physicalSky = scene.getPhysicalSky();
        uniformData.putInt(ShaderBindings.Skybox.PHYSICAL_SKY_OFFSET, physicalSky != null ? 1 : 0);
        // The fog volume is filled before the sky is drawn, see LightRender
        uniformData.putInt(ShaderBindings.Skybox.FOG_ENABLED_OFFSET, frameData.fogFilled ? 1 : 0);
        uniformData.putInt(ShaderBindings.Skybox.LAYOUT_OFFSET, scene.getSkyboxLayout().ordinal());
        // Lights are physical; the GPU gets them pre-exposed, see LightUnits
        final float preExposure = scene.getPreExposure();
        if (physicalSky == null) {
            // An environment map is drawn as bright as it lights, scaled to the ambient light
            final AmbientLight ambient = scene.getSceneLights().getAmbientLight();
            SKY_SCALE
                    .set(
                            SKY_COLOR
                                    .set(ambient.getColor())
                                    .mul(ambient.getIntensity() * preExposure),
                            2)
                    .get(ShaderBindings.Skybox.SKY_SCALE_OFFSET, uniformData);
        }
        if (physicalSky != null) {
            final DirectionalLight sun = scene.getSceneLights().getDirLight();
            new Vector4f(
                            AtmosphereMath.towardSun(physicalSky, sun.getDirection()),
                            (float)
                                    AtmosphereMath.cameraRadius(
                                            physicalSky, scene.getCamera().getPosition().y()))
                    .get(ShaderBindings.Skybox.SUN_AND_RADIUS_OFFSET, uniformData);
            new Vector4f(
                            new Vector3f(sun.getColor())
                                    .mul(
                                            sun.getIntensity()
                                                    * physicalSky.getStrength()
                                                    * preExposure),
                            1)
                    .get(ShaderBindings.Skybox.SKY_SCALE_OFFSET, uniformData);
            new Vector4f(
                            new Vector3f(physicalSky.getGlow()).mul(preExposure),
                            physicalSky.getStarIlluminance() * preExposure)
                    .get(ShaderBindings.Skybox.GLOW_OFFSET, uniformData);
            final Quaternionf stars = physicalSky.getStarRotation();
            new Vector4f(stars.x, stars.y, stars.z, stars.w)
                    .get(ShaderBindings.Skybox.STAR_ROTATION_OFFSET, uniformData);
            new Vector4f(
                            new Vector3f(physicalSky.getGlow())
                                    .mul(physicalSky.getGroundAlbedo())
                                    .mul(preExposure),
                            0)
                    .get(ShaderBindings.Skybox.GROUND_GLOW_OFFSET, uniformData);
        }
        // The clouds over the sky, when the cloud stage drew them this frame
        uniformData.putInt(
                ShaderBindings.Skybox.CLOUDS_INDEX_OFFSET,
                physicalSky != null && frameData.cloudsWritten
                        ? frameData.clouds.bindlessIndex
                        : -1);
    }

    private void createPipelineLayout(@NonNull VulkanState state) {
        sets.binding(
                        ShaderBindings.Skybox.UNIFORMS_BINDING,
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
                                            state.bindlessTextures.getDescriptorSetLayout(),
                                            state.environment.getSetLayout(),
                                            state.fogVolume.getReadSetLayout()));
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical, pipelineLayoutCreateInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);
        }
        // The uniform buffers never change, so write them once
        for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
            sets.write(
                    state,
                    i,
                    ShaderBindings.Skybox.UNIFORMS_BINDING,
                    VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                    state.perFrameData[i].skyboxUniforms.buffer);
        }
    }

    /**
     * Create a pipeline for drawing the skybox.
     *
     * @param state The Vulkan state.
     * @return The VkPipeline.
     */
    private long createPipeline(@NonNull VulkanState state) {
        return new GraphicsPipelineBuilder(shader, pipelineLayout)
                // Positions, then texture coordinates
                .vertices(SkyboxModel.FLOATS_PER_VERTEX * Float.BYTES)
                .attribute(0, VK_FORMAT_R32G32B32_SFLOAT, 0)
                .attribute(1, VK_FORMAT_R32G32_SFLOAT, 3 * Float.BYTES)
                // Equal passes at the far plane, where the scene didn't draw anything
                .depth(true, false, VK_COMPARE_OP_LESS_OR_EQUAL)
                // The sky replaces the empty pixels the scene left
                .colorFormats(PipelineManagerVulkan.SCENE_COLOR_FORMAT)
                .depthFormat(PipelineManagerVulkan.DEPTH_FORMAT)
                // Back face culling with counter-clockwise front faces like OpenGL, the flipped
                // viewport keeps the winding the same
                .cull(VK_CULL_MODE_BACK_BIT, VK_FRONT_FACE_COUNTER_CLOCKWISE)
                .create(state);
    }

    /** Scratch for the sky's scale, as the uniforms are written every frame. Render thread. */
    private static final Vector4f SKY_SCALE = new Vector4f();

    /** Scratch for the ambient color. */
    private static final Vector3f SKY_COLOR = new Vector3f();
}
