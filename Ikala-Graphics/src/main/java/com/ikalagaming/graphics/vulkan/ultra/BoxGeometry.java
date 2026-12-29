package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * One frame in flight's boxes that rays test themselves, such as smoke or volume bricks: a table
 * rays read, with a header and then an entry for each box, the boxes, and the bottom level
 * structure built from them each frame. The owner writes the table and boxes. Render thread.
 */
final class BoxGeometry {

    /** The fewest boxes the buffers are made for. */
    private static final int MIN_CAPACITY = 256;

    /** The table's header's size, in bytes. */
    private final int headerSize;

    /** The size of a box's entry in the table, in bytes. */
    private final int entrySize;

    /** How far apart the boxes are, in bytes. */
    private final int boxSize;

    /** The table rays read, null before the first boxes. */
    private SharedBuffer table;

    /** The boxes, null before the first. */
    private SharedBuffer boxes;

    /** How many boxes the buffers hold. */
    private int capacity;

    /** The structure and its build scratch. */
    private final GrowingStructure structure = new GrowingStructure();

    /** The table's address, 0 when the frame has no boxes. */
    private long tableAddress;

    /**
     * Boxes whose buffers come with the first of them.
     *
     * @param headerSize The table's header's size, in bytes.
     * @param entrySize The size of a box's entry in the table, in bytes.
     * @param boxSize How far apart the boxes are, in bytes.
     */
    private BoxGeometry(int headerSize, int entrySize, int boxSize) {
        this.headerSize = headerSize;
        this.entrySize = entrySize;
        this.boxSize = boxSize;
    }

    /**
     * Boxes for each frame in flight.
     *
     * @param headerSize The table's header's size, in bytes.
     * @param entrySize The size of a box's entry in the table, in bytes.
     * @param boxSize How far apart the boxes are, in bytes.
     * @return The boxes, by frame in flight.
     */
    static BoxGeometry @NonNull [] forFrames(int headerSize, int entrySize, int boxSize) {
        final BoxGeometry[] frames = new BoxGeometry[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        for (int i = 0; i < frames.length; ++i) {
            frames[i] = new BoxGeometry(headerSize, entrySize, boxSize);
        }
        return frames;
    }

    /**
     * Where the table is, for rays.
     *
     * @return Its device address, 0 if the frame has no boxes.
     */
    long tableAddress() {
        return tableAddress;
    }

    /** Start the frame with no boxes, which it is left with unless they are built. */
    void clear() {
        tableAddress = 0;
    }

    /**
     * Grow the table and boxes to hold a count of boxes. What they held isn't kept.
     *
     * @param state The Vulkan state.
     * @param count The boxes.
     */
    void ensure(@NonNull VulkanState state, int count) {
        if (table != null && capacity >= count) {
            return;
        }
        for (SharedBuffer old : new SharedBuffer[] {table, boxes}) {
            if (old != null) {
                state.deferFree(() -> SharedBuffer.free(old, state));
            }
        }
        capacity = Math.max(count + count / 2, MIN_CAPACITY);
        table =
                SharedBuffer.allocate(
                        headerSize + (long) capacity * entrySize,
                        state,
                        VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        boxes =
                SharedBuffer.allocate(
                        (long) capacity * boxSize,
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR
                                | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
    }

    /**
     * The table, for writing.
     *
     * @return The buffer.
     */
    SharedBuffer table() {
        return table;
    }

    /**
     * The boxes, for writing.
     *
     * @return The buffer.
     */
    SharedBuffer boxes() {
        return boxes;
    }

    /**
     * Record the structure's build over a count of boxes, for the top level build to read. Each box
     * is tested once a ray.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param count The boxes.
     * @param stack The stack.
     * @return The structure's device address.
     */
    long build(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            int count,
            @NonNull MemoryStack stack) {
        final VkAccelerationStructureGeometryKHR.Buffer geometries =
                VkAccelerationStructureGeometryKHR.calloc(1, stack);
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
                .stride(boxSize)
                .data()
                .deviceAddress(boxes.deviceAddress);
        final VkAccelerationStructureBuildGeometryInfoKHR.Buffer infos =
                VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
        infos.get(0)
                .sType$Default()
                .type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
                .flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_BUILD_BIT_KHR)
                .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                .geometryCount(1)
                .pGeometries(geometries);
        final VkAccelerationStructureBuildSizesInfoKHR sizes =
                VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
        vkGetAccelerationStructureBuildSizesKHR(
                state.device.logical,
                VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,
                infos.get(0),
                stack.ints(count),
                sizes);
        structure.ensure(state, sizes, stack);
        infos.get(0)
                .dstAccelerationStructure(structure.getHandle())
                .scratchData()
                .deviceAddress(structure.scratchAddress(state));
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
        tableAddress = table.deviceAddress;
        return RayTracingGeometry.structureAddress(state, structure.getHandle(), stack);
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    void cleanup(@NonNull VulkanState state) {
        structure.cleanup(state);
        for (SharedBuffer buffer : new SharedBuffer[] {table, boxes}) {
            if (buffer != null) {
                SharedBuffer.free(buffer, state);
            }
        }
        table = null;
        boxes = null;
        tableAddress = 0;
    }
}
