package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.scene.MediumVolume;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.ParticlePool;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;
import com.ikalagaming.graphics.vulkan.stages.FogRender;

import lombok.NonNull;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Media in ray tracing's scene: this frame's medium volumes and volumetric particles' balls of
 * smoke, as boxes in one bottom level structure that rays test themselves (see {@code rtVisibility}
 * and {@code rt_media.glsl}), which the top level structure takes as one more instance with no
 * transform (see {@link TopLevel}). Shadow rays are dimmed by each medium they cross, and the rays
 * that bring light back see the light the media send along them.
 *
 * <p>The boxes' order is the media table's, the {@code RtMedia} buffer in {@code rt_scene.glsl}:
 * the medium volumes, written by the CPU as the fog volume writes them, then a slot for each
 * particle that may be drawn, which {@code ultra/rt_media.comp} fills from the drawn list, leaving
 * the boxes of slots without a volumetric particle empty. Rebuilt from scratch every frame, built
 * for speed, as smoke moves every frame. With no media, there is no structure, and rays pay
 * nothing.
 *
 * <p>With many balls of smoke, the particle shader splats them into the {@link MediaGrid} instead,
 * leaving their boxes empty, as a ray testing thousands of overlapping boxes costs far more than
 * marching a grid.
 */
public class MediaGeometry {

    /** The size of one box, VkAabbPositionsKHR. */
    public static final int BOX_SIZE = 6 * Float.BYTES;

    /** The size of the media table's header: the count, padded to a uvec4. */
    public static final int TABLE_HEADER_SIZE = 4 * Integer.BYTES;

    /** Threads in a group of the particle shader. */
    private static final int WORKGROUP_SIZE = 64;

    /** Where the push constants keep the particles' address. */
    private static final int POOL_OFFSET = 0;

    /** Where they keep the address of the list of drawn particles. */
    private static final int DRAWN_OFFSET = Long.BYTES;

    /** Where they keep the address of the particles' counts. */
    private static final int CONTROL_OFFSET = 2 * Long.BYTES;

    /** Where they keep the media table's address. */
    private static final int TABLE_OFFSET = 3 * Long.BYTES;

    /** Where they keep the boxes' address. */
    private static final int BOXES_OFFSET = 4 * Long.BYTES;

    /** Where the push constants keep the media grid's address, after five addresses. */
    private static final int GRID_OFFSET = 5 * Long.BYTES;

    /** Where the push constants keep the anchor, after six addresses. */
    private static final int ANCHOR_OFFSET = 6 * Long.BYTES;

    /** Where they keep the first particle slot, after the anchor. */
    private static final int FIRST_OFFSET = ANCHOR_OFFSET + 3 * Float.BYTES;

    /** Where they keep the particle slot count. */
    private static final int SLOTS_OFFSET = FIRST_OFFSET + Integer.BYTES;

    /** The push constants' size, rounded up to 16 bytes. */
    private static final int PUSH_CONSTANTS_SIZE = 80;

    /**
     * Slots kept for particles past how many were alive last frame, as a share of them, so a puff
     * of smoke growing frame to frame is rarely cut short.
     */
    private static final double PARTICLE_HEADROOM = 0.25;

    /** The fewest particle slots kept whenever any particle is volumetric, and their step. */
    private static final int PARTICLE_STEP = 1024;

    /** The particle shader. */
    private final ShaderVulkan shader;

    /** The media grid, for many balls of smoke. */
    private final MediaGrid grid;

    /** Each frame in flight's media. */
    private final BoxGeometry[] frames;

    /** The medium volumes, a scratch list. */
    private final List<MediumVolume> media = new ArrayList<>();

    /** Scratch for a medium volume's rotation. */
    private final Quaternionf toLocal = new Quaternionf();

    /** Scratch for a medium volume's rotation, as a matrix. */
    private final Matrix3f rotation = new Matrix3f();

    /** Scratch for the camera's and the particles' anchor's positions. */
    private final Vector3d camera = new Vector3d();

    /** Scratch for the particles' anchor in render space. */
    private final Vector3d anchor = new Vector3d();

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /**
     * Set up the particle pipeline.
     *
     * @param state The Vulkan state.
     * @param shader The particle shader, {@code ultra/rt_media.comp}.
     * @param grid The media grid, which this owns from here on.
     */
    public MediaGeometry(
            @NonNull VulkanState state, @NonNull ShaderVulkan shader, @NonNull MediaGrid grid) {
        this.shader = shader;
        this.grid = grid;
        frames = BoxGeometry.forFrames(TABLE_HEADER_SIZE, FogRender.MEDIUM_SIZE, BOX_SIZE);
        compute.create(state, shader, PUSH_CONSTANTS_SIZE);
    }

    /**
     * Where a frame in flight's media table is, for rays.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if that frame has no media.
     */
    public long tableAddress(int frameIndex) {
        return frames[frameIndex].tableAddress();
    }

    /**
     * Where a frame in flight's media grid is, for rays.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if that frame has no grid.
     */
    public long gridAddress(int frameIndex) {
        return grid.address(frameIndex);
    }

    /**
     * How many particle slots to keep this frame.
     *
     * @param pool The particles, or null for none.
     * @return The slots, 0 if no particle is volumetric.
     */
    static int particleSlots(ParticlePool pool) {
        if (pool == null || pool.readVolumetricCount() <= 0) {
            return 0;
        }
        final int wanted =
                (int) Math.ceil(pool.readLiveCount() * (1 + PARTICLE_HEADROOM)) + PARTICLE_STEP;
        final int stepped = (wanted + PARTICLE_STEP - 1) / PARTICLE_STEP * PARTICLE_STEP;
        return Math.min(stepped, pool.getCapacity());
    }

    /**
     * Write this frame's media and build their structure.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param scene The scene, for its medium volumes, particles and camera.
     * @return The structure's device address, 0 if there are no media this frame.
     */
    public long record(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull Scene scene) {
        final BoxGeometry frame = frames[state.frameIndex];
        frame.clear();
        camera.set(scene.getCamera().getPosition());
        final double viewDistance = scene.getViewDistance();
        scene.getMediumRegistry().snapshot(media);
        // Only those the fog sees, in place, which keeps the frame free of garbage
        int kept = 0;
        for (int i = 0; i < media.size(); ++i) {
            if (FogRender.reaches(media.get(i), camera, viewDistance)) {
                media.set(kept++, media.get(i));
            }
        }
        while (media.size() > kept) {
            media.remove(media.size() - 1);
        }
        final ParticlePool pool = state.particlesFor(scene);
        final int slots = particleSlots(pool);
        final int volumes = media.size();
        final int count = volumes + slots;
        final long gridAddress =
                grid.begin(
                        state, commandBuffer, slots > 0 ? pool.readVolumetricCount() : 0, camera);
        if (count == 0) {
            return 0;
        }
        frame.ensure(state, count);
        final long table = frame.table().allocationInfo.pMappedData();
        final long boxes = frame.boxes().allocationInfo.pMappedData();
        MemoryUtil.memSet(table, 0, TABLE_HEADER_SIZE);
        MemoryUtil.memPutInt(table, count);
        final double seconds = FogRender.noiseSeconds();
        final float preExposure = scene.getPreExposure();
        for (int i = 0; i < volumes; ++i) {
            final MediumVolume volume = media.get(i);
            FogRender.putMedium(
                    table + TABLE_HEADER_SIZE + (long) i * FogRender.MEDIUM_SIZE,
                    volume,
                    camera,
                    seconds,
                    preExposure,
                    toLocal);
            putBox(boxes + (long) i * BOX_SIZE, volume);
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (slots > 0) {
                writeParticles(
                        state,
                        commandBuffer,
                        frame,
                        pool,
                        volumes,
                        slots,
                        gridAddress,
                        scene,
                        stack);
                grid.finish(state, commandBuffer);
            }
            return frame.build(state, commandBuffer, count, stack);
        }
    }

    /**
     * Write the box around a medium volume in render space: its shape's box turned by its rotation.
     *
     * @param at Where to write it.
     * @param volume The volume.
     */
    private void putBox(long at, @NonNull MediumVolume volume) {
        final Vector3fc half = volume.halfSize();
        final float hx;
        final float hy;
        final float hz;
        switch (volume.shape()) {
            case SPHERE -> {
                hx = half.x();
                hy = half.x();
                hz = half.x();
            }
            case CYLINDER -> {
                hx = half.x();
                hy = half.y();
                hz = half.x();
            }
            default -> {
                hx = half.x();
                hy = half.y();
                hz = half.z();
            }
        }
        volume.rotation().get(rotation);
        // Each axis of the box's reach is the sum of its turned half sizes' reaches along it
        final float rx =
                Math.abs(rotation.m00) * hx
                        + Math.abs(rotation.m10) * hy
                        + Math.abs(rotation.m20) * hz;
        final float ry =
                Math.abs(rotation.m01) * hx
                        + Math.abs(rotation.m11) * hy
                        + Math.abs(rotation.m21) * hz;
        final float rz =
                Math.abs(rotation.m02) * hx
                        + Math.abs(rotation.m12) * hy
                        + Math.abs(rotation.m22) * hz;
        final float cx = (float) (volume.center().x() - camera.x);
        final float cy = (float) (volume.center().y() - camera.y);
        final float cz = (float) (volume.center().z() - camera.z);
        MemoryUtil.memPutFloat(at, cx - rx);
        MemoryUtil.memPutFloat(at + Float.BYTES, cy - ry);
        MemoryUtil.memPutFloat(at + 2L * Float.BYTES, cz - rz);
        MemoryUtil.memPutFloat(at + 3L * Float.BYTES, cx + rx);
        MemoryUtil.memPutFloat(at + 4L * Float.BYTES, cy + ry);
        MemoryUtil.memPutFloat(at + 5L * Float.BYTES, cz + rz);
    }

    /**
     * Record the particle shader over the particle slots, and wait for it before the build.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param frame The frame.
     * @param pool The particles.
     * @param first The first particle slot.
     * @param slots How many particle slots.
     * @param gridAddress The media grid to splat balls into, 0 for none.
     * @param scene The scene, for the camera.
     * @param stack The stack.
     */
    private void writeParticles(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull BoxGeometry frame,
            @NonNull ParticlePool pool,
            int first,
            int slots,
            long gridAddress,
            @NonNull Scene scene,
            @NonNull MemoryStack stack) {
        anchor.set(pool.getAnchor()).sub(scene.getCamera().getPosition());
        // The particle update stage wrote this frame's drawn list
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
        compute.bind(commandBuffer);
        final ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
        constants.putLong(POOL_OFFSET, pool.getParticles().deviceAddress);
        constants.putLong(DRAWN_OFFSET, pool.aliveListAddress(pool.getCurrent()));
        constants.putLong(CONTROL_OFFSET, pool.getControl().deviceAddress);
        constants.putLong(TABLE_OFFSET, frame.table().deviceAddress);
        constants.putLong(BOXES_OFFSET, frame.boxes().deviceAddress);
        constants.putLong(GRID_OFFSET, gridAddress);
        constants.putFloat(ANCHOR_OFFSET, (float) anchor.x);
        constants.putFloat(ANCHOR_OFFSET + Float.BYTES, (float) anchor.y);
        constants.putFloat(ANCHOR_OFFSET + 2 * Float.BYTES, (float) anchor.z);
        constants.putInt(FIRST_OFFSET, first);
        constants.putInt(SLOTS_OFFSET, slots);
        compute.push(commandBuffer, constants);
        vkCmdDispatch(commandBuffer, (slots + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE, 1, 1);
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR
                        | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                        | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_SHADER_READ_BIT);
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (BoxGeometry frame : frames) {
            frame.cleanup(state);
        }
        grid.cleanup(state);
        compute.destroy(state);
    }
}
