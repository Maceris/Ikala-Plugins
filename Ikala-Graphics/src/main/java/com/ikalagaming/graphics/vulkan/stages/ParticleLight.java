package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.ParticleMath;
import com.ikalagaming.graphics.vulkan.ParticlePool;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;
import com.ikalagaming.graphics.vulkan.ultra.UltraLighting;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;

/**
 * Lights the particles the billboards draw this frame, once each, see {@code particle_light.comp}.
 * Run by {@link LightRender} once this frame's lights, clusters and shadows are in place, with the
 * sets it binds for the fog; {@link ParticleUpdate} left the dispatch's size, from the drawn count,
 * in the pool's control buffer. With Ultra quality, {@code ultra/particle_light_traced.comp} lights
 * them instead, tracing shadow rays, built the first time Ultra is on.
 */
@Slf4j
public class ParticleLight {

    /** The lighting shader. */
    @NonNull private final ShaderVulkan shader;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /** Where Ultra quality's lighting keeps the scene's geometry, see {@code RtGeometry}. */
    private static final int TRACED_GEOMETRY_OFFSET = ShaderBindings.Particles.LIGHT_CONSTANTS_SIZE;

    /** Ultra quality's lighting's push constants. */
    private static final int TRACED_CONSTANTS_SIZE =
            TRACED_GEOMETRY_OFFSET + UltraLighting.GEOMETRY_SIZE;

    /** Ultra quality's lighting's shader. */
    private static final String TRACED_SHADER = "shaders/ultra/particle_light_traced.comp";

    /** Ultra quality's, which traces shadow rays, not made until Ultra is first on. */
    private final ComputePass tracedCompute = new ComputePass();

    /** Whether Ultra quality's lighting failed to build, so it isn't tried every frame. */
    private boolean tracedFailed;

    /** The light stage's own set's layout, for Ultra quality's lighting. */
    private long lightSetLayout;

    /**
     * Set up the lighting.
     *
     * @param shader The lighting compute shader.
     */
    public ParticleLight(@NonNull ShaderVulkan shader) {
        this.shader = shader;
    }

    /**
     * Create the pipeline.
     *
     * @param state The Vulkan state.
     * @param lightSetLayout The light stage's own set's layout, set 0.
     */
    public void initialize(@NonNull VulkanState state, long lightSetLayout) {
        log.debug("Initializing particle lighting");
        this.lightSetLayout = lightSetLayout;
        create(state, compute, shader, ShaderBindings.Particles.LIGHT_CONSTANTS_SIZE);
    }

    /**
     * Make one of the pipelines, whose sets are the lighting's.
     *
     * @param state The Vulkan state.
     * @param pass The pipeline to make.
     * @param from Its shader.
     * @param constantsSize The size of its push constants.
     */
    private void create(
            @NonNull VulkanState state,
            @NonNull ComputePass pass,
            @NonNull ShaderVulkan from,
            int constantsSize) {
        pass.create(
                state,
                from,
                constantsSize,
                lightSetLayout,
                state.bindlessTextures.getDescriptorSetLayout(),
                state.occupancy.getSetLayout(),
                state.environment.getSetLayout());
    }

    /**
     * Make Ultra quality's lighting the first time it is wanted: its shader compiles then, a hitch
     * on turning Ultra on rather than a cost for every start.
     *
     * @param state The Vulkan state.
     * @return Whether it is ready, false if it failed to build.
     */
    private boolean ensureTraced(@NonNull VulkanState state) {
        if (tracedCompute.isCreated()) {
            return true;
        }
        if (tracedFailed) {
            return false;
        }
        ShaderVulkan traced = null;
        try {
            traced = ShaderVulkan.bundled(state, TRACED_SHADER);
            create(state, tracedCompute, traced, TRACED_CONSTANTS_SIZE);
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not build the traced particle lighting, it keeps the shadow maps", e);
            tracedFailed = true;
            return false;
        } finally {
            if (traced != null) {
                traced.free();
            }
        }
    }

    /**
     * Destroy the pipeline.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        compute.destroy(state);
        tracedCompute.destroy(state);
        tracedFailed = false;
    }

    /**
     * Record lighting the drawn particles, ready for the billboards to read.
     *
     * @param commandBuffer The frame's command buffer, outside any rendering.
     * @param state The Vulkan state.
     * @param lightSets The light stage's sets 0 to 3, as it binds them this frame.
     * @param scene The scene, for the camera.
     * @param ultra Whether Ultra quality lights this frame, so rays may be traced.
     */
    public void record(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            long @NonNull [] lightSets,
            @NonNull Scene scene,
            boolean ultra) {
        final ParticlePool pool = state.particlesFor(scene);
        if (pool == null) {
            return;
        }
        // After last frame's billboards read the lights
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
        // With Ultra, shadow rays
        final long topLevel =
                ultra && state.ultra != null
                        ? state.ultra.getTopLevel().address(state.frameIndex)
                        : 0;
        final boolean traced = topLevel != 0 && ensureTraced(state);
        final ComputePass used = traced ? tracedCompute : compute;
        used.bind(commandBuffer);
        used.bindSets(commandBuffer, 0, lightSets);
        final Vector3d anchor = new Vector3d(pool.getAnchor()).sub(scene.getCamera().getPosition());
        final ByteBuffer constants = Commands.cleared(KEPT_CONSTANTS);
        final long[] addresses = KEPT_ADDRESSES;
        addresses[0] = pool.getParticles().deviceAddress;
        addresses[1] = pool.aliveListAddress(pool.getCurrent());
        addresses[2] = pool.getControl().deviceAddress;
        addresses[3] = pool.getRadiance().deviceAddress;
        for (int i = 0; i < addresses.length; ++i) {
            constants.putLong(
                    ShaderBindings.Particles.LIGHT_POOL_OFFSET + i * Long.BYTES, addresses[i]);
        }
        constants.putFloat(ShaderBindings.Particles.LIGHT_ANCHOR_OFFSET, (float) anchor.x);
        constants.putFloat(
                ShaderBindings.Particles.LIGHT_ANCHOR_OFFSET + Float.BYTES, (float) anchor.y);
        constants.putFloat(
                ShaderBindings.Particles.LIGHT_ANCHOR_OFFSET + 2 * Float.BYTES, (float) anchor.z);
        if (traced) {
            UltraLighting.putGeometry(
                    state,
                    topLevel,
                    MemoryUtil.memSlice(
                            constants, TRACED_GEOMETRY_OFFSET, UltraLighting.GEOMETRY_SIZE));
        }
        used.push(
                commandBuffer,
                MemoryUtil.memSlice(
                        constants,
                        0,
                        traced
                                ? TRACED_CONSTANTS_SIZE
                                : ShaderBindings.Particles.LIGHT_CONSTANTS_SIZE));
        vkCmdDispatchIndirect(
                commandBuffer, pool.getControl().buffer, ParticleMath.CONTROL_DISPATCH);
        // The billboards read the lights
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
    }

    /** Kept for addresses, filled each frame; only read while recording. */
    private static final long[] KEPT_ADDRESSES = new long[4];

    /** Kept for constants: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_CONSTANTS = Commands.keptBuffer(TRACED_CONSTANTS_SIZE);
}
