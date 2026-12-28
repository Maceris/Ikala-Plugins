package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

/**
 * Ultra quality's radiance cache: a hash table of world space cells holding the light surfaces give
 * off, which the traced diffuse light adds its samples to and reads back, see {@code
 * ultra/radiance_cache.glsl}. Each frame, before anything traces, {@code
 * ultra/radiance_cache_resolve.comp} folds the last frame's samples into each cell's running mean.
 */
public class RadianceCache {

    /** How many cells the table holds; must match RC_CAPACITY. */
    public static final int CAPACITY = 1 << 19;

    /** The size of a cell, see RadianceCell. */
    public static final int CELL_SIZE = 48;

    /** The table's size in bytes. */
    public static final long TABLE_SIZE = (long) CAPACITY * CELL_SIZE;

    /** The frame timing name of the resolve pass. */
    public static final String RESOLVE_TIMING = "UltraCacheResolve";

    /** Threads in a resolve group. */
    private static final int GROUP = 64;

    /** The resolve pass's push constants: the table's address. */
    private static final int PUSH_CONSTANTS_SIZE = Long.BYTES;

    /** The resolve pass. */
    private final ShaderVulkan resolveShader;

    /** The table. */
    private SharedBuffer table;

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /** Whether the table still needs clearing, before its first frame or after a pause. */
    private boolean fresh = true;

    /**
     * Set up.
     *
     * @param resolveShader The resolve pass.
     */
    public RadianceCache(@NonNull ShaderVulkan resolveShader) {
        this.resolveShader = resolveShader;
    }

    /**
     * Make the table and the resolve pipeline.
     *
     * @param state The Vulkan state.
     */
    public void initialize(@NonNull VulkanState state) {
        table =
                SharedBuffer.allocateDeviceLocal(
                        TABLE_SIZE, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        compute.create(state, resolveShader, PUSH_CONSTANTS_SIZE);
    }

    /**
     * The table, for the tracing passes to bind.
     *
     * @return The VkBuffer.
     */
    public long buffer() {
        return table.buffer;
    }

    /**
     * Where the table is, for rays to read through {@code RtExtras}, while it holds what earlier
     * frames found.
     *
     * @return Its device address, 0 while it is cleared or waiting to be.
     */
    public long readableAddress() {
        return fresh ? 0 : table.deviceAddress;
    }

    /**
     * Fold the last frame's samples in, clearing the table first if it is new. The tracing passes
     * that follow may read and add to it.
     *
     * @param commandBuffer The frame's command buffer.
     * @param state The Vulkan state.
     */
    public void resolve(@NonNull VkCommandBuffer commandBuffer, @NonNull VulkanState state) {
        if (fresh) {
            vkCmdFillBuffer(commandBuffer, table.buffer, 0, TABLE_SIZE, 0);
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_CLEAR_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
            fresh = false;
        } else {
            // Last frame's tracing added to it
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
            constants.putLong(0, table.deviceAddress);
            compute.bind(commandBuffer);
            compute.push(commandBuffer, constants);
            vkCmdDispatch(commandBuffer, CAPACITY / GROUP, 1, 1);
        }
        state.frameTimings.mark(commandBuffer, state.frameIndex, RESOLVE_TIMING);
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
    }

    /** Clear the table before it is next used, as after frames it wasn't kept up through. */
    public void forget() {
        fresh = true;
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        compute.destroy(state);
        SharedBuffer.free(table, state);
        table = null;
    }
}
