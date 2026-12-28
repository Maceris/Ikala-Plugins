package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.GraphicsPipelineBuilder;
import com.ikalagaming.graphics.vulkan.ParticleMath;
import com.ikalagaming.graphics.vulkan.ParticlePool;
import com.ikalagaming.graphics.vulkan.PipelineManagerVulkan;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VoxelOitMath;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.joml.Vector3d;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Draws the particles {@link ParticleUpdate} simulated as camera-facing billboards, one instance
 * per alive particle, drawn indirectly with the count the simulation left. Each transparency pass
 * owns one: {@link TranslucentRender} draws them into its weighted color targets with {@code
 * particle.frag}, and {@link OitSplat} adds their extinction into the transparency volume with
 * {@code particle_splat.frag}, so particles and translucent surfaces weight each other in any
 * order. The pass's own descriptor sets stay bound in the same order; the particles' push
 * constants, which both shader stages read, take the place of the pass's.
 */
public class ParticleDraw {

    /** How far in front of the opaque scene particles start fading, per meter of their size. */
    public static final float SOFT_SCALE = 0.5f;

    /** The billboards' shaders. */
    @NonNull private final ShaderVulkan shader;

    /** True to draw into the color targets, false to splat into the volume with no targets. */
    private final boolean accumulate;

    /** VkPipelineLayout, VK_NULL_HANDLE until set up. */
    private long pipelineLayout = VK_NULL_HANDLE;

    /** VkPipeline, VK_NULL_HANDLE until set up. */
    private long pipeline = VK_NULL_HANDLE;

    /**
     * Set up the drawing for one pass.
     *
     * @param shader The billboards' vertex and fragment shaders.
     * @param accumulate True for the color pass, false for the splat.
     */
    public ParticleDraw(@NonNull ShaderVulkan shader, boolean accumulate) {
        this.shader = shader;
        this.accumulate = accumulate;
    }

    /**
     * Create the pipeline.
     *
     * @param state The Vulkan state.
     * @param setLayouts The pass's descriptor set layouts, in its order.
     */
    public void initialize(@NonNull VulkanState state, long @NonNull [] setLayouts) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer ranges = VkPushConstantRange.calloc(1, stack);
            ranges.get(0)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(ShaderBindings.Particles.DRAW_CONSTANTS_SIZE);
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical,
                            VkPipelineLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pSetLayouts(stack.longs(setLayouts))
                                    .pPushConstantRanges(ranges),
                            null,
                            longOutput));
            pipelineLayout = longOutput.get(0);
            pipeline = createPipeline(state);
        }
    }

    /**
     * Destroy the pipeline.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        vkDestroyPipeline(state.device.logical, pipeline, null);
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipeline = VK_NULL_HANDLE;
        pipelineLayout = VK_NULL_HANDLE;
    }

    /**
     * Record drawing the particles, inside the pass's rendering with its viewport set.
     *
     * @param commandBuffer The command buffer.
     * @param state The Vulkan state.
     * @param scene The scene, for the camera and view distance.
     * @param sets The pass's descriptor sets, in its order.
     * @param width The area drawn, in pixels.
     * @param height Its height.
     * @param voxelWeights Whether the color pass weights by the transparency volume.
     * @param stack The stack to allocate on.
     */
    public void record(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull Scene scene,
            long @NonNull [] sets,
            int width,
            int height,
            boolean voxelWeights,
            @NonNull MemoryStack stack) {
        final ParticlePool pool = state.particlesFor(scene);
        if (pool == null) {
            return;
        }
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        Commands.bindDescriptorSets(
                commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0, sets);
        final Vector3d anchor = new Vector3d(pool.getAnchor()).sub(scene.getCamera().getPosition());
        ByteBuffer constants = stack.calloc(ShaderBindings.Particles.DRAW_CONSTANTS_SIZE);
        constants.putLong(
                ShaderBindings.Particles.DRAW_POOL_OFFSET, pool.getParticles().deviceAddress);
        constants.putLong(
                ShaderBindings.Particles.DRAW_POOL_OFFSET + Long.BYTES,
                pool.aliveListAddress(pool.getCurrent()));
        constants.putFloat(ShaderBindings.Particles.DRAW_ANCHOR_OFFSET, (float) anchor.x);
        constants.putFloat(
                ShaderBindings.Particles.DRAW_ANCHOR_OFFSET + Float.BYTES, (float) anchor.y);
        constants.putFloat(
                ShaderBindings.Particles.DRAW_ANCHOR_OFFSET + 2 * Float.BYTES, (float) anchor.z);
        constants.putFloat(ShaderBindings.Particles.DRAW_SOFT_SCALE_OFFSET, SOFT_SCALE);
        constants.putFloat(ShaderBindings.Particles.DRAW_SCREEN_SIZE_OFFSET, width);
        constants.putFloat(ShaderBindings.Particles.DRAW_SCREEN_SIZE_OFFSET + Float.BYTES, height);
        constants.putFloat(ShaderBindings.Particles.DRAW_TILES_OFFSET, VoxelOitMath.tiles(width));
        constants.putFloat(
                ShaderBindings.Particles.DRAW_TILES_OFFSET + Float.BYTES,
                VoxelOitMath.tiles(height));
        constants.putFloat(
                ShaderBindings.Particles.DRAW_LOG_SCALE_OFFSET,
                VoxelOitMath.logScale(scene.getViewDistance()));
        constants.putInt(ShaderBindings.Particles.DRAW_VOXEL_WEIGHTS_OFFSET, voxelWeights ? 1 : 0);
        constants.putFloat(
                ShaderBindings.Particles.DRAW_PIXEL_SCALE_OFFSET,
                accumulate ? 1 : VoxelOitMath.TILE_SIZE);
        constants.putLong(
                ShaderBindings.Particles.DRAW_SPLAT_OFFSET,
                state.oitVolume.getExtinction().deviceAddress);
        constants.putLong(
                ShaderBindings.Particles.DRAW_RADIANCE_OFFSET, pool.getRadiance().deviceAddress);
        vkCmdPushConstants(
                commandBuffer,
                pipelineLayout,
                VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT,
                0,
                constants);
        vkCmdDrawIndirect(
                commandBuffer,
                pool.getControl().buffer,
                ParticleMath.CONTROL_DRAW,
                1,
                ParticleMath.CONTROL_DRAW_STRIDE);
    }

    /**
     * Create the pipeline: billboards with no vertex input, both sides, depth tested against the
     * opaque scene without writing for the color pass, adding into both targets; or no targets and
     * no depth for the splat, as the translucent surfaces' own pipelines are.
     *
     * @param state The Vulkan state.
     * @return The VkPipeline.
     */
    private long createPipeline(@NonNull VulkanState state) {
        final GraphicsPipelineBuilder builder =
                new GraphicsPipelineBuilder(shader, pipelineLayout)
                        .depth(accumulate, false, VK_COMPARE_OP_LESS);
        if (accumulate) {
            TranslucentRender.accumulateTargets(builder)
                    .depthFormat(PipelineManagerVulkan.DEPTH_FORMAT);
        }
        return builder.create(state);
    }
}
