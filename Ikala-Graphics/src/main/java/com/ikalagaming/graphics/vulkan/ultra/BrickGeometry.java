package com.ikalagaming.graphics.vulkan.ultra;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.vulkan.VolumeBricks;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.joml.Vector3dc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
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

    /** Each frame in flight's bricks. */
    private final BoxGeometry[] frames;

    /** Make the frames' slots; buffers come with the first bricks. */
    public BrickGeometry() {
        frames =
                BoxGeometry.forFrames(
                        TABLE_HEADER_SIZE, VolumeBricks.DRAW_SIZE, VolumeBricks.RAY_BOX_SIZE);
    }

    /**
     * Where a frame in flight's brick table is, for rays.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if that frame has no bricks.
     */
    public long tableAddress(int frameIndex) {
        return frames[frameIndex].tableAddress();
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
        final BoxGeometry frame = frames[state.frameIndex];
        frame.clear();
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
        frame.ensure(state, wanted);
        final long table = frame.table().allocationInfo.pMappedData();
        final int count =
                bricks.writeRayBricks(
                        frame.boxes().allocationInfo.pMappedData(),
                        table + TABLE_HEADER_SIZE,
                        camera);
        MemoryUtil.memSet(table, 0, TABLE_HEADER_SIZE);
        MemoryUtil.memPutLong(table, bricks.getMasks().deviceAddress);
        MemoryUtil.memPutLong(table + Long.BYTES, bricks.getMaterials().deviceAddress);
        MemoryUtil.memPutInt(table + 2 * Long.BYTES, count);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return frame.build(state, commandBuffer, count, stack);
        }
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
    }
}
