package com.ikalagaming.graphics.vulkan.ultra;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.joml.Vector3dc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * Ultra's media grid: when a frame has many balls of smoke, rays march grids of their density
 * around the camera instead of testing a box for each ball, which costs rays little however many
 * balls overlap. Three levels of {@value #SIZE} voxels a side, each twice as coarse as the last,
 * the finest {@value #FINEST} m, snapped to the world so still smoke stays still as the camera
 * moves. Made afresh every frame, as smoke moves every frame: cleared, then {@code
 * ultra/rt_media.comp} splats the balls into it (see {@link MediaGeometry}), then {@code
 * ultra/rt_media_bricks.comp} finds each brick's most density, which rays skip empty bricks by. The
 * layout is {@code RtGrid} in {@code ultra/media_grid.glsl}; keep them in step.
 *
 * <p>A frame uses the grid once more than {@value #ON_ABOVE} volumetric particles were alive, and
 * stops below {@value #OFF_BELOW}, so the smoke doesn't switch looks frame to frame near the line.
 * Below it, each ball is a box rays test and work out exactly, which looks a little better for a
 * puff or two. Balls the grid's coarsest level doesn't hold stay boxes either way.
 */
public class MediaGrid {

    /** Levels. */
    public static final int LEVELS = 3;

    /** Voxels along each side of a level. */
    public static final int SIZE = 64;

    /** Voxels along each side of a brick. */
    public static final int BRICK = 4;

    /** Bricks in a level. */
    public static final int BRICKS = (SIZE / BRICK) * (SIZE / BRICK) * (SIZE / BRICK);

    /** The finest level's voxels' size, in meters. */
    public static final double FINEST = 0.5;

    /** Each voxel's channels: density, times albedo, and times anisotropy. */
    public static final int CHANNELS = 3;

    /** The header's size: each level's corner and voxel size, then the occupied box. */
    public static final int HEADER_SIZE = LEVELS * 4 * Float.BYTES + 8 * Integer.BYTES;

    /** Where the bricks' most density starts. */
    public static final int BRICKS_OFFSET = HEADER_SIZE;

    /** Where the voxels start. */
    public static final int VOXELS_OFFSET = BRICKS_OFFSET + LEVELS * BRICKS * Float.BYTES;

    /** The whole grid's size. */
    public static final long GRID_SIZE =
            VOXELS_OFFSET + (long) LEVELS * SIZE * SIZE * SIZE * CHANNELS * Integer.BYTES;

    /** Volumetric particles alive past which a frame turns the grid on. */
    public static final int ON_ABOVE = 384;

    /** Volumetric particles alive below which a frame turns the grid off. */
    public static final int OFF_BELOW = 256;

    /** An empty occupied box's least corner, more than any voxel. */
    private static final int EMPTY_LEAST = 1 << 20;

    /** Threads in a group of the brick shader. */
    private static final int WORKGROUP_SIZE = 64;

    /** The brick shader's push constants: the grid's address. */
    private static final int PUSH_CONSTANTS_SIZE = Long.BYTES;

    /** Each frame in flight's grid, made the first time a frame uses one. */
    private final SharedBuffer[] grids;

    /** The brick shader. */
    private final ShaderVulkan shader;

    /** Whether the last frame used the grid. */
    private boolean on;

    /** VkPipelineLayout. */
    private long pipelineLayout = VK_NULL_HANDLE;

    /** VkPipeline. */
    private long pipeline = VK_NULL_HANDLE;

    /**
     * Set up the brick pipeline.
     *
     * @param state The Vulkan state.
     * @param shader The brick shader, {@code ultra/rt_media_bricks.comp}.
     */
    public MediaGrid(@NonNull VulkanState state, @NonNull ShaderVulkan shader) {
        this.shader = shader;
        grids = new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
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
     * Whether a frame uses the grid, given whether the last one did.
     *
     * @param volumetric How many volumetric particles were alive.
     * @param wasOn Whether the last frame used it.
     * @return Whether this one does.
     */
    static boolean wanted(int volumetric, boolean wasOn) {
        return wasOn ? volumetric >= OFF_BELOW : volumetric > ON_ABOVE;
    }

    /**
     * A level's voxels' size.
     *
     * @param level The level, 0 the finest.
     * @return The size in meters.
     */
    static double voxelSize(int level) {
        return FINEST * (1 << level);
    }

    /**
     * A level's least corner along one axis in render space: the camera's voxel, less half the
     * level, so the voxels keep to the world's grid of their size.
     *
     * @param camera The camera's coordinate along the axis.
     * @param level The level.
     * @return The corner's coordinate less the camera's.
     */
    static double corner(double camera, int level) {
        final double size = voxelSize(level);
        return (Math.floor(camera / size) - SIZE / 2.0) * size - camera;
    }

    /**
     * Decide whether this frame uses the grid, and if so clear the frame's grid and write where its
     * levels are, for the particle shader to splat into.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param volumetric How many volumetric particles were alive.
     * @param camera The camera's position.
     * @return The grid's device address, 0 if this frame doesn't use one.
     */
    public long begin(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            int volumetric,
            @NonNull Vector3dc camera) {
        on = wanted(volumetric, on);
        if (!on) {
            return 0;
        }
        SharedBuffer grid = grids[state.frameIndex];
        if (grid == null) {
            grid =
                    SharedBuffer.allocateDeviceLocal(
                            GRID_SIZE, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
            grids[state.frameIndex] = grid;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer header = stack.calloc(HEADER_SIZE);
            for (int level = 0; level < LEVELS; ++level) {
                final int at = level * 4 * Float.BYTES;
                header.putFloat(at, (float) corner(camera.x(), level));
                header.putFloat(at + Float.BYTES, (float) corner(camera.y(), level));
                header.putFloat(at + 2 * Float.BYTES, (float) corner(camera.z(), level));
                header.putFloat(at + 3 * Float.BYTES, (float) voxelSize(level));
            }
            final int occupied = LEVELS * 4 * Float.BYTES;
            for (int axis = 0; axis < 3; ++axis) {
                header.putInt(occupied + axis * Integer.BYTES, EMPTY_LEAST);
                header.putInt(occupied + (4 + axis) * Integer.BYTES, -EMPTY_LEAST);
            }
            vkCmdFillBuffer(
                    commandBuffer, grid.buffer, BRICKS_OFFSET, GRID_SIZE - BRICKS_OFFSET, 0);
            vkCmdUpdateBuffer(commandBuffer, grid.buffer, 0, header);
        }
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_TRANSFER_BIT,
                VK_ACCESS_2_TRANSFER_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
        return grid.deviceAddress;
    }

    /**
     * Find the bricks' most density once the particle shader splatted the balls, for rays this
     * frame.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     */
    public void finish(@NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        if (!on) {
            return;
        }
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
            constants.putLong(0, grids[state.frameIndex].deviceAddress);
            vkCmdPushConstants(
                    commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
        }
        vkCmdDispatch(commandBuffer, (LEVELS * BRICKS + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE, 1, 1);
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
    }

    /**
     * Where this frame's grid is, for rays.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if this frame doesn't use one.
     */
    public long address(int frameIndex) {
        final SharedBuffer grid = grids[frameIndex];
        return on && grid != null ? grid.deviceAddress : 0;
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (int i = 0; i < grids.length; ++i) {
            if (grids[i] != null) {
                SharedBuffer.free(grids[i], state);
                grids[i] = null;
            }
        }
        vkDestroyPipeline(state.device.logical, pipeline, null);
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipeline = VK_NULL_HANDLE;
        pipelineLayout = VK_NULL_HANDLE;
    }
}
