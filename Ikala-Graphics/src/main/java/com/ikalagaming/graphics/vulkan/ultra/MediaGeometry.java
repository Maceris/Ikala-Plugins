package com.ikalagaming.graphics.vulkan.ultra;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.scene.MediumVolume;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ParticlePool;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;
import com.ikalagaming.graphics.vulkan.stages.FogRender;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3fc;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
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
@Slf4j
public class MediaGeometry {

    /** The size of one box, VkAabbPositionsKHR. */
    public static final int BOX_SIZE = 6 * Float.BYTES;

    /** The size of the media table's header: the count, padded to a uvec4. */
    public static final int TABLE_HEADER_SIZE = 4 * Integer.BYTES;

    /** Threads in a group of the particle shader. */
    private static final int WORKGROUP_SIZE = 64;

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

    /** The fewest media a frame's buffers are made for. */
    private static final int MIN_CAPACITY = 256;

    /** One frame in flight's media and their structure. */
    private static final class Frame {
        /** The media table, the {@code RtMedia} buffer, written by the CPU and the shader. */
        SharedBuffer table;

        /** The boxes, written by the CPU and the shader. */
        SharedBuffer boxes;

        /** How many media the table and boxes hold. */
        int capacity;

        /** The structure's memory. */
        SharedBuffer storage;

        /** The structure. */
        long handle = VK_NULL_HANDLE;

        /** How big the structure's memory is. */
        long storageCapacity;

        /** Build scratch. */
        SharedBuffer scratch;

        /** How big the scratch is. */
        long scratchCapacity;

        /** The media table's address, 0 when the frame has no media. */
        long tableAddress;
    }

    /** The particle shader. */
    private final ShaderVulkan shader;

    /** The media grid, for many balls of smoke. */
    private final MediaGrid grid;

    /** Each frame in flight's media. */
    private final Frame[] frames;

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

    /** VkPipelineLayout. */
    private long pipelineLayout = VK_NULL_HANDLE;

    /** VkPipeline. */
    private long pipeline = VK_NULL_HANDLE;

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
        frames = new Frame[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        for (int i = 0; i < frames.length; ++i) {
            frames[i] = new Frame();
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer out = stack.callocLong(1);
            VkPushConstantRange.Buffer ranges = VkPushConstantRange.calloc(1, stack);
            ranges.get(0)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT)
                    .offset(0)
                    .size(PUSH_CONSTANTS_SIZE);
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical,
                            VkPipelineLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pPushConstantRanges(ranges),
                            null,
                            out));
            pipelineLayout = out.get(0);
            VkComputePipelineCreateInfo.Buffer infos = VkComputePipelineCreateInfo.calloc(1, stack);
            infos.get(0)
                    .sType$Default()
                    .stage(this.shader.shaderStages.get(0))
                    .layout(pipelineLayout);
            checkError(
                    vkCreateComputePipelines(
                            state.device.logical, VK_NULL_HANDLE, infos, null, out));
            pipeline = out.get(0);
        }
    }

    /**
     * Where a frame in flight's media table is, for rays.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if that frame has no media.
     */
    public long tableAddress(int frameIndex) {
        return frames[frameIndex].tableAddress;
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
        final Frame frame = frames[state.frameIndex];
        frame.tableAddress = 0;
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
        ensureBuffers(state, frame, count);
        final long table = frame.table.allocationInfo.pMappedData();
        final long boxes = frame.boxes.allocationInfo.pMappedData();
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
            build(state, commandBuffer, frame, count, stack);
            frame.tableAddress = frame.table.deviceAddress;
            return RayTracingGeometry.structureAddress(state, frame.handle, stack);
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
            @NonNull Frame frame,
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
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        final ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
        constants.putLong(0, pool.getParticles().deviceAddress);
        constants.putLong(Long.BYTES, pool.aliveListAddress(pool.getCurrent()));
        constants.putLong(2 * Long.BYTES, pool.getControl().deviceAddress);
        constants.putLong(3 * Long.BYTES, frame.table.deviceAddress);
        constants.putLong(4 * Long.BYTES, frame.boxes.deviceAddress);
        constants.putLong(GRID_OFFSET, gridAddress);
        constants.putFloat(ANCHOR_OFFSET, (float) anchor.x);
        constants.putFloat(ANCHOR_OFFSET + Float.BYTES, (float) anchor.y);
        constants.putFloat(ANCHOR_OFFSET + 2 * Float.BYTES, (float) anchor.z);
        constants.putInt(FIRST_OFFSET, first);
        constants.putInt(SLOTS_OFFSET, slots);
        vkCmdPushConstants(
                commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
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
     * Fill in the build's one geometry: the boxes, each tested once a ray, as a medium dims a ray
     * once.
     *
     * @param frame The frame.
     * @param geometries One geometry, to fill in.
     * @param info The build info, to fill in.
     */
    private static void describe(
            Frame frame,
            VkAccelerationStructureGeometryKHR.Buffer geometries,
            VkAccelerationStructureBuildGeometryInfoKHR info) {
        geometries
                .get(0)
                .sType$Default()
                .geometryType(VK_GEOMETRY_TYPE_AABBS_KHR)
                .flags(VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR);
        geometries
                .get(0)
                .geometry()
                .aabbs()
                .sType$Default()
                .stride(BOX_SIZE)
                .data()
                .deviceAddress(frame.boxes.deviceAddress);
        info.sType$Default()
                .type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
                .flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_BUILD_BIT_KHR)
                .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                .geometryCount(1)
                .pGeometries(geometries);
    }

    /**
     * Record the structure's build over a count of boxes, for the top level build to read.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param frame The frame.
     * @param count The boxes.
     * @param stack The stack.
     */
    private static void build(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull Frame frame,
            int count,
            @NonNull MemoryStack stack) {
        final VkAccelerationStructureGeometryKHR.Buffer geometries =
                VkAccelerationStructureGeometryKHR.calloc(1, stack);
        final VkAccelerationStructureBuildGeometryInfoKHR.Buffer infos =
                VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
        describe(frame, geometries, infos.get(0));
        final VkAccelerationStructureBuildSizesInfoKHR sizes =
                VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
        vkGetAccelerationStructureBuildSizesKHR(
                state.device.logical,
                VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,
                infos.get(0),
                stack.ints(count),
                sizes);
        ensureStructure(state, frame, sizes, stack);
        final long alignment = state.device.physical.accelerationScratchAlignment;
        infos.get(0)
                .dstAccelerationStructure(frame.handle)
                .scratchData()
                .deviceAddress(SharedBuffer.align(frame.scratch.deviceAddress, alignment));
        final VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges =
                VkAccelerationStructureBuildRangeInfoKHR.calloc(1, stack);
        ranges.get(0).primitiveCount(count);
        final PointerBuffer rangePointers = stack.pointers(ranges.address());
        vkCmdBuildAccelerationStructuresKHR(commandBuffer, infos, rangePointers);
        // The top level build reads it
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR,
                VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR);
    }

    /**
     * Grow a frame's table and boxes to hold a count of media.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param count The media.
     */
    private static void ensureBuffers(@NonNull VulkanState state, @NonNull Frame frame, int count) {
        if (frame.table != null && frame.capacity >= count) {
            return;
        }
        for (SharedBuffer old : new SharedBuffer[] {frame.table, frame.boxes}) {
            if (old != null) {
                state.deferFree(() -> SharedBuffer.free(old, state));
            }
        }
        frame.capacity = Math.max(count + count / 2, MIN_CAPACITY);
        frame.table =
                SharedBuffer.allocate(
                        TABLE_HEADER_SIZE + (long) frame.capacity * FogRender.MEDIUM_SIZE,
                        state,
                        VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        frame.boxes =
                SharedBuffer.allocate(
                        (long) frame.capacity * BOX_SIZE,
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR
                                | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
    }

    /**
     * Make a frame's structure and scratch big enough for a build.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param sizes What the build needs.
     * @param stack The stack.
     */
    private static void ensureStructure(
            @NonNull VulkanState state,
            @NonNull Frame frame,
            @NonNull VkAccelerationStructureBuildSizesInfoKHR sizes,
            @NonNull MemoryStack stack) {
        final long alignment = state.device.physical.accelerationScratchAlignment;
        final long scratchNeeded = sizes.buildScratchSize() + alignment;
        if (frame.scratch == null || frame.scratchCapacity < scratchNeeded) {
            if (frame.scratch != null) {
                final SharedBuffer old = frame.scratch;
                state.deferFree(() -> SharedBuffer.free(old, state));
            }
            frame.scratchCapacity = scratchNeeded + scratchNeeded / 2;
            frame.scratch =
                    SharedBuffer.allocateDeviceLocal(
                            frame.scratchCapacity, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        }
        final long needed = sizes.accelerationStructureSize();
        if (frame.handle != VK_NULL_HANDLE && frame.storageCapacity >= needed) {
            return;
        }
        freeStructure(state, frame, true);
        frame.storageCapacity = needed + needed / 2;
        frame.storage =
                SharedBuffer.allocateDeviceLocal(
                        frame.storageCapacity,
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR);
        frame.handle =
                RayTracingGeometry.createStructure(
                        state,
                        frame.storage,
                        frame.storageCapacity,
                        VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR,
                        stack.mallocLong(1),
                        stack);
    }

    /**
     * Free a frame's structure.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param deferred Whether to wait for frames in flight, else the device is idle.
     */
    private static void freeStructure(VulkanState state, Frame frame, boolean deferred) {
        if (frame.handle == VK_NULL_HANDLE) {
            return;
        }
        final long handle = frame.handle;
        final SharedBuffer storage = frame.storage;
        final Runnable release =
                () -> {
                    vkDestroyAccelerationStructureKHR(state.device.logical, handle, null);
                    SharedBuffer.free(storage, state);
                };
        if (deferred) {
            state.deferFree(release);
        } else {
            release.run();
        }
        frame.handle = VK_NULL_HANDLE;
        frame.storage = null;
        frame.storageCapacity = 0;
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (Frame frame : frames) {
            freeStructure(state, frame, false);
            for (SharedBuffer buffer :
                    new SharedBuffer[] {frame.table, frame.boxes, frame.scratch}) {
                if (buffer != null) {
                    SharedBuffer.free(buffer, state);
                }
            }
            frame.table = null;
            frame.boxes = null;
            frame.scratch = null;
            frame.tableAddress = 0;
        }
        grid.cleanup(state);
        vkDestroyPipeline(state.device.logical, pipeline, null);
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipeline = VK_NULL_HANDLE;
        pipelineLayout = VK_NULL_HANDLE;
    }
}
