package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VolumeBricks;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.joml.Vector3dc;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * Volume bricks for rays: the bricks that stand in for far sections' cut out blocks, such as a
 * forest's leaves past the volume distance, as boxes in a bottom level structure built each frame,
 * whose boxes rays walk a voxel at a time, see {@code rt_scene.glsl}. Rays see last frame's draw
 * list, see {@link VolumeBricks#writeRayBricks}. The table rays read holds the bricks' cell masks'
 * and materials' addresses, the count, then each brick's draw. Render thread.
 */
public class BrickGeometry {

    /** The size of the table's header: two addresses and the count, padded to 16 bytes. */
    public static final int TABLE_HEADER_SIZE = 2 * Long.BYTES + 4 * Integer.BYTES;

    /** The fewest bricks a frame's buffers are made for. */
    private static final int MIN_CAPACITY = 256;

    /** One frame in flight's bricks and their structure. */
    private static final class Frame {
        /** The table rays read, {@code RtBricks}. */
        SharedBuffer table;

        /** The boxes. */
        SharedBuffer boxes;

        /** How many bricks the table and boxes hold. */
        int capacity;

        /** The structure and its build scratch. */
        final GrowingStructure structure = new GrowingStructure();

        /** The table's address, 0 when the frame has no bricks. */
        long tableAddress;
    }

    /** Each frame in flight's bricks. */
    private final Frame[] frames;

    /** Make the frames' slots; buffers come with the first bricks. */
    public BrickGeometry() {
        frames = new Frame[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        for (int i = 0; i < frames.length; ++i) {
            frames[i] = new Frame();
        }
    }

    /**
     * Where a frame in flight's brick table is, for rays.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if that frame has no bricks.
     */
    public long tableAddress(int frameIndex) {
        return frames[frameIndex].tableAddress;
    }

    /**
     * Write this frame's bricks and build their structure.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param camera The camera's position, in the world.
     * @return The structure's device address, 0 if there are no bricks this frame.
     */
    public long record(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull Vector3dc camera) {
        final Frame frame = frames[state.frameIndex];
        frame.tableAddress = 0;
        final VolumeBricks bricks = state.volumeBricks;
        if (bricks == null
                || bricks.getMasks() == null
                || bricks.getMaterials() == null
                || GraphicsManager.getSettings().volumeDistance <= 0) {
            return 0;
        }
        final int wanted = bricks.rayBrickCount();
        if (wanted == 0) {
            return 0;
        }
        ensureBuffers(state, frame, wanted);
        final long table = frame.table.allocationInfo.pMappedData();
        final int count =
                bricks.writeRayBricks(
                        frame.boxes.allocationInfo.pMappedData(),
                        table + TABLE_HEADER_SIZE,
                        camera);
        MemoryUtil.memSet(table, 0, TABLE_HEADER_SIZE);
        MemoryUtil.memPutLong(table, bricks.getMasks().deviceAddress);
        MemoryUtil.memPutLong(table + Long.BYTES, bricks.getMaterials().deviceAddress);
        MemoryUtil.memPutInt(table + 2 * Long.BYTES, count);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            build(state, commandBuffer, frame, count, stack);
            frame.tableAddress = frame.table.deviceAddress;
            return RayTracingGeometry.structureAddress(state, frame.structure.getHandle(), stack);
        }
    }

    /**
     * Record the structure's build over a count of boxes, for the top level build to read. Each box
     * is tested once a ray, as a walk through it finds its first face.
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
                .stride(VolumeBricks.RAY_BOX_SIZE)
                .data()
                .deviceAddress(frame.boxes.deviceAddress);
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
        frame.structure.ensure(state, sizes, stack);
        infos.get(0)
                .dstAccelerationStructure(frame.structure.getHandle())
                .scratchData()
                .deviceAddress(frame.structure.scratchAddress(state));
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
     * Grow a frame's table and boxes to hold a count of bricks.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param count The bricks.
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
                        TABLE_HEADER_SIZE + (long) frame.capacity * VolumeBricks.DRAW_SIZE,
                        state,
                        VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        frame.boxes =
                SharedBuffer.allocate(
                        (long) frame.capacity * VolumeBricks.RAY_BOX_SIZE,
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR
                                | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (Frame frame : frames) {
            frame.structure.cleanup(state);
            for (SharedBuffer buffer : new SharedBuffer[] {frame.table, frame.boxes}) {
                if (buffer != null) {
                    SharedBuffer.free(buffer, state);
                }
            }
            frame.table = null;
            frame.boxes = null;
            frame.tableAddress = 0;
        }
    }
}
