package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.mockito.MockedStatic;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Tests for the commands {@link GeometryArena} records, without a GPU. */
class GeometryArenaTest {

    /** The size of a vertex, in bytes. */
    private static final int STRIDE = 32;

    /** Where staged data is. */
    private static final long STAGING = 1;

    /** A copy of a buffer's old contents into the bigger one that replaces it. */
    private static final String GROW = "grow";

    /** A copy of a mesh from staging memory. */
    private static final String UPLOAD = "upload";

    /** A barrier making copies wait for copies before them. */
    private static final String COPY_BARRIER = "copy, then copy";

    /** Any other barrier. */
    private static final String OTHER_BARRIER = "copy, then something else";

    /**
     * A buffer that isn't on a GPU.
     *
     * @param handle Its handle.
     * @param bytes Its size.
     * @return The buffer.
     */
    private static SharedBuffer buffer(long handle, long bytes) {
        final SharedBuffer buffer = new SharedBuffer();
        buffer.buffer = handle;
        MemoryUtil.memPutLong(
                buffer.allocationInfo.address() + org.lwjgl.util.vma.VmaAllocationInfo.SIZE, bytes);
        return buffer;
    }

    /**
     * Growing copies a buffer's old contents over the whole start of the new one, so a mesh
     * uploaded into space that was free there has to wait for that copy, or it may be written over.
     */
    @Test
    void uploadsWaitForTheCopyIntoAGrownBuffer() {
        final VulkanState state = new VulkanState();
        state.stagingRing = mock(StagingRing.class);
        when(state.stagingRing.stage(any(), any()))
                .thenAnswer(
                        call -> {
                            final int size = call.<ByteBuffer>getArgument(1).remaining();
                            return new StagingRing.Staging(STAGING, 0, size, null, null, 0);
                        });
        final VkCommandBuffer commands = mock(VkCommandBuffer.class);
        final List<String> recorded = new ArrayList<>();
        final long[] handles = {STAGING};
        // More vertices than the buffer starts with room for
        final ByteBuffer vertices =
                MemoryUtil.memAlloc((GeometryArena.INITIAL_VERTICES + 1) * STRIDE);
        final ByteBuffer indices = MemoryUtil.memCalloc(3 * Integer.BYTES);
        try (MockedStatic<SharedBuffer> buffers = mockStatic(SharedBuffer.class);
                MockedStatic<Commands> barriers = mockStatic(Commands.class);
                MockedStatic<VK10> vulkan = mockStatic(VK10.class)) {
            buffers.when(() -> SharedBuffer.allocateDeviceLocal(anyLong(), any(), anyInt()))
                    .thenAnswer(call -> buffer(++handles[0], call.<Long>getArgument(0)));
            barriers.when(
                            () ->
                                    Commands.memoryBarrier(
                                            any(), anyLong(), anyLong(), anyLong(), anyLong()))
                    .thenAnswer(
                            call -> {
                                final long write = call.<Long>getArgument(2);
                                final long to = call.<Long>getArgument(3);
                                final long access = call.<Long>getArgument(4);
                                recorded.add(
                                        write == VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT
                                                        && to == VK13.VK_PIPELINE_STAGE_2_COPY_BIT
                                                        && (access
                                                                        & VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT)
                                                                != 0
                                                ? COPY_BARRIER
                                                : OTHER_BARRIER);
                                return null;
                            });
            vulkan.when(
                            () ->
                                    VK10.vkCmdCopyBuffer(
                                            any(),
                                            anyLong(),
                                            anyLong(),
                                            any(VkBufferCopy.Buffer.class)))
                    .thenAnswer(
                            call -> {
                                recorded.add(call.<Long>getArgument(1) == STAGING ? UPLOAD : GROW);
                                return null;
                            });
            final GeometryArena arena = new GeometryArena(state, STRIDE);
            arena.register(state, "test", vertices, indices, new Vector3f(), new Vector3f(1));
            arena.record(state, commands);
        } finally {
            MemoryUtil.memFree(vertices);
            MemoryUtil.memFree(indices);
        }

        final int grow = recorded.lastIndexOf(GROW);
        final int upload = recorded.indexOf(UPLOAD);
        assertTrue(grow >= 0, () -> "The buffers never grew: " + recorded);
        assertTrue(upload > grow, () -> "Uploaded before growing: " + recorded);
        assertEquals(
                List.of(COPY_BARRIER),
                recorded.subList(grow + 1, upload),
                () -> "Nothing keeps the upload after the copy: " + recorded);
    }
}
