package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

/**
 * Builds ray tracing's acceleration structures each frame: the bottom level ones that are due (see
 * {@link RayTracingGeometry}), then the top level one over every mesh of every instance, from the
 * instance table and this frame's model matrices. So it runs after the instance transform stage.
 *
 * <p>The top level structure is in render space, the camera at the origin, rebuilt from scratch
 * every frame, so instances moving, appearing and the camera crossing the world need nothing more.
 * Each frame in flight has its own, since the frame before may still be tracing through its own.
 * Instance {@code i}'s meshes take the top level slots at its override indices, see {@code
 * rt_instances.comp}; then come the skinned meshes' one instance and level of detail worlds' cells
 * (see {@link LodRayGeometry}).
 *
 * <p>Each frame also writes a small table rays' hits read past their push constants, the {@code
 * RtExtras} buffer in {@code rt_scene.glsl}: the skinned part table's and the level of detail cell
 * table's addresses.
 */
@Slf4j
public class TopLevel implements RenderStage {

    /** The size of one top level instance, VkAccelerationStructureInstanceKHR. */
    public static final int INSTANCE_SIZE = 64;

    /** The skinned meshes' instance mask, RT_MASK_SKINNED in {@code rt_masks.glsl}. */
    private static final int SKINNED_MASK = 0x10;

    /** The skinned meshes' instance's custom index, RT_SKINNED_INDEX in {@code rt_scene.glsl}. */
    private static final int SKINNED_INDEX = 0xFFFFFF;

    /** Threads in a group of the instance shader. */
    private static final int WORKGROUP_SIZE = 64;

    /** Where the instance table's address is in the push constants. */
    private static final int PUSH_CONSTANT_INSTANCES_OFFSET = 0;

    /** Where the models' meshes' address is in the push constants. */
    private static final int PUSH_CONSTANT_MODEL_MESHES_OFFSET = Long.BYTES;

    /** Where the model matrices' address is in the push constants. */
    private static final int PUSH_CONSTANT_MATRICES_OFFSET = 2 * Long.BYTES;

    /** Where the standard meshes' structures' address is in the push constants. */
    private static final int PUSH_CONSTANT_STANDARD_STRUCTURES_OFFSET = 3 * Long.BYTES;

    /** Where the baked meshes' structures' address is in the push constants. */
    private static final int PUSH_CONSTANT_BAKED_STRUCTURES_OFFSET = 4 * Long.BYTES;

    /** Where the address the instances are written to is in the push constants. */
    private static final int PUSH_CONSTANT_OUT_INSTANCES_OFFSET = 5 * Long.BYTES;

    /** Where the slot count is in the push constants. */
    private static final int PUSH_CONSTANT_COUNT_OFFSET = 6 * Long.BYTES;

    /** Where the baked meshes' scale is in the push constants. */
    private static final int PUSH_CONSTANT_BAKED_SCALE_OFFSET =
            PUSH_CONSTANT_COUNT_OFFSET + Integer.BYTES;

    /** The push constants' size: six addresses, the slot count and the baked scale. */
    private static final int PUSH_CONSTANTS_SIZE = 6 * Long.BYTES + 2 * Integer.BYTES;

    /**
     * The scale from a baked vertex's snorm position, -1 to 1, back to its whole steps: the
     * builders read {@code int16 / 32767}.
     */
    public static final float BAKED_SCALE = Short.MAX_VALUE;

    /** One frame in flight's top level structure, and what it is built from. */
    private static final class Frame {
        /** The instances, written by the shader. */
        SharedBuffer instances;

        /** How many instances {@link #instances} holds. */
        int instanceCapacity;

        /** The structure's memory. */
        SharedBuffer storage;

        /** The structure. */
        long handle = VK_NULL_HANDLE;

        /** How many instances the structure was sized for. */
        int structureCapacity;

        /** Build scratch. */
        SharedBuffer scratch;

        /** The structure's device address, 0 for none this frame. */
        long address;

        /** The extra tables' addresses, written by the CPU. */
        SharedBuffer extras;
    }

    /** Where the skinned meshes' hit table's address is in the extra table. */
    private static final int EXTRAS_SKINNED_OFFSET = 0;

    /** Where the level of detail cells' hit table's address is in the extra table. */
    private static final int EXTRAS_LOD_CELLS_OFFSET = Long.BYTES;

    /** Where the media table's address is in the extra table. */
    private static final int EXTRAS_MEDIA_OFFSET = 2 * Long.BYTES;

    /** Where the radiance cache's address is in the extra table. */
    private static final int EXTRAS_RADIANCE_CACHE_OFFSET = 3 * Long.BYTES;

    /** Where the media grid's address is in the extra table. */
    private static final int EXTRAS_GRID_OFFSET = 4 * Long.BYTES;

    /** Where the deformable patches' address is in the extra table. */
    private static final int EXTRAS_PATCHES_OFFSET = 5 * Long.BYTES;

    /** Where the volume bricks' table's address is in the extra table. */
    private static final int EXTRAS_BRICKS_OFFSET = 6 * Long.BYTES;

    /** The size of the extra table: seven addresses. */
    private static final int EXTRAS_SIZE = 7 * Long.BYTES;

    /** The media's instance mask, RT_MASK_MEDIA in {@code rt_masks.glsl}. */
    private static final int MEDIA_MASK = 0x20;

    /** The media's instance's custom index, RT_MEDIA_INDEX in {@code rt_scene.glsl}. */
    private static final int MEDIA_INDEX = 0xFFFFFE;

    /**
     * The volume bricks' instance mask: RT_MASK_CUTOUT in {@code rt_masks.glsl}, as they stand in
     * for far cut out blocks.
     */
    private static final int BRICKS_MASK = 0x02;

    /** The volume bricks' instance's custom index, RT_BRICKS_INDEX in {@code rt_scene.glsl}. */
    private static final int BRICKS_INDEX = 0xFFFFFD;

    /** The instance shader. */
    private final ShaderVulkan shader;

    /** Skinned meshes' structure, built each frame. */
    private final SkinnedGeometry skinned;

    /** Level of detail worlds' cells' structures. */
    private final LodRayGeometry lods;

    /** This frame's media, built each frame. */
    private final MediaGeometry media;

    /** Far sections' volume bricks, built each frame. */
    private final BrickGeometry bricks = new BrickGeometry();

    /** The radiance cache, whose table rays may read, or null before it is set. */
    private RadianceCache cache;

    /** The bottom level structures. */
    private final RayTracingGeometry geometry;

    /** Each frame in flight's structure. */
    private final Frame[] frames;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /**
     * Set up the stage.
     *
     * @param shader The instance shader, {@code ultra/rt_instances.comp}.
     * @param geometry The bottom level structures.
     * @param skinned Skinned meshes' structure, which takes the instance after the table's.
     * @param media This frame's media, which take the instance after that.
     * @param lods Level of detail worlds' cells, which take the instances after that.
     */
    public TopLevel(
            @NonNull ShaderVulkan shader,
            @NonNull RayTracingGeometry geometry,
            @NonNull SkinnedGeometry skinned,
            @NonNull MediaGeometry media,
            @NonNull LodRayGeometry lods) {
        this.shader = shader;
        this.geometry = geometry;
        this.skinned = skinned;
        this.media = media;
        this.lods = lods;
        frames = new Frame[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        for (int i = 0; i < frames.length; ++i) {
            frames[i] = new Frame();
        }
    }

    /**
     * A frame in flight's top level structure.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if there is none this frame.
     */
    public long address(int frameIndex) {
        return frames[frameIndex].address;
    }

    /**
     * A frame in flight's extra table, the {@code RtExtras} buffer in {@code rt_scene.glsl}.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 before the first frame.
     */
    public long extrasAddress(int frameIndex) {
        final SharedBuffer extras = frames[frameIndex].extras;
        return extras == null ? 0 : extras.deviceAddress;
    }

    /**
     * Give rays the radiance cache's table to read, see {@link RadianceCache#readableAddress()}.
     *
     * @param cache The cache.
     */
    public void setCache(@NonNull RadianceCache cache) {
        this.cache = cache;
    }

    @Override
    public String name() {
        return "RayTracingBuild";
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        compute.create(state, shader, PUSH_CONSTANTS_SIZE);
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final Frame frame = frames[state.frameIndex];
        geometry.record(
                state,
                commandBuffer,
                com.ikalagaming.graphics.GraphicsManager.getSettings().ultraBuildTriangles);

        final long skinnedStructure = skinned.record(state, commandBuffer);
        final long mediaStructure = media.record(state, commandBuffer, scene);
        final long bricksStructure =
                bricks.record(state, commandBuffer, scene.getCamera().getPosition());
        lods.record(state, commandBuffer, scene.getCamera().getPosition());
        if (frame.extras == null) {
            frame.extras =
                    SharedBuffer.allocate(EXTRAS_SIZE, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        }
        final ByteBuffer extras = frame.extras.mapped(EXTRAS_SIZE);
        extras.putLong(EXTRAS_SKINNED_OFFSET, skinned.hitsAddress(state.frameIndex));
        extras.putLong(EXTRAS_LOD_CELLS_OFFSET, lods.tableAddress(state.frameIndex));
        extras.putLong(EXTRAS_MEDIA_OFFSET, media.tableAddress(state.frameIndex));
        // Read only where the diffuse light keeps it up, see UltraRenderer.light
        final boolean cacheUsed =
                GraphicsManager.getSettings().ultraDiffuse
                        && GraphicsManager.getSettings().ultraRadianceCache;
        extras.putLong(
                EXTRAS_RADIANCE_CACHE_OFFSET,
                cache != null && cacheUsed ? cache.readableAddress() : 0);
        extras.putLong(EXTRAS_GRID_OFFSET, media.gridAddress(state.frameIndex));
        // Rays leaving prints climb out through the deformation field, see rt_prints.glsl
        extras.putLong(
                EXTRAS_PATCHES_OFFSET,
                state.deformation == null ? 0 : state.deformation.patchAddress(state.frameIndex));
        // Far cut out blocks' volume bricks, which rays walk, see BrickGeometry
        extras.putLong(EXTRAS_BRICKS_OFFSET, bricks.tableAddress(state.frameIndex));

        final int lodCount = lods.instanceCount(state.frameIndex);
        final int slots = state.instances.getOverrideCapacity() == 0 ? 0 : frameData.instanceCount;
        if (slots == 0
                && lodCount == 0
                && skinnedStructure == 0
                && mediaStructure == 0
                && bricksStructure == 0) {
            frame.address = 0;
            return;
        }
        // The instance table's meshes, then the skinned meshes' one instance, the media's, the
        // bricks', then the cells
        final int skinnedSlot = slots == 0 ? 0 : state.instances.getOverrideCapacity();
        final int mediaSlot = skinnedSlot + 1;
        final int bricksSlot = mediaSlot + 1;
        final int lodSlot = bricksSlot + 1;
        final int count = lodSlot + lodCount;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ensureInstances(state, frame, count);
            ensureStructure(state, frame, count, stack);

            // Last frame slot's build read the instances a frame or more ago
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT);
            vkCmdFillBuffer(
                    commandBuffer, frame.instances.buffer, 0, (long) lodSlot * INSTANCE_SIZE, 0);
            // The instances written next replace some of what was just cleared
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT);
            lods.copyInstances(
                    commandBuffer,
                    state.frameIndex,
                    frame.instances,
                    (long) lodSlot * INSTANCE_SIZE);
            if (skinnedStructure != 0) {
                vkCmdUpdateBuffer(
                        commandBuffer,
                        frame.instances.buffer,
                        (long) skinnedSlot * INSTANCE_SIZE,
                        skinnedInstance(skinnedStructure, stack));
            }
            if (mediaStructure != 0) {
                vkCmdUpdateBuffer(
                        commandBuffer,
                        frame.instances.buffer,
                        (long) mediaSlot * INSTANCE_SIZE,
                        mediaInstance(mediaStructure, stack));
            }
            if (bricksStructure != 0) {
                vkCmdUpdateBuffer(
                        commandBuffer,
                        frame.instances.buffer,
                        (long) bricksSlot * INSTANCE_SIZE,
                        boxInstance(bricksStructure, BRICKS_MASK, BRICKS_INDEX, stack));
            }
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT | VK_ACCESS_2_SHADER_READ_BIT);

            compute.bind(commandBuffer);
            ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
            constants.putLong(
                    PUSH_CONSTANT_INSTANCES_OFFSET,
                    state.instances.getInstances().getBuffer().deviceAddress);
            constants.putLong(
                    PUSH_CONSTANT_MODEL_MESHES_OFFSET,
                    state.instances.getModelMeshes().getBuffer().deviceAddress);
            constants.putLong(
                    PUSH_CONSTANT_MATRICES_OFFSET, frameData.sceneModelMatrices.deviceAddress);
            constants.putLong(
                    PUSH_CONSTANT_STANDARD_STRUCTURES_OFFSET,
                    geometry.getStandard().getTable().getBuffer().deviceAddress);
            constants.putLong(
                    PUSH_CONSTANT_BAKED_STRUCTURES_OFFSET,
                    geometry.getBaked().getTable().getBuffer().deviceAddress);
            constants.putLong(PUSH_CONSTANT_OUT_INSTANCES_OFFSET, frame.instances.deviceAddress);
            constants.putInt(PUSH_CONSTANT_COUNT_OFFSET, slots);
            constants.putFloat(PUSH_CONSTANT_BAKED_SCALE_OFFSET, BAKED_SCALE);
            compute.push(commandBuffer, constants);
            if (slots > 0) {
                vkCmdDispatch(commandBuffer, (slots + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE, 1, 1);
            }
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_SHADER_READ_BIT);

            buildStructure(state, commandBuffer, frame, count, stack);
            // Ray queries in compute and fragment shaders read it
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR);
        }
    }

    /**
     * The skinned meshes' top level instance: no transform, as they are posed in render space, a
     * custom index that tells rays' hits to look in the skinned part table, opaque, both sides.
     *
     * @param structure The skinned meshes' structure's address.
     * @param stack The stack.
     * @return The instance, a VkAccelerationStructureInstanceKHR.
     */
    private static ByteBuffer skinnedInstance(long structure, @NonNull MemoryStack stack) {
        final ByteBuffer instance = stack.calloc(INSTANCE_SIZE);
        // A row-major 3x4 identity
        instance.putFloat(0, 1);
        instance.putFloat(5 * Float.BYTES, 1);
        instance.putFloat(10 * Float.BYTES, 1);
        instance.putInt(12 * Float.BYTES, SKINNED_MASK << 24 | SKINNED_INDEX);
        instance.putInt(
                12 * Float.BYTES + Integer.BYTES,
                (VK_GEOMETRY_INSTANCE_TRIANGLE_FACING_CULL_DISABLE_BIT_KHR
                                | VK_GEOMETRY_INSTANCE_FORCE_OPAQUE_BIT_KHR)
                        << 24);
        instance.putLong(12 * Float.BYTES + 2 * Integer.BYTES, structure);
        return instance;
    }

    /**
     * The media's top level instance: no transform, as their boxes are in render space, a custom
     * index that tells rays' tests to look in the media table, and a mask of its own, so only rays
     * that ask see it.
     *
     * @param structure The media's structure's address.
     * @param stack The stack.
     * @return The instance, a VkAccelerationStructureInstanceKHR.
     */
    private static ByteBuffer mediaInstance(long structure, @NonNull MemoryStack stack) {
        return boxInstance(structure, MEDIA_MASK, MEDIA_INDEX, stack);
    }

    /**
     * A top level instance of a structure of boxes in render space: no transform, and a custom
     * index that tells rays' tests which table its boxes are in.
     *
     * @param structure The structure's address.
     * @param mask The instance mask.
     * @param index The custom index.
     * @param stack The stack.
     * @return The instance, a VkAccelerationStructureInstanceKHR.
     */
    private static ByteBuffer boxInstance(
            long structure, int mask, int index, @NonNull MemoryStack stack) {
        final ByteBuffer instance = stack.calloc(INSTANCE_SIZE);
        instance.putFloat(0, 1);
        instance.putFloat(5 * Float.BYTES, 1);
        instance.putFloat(10 * Float.BYTES, 1);
        instance.putInt(12 * Float.BYTES, mask << 24 | index);
        instance.putInt(12 * Float.BYTES + Integer.BYTES, 0);
        instance.putLong(12 * Float.BYTES + 2 * Integer.BYTES, structure);
        return instance;
    }

    /**
     * Grow a frame's instance buffer to hold a count.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param count The instances needed.
     */
    private static void ensureInstances(@NonNull VulkanState state, Frame frame, int count) {
        if (frame.instances != null && frame.instanceCapacity >= count) {
            return;
        }
        if (frame.instances != null) {
            final SharedBuffer old = frame.instances;
            state.deferFree(() -> SharedBuffer.free(old, state));
        }
        frame.instanceCapacity = Math.max(count + count / 2, 1024);
        frame.instances =
                SharedBuffer.allocateDeviceLocal(
                        (long) frame.instanceCapacity * INSTANCE_SIZE,
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR
                                | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
    }

    /**
     * Fill in a top level build's geometry and info for a count of instances.
     *
     * @param frame The frame.
     * @param geometries One geometry, to fill in.
     * @param info The build info, to fill in.
     */
    private static void describe(
            Frame frame,
            VkAccelerationStructureGeometryKHR.Buffer geometries,
            VkAccelerationStructureBuildGeometryInfoKHR info) {
        geometries.get(0).sType$Default().geometryType(VK_GEOMETRY_TYPE_INSTANCES_KHR).flags(0);
        geometries
                .get(0)
                .geometry()
                .instances()
                .sType$Default()
                .arrayOfPointers(false)
                .data()
                .deviceAddress(frame.instances.deviceAddress);
        info.sType$Default()
                .type(VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR)
                .flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR)
                .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                .geometryCount(1)
                .pGeometries(geometries);
    }

    /**
     * Make a frame's structure big enough for a count of instances.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param count The instances.
     * @param stack The stack.
     */
    private static void ensureStructure(
            @NonNull VulkanState state, Frame frame, int count, @NonNull MemoryStack stack) {
        if (frame.handle != VK_NULL_HANDLE && frame.structureCapacity >= count) {
            return;
        }
        final int capacity = Math.max(count + count / 2, 1024);
        VkAccelerationStructureGeometryKHR.Buffer geometries =
                VkAccelerationStructureGeometryKHR.calloc(1, stack);
        VkAccelerationStructureBuildGeometryInfoKHR info =
                VkAccelerationStructureBuildGeometryInfoKHR.calloc(stack);
        describe(frame, geometries, info);
        VkAccelerationStructureBuildSizesInfoKHR sizes =
                VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
        vkGetAccelerationStructureBuildSizesKHR(
                state.device.logical,
                VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,
                info,
                stack.ints(capacity),
                sizes);
        free(state, frame, true);
        frame.storage =
                SharedBuffer.allocateDeviceLocal(
                        sizes.accelerationStructureSize(),
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR);
        frame.handle =
                RayTracingGeometry.createStructure(
                        state,
                        frame.storage,
                        sizes.accelerationStructureSize(),
                        VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR,
                        stack.mallocLong(1),
                        stack);
        final long alignment = state.device.physical.accelerationScratchAlignment;
        frame.scratch =
                SharedBuffer.allocateDeviceLocal(
                        sizes.buildScratchSize() + alignment,
                        state,
                        VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        frame.structureCapacity = capacity;
        log.debug(
                "Top level structure for {} instances, {} KiB",
                capacity,
                sizes.accelerationStructureSize() / 1024);
    }

    /**
     * Record the top level build.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param frame The frame.
     * @param count The instances.
     * @param stack The stack.
     */
    private static void buildStructure(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            Frame frame,
            int count,
            @NonNull MemoryStack stack) {
        VkAccelerationStructureGeometryKHR.Buffer geometries =
                VkAccelerationStructureGeometryKHR.calloc(1, stack);
        VkAccelerationStructureBuildGeometryInfoKHR.Buffer infos =
                VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
        describe(frame, geometries, infos.get(0));
        final long alignment = state.device.physical.accelerationScratchAlignment;
        infos.get(0)
                .dstAccelerationStructure(frame.handle)
                .scratchData()
                .deviceAddress(SharedBuffer.align(frame.scratch.deviceAddress, alignment));
        VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges =
                VkAccelerationStructureBuildRangeInfoKHR.calloc(1, stack);
        ranges.get(0).primitiveCount(count);
        PointerBuffer rangePointers = stack.pointers(ranges.address());
        vkCmdBuildAccelerationStructuresKHR(commandBuffer, infos, rangePointers);
        frame.address = RayTracingGeometry.structureAddress(state, frame.handle, stack);
    }

    /**
     * Free a frame's structure.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param deferred Whether to wait for frames in flight, else the device is idle.
     */
    private static void free(@NonNull VulkanState state, Frame frame, boolean deferred) {
        if (frame.handle == VK_NULL_HANDLE) {
            return;
        }
        final long handle = frame.handle;
        final SharedBuffer storage = frame.storage;
        final SharedBuffer scratch = frame.scratch;
        final Runnable release =
                () -> {
                    vkDestroyAccelerationStructureKHR(state.device.logical, handle, null);
                    SharedBuffer.free(storage, state);
                    SharedBuffer.free(scratch, state);
                };
        if (deferred) {
            state.deferFree(release);
        } else {
            release.run();
        }
        frame.handle = VK_NULL_HANDLE;
        frame.storage = null;
        frame.scratch = null;
        frame.address = 0;
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        bricks.cleanup(state);
        for (Frame frame : frames) {
            free(state, frame, false);
            if (frame.instances != null) {
                SharedBuffer.free(frame.instances, state);
                frame.instances = null;
            }
            if (frame.extras != null) {
                SharedBuffer.free(frame.extras, state);
                frame.extras = null;
            }
        }
        compute.destroy(state);
    }
}
