package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR;
import static org.lwjgl.vulkan.KHRAccelerationStructure.vkDestroyAccelerationStructureKHR;
import static org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;

/**
 * A bottom level structure that is built from scratch every frame, with its scratch memory. Both
 * are made again, half as big again as needed, when a build doesn't fit. Keep one for each frame in
 * flight.
 */
final class GrowingStructure {

    /** The structure's memory. */
    private SharedBuffer storage;

    /** The structure, VK_NULL_HANDLE for none yet. */
    private long handle = VK_NULL_HANDLE;

    /** How many bytes {@link #storage} holds. */
    private long storageCapacity;

    /** Build scratch. */
    private SharedBuffer scratch;

    /** How many bytes {@link #scratch} holds. */
    private long scratchCapacity;

    /**
     * Make the structure and its scratch big enough for a build.
     *
     * @param state The Vulkan state.
     * @param sizes What the build needs.
     * @param stack The stack to allocate on.
     */
    void ensure(
            @NonNull VulkanState state,
            @NonNull VkAccelerationStructureBuildSizesInfoKHR sizes,
            @NonNull MemoryStack stack) {
        final long alignment = state.device.physical.accelerationScratchAlignment;
        final long scratchNeeded = sizes.buildScratchSize() + alignment;
        if (scratch == null || scratchCapacity < scratchNeeded) {
            if (scratch != null) {
                final SharedBuffer old = scratch;
                state.deferFree(() -> SharedBuffer.free(old, state));
            }
            scratchCapacity = scratchNeeded + scratchNeeded / 2;
            scratch =
                    SharedBuffer.allocateDeviceLocal(
                            scratchCapacity, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        }
        final long needed = sizes.accelerationStructureSize();
        if (handle != VK_NULL_HANDLE && storageCapacity >= needed) {
            return;
        }
        if (handle != VK_NULL_HANDLE) {
            final long oldHandle = handle;
            final SharedBuffer oldStorage = storage;
            state.deferFree(
                    () -> {
                        vkDestroyAccelerationStructureKHR(state.device.logical, oldHandle, null);
                        SharedBuffer.free(oldStorage, state);
                    });
        }
        storageCapacity = needed + needed / 2;
        storage =
                SharedBuffer.allocateDeviceLocal(
                        storageCapacity,
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR);
        handle =
                RayTracingGeometry.createStructure(
                        state,
                        storage,
                        storageCapacity,
                        VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR,
                        stack.mallocLong(1),
                        stack);
    }

    /**
     * The structure.
     *
     * @return The VkAccelerationStructureKHR, VK_NULL_HANDLE for none yet.
     */
    long getHandle() {
        return handle;
    }

    /**
     * Where a build's scratch goes, aligned as the device wants it.
     *
     * @param state The Vulkan state.
     * @return The device address.
     */
    long scratchAddress(@NonNull VulkanState state) {
        return SharedBuffer.align(
                scratch.deviceAddress, state.device.physical.accelerationScratchAlignment);
    }

    /**
     * Free the structure and its scratch. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    void cleanup(@NonNull VulkanState state) {
        if (handle != VK_NULL_HANDLE) {
            vkDestroyAccelerationStructureKHR(state.device.logical, handle, null);
            SharedBuffer.free(storage, state);
            handle = VK_NULL_HANDLE;
            storage = null;
            storageCapacity = 0;
        }
        if (scratch != null) {
            SharedBuffer.free(scratch, state);
            scratch = null;
        }
    }
}
