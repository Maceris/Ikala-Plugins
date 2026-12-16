package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Clouds;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.lights.DirectionalLight;
import com.ikalagaming.graphics.vulkan.AtmosphereMath;
import com.ikalagaming.graphics.vulkan.CloudDrift;
import com.ikalagaming.graphics.vulkan.CloudMath;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.FullScreenPass;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.PipelineManagerVulkan;
import com.ikalagaming.graphics.vulkan.QuadMesh;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.TextureInfoVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Vector2dc;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * The clouds under the physical sky, see {@link Clouds}: their shadow map, looking down on them
 * around the camera ({@code cloud_shadow.frag}), which everything the sun lights reads, and the
 * clouds over the sky at half resolution ({@code clouds.frag}), which the skybox puts over the sky.
 * Both into {@link PerFrameData}, every frame clouds are drawn, after the environment update fills
 * their noise and before the light stage. Leaves both in the read only layout.
 */
@Slf4j
public class CloudRender implements RenderStage {

    /** The push constants' size, room for either pass's. */
    private static final int PUSH_CONSTANTS_SIZE =
            Math.max(
                    ShaderBindings.Clouds.PUSH_CONSTANTS_SIZE,
                    ShaderBindings.CloudShadow.PUSH_CONSTANTS_SIZE);

    /** The sky's shaders. */
    @NonNull private final ShaderVulkan skyShader;

    /** The shadow map's shaders. */
    @NonNull private final ShaderVulkan shadowShader;

    /** A mesh for rendering onto. */
    @NonNull private final QuadMesh quadMesh;

    /** VkPipelineLayout, shared by both passes. */
    private long pipelineLayout = VK_NULL_HANDLE;

    /** The sky's VkPipeline. */
    private long skyPipeline = VK_NULL_HANDLE;

    /** The shadow map's VkPipeline. */
    private long shadowPipeline = VK_NULL_HANDLE;

    /** Each of the area's sides' bits, packed together for the sky's shader. */
    private static final int SIZE_MASK = 0xFFFF;

    /** Where the area's height goes in the packed size. */
    private static final int SIZE_SHIFT = 16;

    /** Scratch for the inverse of the view's rotation and projection. */
    private final Matrix4f matrix = new Matrix4f();

    /** Scratch for the view's rotation. */
    private final Matrix4f rotation = new Matrix4f();

    /** Scratch for the sun's light. */
    private final Vector3f light = new Vector3f();

    /** Scratch for the vec4s written. */
    private final Vector4f vector = new Vector4f();

    /**
     * Set up the stage.
     *
     * @param skyShader The clouds over the sky's shaders.
     * @param shadowShader The shadow map's shaders.
     * @param quadMesh The mesh to draw over the screen.
     */
    public CloudRender(
            @NonNull ShaderVulkan skyShader,
            @NonNull ShaderVulkan shadowShader,
            @NonNull QuadMesh quadMesh) {
        this.skyShader = skyShader;
        this.shadowShader = shadowShader;
        this.quadMesh = quadMesh;
    }

    /**
     * Whether the clouds reach down into the fog volume this frame, so the froxels hold the clouds
     * near the camera as fog and the sky's march starts past them: a physical sky with clouds whose
     * bases are within the view distance above or below the camera.
     *
     * @param scene The scene.
     * @return Whether they do.
     */
    public static boolean reachesFog(@NonNull Scene scene) {
        final Clouds clouds = scene.getClouds();
        if (scene.getPhysicalSky() == null || clouds == null || !clouds.visible()) {
            return false;
        }
        final double height = scene.getCamera().getPosition().y();
        final double reach = scene.getViewDistance();
        return height + reach > clouds.bottom() && height - reach < clouds.top();
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing clouds");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer pushConstantRanges = VkPushConstantRange.calloc(1, stack);
            pushConstantRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(PUSH_CONSTANTS_SIZE);
            VkPipelineLayoutCreateInfo layoutInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(
                                    stack.longs(
                                            state.bindlessTextures.getDescriptorSetLayout(),
                                            state.environment.getSetLayout()))
                            .pPushConstantRanges(pushConstantRanges);
            checkError(vkCreatePipelineLayout(state.device.logical, layoutInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);
        }
        skyPipeline =
                FullScreenPass.createPipeline(
                        state,
                        skyShader,
                        pipelineLayout,
                        PipelineManagerVulkan.CLOUDS_FORMAT,
                        null);
        shadowPipeline =
                FullScreenPass.createPipeline(
                        state,
                        shadowShader,
                        pipelineLayout,
                        PipelineManagerVulkan.CLOUD_SHADOW_FORMAT,
                        null);
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        vkDestroyPipeline(state.device.logical, skyPipeline, null);
        skyPipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(state.device.logical, shadowPipeline, null);
        shadowPipeline = VK_NULL_HANDLE;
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
        frameData.cloudsWritten = false;
        if (scene == null
                || state.environment == null
                || !state.environment.isCloudsFilled()
                || frameData.clouds == null
                || frameData.cloudShadow == null) {
            return;
        }
        final PhysicalSky physical = scene.getPhysicalSky();
        final Clouds clouds = scene.getClouds();
        final int width = Math.min(sceneTarget.width(), state.realSize.width());
        final int height = Math.min(sceneTarget.height(), state.realSize.height());
        if (physical == null || clouds == null || !clouds.visible() || width <= 0 || height <= 0) {
            return;
        }
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final Vector3dc camera = scene.getCamera().getPosition();
        final Vector2dc drift = CloudDrift.now(clouds);
        final DirectionalLight sun = scene.getSceneLights().getDirLight();
        // The shadow follows the sun's light, the sky's clouds the sun the sky sees
        final Vector3f toSun = AtmosphereMath.towardSun(sun.getDirection());
        final Vector3f skySun = AtmosphereMath.towardSun(physical, sun.getDirection());
        final Vector4f place =
                frameData.cloudShadowPlace.set(
                        (float) CloudMath.shadowCorner(camera.x(), camera.y(), clouds, toSun, true),
                        (float)
                                CloudMath.shadowCorner(
                                        camera.z(), camera.y(), clouds, toSun, false),
                        (float) CloudMath.SHADOW_REACH,
                        0);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
            // The shadow map
            CloudMath.putLayer(
                    constants,
                    ShaderBindings.CloudShadow.PUSH_CONSTANT_LAYER_OFFSET,
                    clouds,
                    camera,
                    drift);
            vector.set(toSun, 0)
                    .get(ShaderBindings.CloudShadow.PUSH_CONSTANT_TO_SUN_OFFSET, constants);
            place.get(ShaderBindings.CloudShadow.PUSH_CONSTANT_PLACE_OFFSET, constants);
            pass(
                    commandBuffer,
                    state,
                    frameData.cloudShadow,
                    shadowPipeline,
                    constants,
                    CloudMath.SHADOW_SIZE,
                    CloudMath.SHADOW_SIZE,
                    stack);

            // The clouds over the sky
            for (int i = 0; i < constants.capacity(); ++i) {
                constants.put(i, (byte) 0);
            }
            // The far point through clip x, y is the inverse's first two columns times them plus
            // the last two, over a w that doesn't change across the screen, so the ray's direction
            // is linear in x and y
            rotation.set(scene.getCamera().getViewMatrix());
            rotation.m30(0).m31(0).m32(0);
            matrix.set(scene.getProjection().getJitteredProjectionMatrix()).mul(rotation).invert();
            final float w = matrix.m23() + matrix.m33();
            vector.set(matrix.m00(), matrix.m01(), matrix.m02(), 0)
                    .div(w)
                    .get(ShaderBindings.Clouds.PUSH_CONSTANT_RIGHT_OFFSET, constants);
            vector.set(matrix.m10(), matrix.m11(), matrix.m12(), 0)
                    .div(w)
                    .get(ShaderBindings.Clouds.PUSH_CONSTANT_UP_OFFSET, constants);
            vector.set(
                            matrix.m20() + matrix.m30(),
                            matrix.m21() + matrix.m31(),
                            matrix.m22() + matrix.m32(),
                            0)
                    .div(w)
                    .get(ShaderBindings.Clouds.PUSH_CONSTANT_FORWARD_OFFSET, constants);
            constants.putInt(
                    ShaderBindings.Clouds.PUSH_CONSTANT_RIGHT_OFFSET + 3 * Float.BYTES,
                    frameData.gBuffer.depth().bindlessIndex);
            constants.putInt(
                    ShaderBindings.Clouds.PUSH_CONSTANT_UP_OFFSET + 3 * Float.BYTES,
                    state.textureRegistry.slotOrDefault(state.blueNoise));
            constants.putInt(
                    ShaderBindings.Clouds.PUSH_CONSTANT_FORWARD_OFFSET + 3 * Float.BYTES,
                    (int) state.frameNumber);
            CloudMath.putLayer(
                    constants,
                    ShaderBindings.Clouds.PUSH_CONSTANT_LAYER_OFFSET,
                    clouds,
                    camera,
                    drift);
            final float start = reachesFog(scene) ? (float) scene.getViewDistance() : 0;
            vector.set(skySun, start)
                    .get(ShaderBindings.Clouds.PUSH_CONSTANT_TO_SUN_START_OFFSET, constants);
            final float preExposure = scene.getPreExposure();
            vector.set(
                            light.set(sun.getColor()).mul(sun.getIntensity() * preExposure),
                            physical.getStrength())
                    .get(ShaderBindings.Clouds.PUSH_CONSTANT_SUN_OFFSET, constants);
            vector.set(light.set(physical.getGlow()).mul(preExposure), 0)
                    .get(ShaderBindings.Clouds.PUSH_CONSTANT_GLOW_OFFSET, constants);
            constants.putInt(
                    ShaderBindings.Clouds.PUSH_CONSTANT_GLOW_OFFSET + 3 * Float.BYTES,
                    (width & SIZE_MASK) | (height & SIZE_MASK) << SIZE_SHIFT);
            pass(
                    commandBuffer,
                    state,
                    frameData.clouds,
                    skyPipeline,
                    constants,
                    (width + 1) / 2,
                    (height + 1) / 2,
                    stack);
        }
        frameData.cloudsWritten = true;
    }

    /**
     * Draw one full screen pass into a target, leaving it to be read.
     *
     * @param commandBuffer The command buffer.
     * @param state The Vulkan state.
     * @param target The target.
     * @param pipeline The VkPipeline.
     * @param constants The push constants.
     * @param width The area's width.
     * @param height The area's height.
     * @param stack The stack.
     */
    private void pass(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull TextureInfoVulkan target,
            long pipeline,
            @NonNull ByteBuffer constants,
            int width,
            int height,
            @NonNull MemoryStack stack) {
        // Last read by this frame slot's lighting, a frame or more ago
        Commands.imageBarrier(
                commandBuffer,
                target.texture,
                VK_IMAGE_ASPECT_COLOR_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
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
                .imageView(target.view)
                .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        VkRenderingInfo renderingInfo =
                Commands.renderArea(VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                        .layerCount(1)
                        .pColorAttachments(colorAttachments);
        vkCmdBeginRendering(commandBuffer, renderingInfo);
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        Commands.bindDescriptorSets(
                commandBuffer,
                VK_PIPELINE_BIND_POINT_GRAPHICS,
                pipelineLayout,
                0,
                state.bindlessTextures.getDescriptorSet(),
                state.environment.getSet());
        vkCmdPushConstants(
                commandBuffer, pipelineLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, constants);
        FullScreenPass.draw(commandBuffer, quadMesh, width, height, stack);
        vkCmdEndRendering(commandBuffer);
        Commands.imageBarrier(
                commandBuffer,
                target.texture,
                VK_IMAGE_ASPECT_COLOR_BIT,
                VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
    }
}
