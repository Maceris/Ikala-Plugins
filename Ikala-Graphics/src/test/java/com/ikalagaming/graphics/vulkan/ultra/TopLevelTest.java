package com.ikalagaming.graphics.vulkan.ultra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.InstanceTable;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.mockito.MockedStatic;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Tests for the commands {@link TopLevel} records, without a GPU. */
class TopLevelTest {

    /** Clearing the instances. */
    private static final String CLEAR = "clear";

    /** Writing an instance. */
    private static final String WRITE = "write";

    /** A barrier making writes wait for writes before them. */
    private static final String WRITE_BARRIER = "write, then write";

    /** Any other barrier. */
    private static final String OTHER_BARRIER = "something else";

    /** What the structure built from is at. */
    private static final long BUILT = 77;

    /** The mapped memory's size. */
    private static final int MAPPED_BYTES = 4096;

    /**
     * With skinned characters and nothing else in the scene, a structure is still built, and
     * writing their instance waits for the clear before it.
     */
    @Test
    void charactersAloneAreBuiltAfterTheClear() {
        final VulkanState state = state();
        final TopLevel top = charactersOnly();
        final List<String> recorded = new ArrayList<>();
        final ByteBuffer mapped = MemoryUtil.memCalloc(MAPPED_BYTES);
        try (MockedStatic<GraphicsManager> graphics =
                        mockStatic(GraphicsManager.class, RETURNS_DEEP_STUBS);
                MockedStatic<SharedBuffer> buffers = mockStatic(SharedBuffer.class);
                MockedStatic<Commands> barriers = mockStatic(Commands.class);
                MockedStatic<RayTracingGeometry> structures = mockStatic(RayTracingGeometry.class);
                MockedStatic<KHRAccelerationStructure> rays =
                        mockStatic(KHRAccelerationStructure.class);
                MockedStatic<VK10> vulkan = mockStatic(VK10.class)) {
            buffers.when(() -> SharedBuffer.allocate(anyLong(), any(), anyInt()))
                    .thenAnswer(call -> buffer(mapped));
            buffers.when(() -> SharedBuffer.allocateDeviceLocal(anyLong(), any(), anyInt()))
                    .thenAnswer(call -> new SharedBuffer());
            structures
                    .when(
                            () ->
                                    RayTracingGeometry.createStructure(
                                            any(), any(), anyLong(), anyInt(), any(), any()))
                    .thenReturn(9L);
            structures
                    .when(() -> RayTracingGeometry.structureAddress(any(), anyLong(), any()))
                    .thenReturn(BUILT);
            record(recorded, barriers, vulkan);

            top.render(
                    mock(Scene.class, RETURNS_DEEP_STUBS),
                    mock(SceneTarget.class),
                    state,
                    RenderConfig.WORLD);
        } finally {
            MemoryUtil.memFree(mapped);
        }

        assertEquals(BUILT, top.address(0), "Nothing was built for the characters");
        final int clear = recorded.indexOf(CLEAR);
        final int write = recorded.indexOf(WRITE);
        assertTrue(clear >= 0 && write > clear, () -> "Not cleared, then written: " + recorded);
        assertTrue(
                recorded.subList(clear, write).contains(WRITE_BARRIER),
                () -> "Nothing keeps the write after the clear: " + recorded);
    }

    /**
     * What a frame draws with, no instances in it.
     *
     * @return The state.
     */
    private static VulkanState state() {
        final VulkanState state = new VulkanState();
        state.commandBuffersGraphics[0] = mock(VkCommandBuffer.class);
        state.perFrameData[0] = mock(PerFrameData.class);
        state.perFrameData[0].sceneModelMatrices = new SharedBuffer();
        state.instances = mock(InstanceTable.class, RETURNS_DEEP_STUBS);
        when(state.instances.getOverrideCapacity()).thenReturn(0);
        when(state.instances.getInstances().getBuffer()).thenReturn(new SharedBuffer());
        when(state.instances.getModelMeshes().getBuffer()).thenReturn(new SharedBuffer());
        state.device.physical = new VulkanState.PhysicalDeviceInfo();
        state.device.physical.accelerationScratchAlignment = 16;
        return state;
    }

    /**
     * A top level structure with skinned characters and no other geometry.
     *
     * @return The structure.
     */
    private static TopLevel charactersOnly() {
        final RayTracingGeometry geometry = mock(RayTracingGeometry.class, RETURNS_DEEP_STUBS);
        when(geometry.getStandard().getTable().getBuffer()).thenReturn(new SharedBuffer());
        when(geometry.getBaked().getTable().getBuffer()).thenReturn(new SharedBuffer());
        final SkinnedGeometry skinned = mock(SkinnedGeometry.class);
        when(skinned.record(any(), any())).thenReturn(5L);
        return new TopLevel(
                mock(ShaderVulkan.class),
                geometry,
                skinned,
                mock(MediaGeometry.class),
                mock(LodRayGeometry.class));
    }

    /**
     * Note the clears, writes and barriers recorded.
     *
     * @param recorded Where to note them, in order.
     * @param barriers Where barriers are recorded.
     * @param vulkan Where the rest are.
     */
    private static void record(
            List<String> recorded, MockedStatic<Commands> barriers, MockedStatic<VK10> vulkan) {
        barriers.when(
                        () ->
                                Commands.memoryBarrier(
                                        any(), anyLong(), anyLong(), anyLong(), anyLong()))
                .thenAnswer(
                        call -> {
                            final long transfer = VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;
                            recorded.add(
                                    call.<Long>getArgument(2) == transfer
                                                    && call.<Long>getArgument(4) == transfer
                                            ? WRITE_BARRIER
                                            : OTHER_BARRIER);
                            return null;
                        });
        vulkan.when(() -> VK10.vkCmdFillBuffer(any(), anyLong(), anyLong(), anyLong(), anyInt()))
                .thenAnswer(call -> recorded.add(CLEAR) ? null : null);
        vulkan.when(
                        () ->
                                VK10.vkCmdUpdateBuffer(
                                        any(), anyLong(), anyLong(), any(ByteBuffer.class)))
                .thenAnswer(call -> recorded.add(WRITE) ? null : null);
    }

    /**
     * A buffer over mapped memory.
     *
     * @param mapped The memory.
     * @return The buffer.
     */
    private static SharedBuffer buffer(ByteBuffer mapped) {
        final SharedBuffer buffer = new SharedBuffer();
        final long info = buffer.allocationInfo.address();
        MemoryUtil.memPutLong(info + VmaAllocationInfo.SIZE, mapped.capacity());
        MemoryUtil.memPutAddress(
                info + VmaAllocationInfo.PMAPPEDDATA, MemoryUtil.memAddress(mapped));
        return buffer;
    }
}
