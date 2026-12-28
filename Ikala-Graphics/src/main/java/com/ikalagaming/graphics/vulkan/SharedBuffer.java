package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferDeviceAddressInfo;

import java.nio.LongBuffer;

/**
 * Buffer that is shared between the CPU and the GPU. The memory is host visible, host coherent, and
 * persistently mapped, so it can be written through {@link VmaAllocationInfo#pMappedData()} without
 * staging or flushing, except for buffers made with {@link #allocateDeviceLocal(long, VulkanState,
 * int)}, which only the GPU can fill.
 */
@Slf4j
public class SharedBuffer {

    /** The smallest size {@link #ensureCapacity(long, VulkanState)} makes a buffer. */
    public static final long MIN_CAPACITY = 1024;

    /**
     * Usage flags that every shared buffer gets in addition to what is requested. Device addresses
     * are always available, and transfer destination allows vkCmdUpdateBuffer and copies.
     */
    public static final int BASE_USAGE =
            VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT;

    /**
     * The handles for a VMA buffer.
     *
     * @param buffer The VkBuffer handle.
     * @param allocation The VMA allocation handle.
     */
    private record BufferHandles(long buffer, long allocation) {}

    /** VMA handle for the allocation. */
    public long allocation = VK_NULL_HANDLE;

    /** VMA allocation info. */
    public VmaAllocationInfo allocationInfo = VmaAllocationInfo.create();

    /** The buffer handle on the CPU side. VK_NULL_HANDLE if there is no buffer. */
    public long buffer = VK_NULL_HANDLE;

    /** The device address on the GPU side. */
    public long deviceAddress = VK_NULL_HANDLE;

    /** A view of the mapped memory, kept by {@link #mapped}. Render thread. */
    private java.nio.ByteBuffer mappedView;

    /** An int view of the mapped memory, kept by {@link #mappedInts}. Render thread. */
    private java.nio.IntBuffer mappedIntView;

    /**
     * An int view of the mapped memory, the one made last time while the mapping and size are the
     * same. Its position is 0 and its limit the count.
     *
     * @param count How many ints to view.
     * @return The view, native byte order.
     */
    public java.nio.IntBuffer mappedInts(int count) {
        final long address = allocationInfo.pMappedData();
        java.nio.IntBuffer view = mappedIntView;
        if (view == null || MemoryUtil.memAddress0(view) != address || view.capacity() != count) {
            view = MemoryUtil.memIntBuffer(address, count);
            mappedIntView = view;
        }
        view.clear();
        return view;
    }

    /**
     * A view of the mapped memory, the one made last time while the mapping and size are the same,
     * so writing the buffer every frame makes nothing. Its position is 0 and its limit the size.
     *
     * @param bytes How many bytes to view.
     * @return The view, native byte order.
     */
    public java.nio.ByteBuffer mapped(int bytes) {
        final long address = allocationInfo.pMappedData();
        java.nio.ByteBuffer view = mappedView;
        if (view == null || MemoryUtil.memAddress0(view) != address || view.capacity() != bytes) {
            view = MemoryUtil.memByteBuffer(address, bytes);
            mappedView = view;
        }
        view.clear();
        return view;
    }

    /** Whether the buffer has been updated, and would need bindings updated. */
    public boolean updated = false;

    /**
     * The VkBufferUsageFlags the buffer was created with, including {@link #BASE_USAGE}. Kept so
     * that reallocation creates an equivalent buffer.
     */
    public int usage = BASE_USAGE;

    /**
     * Create a VMA buffer that is host visible, host coherent, and persistently mapped.
     *
     * @param bufferSize The size in bytes, must be positive.
     * @param usage The VkBufferUsageFlags for the buffer.
     * @param state The Vulkan state.
     * @param allocationInfo Where to store the allocation info.
     * @param stack The stack to allocate temporary structs on.
     * @return The buffer and allocation handles.
     */
    private static BufferHandles createMapped(
            long bufferSize,
            int usage,
            @NonNull VulkanState state,
            @NonNull VmaAllocationInfo allocationInfo,
            @NonNull MemoryStack stack) {
        VkBufferCreateInfo bufferCreateInfo =
                VkBufferCreateInfo.calloc(stack).sType$Default().size(bufferSize).usage(usage);
        /*
         * NOTE(ches) No HOST_ACCESS_ALLOW_TRANSFER_INSTEAD, so VMA must give us host visible memory,
         * and pMappedData is always valid. Requiring coherent memory means we never need to flush.
         */
        VmaAllocationCreateInfo bufferAllocationCreateInfo =
                VmaAllocationCreateInfo.calloc(stack)
                        .flags(
                                VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT
                                        | VMA_ALLOCATION_CREATE_MAPPED_BIT)
                        .usage(VMA_MEMORY_USAGE_AUTO)
                        .requiredFlags(
                                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT
                                        | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);

        LongBuffer longOutput = stack.callocLong(1);
        PointerBuffer pointerOutput = stack.callocPointer(1);

        checkError(
                vmaCreateBuffer(
                        state.vmaAllocator,
                        bufferCreateInfo,
                        bufferAllocationCreateInfo,
                        longOutput,
                        pointerOutput,
                        allocationInfo));
        return new BufferHandles(longOutput.get(0), pointerOutput.get(0));
    }

    /**
     * Look up the device address for a buffer.
     *
     * @param buffer The VkBuffer handle.
     * @param state The Vulkan state.
     * @param stack The stack to allocate temporary structs on.
     * @return The device address.
     */
    private static long getDeviceAddress(
            long buffer, @NonNull VulkanState state, @NonNull MemoryStack stack) {
        VkBufferDeviceAddressInfo bufferDeviceAddressInfo =
                VkBufferDeviceAddressInfo.calloc(stack).sType$Default().buffer(buffer);
        return vkGetBufferDeviceAddress(state.device.logical, bufferDeviceAddressInfo);
    }

    /**
     * Replace a buffer with a new one of a different size, discarding the old contents.
     *
     * @param buffer The buffer to reallocate.
     * @param bufferSize The new size. If 0 or negative, we just free and don't recreate.
     * @param state The Vulkan state.
     * @see #reallocate(SharedBuffer, long, VulkanState, boolean)
     */
    public static void reallocate(
            @NonNull SharedBuffer buffer, long bufferSize, @NonNull VulkanState state) {
        reallocate(buffer, bufferSize, state, false);
    }

    /**
     * Replace a buffer with a new one of a different size. If the new buffer is smaller, and we are
     * keeping contents, then only the contents that fit are kept. The old buffer is retired rather
     * than freed immediately, since a frame in flight may still be reading it.
     *
     * @param buffer The buffer to reallocate.
     * @param bufferSize The new size. If 0 or negative, we just free and don't recreate.
     * @param state The Vulkan state.
     * @param keepContents Whether the old buffer contents should be copied over to the new buffer.
     * @see #reallocate(SharedBuffer, long, VulkanState)
     */
    public static void reallocate(
            @NonNull SharedBuffer buffer,
            long bufferSize,
            @NonNull VulkanState state,
            boolean keepContents) {
        final BufferHandles old =
                buffer.buffer == VK_NULL_HANDLE
                        ? null
                        : new BufferHandles(buffer.buffer, buffer.allocation);
        final long oldMappedData = buffer.allocationInfo.pMappedData();
        final long oldSize = buffer.allocationInfo.size();

        if (bufferSize <= 0) {
            buffer.allocationInfo.clear();
            buffer.buffer = VK_NULL_HANDLE;
            buffer.allocation = VK_NULL_HANDLE;
            buffer.deviceAddress = VK_NULL_HANDLE;
        } else {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VmaAllocationInfo newAllocationInfo = VmaAllocationInfo.create();
                BufferHandles created =
                        createMapped(bufferSize, buffer.usage, state, newAllocationInfo, stack);

                if (keepContents && old != null) {
                    MemoryUtil.memCopy(
                            oldMappedData,
                            newAllocationInfo.pMappedData(),
                            Math.min(oldSize, bufferSize));
                }

                buffer.allocationInfo = newAllocationInfo;
                buffer.buffer = created.buffer();
                buffer.allocation = created.allocation();
                buffer.deviceAddress = getDeviceAddress(buffer.buffer, state, stack);
            }
        }

        if (old != null) {
            state.deferFree(
                    () -> vmaDestroyBuffer(state.vmaAllocator, old.buffer(), old.allocation()));
        }
        buffer.updated = true;
    }

    /**
     * Allocate a new shared buffer. If the size is zero or negative we don't actually set up the
     * buffer, but the usage is remembered for when it is reallocated later.
     *
     * @param bufferSize The size of the buffer in bytes.
     * @param state The Vulkan state.
     * @param usage The VkBufferUsageFlags for the buffer. {@link #BASE_USAGE} is always added.
     * @return The new shared buffer.
     */
    public static SharedBuffer allocate(long bufferSize, @NonNull VulkanState state, int usage) {
        SharedBuffer result = new SharedBuffer();
        result.usage = usage | BASE_USAGE;

        if (bufferSize <= 0) {
            return result;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            BufferHandles created =
                    createMapped(bufferSize, result.usage, state, result.allocationInfo, stack);
            result.buffer = created.buffer();
            result.allocation = created.allocation();
            result.deviceAddress = getDeviceAddress(result.buffer, state, stack);
            return result;
        }
    }

    /**
     * Allocate a buffer in device-local memory, which the CPU can't map. It is filled by copies
     * recorded on the GPU, and is the fastest memory for the GPU to read. {@link
     * #reallocate(SharedBuffer, long, VulkanState, boolean)} can't keep its contents, since they
     * aren't mapped; copy them on the GPU instead.
     *
     * @param bufferSize The size of the buffer in bytes, must be positive.
     * @param state The Vulkan state.
     * @param usage The VkBufferUsageFlags for the buffer. {@link #BASE_USAGE} is always added.
     * @return The new shared buffer.
     */
    public static SharedBuffer allocateDeviceLocal(
            long bufferSize, @NonNull VulkanState state, int usage) {
        SharedBuffer result = new SharedBuffer();
        result.usage = usage | BASE_USAGE;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCreateInfo bufferCreateInfo =
                    VkBufferCreateInfo.calloc(stack)
                            .sType$Default()
                            .size(bufferSize)
                            .usage(result.usage);
            VmaAllocationCreateInfo allocationCreateInfo =
                    VmaAllocationCreateInfo.calloc(stack)
                            .usage(VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);
            LongBuffer longOutput = stack.callocLong(1);
            PointerBuffer pointerOutput = stack.callocPointer(1);
            checkError(
                    vmaCreateBuffer(
                            state.vmaAllocator,
                            bufferCreateInfo,
                            allocationCreateInfo,
                            longOutput,
                            pointerOutput,
                            result.allocationInfo));
            result.buffer = longOutput.get(0);
            result.allocation = pointerOutput.get(0);
            result.deviceAddress = getDeviceAddress(result.buffer, state, stack);
            return result;
        }
    }

    /**
     * Rounds up bytes to a multiple of 16 bytes, to match std140/std430 padding rules.
     *
     * @param bytes The size we want to align.
     * @return The next largest multiple of 16 bytes.
     */
    public static long align(long bytes) {
        if (bytes <= 0) {
            return 0;
        }
        return (bytes + 16 - 1) & -16;
    }

    /**
     * Round up bytes to a multiple of alignment bytes, where alignment gets padded out to 16 bytes.
     * This is for things like buffers of structs that we expect to automatically get padded out to
     * 16 bytes, according to std140/std430 padding rules.
     *
     * <p>For example, if we provide bytes=30 and alignment=13, alignment is padded out to 16 and
     * thus the result will be 32.
     *
     * @param bytes The size we want to align.
     * @param alignment The alignment, which will itself be aligned up to a multiple of 16 bytes.
     * @return The next largest multiple of align(alignment) bytes.
     * @see #alignWithoutPadding(long, long)
     */
    public static long align(long bytes, long alignment) {
        return alignWithoutPadding(bytes, align(alignment));
    }

    /**
     * Rounds up bytes to a multiple of alignment bytes, exactly. This is for buffers with no
     * padding which we still want to be a multiple of some number of bytes.
     *
     * @param bytes The size we want to align.
     * @param alignment The alignment in bytes.
     * @return The next largest multiple of alignment bytes.
     * @see #align(long, long)
     */
    public static long alignWithoutPadding(long bytes, long alignment) {
        if (bytes <= 0 || alignment <= 0) {
            return 0;
        }
        return ((bytes + alignment - 1) / alignment) * alignment;
    }

    /**
     * Free up a buffer and zero out the fields. If (and only if) the buffer field is
     * VK_NULL_HANDLE, the buffer is considered already freed.
     *
     * @param buffer The buffer to free.
     * @param state The Vulkan state.
     */
    public static void free(@NonNull SharedBuffer buffer, @NonNull VulkanState state) {
        if (buffer.buffer == VK_NULL_HANDLE) {
            return;
        }
        vmaDestroyBuffer(state.vmaAllocator, buffer.buffer, buffer.allocation);
        buffer.allocationInfo.clear();
        buffer.buffer = VK_NULL_HANDLE;
        buffer.allocation = VK_NULL_HANDLE;
        buffer.deviceAddress = VK_NULL_HANDLE;
    }

    /**
     * Make sure that the buffer can fit the specified number of bytes, resizing it to be larger if
     * it can't. Old buffer contents are discarded if resized.
     *
     * @param bytes The number of bytes we need to store.
     * @param state The Vulkan state.
     * @see #ensureFits(long, VulkanState, boolean)
     */
    public void ensureFits(long bytes, @NonNull VulkanState state) {
        ensureFits(bytes, state, false);
    }

    /**
     * Make sure that the buffer can fit the specified number of bytes, resizing it to be larger if
     * it can't.
     *
     * @param bytes The number of bytes we need to store.
     * @param state The Vulkan state.
     * @param keepContents Whether the old buffer contents should be copied over to the new buffer.
     * @see #ensureFits(long, VulkanState)
     */
    public void ensureFits(long bytes, @NonNull VulkanState state, boolean keepContents) {
        if (bytes > allocationInfo.size()) {
            SharedBuffer.reallocate(this, bytes, state, keepContents);
        }
    }

    /**
     * Make sure the buffer can fit the specified number of bytes, growing it to a power of two (and
     * at least {@link #MIN_CAPACITY} bytes) if it can't. This is meant for buffers that are
     * refilled every frame, so the size settles down quickly and the buffer always exists. Old
     * contents are discarded if resized.
     *
     * @param bytes The number of bytes we need to store.
     * @param state The Vulkan state.
     */
    public void ensureCapacity(long bytes, @NonNull VulkanState state) {
        final long needed = Math.max(bytes, MIN_CAPACITY);
        if (needed > allocationInfo.size()) {
            SharedBuffer.reallocate(this, Long.highestOneBit(needed - 1) << 1, state, false);
        }
    }

    /**
     * A buffer the CPU writes of at least a size, made if there is none yet or grown as {@link
     * #ensureCapacity} does. What it held is lost when it grows.
     *
     * @param buffer The buffer so far, or null.
     * @param bytes The size needed.
     * @param state The Vulkan state.
     * @param usage The VkBufferUsageFlags to make it with, besides {@link #BASE_USAGE}.
     * @return The buffer to use from now on.
     */
    public static SharedBuffer ensure(
            SharedBuffer buffer, long bytes, @NonNull VulkanState state, int usage) {
        if (buffer == null) {
            return allocate(Math.max(bytes, MIN_CAPACITY), state, usage);
        }
        buffer.ensureCapacity(bytes, state);
        return buffer;
    }
}
