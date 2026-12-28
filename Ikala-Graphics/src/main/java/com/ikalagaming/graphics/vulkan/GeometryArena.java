package com.ikalagaming.graphics.vulkan;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.MeshKind;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.annotation.Nullable;

/**
 * The shared vertex and index buffers that every scene mesh lives in, so a pass binds them once and
 * each draw picks its mesh by offset. The buffers are in device-local memory: meshes are copied in
 * through the staging ring at the start of a frame, like textures, and grow by doubling, copying
 * the old contents across on the GPU.
 *
 * <p>Registering and releasing meshes is safe from any thread. Uploads, growth and freeing happen
 * on the render thread in {@link #record(VulkanState, VkCommandBuffer)}.
 *
 * <p>The buffers can be read as storage through their device addresses, so compute passes and
 * shaders can fetch vertices by mesh, and later the ray tracing builders can read them as they are.
 * Indices are 32-bit and positions come first in each vertex for that reason.
 */
@Slf4j
public class GeometryArena {

    /**
     * Roughly how many bytes of mesh data to upload per frame, so a burst of loads is spread out
     * instead of causing one long frame. At least one mesh is uploaded every frame regardless.
     */
    public static final long BYTES_PER_FRAME = 32L * 1024 * 1024;

    /** Bytes in a mebibyte, for logs. */
    private static final long BYTES_PER_MIB = 1024L * 1024;

    /** How many vertices the buffer starts out holding. */
    public static final int INITIAL_VERTICES = 256 * 1024;

    /** How many indices the buffer starts out holding. */
    public static final int INITIAL_INDICES = 3 * INITIAL_VERTICES;

    /**
     * From what size a vertex or index buffer grows by a quarter at a time instead of doubling, in
     * bytes, see {@link RangeAllocator#LARGE_GROWTH_DIVISOR}: past it, doubling for a few more
     * meshes would leave hundreds of megabytes unused.
     */
    public static final long LARGE_BUFFER_BYTES = 256L * 1024 * 1024;

    /**
     * The largest a vertex or index buffer can grow, in bytes: 2 GiB, which desktop GPUs take as
     * one buffer, and which keeps every byte offset within an int.
     */
    public static final long MAX_BUFFER_BYTES = Integer.MAX_VALUE;

    /**
     * The most elements of a size a buffer can hold.
     *
     * @param elementSize The size of one vertex or index, in bytes.
     * @return The element limit.
     */
    static int maxElements(int elementSize) {
        return (int) (MAX_BUFFER_BYTES / elementSize);
    }

    /**
     * Usage added to both buffers on devices that ray trace, so acceleration structures build
     * straight from the meshes where they are.
     */
    private static final int RAY_TRACING_USAGE =
            KHRAccelerationStructure
                    .VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR;

    /** Usage of the vertex buffer: drawn from, read by compute, and copied when it grows. */
    private static final int VERTEX_USAGE =
            VK_BUFFER_USAGE_VERTEX_BUFFER_BIT
                    | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
                    | VK_BUFFER_USAGE_TRANSFER_SRC_BIT;

    /** Usage of the index buffer: drawn from, read by compute, and copied when it grows. */
    private static final int INDEX_USAGE =
            VK_BUFFER_USAGE_INDEX_BUFFER_BIT
                    | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
                    | VK_BUFFER_USAGE_TRANSFER_SRC_BIT;

    /**
     * A mesh waiting to be copied in.
     *
     * @param handle The mesh, which is pending until the copy is recorded.
     * @param vertices The staged vertex data.
     * @param indices The staged index data.
     */
    private record Upload(
            @NonNull MeshHandle handle,
            @NonNull StagingRing.Staging vertices,
            @NonNull StagingRing.Staging indices) {}

    /**
     * The size of one vertex, in bytes. -- GETTER -- The size of one vertex.
     *
     * @return The vertex size in bytes.
     */
    @Getter private final int vertexStride;

    /**
     * Which meshes are where. -- GETTER -- Which meshes are where.
     *
     * @return The mesh registry.
     */
    @Getter private final MeshRegistry registry;

    /**
     * The vertex buffer. Replaced when it grows, so look it up each frame. -- GETTER -- The vertex
     * buffer.
     *
     * @return The current vertex buffer.
     */
    @Getter private SharedBuffer vertices;

    /**
     * The index buffer. Replaced when it grows, so look it up each frame. -- GETTER -- The index
     * buffer.
     *
     * @return The current index buffer.
     */
    @Getter private SharedBuffer indices;

    /** The size of one mesh table entry, in bytes: offsets and counts, then the bounds. */
    public static final int MESH_ENTRY_SIZE = 3 * 4 * Integer.BYTES;

    /**
     * Where a mesh table entry's uvec4 of vertex offset, first index, index count and generation
     * starts.
     */
    public static final int MESH_INFO_OFFSET = 0;

    /** Where a mesh table entry's minimum bounds corner starts, a vec4. */
    public static final int MESH_MIN_OFFSET = 4 * Integer.BYTES;

    /** Where a mesh table entry's maximum bounds corner starts, a vec4. */
    public static final int MESH_MAX_OFFSET = 2 * 4 * Integer.BYTES;

    /**
     * Where each mesh is and how big it is, for the culling pass, one entry per mesh slot. --
     * GETTER -- The GPU mesh table.
     *
     * @return The mesh table.
     */
    @Getter private final DeviceTable meshTable;

    /** Meshes waiting to be copied in, in the order they were registered. */
    private final Queue<Upload> uploads = new ConcurrentLinkedQueue<>();

    /**
     * Uploads recorded before any in {@link #uploads}, within the same budget: meshes an edit near
     * the observer is waiting on, which a burst of loads, as when the camera jumps, would otherwise
     * hold up for frames.
     */
    private final Queue<Upload> firstUploads = new ConcurrentLinkedQueue<>();

    /** Mesh table entries changed this frame, kept between frames. Render thread. */
    private DeviceTable.Entries meshEntries = new DeviceTable.Entries(MESH_ENTRY_SIZE);

    /** The vertex buffer's usage, with ray tracing's where the device has it. */
    private final int vertexUsage;

    /** The index buffer's usage, with ray tracing's where the device has it. */
    private final int indexUsage;

    /**
     * Told about every mesh table entry as it changes, as the GPU table is written, for building
     * ray tracing's acceleration structures. Called on the render thread with the registry locked,
     * so it must not call back into the registry. Null for none. -- SETTER -- Set the listener.
     *
     * @param changeListener The listener, or null.
     */
    @Setter @Nullable private MeshRegistry.EntryWriter changeListener;

    /** Removed meshes whose space can be reused once frames in flight are done with them. */
    private final Queue<MeshRegistry.Retired> retiring = new ConcurrentLinkedQueue<>();

    /**
     * Whether the buffers shrink once they are mostly empty, see {@link #compactIfSparse}: only for
     * arenas whose users look up where meshes are each frame, since compacting moves them.
     */
    private final boolean compacting;

    /**
     * Create the buffers, which never shrink.
     *
     * @param state The Vulkan state.
     * @param vertexStride The size of one vertex, in bytes.
     */
    public GeometryArena(@NonNull VulkanState state, int vertexStride) {
        this(state, vertexStride, false);
    }

    /**
     * Create the buffers.
     *
     * @param state The Vulkan state.
     * @param vertexStride The size of one vertex, in bytes.
     * @param compacting Whether the buffers shrink once they are mostly empty, moving meshes: only
     *     if everything that uses the meshes looks up where they are each frame, through {@link
     *     MeshRegistry#locate}, the mesh table or {@link #vertexAddress}, and the buffers through
     *     their getters.
     */
    public GeometryArena(@NonNull VulkanState state, int vertexStride, boolean compacting) {
        this.vertexStride = vertexStride;
        this.compacting = compacting;
        final boolean rayTracing =
                state.device.physical != null && state.device.physical.rayTracing;
        vertexUsage = VERTEX_USAGE | (rayTracing ? RAY_TRACING_USAGE : 0);
        indexUsage = INDEX_USAGE | (rayTracing ? RAY_TRACING_USAGE : 0);
        registry =
                new MeshRegistry(
                        INITIAL_VERTICES,
                        INITIAL_INDICES,
                        maxElements(vertexStride),
                        maxElements(Integer.BYTES),
                        (int) (LARGE_BUFFER_BYTES / vertexStride),
                        (int) (LARGE_BUFFER_BYTES / Integer.BYTES));
        meshTable = new DeviceTable(state, "mesh", MESH_ENTRY_SIZE, 256);
        vertices =
                SharedBuffer.allocateDeviceLocal(
                        (long) INITIAL_VERTICES * vertexStride, state, vertexUsage);
        indices =
                SharedBuffer.allocateDeviceLocal(
                        (long) INITIAL_INDICES * Integer.BYTES, state, indexUsage);
    }

    /**
     * Add a mesh. Its data is checked and copied to staging memory before this returns, so the
     * buffers can be reused right away. It is drawn once the render thread has copied it in. Safe
     * from any thread.
     *
     * @param state The Vulkan state.
     * @param owner The key of the plugin that owns the mesh.
     * @param vertexData The vertices, tightly packed, from position to limit.
     * @param indexData The 32-bit indices, from position to limit.
     * @param aabbMin The minimum corner of the mesh's bounding box.
     * @param aabbMax The maximum corner of the mesh's bounding box.
     * @return The handle, pending until uploaded.
     * @throws IllegalArgumentException If the data isn't whole vertices and triangles, or an index
     *     points past the last vertex.
     */
    public MeshHandle register(
            @NonNull VulkanState state,
            @NonNull String owner,
            @NonNull ByteBuffer vertexData,
            @NonNull ByteBuffer indexData,
            @NonNull Vector3fc aabbMin,
            @NonNull Vector3fc aabbMax) {
        return register(state, owner, MeshKind.STANDARD, vertexData, indexData, aabbMin, aabbMax);
    }

    /**
     * Add a mesh of a given kind, which must be in this arena's vertex format. See {@link
     * #register(VulkanState, String, ByteBuffer, ByteBuffer, Vector3fc, Vector3fc)}.
     *
     * @param state The Vulkan state.
     * @param owner The key of the plugin that owns the mesh.
     * @param kind The kind of mesh, which its handle carries.
     * @param vertexData The vertices, tightly packed, from position to limit.
     * @param indexData The 32-bit indices, from position to limit.
     * @param aabbMin The minimum corner of the mesh's bounding box.
     * @param aabbMax The maximum corner of the mesh's bounding box.
     * @return The handle, pending until uploaded.
     * @throws IllegalArgumentException If the data isn't whole vertices and triangles, or an index
     *     points past the last vertex.
     */
    public MeshHandle register(
            @NonNull VulkanState state,
            @NonNull String owner,
            @NonNull MeshKind kind,
            @NonNull ByteBuffer vertexData,
            @NonNull ByteBuffer indexData,
            @NonNull Vector3fc aabbMin,
            @NonNull Vector3fc aabbMax) {
        return register(state, owner, kind, vertexData, indexData, aabbMin, aabbMax, false);
    }

    /**
     * Add a mesh of a given kind, which must be in this arena's vertex format, uploaded before
     * meshes queued normally if asked. See {@link #register(VulkanState, String, ByteBuffer,
     * ByteBuffer, Vector3fc, Vector3fc)}.
     *
     * @param state The Vulkan state.
     * @param owner The key of the plugin that owns the mesh.
     * @param kind The kind of mesh, which its handle carries.
     * @param vertexData The vertices, tightly packed, from position to limit.
     * @param indexData The 32-bit indices, from position to limit.
     * @param aabbMin The minimum corner of the mesh's bounding box.
     * @param aabbMax The maximum corner of the mesh's bounding box.
     * @param first Whether it goes ahead of meshes queued normally, as an edit near the observer
     *     does.
     * @return The handle, pending until uploaded.
     * @throws IllegalArgumentException If the data isn't whole vertices and triangles, or an index
     *     points past the last vertex.
     */
    public MeshHandle register(
            @NonNull VulkanState state,
            @NonNull String owner,
            @NonNull MeshKind kind,
            @NonNull ByteBuffer vertexData,
            @NonNull ByteBuffer indexData,
            @NonNull Vector3fc aabbMin,
            @NonNull Vector3fc aabbMax,
            boolean first) {
        if (vertexData.remaining() % vertexStride != 0) {
            throw new IllegalArgumentException(
                    vertexData.remaining() + " bytes isn't a whole number of vertices");
        }
        if (indexData.remaining() % (3 * Integer.BYTES) != 0) {
            throw new IllegalArgumentException(
                    indexData.remaining() + " bytes isn't a whole number of triangles");
        }
        final int vertexCount = vertexData.remaining() / vertexStride;
        final int indexCount = indexData.remaining() / Integer.BYTES;
        checkIndices(indexData, vertexCount);

        final MeshRegistry.Reservation reservation =
                registry.add(owner, kind, vertexCount, indexCount, aabbMin, aabbMax);
        (first ? firstUploads : uploads)
                .add(
                        new Upload(
                                reservation.handle(),
                                state.stagingRing.stage(state, vertexData),
                                state.stagingRing.stage(state, indexData)));
        return reservation.handle();
    }

    /**
     * Make sure no index points past the last vertex, since a bad index read on the GPU can lose
     * the device. Mesh data from plugins is untrusted.
     *
     * @param indexData The 32-bit indices, from position to limit, which is left unchanged.
     * @param vertexCount The number of vertices.
     * @throws IllegalArgumentException If an index is out of range.
     */
    static void checkIndices(@NonNull ByteBuffer indexData, int vertexCount) {
        final long address = MemoryUtil.memAddress(indexData);
        final int count = indexData.remaining() / Integer.BYTES;
        for (int i = 0; i < count; ++i) {
            final int index = MemoryUtil.memGetInt(address + (long) i * Integer.BYTES);
            // Compared unsigned, since the GPU reads them unsigned
            if (Integer.compareUnsigned(index, vertexCount) >= 0) {
                throw new IllegalArgumentException(
                        "Index "
                                + Integer.toUnsignedString(index)
                                + " at "
                                + i
                                + " is past the last of "
                                + vertexCount
                                + " vertices");
            }
        }
    }

    /**
     * Remove a mesh. The handle goes stale at once; its space is reused once no frame in flight can
     * draw it. Nothing happens if the handle is null or stale. Safe from any thread.
     *
     * @param handle The mesh.
     */
    public void release(MeshHandle handle) {
        MeshRegistry.Retired retired = registry.remove(handle);
        if (retired != null) {
            retiring.add(retired);
        }
    }

    /**
     * Remove every mesh a plugin owns. Safe from any thread.
     *
     * @param owner The plugin's key.
     * @return How many meshes were removed.
     */
    public int releaseAllOwnedBy(@NonNull String owner) {
        var removed = registry.removeAllOwnedBy(owner);
        retiring.addAll(removed);
        return removed.size();
    }

    /**
     * The device address of a mesh's first vertex, for shaders that read vertices as storage.
     *
     * @param location Where the mesh is.
     * @return The address.
     */
    public long vertexAddress(@NonNull MeshRegistry.Location location) {
        return vertices.deviceAddress + (long) location.vertexOffset() * vertexStride;
    }

    /**
     * Grow the buffers if needed, record queued uploads up to the per-frame budget, and hand
     * removed meshes' space back once this frame is done. Render thread only, at the start of a
     * frame, before anything draws.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer, recording.
     */
    public void record(@NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        MeshRegistry.Retired retired;
        while ((retired = retiring.poll()) != null) {
            // Frames before this one may still draw it, and none after
            final MeshRegistry.Retired free = retired;
            state.deferFree(() -> registry.free(free));
        }
        if (compacting) {
            compactIfSparse(state, commandBuffer);
        }
        if (!uploads.isEmpty() || !firstUploads.isEmpty()) {
            recordUploads(state, commandBuffer);
        }
        // After the uploads, which make meshes resident
        recordMeshTable(state, commandBuffer);
    }

    /**
     * Write a mesh table entry, in the layout the culling shader reads.
     *
     * @param out Where to write it, at its position, which is left unchanged.
     * @param resident Whether the slot holds a mesh that can be drawn.
     * @param generation The slot's generation.
     * @param vertexOffset Where its vertices start.
     * @param firstIndex Where its indices start.
     * @param indexCount How many indices it has.
     * @param aabbMin The minimum corner of its bounding box.
     * @param aabbMax The maximum corner of its bounding box.
     */
    public static void writeMeshEntry(
            @NonNull ByteBuffer out,
            boolean resident,
            int generation,
            int vertexOffset,
            int firstIndex,
            int indexCount,
            @NonNull Vector3fc aabbMin,
            @NonNull Vector3fc aabbMax) {
        final int base = out.position();
        out.putInt(base + MESH_INFO_OFFSET, resident ? vertexOffset : 0);
        out.putInt(base + MESH_INFO_OFFSET + Integer.BYTES, resident ? firstIndex : 0);
        out.putInt(base + MESH_INFO_OFFSET + 2 * Integer.BYTES, resident ? indexCount : 0);
        out.putInt(base + MESH_INFO_OFFSET + 3 * Integer.BYTES, generation);
        out.putFloat(base + MESH_MIN_OFFSET, aabbMin.x());
        out.putFloat(base + MESH_MIN_OFFSET + Float.BYTES, aabbMin.y());
        out.putFloat(base + MESH_MIN_OFFSET + 2 * Float.BYTES, aabbMin.z());
        out.putFloat(base + MESH_MAX_OFFSET, aabbMax.x());
        out.putFloat(base + MESH_MAX_OFFSET + Float.BYTES, aabbMax.y());
        out.putFloat(base + MESH_MAX_OFFSET + 2 * Float.BYTES, aabbMax.z());
    }

    /** Writes changed meshes into {@link #meshEntries}, kept rather than made each frame. */
    private final MeshRegistry.EntryWriter meshWriter =
            (slot, resident, generation, vertexOffset, firstIndex, indexCount, min, max) -> {
                writeMeshEntry(
                        meshEntries.next(slot),
                        resident,
                        generation,
                        vertexOffset,
                        firstIndex,
                        indexCount,
                        min,
                        max);
                final MeshRegistry.EntryWriter listener = changeListener;
                if (listener != null) {
                    listener.write(
                            slot,
                            resident,
                            generation,
                            vertexOffset,
                            firstIndex,
                            indexCount,
                            min,
                            max);
                }
            };

    /**
     * Copy the mesh table entries that changed into the GPU's copy.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     */
    private void recordMeshTable(
            @NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        final DeviceTable.Entries entries = meshEntries;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final int capacity = registry.takeChanged(meshWriter);
            if (!meshTable.hasWork(capacity, entries)) {
                return;
            }
            DeviceTable.barrierBefore(commandBuffer, stack);
            meshTable.record(state, commandBuffer, capacity, entries, stack);
            DeviceTable.barrierAfter(commandBuffer, stack);
        } finally {
            entries.clear();
        }
    }

    /**
     * Move the meshes into smaller buffers if live meshes fill little of them, as after a burst of
     * loads that were mostly replaced, see {@link MeshRegistry#compactIfSparse}. The old buffers
     * are freed once frames in flight are done drawing from them.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     */
    private void compactIfSparse(
            @NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        final long oldBytes = capacityBytes();
        final List<MeshRegistry.Move> moves =
                registry.compactIfSparse(INITIAL_VERTICES, INITIAL_INDICES);
        if (moves == null) {
            return;
        }
        final SharedBuffer oldVertices = vertices;
        final SharedBuffer oldIndices = indices;
        vertices = SharedBuffer.allocateDeviceLocal(vertexBytes(), state, vertexUsage);
        indices = SharedBuffer.allocateDeviceLocal(indexBytes(), state, indexUsage);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Earlier frames' uploads finish before their meshes are copied out
            memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    stack);
        }
        if (!moves.isEmpty()) {
            final VkBufferCopy.Buffer vertexRegions = VkBufferCopy.calloc(moves.size());
            final VkBufferCopy.Buffer indexRegions = VkBufferCopy.calloc(moves.size());
            try {
                for (MeshRegistry.Move move : moves) {
                    vertexRegions
                            .get()
                            .srcOffset((long) move.fromVertex() * vertexStride)
                            .dstOffset((long) move.toVertex() * vertexStride)
                            .size((long) move.vertexCount() * vertexStride);
                    indexRegions
                            .get()
                            .srcOffset((long) move.fromIndex() * Integer.BYTES)
                            .dstOffset((long) move.toIndex() * Integer.BYTES)
                            .size((long) move.indexCount() * Integer.BYTES);
                }
                vkCmdCopyBuffer(
                        commandBuffer, oldVertices.buffer, vertices.buffer, vertexRegions.flip());
                vkCmdCopyBuffer(
                        commandBuffer, oldIndices.buffer, indices.buffer, indexRegions.flip());
            } finally {
                vertexRegions.free();
                indexRegions.free();
            }
        }
        state.deferFree(() -> SharedBuffer.free(oldVertices, state));
        state.deferFree(() -> SharedBuffer.free(oldIndices, state));
        log.debug(
                "Compacted a geometry arena from {} to {} MiB, moving {} meshes",
                oldBytes / BYTES_PER_MIB,
                capacityBytes() / BYTES_PER_MIB,
                moves.size());
    }

    /**
     * The next upload to record: those that go first, then the rest.
     *
     * @return The upload, or null if none is queued.
     */
    private Upload nextUpload() {
        final Upload first = firstUploads.poll();
        return first != null ? first : uploads.poll();
    }

    /**
     * Grow the buffers if needed and record queued uploads up to the per-frame budget.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     */
    private void recordUploads(@NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Earlier frames' copies and growth finish before these copies read or write
            memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    stack);
            final SharedBuffer oldVertices = vertices;
            final SharedBuffer oldIndices = indices;
            vertices = grown(state, commandBuffer, vertices, vertexBytes(), stack);
            indices = grown(state, commandBuffer, indices, indexBytes(), stack);
            if (vertices != oldVertices || indices != oldIndices) {
                // The old contents are copied over whole, so without this an upload into space that
                // was free could land first and be written over with what was there before
                memoryBarrier(
                        commandBuffer,
                        VK_PIPELINE_STAGE_2_COPY_BIT,
                        VK_ACCESS_2_TRANSFER_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_COPY_BIT,
                        VK_ACCESS_2_TRANSFER_WRITE_BIT,
                        stack);
            }

            long bytes = 0;
            Upload upload;
            VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack);
            // Meshes registered on another thread since the buffers grew above may lie past their
            // ends; those wait for the next frame, which grows the buffers first
            final List<Upload> later = new ArrayList<>();
            while (bytes < BYTES_PER_FRAME && (upload = nextUpload()) != null) {
                final StagingRing.Staging vertexStaging = upload.vertices();
                final StagingRing.Staging indexStaging = upload.indices();
                final MeshRegistry.Location location = registry.locatePending(upload.handle());
                if (location != null
                        && ((long) location.vertexOffset() * vertexStride + vertexStaging.size()
                                        > vertices.allocationInfo.size()
                                || (long) location.firstIndex() * Integer.BYTES
                                                + indexStaging.size()
                                        > indices.allocationInfo.size())) {
                    later.add(upload);
                    continue;
                }
                bytes += vertexStaging.size() + indexStaging.size();
                // Read by this frame, so they can go once it finishes
                state.deferFree(() -> state.stagingRing.free(state, vertexStaging));
                state.deferFree(() -> state.stagingRing.free(state, indexStaging));
                if (location == null) {
                    // Released while waiting
                    continue;
                }
                copy(
                        commandBuffer,
                        vertexStaging,
                        vertices,
                        (long) location.vertexOffset() * vertexStride,
                        region);
                copy(
                        commandBuffer,
                        indexStaging,
                        indices,
                        (long) location.firstIndex() * Integer.BYTES,
                        region);
                registry.markResident(upload.handle());
            }
            uploads.addAll(later);

            // Drawn, and read as storage by compute and debug passes
            memoryBarrier(
                    commandBuffer,
                    VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT
                            | VK_PIPELINE_STAGE_2_INDEX_INPUT_BIT
                            | VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT
                            | VK_ACCESS_2_INDEX_READ_BIT
                            | VK_ACCESS_2_SHADER_STORAGE_READ_BIT,
                    stack);
        }
    }

    /**
     * How many bytes of the vertex and index buffers meshes take up now.
     *
     * @return The size in bytes.
     */
    public long usedBytes() {
        return (long) registry.getVerticesUsed() * vertexStride
                + (long) registry.getIndicesUsed() * Integer.BYTES;
    }

    /**
     * How many bytes the vertex and index buffers hold, used or not.
     *
     * @return The size in bytes.
     */
    public long capacityBytes() {
        return vertexBytes() + indexBytes();
    }

    /**
     * How many bytes the vertex buffer must hold.
     *
     * @return The size in bytes.
     */
    private long vertexBytes() {
        return (long) registry.getVertexCapacity() * vertexStride;
    }

    /**
     * How many bytes the index buffer must hold.
     *
     * @return The size in bytes.
     */
    private long indexBytes() {
        return (long) registry.getIndexCapacity() * Integer.BYTES;
    }

    /**
     * Replace a buffer with a bigger one if it is too small, copying its contents across on the
     * GPU. The old buffer is freed once this frame is done.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param buffer The buffer.
     * @param needed How many bytes it must hold.
     * @param stack The stack to allocate on.
     * @return The buffer to use from now on.
     */
    private static SharedBuffer grown(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull SharedBuffer buffer,
            long needed,
            @NonNull MemoryStack stack) {
        final long oldSize = buffer.allocationInfo.size();
        if (needed <= oldSize) {
            return buffer;
        }
        log.debug("Growing a geometry buffer from {} to {} bytes", oldSize, needed);
        SharedBuffer bigger = SharedBuffer.allocateDeviceLocal(needed, state, buffer.usage);
        VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack);
        region.get(0).srcOffset(0).dstOffset(0).size(oldSize);
        vkCmdCopyBuffer(commandBuffer, buffer.buffer, bigger.buffer, region);
        state.deferFree(() -> SharedBuffer.free(buffer, state));
        return bigger;
    }

    /**
     * Record a copy from staging into a buffer.
     *
     * @param commandBuffer The frame's command buffer.
     * @param staging The staged data.
     * @param target The buffer to copy into.
     * @param offset Where in the buffer, in bytes.
     * @param region A copy region to fill in.
     */
    private static void copy(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull StagingRing.Staging staging,
            @NonNull SharedBuffer target,
            long offset,
            @NonNull VkBufferCopy.Buffer region) {
        if (staging.size() == 0) {
            return;
        }
        region.get(0).srcOffset(staging.offset()).dstOffset(offset).size(staging.size());
        vkCmdCopyBuffer(commandBuffer, staging.buffer(), target.buffer, region);
    }

    /**
     * Record a global memory barrier.
     *
     * @param commandBuffer The command buffer.
     * @param srcStage The source VkPipelineStageFlags2.
     * @param srcAccess The source VkAccessFlags2.
     * @param dstStage The destination VkPipelineStageFlags2.
     * @param dstAccess The destination VkAccessFlags2.
     * @param stack The stack to allocate on.
     */
    private static void memoryBarrier(
            @NonNull VkCommandBuffer commandBuffer,
            long srcStage,
            long srcAccess,
            long dstStage,
            long dstAccess,
            @NonNull MemoryStack stack) {
        Commands.memoryBarrier(commandBuffer, srcStage, srcAccess, dstStage, dstAccess);
    }

    /**
     * Free everything, when shutting down. The GPU must be idle. Meshes still registered are
     * dropped.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        Upload upload;
        while ((upload = nextUpload()) != null) {
            state.stagingRing.free(state, upload.vertices());
            state.stagingRing.free(state, upload.indices());
        }
        registry.removeAll();
        retiring.clear();
        SharedBuffer.free(vertices, state);
        SharedBuffer.free(indices, state);
        meshTable.cleanup(state);
        meshEntries.free();
        meshEntries = new DeviceTable.Entries(MESH_ENTRY_SIZE);
    }
}
