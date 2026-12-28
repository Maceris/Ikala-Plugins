package com.ikalagaming.graphics.vulkan.ultra;

import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.GeometryArena;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.SkinnedPacker;
import com.ikalagaming.graphics.vulkan.SkinnedRenderer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * Skinned meshes, like characters, in ray tracing's scene: each frame, the shadow casting parts
 * {@link SkinnedRenderer} packed are posed in render space by {@code ultra/rt_skin.comp}, and one
 * bottom level structure is built over all of them, a geometry per part, which the top level
 * structure takes as one more instance with no transform (see {@link TopLevel}).
 *
 * <p>Rebuilt from scratch every frame, built for speed rather than tracing: parts come and go and
 * bend every frame, which a refit would follow badly. The part table the posing shader reads also
 * tells rays what they hit, the {@code RtSkinnedHits} buffer in {@code rt_scene.glsl}: a header of
 * addresses, then each part's vertices, draw record, posed vertices and indices, in the order of
 * the structure's geometries.
 */
@Slf4j
public class SkinnedGeometry {
    /** Where the skinned instances' address is in the push constants. */
    private static final int PUSH_CONSTANT_DATA_OFFSET = 0;

    /** Where the draw records' address is in the push constants. */
    private static final int PUSH_CONSTANT_DRAWS_OFFSET = Long.BYTES;

    /** Where the vertices' address is in the push constants. */
    private static final int PUSH_CONSTANT_VERTICES_OFFSET = 2 * Long.BYTES;

    /** Where the parts' address is in the push constants. */
    private static final int PUSH_CONSTANT_PARTS_OFFSET = 3 * Long.BYTES;

    /** Where the posed vertices' address is in the push constants. */
    private static final int PUSH_CONSTANT_POSED_OFFSET = 4 * Long.BYTES;

    /** Where the count of parts is in the push constants. */
    private static final int PUSH_CONSTANT_PART_COUNT_OFFSET = 5 * Long.BYTES;

    /** The push constants: five addresses and the part count, padded. */
    private static final int PUSH_CONSTANTS_SIZE = 5 * Long.BYTES + 2 * Integer.BYTES;

    /** Threads in a group of the posing shader, along a part's vertices. */
    private static final int WORKGROUP_SIZE = 64;

    /** Where the skinned instances' address is in the part table's header. */
    private static final int HEADER_DATA_OFFSET = 0;

    /** Where the draw records' address is in the part table's header. */
    private static final int HEADER_DRAWS_OFFSET = Long.BYTES;

    /** Where the vertices' address is in the part table's header. */
    private static final int HEADER_VERTICES_OFFSET = 2 * Long.BYTES;

    /** Where the indices' address is in the part table's header. */
    private static final int HEADER_INDICES_OFFSET = 3 * Long.BYTES;

    /** Where the posed vertices' address is in the part table's header. */
    private static final int HEADER_POSED_OFFSET = 4 * Long.BYTES;

    /**
     * The size of the part table's header: the skinned instances', draw records', vertices',
     * indices' and posed vertices' addresses, padded to a uvec4.
     */
    private static final int HEADER_SIZE = 6 * Long.BYTES;

    /** The size of one part in the part table, two uvec4s. */
    private static final int PART_SIZE = 8 * Integer.BYTES;

    /** The size of one posed vertex, a vec4 whose w the structure ignores. */
    private static final int POSED_SIZE = 4 * Float.BYTES;

    /**
     * The most vertices posed a frame, 16 MiB of positions: past it, the rest of the parts cast no
     * traced shadows, which a crowd that large would hardly show.
     */
    private static final int VERTEX_LIMIT = 1 << 20;

    /** One frame in flight's posed parts and their structure. */
    private static final class Frame {
        /** The part table the shader reads, written by the CPU. */
        private SharedBuffer parts;

        /** The posed positions. */
        private SharedBuffer posed;

        /** How many vertices {@link #posed} holds. */
        private int posedCapacity;

        /** The structure and its build scratch. */
        private final GrowingStructure structure = new GrowingStructure();

        /** The part table's address for rays' hits, 0 when no part is in the structure. */
        private long hits;
    }

    /** The posing shader. */
    private final ShaderVulkan shader;

    /** Each frame in flight's structure. */
    private final Frame[] frames;

    /** Scratch for one part, see {@link SkinnedPacker#shadowPart}. */
    private final int[] part = new int[SkinnedPacker.SHADOW_PART_INTS];

    /** The compute pipeline. */
    private final ComputePass compute = new ComputePass();

    /** Where each part's posed vertices start, kept to avoid reading the mapped table back. */
    private int[] firsts = new int[64];

    /** Whether the vertex limit was reported, so it is only once. */
    private boolean limitReported;

    /**
     * Set up the posing pipeline.
     *
     * @param state The Vulkan state.
     * @param shader The posing shader, {@code ultra/rt_skin.comp}.
     */
    public SkinnedGeometry(@NonNull VulkanState state, @NonNull ShaderVulkan shader) {
        this.shader = shader;
        frames = new Frame[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        for (int i = 0; i < frames.length; ++i) {
            frames[i] = new Frame();
        }
        compute.create(state, shader, PUSH_CONSTANTS_SIZE);
    }

    /**
     * Where a frame in flight's part table is, for rays' hits.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if no part is in that frame's structure.
     */
    public long hitsAddress(int frameIndex) {
        return frames[frameIndex].hits;
    }

    /**
     * Pose this frame's shadow casting skinned parts and build their structure. Call once a frame,
     * after the skinned instances were packed and before the top level build, which must wait for
     * this one's.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @return The structure's device address, 0 if there are no skinned parts this frame.
     */
    public long record(@NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        final SkinnedRenderer skins = state.skins;
        final int frameIndex = state.frameIndex;
        final int count = skins.shadowParts(frameIndex);
        final Frame frame = frames[frameIndex];
        frame.hits = 0;
        if (count == 0) {
            return 0;
        }
        final GeometryArena arena = skins.getArena();
        final VkAccelerationStructureGeometryKHR.Buffer geometries =
                VkAccelerationStructureGeometryKHR.calloc(count);
        final VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges =
                VkAccelerationStructureBuildRangeInfoKHR.calloc(count);
        final IntBuffer triangleCounts = MemoryUtil.memAllocInt(count);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Which parts fit, and where their posed vertices go
            final int tableSize = HEADER_SIZE + count * PART_SIZE;
            frame.parts =
                    SharedBuffer.ensure(
                            frame.parts, tableSize, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
            final ByteBuffer table = frame.parts.mapped(tableSize).order(ByteOrder.LITTLE_ENDIAN);
            if (firsts.length < count) {
                firsts = new int[count * 2];
            }
            int parts = 0;
            int vertices = 0;
            int mostVertices = 0;
            for (int i = 0; i < count; ++i) {
                skins.shadowPart(i, part);
                final int indexCount = part[0];
                final int vertexCount = part[4];
                if (indexCount < 3 || vertexCount <= 0) {
                    continue;
                }
                if (vertices + vertexCount > VERTEX_LIMIT) {
                    if (!limitReported) {
                        log.debug(
                                "Over {} skinned vertices, some skinned parts cast no traced"
                                        + " shadows",
                                VERTEX_LIMIT);
                        limitReported = true;
                    }
                    break;
                }
                final int at = HEADER_SIZE + parts * PART_SIZE;
                table.putInt(at, part[2]);
                table.putInt(at + Integer.BYTES, vertexCount);
                table.putInt(at + 2 * Integer.BYTES, part[3]);
                table.putInt(at + 3 * Integer.BYTES, vertices);
                table.putInt(at + 4 * Integer.BYTES, part[1]);
                firsts[parts] = vertices;
                describePart(
                        geometries.get(parts),
                        arena.getIndices().deviceAddress + (long) part[1] * Integer.BYTES,
                        vertices,
                        vertexCount);
                ranges.get(parts).primitiveCount(indexCount / 3);
                triangleCounts.put(parts, indexCount / 3);
                vertices += vertexCount;
                mostVertices = Math.max(mostVertices, vertexCount);
                ++parts;
            }
            if (parts == 0) {
                return 0;
            }
            ensurePosed(state, frame, vertices);
            table.putLong(HEADER_DATA_OFFSET, skins.dataAddress(frameIndex));
            table.putLong(HEADER_DRAWS_OFFSET, skins.drawsAddress(frameIndex));
            table.putLong(HEADER_VERTICES_OFFSET, arena.getVertices().deviceAddress);
            table.putLong(HEADER_INDICES_OFFSET, arena.getIndices().deviceAddress);
            table.putLong(HEADER_POSED_OFFSET, frame.posed.deviceAddress);
            // The posed addresses are known only now the buffer is
            for (int i = 0; i < parts; ++i) {
                geometries
                        .get(i)
                        .geometry()
                        .triangles()
                        .vertexData()
                        .deviceAddress(frame.posed.deviceAddress + (long) firsts[i] * POSED_SIZE);
            }

            final VkAccelerationStructureBuildGeometryInfoKHR.Buffer infos =
                    VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
            infos.get(0)
                    .sType$Default()
                    .type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
                    .flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_BUILD_BIT_KHR)
                    .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                    .geometryCount(parts)
                    .pGeometries(geometries);
            final VkAccelerationStructureBuildSizesInfoKHR sizes =
                    VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
            vkGetAccelerationStructureBuildSizesKHR(
                    state.device.logical,
                    VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,
                    infos.get(0),
                    triangleCounts,
                    sizes);
            frame.structure.ensure(state, sizes, stack);

            pose(state, commandBuffer, frame, parts, mostVertices, stack);

            infos.get(0)
                    .dstAccelerationStructure(frame.structure.getHandle())
                    .scratchData()
                    .deviceAddress(frame.structure.scratchAddress(state));
            final PointerBuffer rangePointers = stack.pointers(ranges.address());
            vkCmdBuildAccelerationStructuresKHR(commandBuffer, infos, rangePointers);
            // The top level build reads it
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR);
            frame.hits = frame.parts.deviceAddress;
            return RayTracingGeometry.structureAddress(state, frame.structure.getHandle(), stack);
        } finally {
            geometries.free();
            ranges.free();
            MemoryUtil.memFree(triangleCounts);
        }
    }

    /**
     * Fill in one part's geometry, but for where its posed vertices are.
     *
     * @param g The geometry.
     * @param indices The address of its first index.
     * @param first Its first posed vertex.
     * @param vertexCount How many vertices it has.
     */
    private static void describePart(
            VkAccelerationStructureGeometryKHR g, long indices, int first, int vertexCount) {
        g.sType$Default()
                .geometryType(VK_GEOMETRY_TYPE_TRIANGLES_KHR)
                .flags(VK_GEOMETRY_OPAQUE_BIT_KHR);
        g.geometry()
                .triangles()
                .sType$Default()
                .vertexFormat(VK_FORMAT_R32G32B32_SFLOAT)
                .vertexStride(POSED_SIZE)
                .maxVertex(vertexCount - 1)
                .indexType(VK_INDEX_TYPE_UINT32);
        g.geometry().triangles().indexData().deviceAddress(indices);
    }

    /**
     * Record the posing shader over every part, and wait for it before the build.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param frame The frame.
     * @param parts How many parts.
     * @param mostVertices The most vertices one part has, which sizes the dispatch.
     * @param stack The stack.
     */
    private void pose(
            VulkanState state,
            VkCommandBuffer commandBuffer,
            Frame frame,
            int parts,
            int mostVertices,
            MemoryStack stack) {
        final SkinnedRenderer skins = state.skins;
        compute.bind(commandBuffer);
        final ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
        constants.putLong(PUSH_CONSTANT_DATA_OFFSET, skins.dataAddress(state.frameIndex));
        constants.putLong(PUSH_CONSTANT_DRAWS_OFFSET, skins.drawsAddress(state.frameIndex));
        constants.putLong(
                PUSH_CONSTANT_VERTICES_OFFSET, skins.getArena().getVertices().deviceAddress);
        constants.putLong(PUSH_CONSTANT_PARTS_OFFSET, frame.parts.deviceAddress + HEADER_SIZE);
        constants.putLong(PUSH_CONSTANT_POSED_OFFSET, frame.posed.deviceAddress);
        constants.putInt(PUSH_CONSTANT_PART_COUNT_OFFSET, parts);
        compute.push(commandBuffer, constants);
        vkCmdDispatch(
                commandBuffer, (mostVertices + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE, parts, 1);
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                VK_ACCESS_2_SHADER_READ_BIT);
    }

    /**
     * Grow a frame's posed vertex buffer to hold a count.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param vertices The vertices needed.
     */
    private static void ensurePosed(VulkanState state, Frame frame, int vertices) {
        if (frame.posed != null && frame.posedCapacity >= vertices) {
            return;
        }
        if (frame.posed != null) {
            final SharedBuffer old = frame.posed;
            state.deferFree(() -> SharedBuffer.free(old, state));
        }
        frame.posedCapacity = Math.max(vertices + vertices / 2, 16 * 1024);
        frame.posed =
                SharedBuffer.allocateDeviceLocal(
                        (long) frame.posedCapacity * POSED_SIZE,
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
            for (SharedBuffer buffer : new SharedBuffer[] {frame.parts, frame.posed}) {
                if (buffer != null) {
                    SharedBuffer.free(buffer, state);
                }
            }
            frame.parts = null;
            frame.posed = null;
        }
        compute.destroy(state);
    }
}
