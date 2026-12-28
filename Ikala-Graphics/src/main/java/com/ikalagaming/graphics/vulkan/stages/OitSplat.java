package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.graph.VolumeMath;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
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
import java.nio.LongBuffer;

/**
 * Draws the translucent list again at one pixel per tile of the transparency volume, adding each
 * surface's extinction into the volume's buffer, see {@code oit_splat.frag} and {@link
 * VoxelOitMath}. There are no attachments and no depth test: only what is in front of a translucent
 * surface weighs on it, and that is never hidden behind the opaque scene.
 *
 * <p>The first of the transparency stages, so it decides for the frame whether they weight by the
 * volume, see {@link PerFrameData#voxelTransparency}. When they don't, it draws nothing.
 *
 * <p>It uses the same sets as {@link TranslucentRender}: the light stage's (set 0, for the
 * materials), the bindless textures (set 1) and the scene stage's (set 2).
 */
@Slf4j
public class OitSplat implements RenderStage {

    /** Kept for constants: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_CONSTANTS =
            Commands.keptBuffer(ShaderBindings.OitVolume.SPLAT_PUSH_CONSTANTS_SIZE);

    /** Kept for sets, filled each frame; only read while recording. */
    private static final long[] KEPT_SETS = new long[3];

    /** The shaders for meshes in the full vertex format. */
    @NonNull private final ShaderVulkan shader;

    /** The shaders for baked sections. */
    @NonNull private final ShaderVulkan bakedShader;

    /** The scene stage, whose descriptor sets hold the matrices and visible lists. */
    @NonNull private final SceneRender sceneRender;

    /** The light stage, whose descriptor sets hold the materials. */
    @NonNull private final LightRender lightRender;

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /** VkPipeline for the full vertex format, will be VK_NULL_HANDLE if not set up. */
    private long pipeline;

    /** VkPipeline for baked sections, will be VK_NULL_HANDLE if not set up. */
    private long bakedPipeline;

    /** Splats the particles' billboards too. */
    @NonNull private final ParticleDraw particles;

    /**
     * Set up the stage.
     *
     * @param shader The shaders for meshes in the full vertex format.
     * @param bakedShader The shaders for baked sections.
     * @param sceneRender The scene stage, whose descriptor sets this reads.
     * @param lightRender The light stage, whose descriptor sets this reads.
     * @param particles Splats the particles' billboards, with their splat shaders.
     */
    public OitSplat(
            @NonNull ShaderVulkan shader,
            @NonNull ShaderVulkan bakedShader,
            @NonNull SceneRender sceneRender,
            @NonNull LightRender lightRender,
            @NonNull ParticleDraw particles) {
        this.shader = shader;
        this.bakedShader = bakedShader;
        this.sceneRender = sceneRender;
        this.lightRender = lightRender;
        this.particles = particles;
        pipelineLayout = VK_NULL_HANDLE;
        pipeline = VK_NULL_HANDLE;
        bakedPipeline = VK_NULL_HANDLE;
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing the transparency splat");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer pushConstantRanges = VkPushConstantRange.calloc(1, stack);
            pushConstantRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(ShaderBindings.OitVolume.SPLAT_PUSH_CONSTANTS_SIZE);
            final long[] setLayouts = {
                lightRender.getDescriptorSetLayout(),
                state.bindlessTextures.getDescriptorSetLayout(),
                sceneRender.getDescriptorSetLayout()
            };
            VkPipelineLayoutCreateInfo layoutInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(stack.longs(setLayouts))
                            .pPushConstantRanges(pushConstantRanges);
            checkError(vkCreatePipelineLayout(state.device.logical, layoutInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);
            particles.initialize(state, setLayouts);
        }
        pipeline = TranslucentRender.createPipeline(state, shader, pipelineLayout, false, false);
        bakedPipeline =
                TranslucentRender.createPipeline(state, bakedShader, pipelineLayout, true, false);
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        particles.cleanup(state);
        vkDestroyPipeline(state.device.logical, bakedPipeline, null);
        bakedPipeline = VK_NULL_HANDLE;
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
        frameData.voxelTransparency =
                scene != null && scene.getDebugVisualizers().isVoxelTransparency();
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
            // The last integration read and cleared the buffer
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);

            VkRenderingInfo renderingInfo =
                    Commands.renderArea(
                                    VkRenderingInfo.calloc(stack).sType$Default(), tilesX, tilesY)
                            .layerCount(1);
            vkCmdBeginRendering(commandBuffer, renderingInfo);
            TranslucentRender.setViewport(commandBuffer, tilesX, tilesY, stack);
            final long[] sets = KEPT_SETS;
            sets[0] = lightRender.getDescriptorSet(state.frameIndex);
            sets[1] = state.bindlessTextures.getDescriptorSet();
            sets[2] = sceneRender.getDescriptorSet(state.frameIndex);
            Commands.bindDescriptorSets(
                    commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0, sets);
            final ByteBuffer constants = Commands.cleared(KEPT_CONSTANTS);
            constants.putLong(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_EXTINCTION_OFFSET,
                    volume.getExtinction().deviceAddress);
            constants.putInt(ShaderBindings.OitVolume.PUSH_CONSTANT_TILES_OFFSET, tilesX);
            constants.putInt(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_TILES_OFFSET + Integer.BYTES, tilesY);
            constants.putFloat(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_LOG_SCALE_OFFSET,
                    VoxelOitMath.logScale(scene.getViewDistance()));
            constants.putFloat(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_VOLUME_FADE_OFFSET,
                    VolumeMath.fadeStart(GraphicsManager.getSettings().volumeDistance));
            constants.putFloat(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_VOLUME_FADE_OFFSET + Float.BYTES,
                    (float) VolumeMath.FADE_LENGTH);
            constants.putInt(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_FRAME_OFFSET, (int) state.frameNumber);
            constants.putFloat(ShaderBindings.OitVolume.PUSH_CONSTANT_SCREEN_SIZE_OFFSET, width);
            constants.putFloat(
                    ShaderBindings.OitVolume.PUSH_CONSTANT_SCREEN_SIZE_OFFSET + Float.BYTES,
                    height);
            vkCmdPushConstants(
                    commandBuffer, pipelineLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, constants);
            TranslucentRender.drawList(
                    commandBuffer, state, frameData, pipeline, bakedPipeline, stack);
            particles.record(commandBuffer, state, scene, sets, width, height, true, stack);
            vkCmdEndRendering(commandBuffer);
        }
    }
}
