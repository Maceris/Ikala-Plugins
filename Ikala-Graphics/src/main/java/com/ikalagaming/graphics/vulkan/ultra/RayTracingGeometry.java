package com.ikalagaming.graphics.vulkan.ultra;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.DeviceTable;
import com.ikalagaming.graphics.vulkan.GeometryArena;
import com.ikalagaming.graphics.vulkan.MeshRegistry;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureCreateInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureDeviceAddressInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCopyAccelerationStructureInfoKHR;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ray tracing's bottom level acceleration structures: one per mesh in the standard and baked
 * geometry arenas, built from the meshes where they lie as they become resident, and freed when
 * they are removed. Each arena has a GPU table, one entry per mesh slot, giving the structure's
 * device address with the generation it was built for, which the top level build matches against
 * the instances' model meshes, so a stale or missing structure leaves its instance out rather than
 * pointing at freed memory.
 *
 * <p>Builds are spread over frames by a triangle budget, nearest-first being the arenas' own upload
 * order. Each structure is built for fast tracing and compacted a few frames later, once the
 * compacted size has been read back, which roughly halves their memory.
 *
 * <p>The structures hold their own copy of the geometry, so meshes moving in the arena when it
 * grows or compacts doesn't touch them; hit shaders look vertices up through the mesh tables.
 *
 * <p>Table entry, {@link #ENTRY_SIZE} bytes: {@code uvec4(address low, address high, generation,
 * triangle count)}, all zero for no structure.
 *
 * <p>Render thread only, except where noted. Exists only while Ultra quality is on.
 */
@Slf4j
public class RayTracingGeometry {

    /** The size of one table entry, in bytes. */
    public static final int ENTRY_SIZE = 4 * Integer.BYTES;

    /** How many compaction size queries the pool holds, the most structures waiting at once. */
    private static final int QUERY_CAPACITY = 4096;

    /**
     * How many frames after its build a structure's compacted size is read: the frames in flight,
     * so the build has finished, plus one.
     */
    private static final int COMPACT_DELAY =
            com.ikalagaming.graphics.GraphicsManager.MAX_FRAMES_IN_FLIGHT + 1;

    /**
     * What changed about a slot, as the arena wrote its mesh table.
     *
     * @param resident Whether it holds a mesh that can be drawn.
     * @param generation The slot's generation.
     * @param vertexOffset Where its vertices start.
     * @param firstIndex Where its indices start.
     * @param indexCount How many indices it has.
     */
    private record Change(
            boolean resident, int generation, int vertexOffset, int firstIndex, int indexCount) {}

    /**
     * A structure waiting for its compacted size.
     *
     * @param arena Which arena's structures it is among.
     * @param slot Its slot.
     * @param handle The structure, to check it wasn't replaced meanwhile.
     * @param query Its query in the pool.
     * @param frame The frame number it was built in.
     */
    private record CompactWait(Arena arena, int slot, long handle, int query, long frame) {}

    /** One arena's structures and their table. */
    public static final class Arena {
        /** The arena the meshes are in. */
        @Getter private final GeometryArena geometry;

        /** The format positions are read in, at the start of each vertex. */
        private final int vertexFormat;

        /** For log messages. */
        private final String name;

        /** Each slot's structure, VK_NULL_HANDLE for none. */
        private long[] handles = new long[0];

        /** Each slot's structure's memory. */
        private SharedBuffer[] storage = new SharedBuffer[0];

        /** Each slot's structure's device address. */
        private long[] addresses = new long[0];

        /** The generation each slot's structure was built for. */
        private int[] generations = new int[0];

        /** Each slot's triangle count. */
        private int[] triangles = new int[0];

        /** The latest change of each slot not yet acted on, in order. */
        private final LinkedHashMap<Integer, Change> pending = new LinkedHashMap<>();

        /**
         * The GPU table. -- GETTER -- The GPU table of structure addresses.
         *
         * @return The table.
         */
        @Getter private final DeviceTable table;

        /** Table entries changed this frame. */
        private final DeviceTable.Entries entries = new DeviceTable.Entries(ENTRY_SIZE);

        /** Takes the arena's changes into {@link #pending}. */
        private final MeshRegistry.EntryWriter listener;

        /**
         * Set up for one arena.
         *
         * @param state The Vulkan state.
         * @param geometry The arena.
         * @param vertexFormat The VkFormat positions are read in.
         * @param name What the arena holds, for log messages.
         */
        Arena(
                @NonNull VulkanState state,
                @NonNull GeometryArena geometry,
                int vertexFormat,
                @NonNull String name) {
            this.geometry = geometry;
            this.vertexFormat = vertexFormat;
            this.name = name;
            table = new DeviceTable(state, name + " acceleration structure", ENTRY_SIZE, 256);
            listener =
                    (slot, resident, generation, vertexOffset, firstIndex, indexCount, min, max) ->
                            pending.put(
                                    slot,
                                    new Change(
                                            resident,
                                            generation,
                                            vertexOffset,
                                            firstIndex,
                                            indexCount));
        }

        /**
         * Make room for a slot.
         *
         * @param slot The slot.
         */
        private void ensureSlot(int slot) {
            if (slot < handles.length) {
                return;
            }
            final int size = Math.max(slot + 1, Math.max(256, handles.length * 2));
            handles = java.util.Arrays.copyOf(handles, size);
            storage = java.util.Arrays.copyOf(storage, size);
            addresses = java.util.Arrays.copyOf(addresses, size);
            generations = java.util.Arrays.copyOf(generations, size);
            triangles = java.util.Arrays.copyOf(triangles, size);
        }

        /**
         * Write a slot's table entry.
         *
         * @param slot The slot.
         */
        private void writeEntry(int slot) {
            final ByteBuffer out = entries.next(slot);
            final int base = out.position();
            final long address = addresses[slot];
            out.putInt(base, (int) address);
            out.putInt(base + Integer.BYTES, (int) (address >>> 32));
            out.putInt(base + 2 * Integer.BYTES, address == 0 ? 0 : generations[slot]);
            out.putInt(base + 3 * Integer.BYTES, address == 0 ? 0 : triangles[slot]);
        }

        /**
         * How many structures there are.
         *
         * @return The count.
         */
        public int count() {
            int count = 0;
            for (long handle : handles) {
                if (handle != VK_NULL_HANDLE) {
                    ++count;
                }
            }
            return count;
        }

        /**
         * How many bytes the structures take.
         *
         * @return The bytes.
         */
        public long bytes() {
            long bytes = 0;
            for (int slot = 0; slot < handles.length; ++slot) {
                if (handles[slot] != VK_NULL_HANDLE) {
                    bytes += storage[slot].allocationInfo.size();
                }
            }
            return bytes;
        }
    }

    /**
     * The standard arena's structures. -- GETTER -- The standard arena's structures.
     *
     * @return The standard arena's structures.
     */
    @Getter private final Arena standard;

    /**
     * The baked arena's structures. -- GETTER -- The baked arena's structures.
     *
     * @return The baked arena's structures.
     */
    @Getter private final Arena baked;

    /** Both of them. */
    private final Arena[] arenas;

    /** Scratch memory for builds, per frame in flight. */
    private final SharedBuffer[] scratch;

    /** The pool the compacted sizes are written to. */
    private final long queryPool;

    /** Query indices free for use. */
    private final ArrayDeque<Integer> freeQueries = new ArrayDeque<>();

    /** Structures waiting for their compacted size, oldest first. */
    private final ArrayDeque<CompactWait> compactWaits = new ArrayDeque<>();

    /** Counts frames, for when compaction sizes can be read. */
    private long frame;

    /**
     * How many triangles were built last frame. -- GETTER -- Triangles built last frame.
     *
     * @return The count.
     */
    @Getter private int lastBuiltTriangles;

    /**
     * How many slots are waiting for a build. -- GETTER -- Slots waiting.
     *
     * @return The count.
     */
    @Getter private int waiting;

    /**
     * Set up, start listening to the arenas, and queue every mesh already resident.
     *
     * @param state The Vulkan state, on a device that ray traces.
     */
    public RayTracingGeometry(@NonNull VulkanState state) {
        standard = new Arena(state, state.geometry, VK_FORMAT_R32G32B32_SFLOAT, "standard mesh");
        // The first 8 bytes of a baked vertex, the int16 position and the user data, read as
        // snorm, so the instance transform scales them back up, see BakedVertex
        baked = new Arena(state, state.bakedGeometry, VK_FORMAT_R16G16B16A16_SNORM, "baked mesh");
        arenas = new Arena[] {standard, baked};
        scratch = new SharedBuffer[state.perFrameData.length];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkQueryPoolCreateInfo info =
                    VkQueryPoolCreateInfo.calloc(stack)
                            .sType$Default()
                            .queryType(VK_QUERY_TYPE_ACCELERATION_STRUCTURE_COMPACTED_SIZE_KHR)
                            .queryCount(QUERY_CAPACITY);
            LongBuffer out = stack.mallocLong(1);
            checkError(vkCreateQueryPool(state.device.logical, info, null, out));
            queryPool = out.get(0);
        }
        for (int i = 0; i < QUERY_CAPACITY; ++i) {
            freeQueries.add(i);
        }
        for (Arena arena : arenas) {
            arena.geometry.setChangeListener(arena.listener);
            arena.geometry.getRegistry().visitAll(arena.listener);
        }
    }

    /**
     * Act on the arenas' changes: free structures of removed meshes, build new ones within the
     * triangle budget, compact what was built a few frames ago, and copy the changed table entries
     * in. Render thread, after the arenas have recorded this frame's uploads and before the top
     * level build.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer, recording.
     * @param triangleBudget About how many triangles to build this frame; at least one mesh is
     *     built while any wait.
     */
    public void record(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            int triangleBudget) {
        ++frame;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Earlier frames' builds finish before their structures are copied or their scratch
            // reused, and uploads of meshes before builds read them
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COPY_BIT
                            | VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT
                            | VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_SHADER_READ_BIT
                            | VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR
                            | VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR);
            compact(state, commandBuffer, stack);
            build(state, commandBuffer, triangleBudget, stack);
            // The top level build and ray queries read the structures
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR);
            for (Arena arena : arenas) {
                final int capacity = arena.geometry.getRegistry().getSlotCapacity();
                if (arena.table.hasWork(capacity, arena.entries)) {
                    DeviceTable.barrierBefore(commandBuffer);
                    arena.table.record(state, commandBuffer, capacity, arena.entries, stack);
                    DeviceTable.barrierAfter(commandBuffer);
                }
                arena.entries.clear();
            }
        }
    }

    /**
     * One structure to build this frame.
     *
     * @param arena Its arena.
     * @param slot Its slot.
     * @param change What the slot holds.
     * @param vertexCount How many vertices the mesh has.
     */
    private record Build(Arena arena, int slot, Change change, int vertexCount) {}

    /**
     * Free removed meshes' structures and build up to the budget of new ones, all in one call.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param triangleBudget About how many triangles to build.
     * @param stack The stack.
     */
    private void build(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            int triangleBudget,
            @NonNull MemoryStack stack) {
        waiting = 0;
        if (standard.pending.isEmpty() && baked.pending.isEmpty()) {
            // Most frames, once everything is built
            lastBuiltTriangles = 0;
            return;
        }
        final List<Build> builds = new ArrayList<>();
        int budget = triangleBudget;
        for (Arena arena : arenas) {
            Iterator<Map.Entry<Integer, Change>> it = arena.pending.entrySet().iterator();
            while (it.hasNext()) {
                final Map.Entry<Integer, Change> entry = it.next();
                final int slot = entry.getKey();
                final Change change = entry.getValue();
                arena.ensureSlot(slot);
                if (!change.resident() || change.indexCount() < 3) {
                    release(state, arena, slot);
                    it.remove();
                    continue;
                }
                final int vertexCount =
                        arena.geometry.getRegistry().vertexCountOf(slot, change.generation());
                if (vertexCount <= 0) {
                    // Removed since, which a later change will say
                    it.remove();
                    continue;
                }
                if (arena.handles[slot] != VK_NULL_HANDLE
                        && arena.generations[slot] == change.generation()) {
                    // Already built, as when the arena was visited whole at the start
                    it.remove();
                    continue;
                }
                final int count = change.indexCount() / 3;
                if (!builds.isEmpty() && count > budget) {
                    ++waiting;
                    continue;
                }
                budget -= count;
                builds.add(new Build(arena, slot, change, vertexCount));
                it.remove();
            }
        }
        lastBuiltTriangles = triangleBudget - budget;
        if (builds.isEmpty()) {
            return;
        }

        final int n = builds.size();
        final VkAccelerationStructureGeometryKHR.Buffer geometries =
                VkAccelerationStructureGeometryKHR.calloc(n);
        final VkAccelerationStructureBuildGeometryInfoKHR.Buffer infos =
                VkAccelerationStructureBuildGeometryInfoKHR.calloc(n);
        final VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges =
                VkAccelerationStructureBuildRangeInfoKHR.calloc(n);
        final PointerBuffer rangePointers = MemoryUtil.memAllocPointer(n);
        final VkAccelerationStructureBuildSizesInfoKHR sizes =
                VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
        final LongBuffer handleOut = stack.mallocLong(1);
        final long alignment = state.device.physical.accelerationScratchAlignment;
        final long[] scratchOffsets = new long[n];
        final int[] queries = new int[n];
        long scratchBytes = 0;
        try {
            for (int i = 0; i < n; ++i) {
                // Each build its own frame on the stack: hundreds can build in one frame
                try (MemoryStack each = stack.push()) {
                    final Build b = builds.get(i);
                    final Arena arena = b.arena();
                    final Change change = b.change();
                    final GeometryArena geometry = arena.geometry;
                    final int triangleCount = change.indexCount() / 3;
                    final VkAccelerationStructureGeometryKHR g = geometries.get(i);
                    g.sType$Default()
                            .geometryType(VK_GEOMETRY_TYPE_TRIANGLES_KHR)
                            // Instances say whether they are opaque, see rt_instances.comp
                            .flags(0);
                    g.geometry()
                            .triangles()
                            .sType$Default()
                            .vertexFormat(arena.vertexFormat)
                            .vertexStride(geometry.getVertexStride())
                            .maxVertex(b.vertexCount() - 1)
                            .indexType(VK_INDEX_TYPE_UINT32);
                    g.geometry()
                            .triangles()
                            .vertexData()
                            .deviceAddress(
                                    geometry.getVertices().deviceAddress
                                            + (long) change.vertexOffset()
                                                    * geometry.getVertexStride());
                    g.geometry()
                            .triangles()
                            .indexData()
                            .deviceAddress(
                                    geometry.getIndices().deviceAddress
                                            + (long) change.firstIndex() * Integer.BYTES);
                    final VkAccelerationStructureBuildGeometryInfoKHR info = infos.get(i);
                    info.sType$Default()
                            .type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
                            .flags(
                                    VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR
                                            | VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_COMPACTION_BIT_KHR)
                            .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                            .geometryCount(1)
                            .pGeometries(VkAccelerationStructureGeometryKHR.create(g.address(), 1));
                    vkGetAccelerationStructureBuildSizesKHR(
                            state.device.logical,
                            VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,
                            info,
                            each.ints(triangleCount),
                            sizes);

                    release(state, arena, b.slot());
                    final SharedBuffer memory =
                            SharedBuffer.allocateDeviceLocal(
                                    sizes.accelerationStructureSize(),
                                    state,
                                    VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR);
                    final long handle =
                            createStructure(
                                    state,
                                    memory,
                                    sizes.accelerationStructureSize(),
                                    VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR,
                                    handleOut,
                                    each);
                    final int slot = b.slot();
                    arena.handles[slot] = handle;
                    arena.storage[slot] = memory;
                    arena.addresses[slot] = structureAddress(state, handle, each);
                    arena.generations[slot] = change.generation();
                    arena.triangles[slot] = triangleCount;
                    arena.writeEntry(slot);

                    info.dstAccelerationStructure(handle);
                    scratchOffsets[i] = scratchBytes;
                    scratchBytes =
                            SharedBuffer.align(scratchBytes + sizes.buildScratchSize(), alignment);
                    ranges.get(i).primitiveCount(triangleCount);
                    rangePointers.put(i, ranges.get(i).address());
                }
            }

            final SharedBuffer buffer = scratchFor(state, scratchBytes + alignment);
            final long base = SharedBuffer.align(buffer.deviceAddress, alignment);
            for (int i = 0; i < n; ++i) {
                infos.get(i).scratchData().deviceAddress(base + scratchOffsets[i]);
            }
            vkCmdBuildAccelerationStructuresKHR(commandBuffer, infos, rangePointers);

            // Compacted sizes, for as many structures as there are free queries
            final LongBuffer toQuery = stack.mallocLong(1);
            for (int i = 0; i < n; ++i) {
                queries[i] = freeQueries.isEmpty() ? -1 : freeQueries.poll();
            }
            Commands.memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR,
                    VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                    VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR);
            for (int i = 0; i < n; ++i) {
                if (queries[i] < 0) {
                    continue;
                }
                final Build b = builds.get(i);
                vkCmdResetQueryPool(commandBuffer, queryPool, queries[i], 1);
                toQuery.put(0, b.arena().handles[b.slot()]);
                vkCmdWriteAccelerationStructuresPropertiesKHR(
                        commandBuffer,
                        toQuery,
                        VK_QUERY_TYPE_ACCELERATION_STRUCTURE_COMPACTED_SIZE_KHR,
                        queryPool,
                        queries[i]);
                compactWaits.add(
                        new CompactWait(
                                b.arena(),
                                b.slot(),
                                b.arena().handles[b.slot()],
                                queries[i],
                                frame));
            }
        } finally {
            geometries.free();
            infos.free();
            ranges.free();
            MemoryUtil.memFree(rangePointers);
        }
    }

    /**
     * Replace structures whose compacted size has been read with compacted copies.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param stack The stack.
     */
    private void compact(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull MemoryStack stack) {
        final LongBuffer size = stack.mallocLong(1);
        final LongBuffer handleOut = stack.mallocLong(1);
        int copies = 0;
        while (!compactWaits.isEmpty() && compactWaits.peek().frame() + COMPACT_DELAY <= frame) {
            final CompactWait wait = compactWaits.poll();
            final int result =
                    vkGetQueryPoolResults(
                            state.device.logical,
                            queryPool,
                            wait.query(),
                            1,
                            size,
                            Long.BYTES,
                            VK_QUERY_RESULT_64_BIT);
            freeQueries.add(wait.query());
            final Arena arena = wait.arena();
            if (result != VK_SUCCESS
                    || wait.slot() >= arena.handles.length
                    || arena.handles[wait.slot()] != wait.handle()) {
                continue;
            }
            final long compactBytes = size.get(0);
            final SharedBuffer old = arena.storage[wait.slot()];
            if (compactBytes <= 0 || compactBytes >= old.allocationInfo.size()) {
                continue;
            }
            // Each copy its own frame on the stack: many can wait at once
            try (MemoryStack each = stack.push()) {
                final SharedBuffer memory =
                        SharedBuffer.allocateDeviceLocal(
                                compactBytes,
                                state,
                                VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR);
                final long handle =
                        createStructure(
                                state,
                                memory,
                                compactBytes,
                                VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR,
                                handleOut,
                                each);
                vkCmdCopyAccelerationStructureKHR(
                        commandBuffer,
                        VkCopyAccelerationStructureInfoKHR.calloc(each)
                                .sType$Default()
                                .src(wait.handle())
                                .dst(handle)
                                .mode(VK_COPY_ACCELERATION_STRUCTURE_MODE_COMPACT_KHR));
                final int slot = wait.slot();
                final int generation = arena.generations[slot];
                final int triangleCount = arena.triangles[slot];
                release(state, arena, slot);
                arena.handles[slot] = handle;
                arena.storage[slot] = memory;
                arena.addresses[slot] = structureAddress(state, handle, each);
                arena.generations[slot] = generation;
                arena.triangles[slot] = triangleCount;
                arena.writeEntry(slot);
                ++copies;
            }
        }
        if (copies > 0) {
            log.trace("Compacted {} acceleration structures", copies);
        }
    }

    /**
     * Free a slot's structure once frames in flight are done with it, and clear its entry.
     *
     * @param state The Vulkan state.
     * @param arena The arena.
     * @param slot The slot.
     */
    private static void release(@NonNull VulkanState state, @NonNull Arena arena, int slot) {
        arena.ensureSlot(slot);
        final long handle = arena.handles[slot];
        if (handle == VK_NULL_HANDLE) {
            return;
        }
        final SharedBuffer memory = arena.storage[slot];
        state.deferFree(
                () -> {
                    vkDestroyAccelerationStructureKHR(state.device.logical, handle, null);
                    SharedBuffer.free(memory, state);
                });
        arena.handles[slot] = VK_NULL_HANDLE;
        arena.storage[slot] = null;
        arena.addresses[slot] = 0;
        arena.generations[slot] = 0;
        arena.triangles[slot] = 0;
        arena.writeEntry(slot);
    }

    /**
     * This frame's scratch buffer, grown to a size.
     *
     * @param state The Vulkan state.
     * @param bytes The bytes needed.
     * @return The buffer.
     */
    private SharedBuffer scratchFor(@NonNull VulkanState state, long bytes) {
        final int index = state.frameIndex;
        SharedBuffer buffer = scratch[index];
        if (buffer == null || buffer.allocationInfo.size() < bytes) {
            if (buffer != null) {
                final SharedBuffer old = buffer;
                state.deferFree(() -> SharedBuffer.free(old, state));
            }
            buffer =
                    SharedBuffer.allocateDeviceLocal(
                            Math.max(bytes, 4L * 1024 * 1024),
                            state,
                            VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
            scratch[index] = buffer;
        }
        return buffer;
    }

    /**
     * Create an acceleration structure in a buffer.
     *
     * @param state The Vulkan state.
     * @param memory The buffer.
     * @param size Its size in bytes.
     * @param type Top or bottom level.
     * @param out Scratch for the handle.
     * @param stack The stack.
     * @return The handle.
     */
    public static long createStructure(
            @NonNull VulkanState state,
            @NonNull SharedBuffer memory,
            long size,
            int type,
            @NonNull LongBuffer out,
            @NonNull MemoryStack stack) {
        VkAccelerationStructureCreateInfoKHR info =
                VkAccelerationStructureCreateInfoKHR.calloc(stack)
                        .sType$Default()
                        .buffer(memory.buffer)
                        .offset(0)
                        .size(size)
                        .type(type);
        checkError(vkCreateAccelerationStructureKHR(state.device.logical, info, null, out));
        return out.get(0);
    }

    /**
     * An acceleration structure's device address.
     *
     * @param state The Vulkan state.
     * @param handle The structure.
     * @param stack The stack.
     * @return Its address.
     */
    public static long structureAddress(
            @NonNull VulkanState state, long handle, @NonNull MemoryStack stack) {
        return vkGetAccelerationStructureDeviceAddressKHR(
                state.device.logical,
                VkAccelerationStructureDeviceAddressInfoKHR.calloc(stack)
                        .sType$Default()
                        .accelerationStructure(handle));
    }

    /**
     * Stop listening to the arenas and free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (Arena arena : arenas) {
            arena.geometry.setChangeListener(null);
            for (int slot = 0; slot < arena.handles.length; ++slot) {
                if (arena.handles[slot] != VK_NULL_HANDLE) {
                    vkDestroyAccelerationStructureKHR(
                            state.device.logical, arena.handles[slot], null);
                    SharedBuffer.free(arena.storage[slot], state);
                    arena.handles[slot] = VK_NULL_HANDLE;
                }
            }
            arena.table.cleanup(state);
            arena.entries.free();
        }
        for (int i = 0; i < scratch.length; ++i) {
            if (scratch[i] != null) {
                SharedBuffer.free(scratch[i], state);
                scratch[i] = null;
            }
        }
        vkDestroyQueryPool(state.device.logical, queryPool, null);
    }
}
