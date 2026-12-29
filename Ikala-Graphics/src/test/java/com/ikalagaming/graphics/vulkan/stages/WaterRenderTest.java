package com.ikalagaming.graphics.vulkan.stages;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.mockito.MockedStatic;

/** Tests for how {@link WaterRender} keeps its buffers, without a GPU. */
class WaterRenderTest {

    /**
     * A mocked buffer of a size.
     *
     * @param bytes The size.
     * @return The buffer.
     */
    private static SharedBuffer buffer(long bytes) {
        final SharedBuffer buffer = new SharedBuffer();
        MemoryUtil.memPutLong(buffer.allocationInfo.address() + VmaAllocationInfo.SIZE, bytes);
        return buffer;
    }

    /**
     * A buffer only the GPU uses stays in the GPU's own memory as it grows, rather than moving to
     * memory the CPU can map, which is slower for the GPU.
     */
    @Test
    void aGrownBufferStaysInTheGpusOwnMemory() {
        final VulkanState state = mock(VulkanState.class);
        final SharedBuffer small = buffer(1000);
        final SharedBuffer big = buffer(4096);
        try (MockedStatic<SharedBuffer> buffers = mockStatic(SharedBuffer.class)) {
            buffers.when(() -> SharedBuffer.allocateDeviceLocal(anyLong(), any(), anyInt()))
                    .thenReturn(small, big);

            assertSame(small, WaterRender.ensureDeviceLocal(state, null, 1000));
            assertSame(small, WaterRender.ensureDeviceLocal(state, small, 900));
            assertSame(big, WaterRender.ensureDeviceLocal(state, small, 3000));

            buffers.verify(
                    () -> SharedBuffer.allocateDeviceLocal(eq(4096L), any(), anyInt()), times(1));
            buffers.verify(() -> SharedBuffer.allocate(anyLong(), any(), anyInt()), never());
        }
        // The one it replaced goes once frames in flight are done with it
        verify(state).deferFree(any());
        verifyNoMoreInteractions(state);
    }
}
