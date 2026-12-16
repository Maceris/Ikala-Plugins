package com.ikalagaming.graphics.vulkan.ultra;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR;
import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.lod.LodVertex;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.GeometryArena;
import com.ikalagaming.graphics.vulkan.LodRenderer;
import com.ikalagaming.graphics.vulkan.MeshRegistry;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3dc;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Level of detail worlds in ray tracing's scene: the clusters each world's cut draws, as {@link
 * LodRenderer#rayCut} works it out, go into one bottom level structure per {@value
 * LodRenderer#RAY_BUCKET_SIZE} m bucket of space (a cell), which the top level structure takes as
 * an instance placed at the cell's corner (see {@link TopLevel}). Rays then meet the surfaces the
 * camera sees, so a shadow ray leaving a far hill starts on the same triangles it was drawn with.
 * Cells are buckets of space rather than the level of detail's own cells: one of those can hold
 * most of what is drawn, and an edit would rebuild all of it.
 *
 * <p>The cut is worked out a few thousand clusters a frame; when a pass ends, the cells whose
 * clusters changed are queued, a few are built each frame within a budget of triangles, and a cell
 * keeps its old structure until its new one is built. {@code ultra/lod_ray_convert.comp} copies
 * each cell's clusters out of the level of detail arena into the cell's own buffer first: positions
 * as floats from the cell's corner, which the structure is built from, indices counted across the
 * cell, and the vertices as they were, which hits read. A cell's structure therefore needs nothing
 * of the arena once built, and its clusters may stream out while it is still in use.
 *
 * <p>The hit table rays read, {@code RtLodCells} in {@code rt_scene.glsl}, has a uvec4 per cell
 * slot: its buffer's address, and its vertex and triangle counts. Coverage volumes and clusters of
 * cut out materials are left out.
 */
@Slf4j
public class LodRayGeometry {
    /** The push constants: the job table's address, the first job and how many. */
    private static final int PUSH_CONSTANTS_SIZE = Long.BYTES + 2 * Integer.BYTES;

    /** Threads in a group of the copying shader, along a cluster's vertices and indices. */
    private static final int WORKGROUP_SIZE = 128;

    /** The most groups a dispatch may have along y, one per cluster. */
    private static final int MAX_GROUPS_Y = 65_535;

    /** One copy job, a cluster: four uvec4s, see {@code ultra/lod_ray_convert.comp}. */
    private static final int JOB_SIZE = 16 * Integer.BYTES;

    /** One cell's entry in the hit table, a uvec4. */
    private static final int ENTRY_SIZE = 4 * Integer.BYTES;

    /** A float position, which the structure is built from. */
    private static final int POSITION_SIZE = 3 * Float.BYTES;

    /** Corners in a triangle. */
    private static final int CORNERS = 3;

    /** What the parts of a cell's buffer are aligned to. */
    private static final int PART_ALIGNMENT = 16;

    /**
     * How many clusters the cut looks at a frame, see {@link LodRenderer#rayCut}: about half a
     * millisecond, a world of tens of thousands of clusters cut every few frames.
     */
    private static final int CUT_CLUSTERS = 4096;

    /**
     * How many triangles' cells are built a frame, at least one cell: a whole world's cut at once
     * took tens of milliseconds of GPU time on the frame that loaded it.
     */
    private static final int BUILD_TRIANGLES = 400_000;

    /** A cell's custom index has this bit, telling rays' hits to look in the cell table. */
    public static final int LOD_BIT = 0x800000;

    /** The most cell slots, under {@link #LOD_BIT} and the skinned instance's index. */
    private static final int MAX_SLOTS = LOD_BIT - 1;

    /** The instance mask of level of detail cells: solid, as baked opaque blocks are. */
    private static final int LOD_MASK = 0x01;

    /**
     * The instance mask of level of detail cells of cut out clusters, such as far leaves, which
     * rays test against their textures, as baked cut out blocks are.
     */
    private static final int LOD_CUT_OUT_MASK = 0x02;

    /**
     * A bucket of space of a world, see {@link LodRenderer#RAY_BUCKET_SIZE}.
     *
     * @param world The world.
     * @param bucket The bucket.
     */
    private record Key(long world, long bucket) {}

    /** A cell's structure and the buffer it was built from. */
    private static final class Built {
        /** Its clusters' hash, as the cut gave it. */
        long fingerprint;

        /** Its positions, indices and vertices. */
        SharedBuffer data;

        /** The structure's memory. */
        SharedBuffer storage;

        /** The structure. */
        long handle = VK_NULL_HANDLE;

        /** The structure's device address. */
        long address;

        /** How many vertices it has. */
        int vertices;

        /** How many triangles it has. */
        int triangles;

        /** Its corner in the world, which its positions are measured from. */
        final double[] corner = new double[3];

        /** Its slot in the hit table, which its instance's custom index names. */
        int slot;

        /** Whether its clusters are of cut out materials. */
        boolean cutOut;
    }

    /** A cell being built this frame. */
    private static final class Building {
        /** The cell. */
        final Key key;

        /** What the cut gave. */
        final LodRenderer.RayCell cell;

        /** Where its clusters are in the arena now. */
        final MeshRegistry.Location[] locations;

        /** Its new buffers and structure. */
        final Built built = new Built();

        /** Where its indices start in its buffer, in bytes. */
        long indicesAt;

        /** Where its vertices as they were start in its buffer, in bytes. */
        long rawAt;

        /** Its corner on the world's grid. */
        final long[] grid = new long[3];

        /**
         * A cell to build.
         *
         * @param key The cell.
         * @param cell What the cut gave.
         * @param locations Where its clusters are in the arena now.
         */
        Building(
                @NonNull Key key,
                LodRenderer.@NonNull RayCell cell,
                MeshRegistry.@NonNull Location[] locations) {
            this.key = key;
            this.cell = cell;
            this.locations = locations;
        }
    }

    /** One frame in flight's tables. */
    private static final class Frame {
        /** The hit table, written each frame. */
        SharedBuffer table;

        /** The copy jobs. */
        SharedBuffer jobs;

        /** The instances, written each frame for the top level build to copy in. */
        SharedBuffer instances;

        /** Build scratch. */
        SharedBuffer scratch;

        /** How many instances {@link #instances} holds this frame. */
        int instanceCount;
    }

    /** The copying shader. */
    private final ShaderVulkan shader;

    /** Each frame in flight's tables. */
    private final Frame[] frames;

    /** The cells built, by key. */
    private final Map<Key, Built> built = new HashMap<>();

    /** The cells to build, as the last cut gave them. */
    private final Map<Key, LodRenderer.RayCell> wanted = new HashMap<>();

    /** The order {@link #wanted} cells are built in, each once. */
    private final ArrayDeque<Key> queue = new ArrayDeque<>();

    /** Hit table slots free to reuse. */
    private final ArrayDeque<Integer> freeSlots = new ArrayDeque<>();

    /** The next hit table slot never used. */
    private int nextSlot;

    /** VkPipelineLayout. */
    private long pipelineLayout = VK_NULL_HANDLE;

    /** VkPipeline. */
    private long pipeline = VK_NULL_HANDLE;

    /** Whether the slot limit was reported, so it is only once. */
    private boolean limitReported;

    /**
     * Whether the last cut taken asked for cells to be built, so the structures may not match it
     * yet. True until a cut is taken.
     */
    private boolean cutChanged = true;

    /**
     * Set up the copying pipeline.
     *
     * @param state The Vulkan state.
     * @param shader The copying shader, {@code ultra/lod_ray_convert.comp}.
     */
    public LodRayGeometry(@NonNull VulkanState state, @NonNull ShaderVulkan shader) {
        this.shader = shader;
        frames = new Frame[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        for (int i = 0; i < frames.length; ++i) {
            frames[i] = new Frame();
        }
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
     * Where a frame in flight's hit table is.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 if no cell is in that frame's scene.
     */
    public long tableAddress(int frameIndex) {
        final Frame frame = frames[frameIndex];
        return frame.instanceCount == 0 || frame.table == null ? 0 : frame.table.deviceAddress;
    }

    /**
     * How many cell instances this frame has, written by {@link #record}.
     *
     * @param frameIndex The frame in flight.
     * @return The count.
     */
    public int instanceCount(int frameIndex) {
        return frames[frameIndex].instanceCount;
    }

    /**
     * Copy this frame's cell instances into the top level build's instances. Record after {@link
     * #record}, before the instances are read; a transfer write.
     *
     * @param commandBuffer The frame's command buffer.
     * @param frameIndex The frame in flight.
     * @param instances The top level build's instance buffer.
     * @param offset Where the cells' instances go in it, in bytes.
     */
    public void copyInstances(
            @NonNull VkCommandBuffer commandBuffer,
            int frameIndex,
            @NonNull SharedBuffer instances,
            long offset) {
        final Frame frame = frames[frameIndex];
        if (frame.instanceCount == 0) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdCopyBuffer(
                    commandBuffer,
                    frame.instances.buffer,
                    instances.buffer,
                    org.lwjgl.vulkan.VkBufferCopy.calloc(1, stack)
                            .srcOffset(0)
                            .dstOffset(offset)
                            .size((long) frame.instanceCount * TopLevel.INSTANCE_SIZE));
        }
    }

    /**
     * Work out the cut again when it is due, build some of the cells whose clusters changed, and
     * write this frame's hit table and instances. Call once a frame, before the top level build,
     * which must wait for this one's builds.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param camera The camera's world position, the origin of render space.
     */
    public void record(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull Vector3dc camera) {
        final Frame frame = frames[state.frameIndex];
        final LodRenderer lods = state.lods;
        if (lods == null || !lods.hasWorlds()) {
            if (!built.isEmpty() || !wanted.isEmpty()) {
                forgetAll(state);
            }
            frame.instanceCount = 0;
            return;
        }
        final List<LodRenderer.RayCell> cells = lods.rayCut(CUT_CLUSTERS);
        if (cells != null) {
            recut(state, cells);
        }
        if (!queue.isEmpty()) {
            build(state, commandBuffer, lods);
        }
        writeTables(state, frame, camera);
    }

    /**
     * Take a new cut: drop the cells no longer in it and queue those whose clusters changed.
     *
     * @param state The Vulkan state.
     * @param cells The cut.
     */
    private void recut(@NonNull VulkanState state, @NonNull List<LodRenderer.RayCell> cells) {
        final Set<Key> keys = new HashSet<>(cells.size() * 2);
        wanted.clear();
        for (LodRenderer.RayCell cell : cells) {
            final Key key = new Key(cell.world(), cell.bucket());
            keys.add(key);
            final Built have = built.get(key);
            if (have == null || have.fingerprint != cell.fingerprint()) {
                wanted.put(key, cell);
            }
        }
        built.entrySet()
                .removeIf(
                        entry -> {
                            if (keys.contains(entry.getKey())) {
                                return false;
                            }
                            release(state, entry.getValue());
                            freeSlots.add(entry.getValue().slot);
                            return true;
                        });
        queue.clear();
        queue.addAll(wanted.keySet());
        cutChanged = !queue.isEmpty();
        if (!queue.isEmpty() && log.isDebugEnabled()) {
            log.debug(
                    "Level of detail rays: {} cells in the cut, {} built, {} to build",
                    cells.size(),
                    built.size(),
                    queue.size());
        }
    }

    /**
     * Copy and build the next queued cells, within the triangle budget.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param lods The level of detail renderer.
     */
    private void build(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull LodRenderer lods) {
        final GeometryArena arena = lods.getArena();
        final MeshRegistry registry = arena.getRegistry();
        final List<Building> batch = new ArrayList<>();
        int triangles = 0;
        int jobs = 0;
        while (!queue.isEmpty() && (batch.isEmpty() || triangles < BUILD_TRIANGLES)) {
            final Key key = queue.poll();
            final LodRenderer.RayCell cell = wanted.remove(key);
            if (cell == null) {
                continue;
            }
            // Its clusters may have moved or gone since the cut: a gone one waits for the next
            final MeshRegistry.Location[] locations =
                    new MeshRegistry.Location[cell.meshes().length];
            boolean ready = true;
            for (int i = 0; i < locations.length && ready; ++i) {
                final MeshHandle mesh = cell.meshes()[i];
                locations[i] = registry.isResident(mesh) ? registry.locate(mesh) : null;
                ready = locations[i] != null;
            }
            if (!ready) {
                continue;
            }
            final Building building = new Building(key, cell, locations);
            for (int i = 0; i < locations.length; ++i) {
                building.built.vertices += cell.meshes()[i].vertexCount();
                building.built.triangles += (cell.meshes()[i].indexCount() / CORNERS);
            }
            triangles += building.built.triangles;
            jobs += locations.length;
            batch.add(building);
        }
        if (batch.isEmpty()) {
            return;
        }
        final Frame frame = frames[state.frameIndex];
        frame.jobs = ensure(state, frame.jobs, (long) jobs * JOB_SIZE, true, 0);
        final ByteBuffer jobTable =
                frame.jobs.mapped(jobs * JOB_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        int job = 0;
        int mostCorners = 0;
        for (Building building : batch) {
            job = prepare(state, building, arena, jobTable, job);
            for (int i = 0; i < building.locations.length; ++i) {
                mostCorners =
                        Math.max(
                                mostCorners,
                                Math.max(
                                        building.cell.meshes()[i].vertexCount(),
                                        (building.cell.meshes()[i].indexCount() / CORNERS)
                                                * CORNERS));
            }
        }
        copy(commandBuffer, frame, job, mostCorners);
        buildStructures(state, commandBuffer, frame, batch);
        for (Building building : batch) {
            final Built old = built.get(building.key);
            if (old != null) {
                building.built.slot = old.slot;
                release(state, old);
            } else {
                final Integer slot = takeSlot();
                if (slot == null) {
                    release(state, building.built);
                    continue;
                }
                building.built.slot = slot;
            }
            building.built.fingerprint = building.cell.fingerprint();
            building.built.cutOut = building.cell.cutOut();
            built.put(building.key, building.built);
        }
    }

    /**
     * Make a cell's buffer and write its copy jobs.
     *
     * @param state The Vulkan state.
     * @param building The cell.
     * @param arena The level of detail arena.
     * @param jobTable The job table.
     * @param job The cell's first job.
     * @return The job after its last.
     */
    private static int prepare(
            @NonNull VulkanState state,
            @NonNull Building building,
            @NonNull GeometryArena arena,
            @NonNull ByteBuffer jobTable,
            int job) {
        final Built cell = building.built;
        // Its corner: the block below its first cluster's least corner, so positions measured
        // from it keep the world's fractions of a block, which projected textures repeat over
        final MeshHandle first = building.cell.meshes()[0];
        final double[] origin = building.cell.origin();
        building.grid[0] = (long) Math.floor(first.aabbMin().x()) * LodVertex.STEPS_PER_UNIT;
        building.grid[1] = (long) Math.floor(first.aabbMin().y()) * LodVertex.STEPS_PER_UNIT;
        building.grid[2] = (long) Math.floor(first.aabbMin().z()) * LodVertex.STEPS_PER_UNIT;
        for (int axis = 0; axis < CORNERS; ++axis) {
            cell.corner[axis] =
                    origin[axis] + (double) building.grid[axis] / LodVertex.STEPS_PER_UNIT;
        }
        building.indicesAt = align((long) cell.vertices * POSITION_SIZE);
        building.rawAt =
                building.indicesAt + align((long) cell.triangles * CORNERS * Integer.BYTES);
        final long bytes = building.rawAt + (long) cell.vertices * LodVertex.SIZE;
        cell.data =
                SharedBuffer.allocateDeviceLocal(
                        bytes,
                        state,
                        VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR
                                | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        final long vertexBase = arena.getVertices().deviceAddress;
        final long indexBase = arena.getIndices().deviceAddress;
        int vertexAt = 0;
        int indexAt = 0;
        for (int i = 0; i < building.locations.length; ++i, ++job) {
            final MeshRegistry.Location location = building.locations[i];
            final int at = job * JOB_SIZE;
            jobTable.putLong(at, vertexBase + (long) location.vertexOffset() * LodVertex.SIZE);
            jobTable.putLong(
                    at + Long.BYTES, indexBase + (long) location.firstIndex() * Integer.BYTES);
            jobTable.putLong(at + 2 * Long.BYTES, cell.data.deviceAddress);
            jobTable.putInt(at + 3 * Long.BYTES, building.cell.meshes()[i].vertexCount());
            jobTable.putInt(
                    at + 3 * Long.BYTES + Integer.BYTES,
                    (building.cell.meshes()[i].indexCount() / CORNERS) * CORNERS);
            jobTable.putInt(at + 8 * Integer.BYTES, vertexAt);
            jobTable.putInt(at + 9 * Integer.BYTES, indexAt);
            jobTable.putInt(at + 10 * Integer.BYTES, (int) building.indicesAt);
            jobTable.putInt(at + 11 * Integer.BYTES, (int) building.rawAt);
            jobTable.putInt(at + 12 * Integer.BYTES, (int) building.grid[0]);
            jobTable.putInt(at + 13 * Integer.BYTES, (int) building.grid[1]);
            jobTable.putInt(at + 14 * Integer.BYTES, (int) building.grid[2]);
            jobTable.putInt(at + 15 * Integer.BYTES, 0);
            vertexAt += building.cell.meshes()[i].vertexCount();
            indexAt += (building.cell.meshes()[i].indexCount() / CORNERS) * CORNERS;
        }
        return job;
    }

    /**
     * Record the copying shader over every job, and wait for it before the builds.
     *
     * @param commandBuffer The frame's command buffer.
     * @param frame The frame.
     * @param jobs How many jobs.
     * @param mostCorners The most vertices or indices one job has, which sizes the dispatch.
     */
    private void copy(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull Frame frame,
            int jobs,
            int mostCorners) {
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer constants = stack.calloc(PUSH_CONSTANTS_SIZE);
            final int groupsX = (mostCorners + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE;
            for (int first = 0; first < jobs; first += MAX_GROUPS_Y) {
                final int count = Math.min(MAX_GROUPS_Y, jobs - first);
                constants.putLong(0, frame.jobs.deviceAddress);
                constants.putInt(Long.BYTES, first);
                constants.putInt(Long.BYTES + Integer.BYTES, count);
                vkCmdPushConstants(
                        commandBuffer, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
                vkCmdDispatch(commandBuffer, groupsX, count, 1);
            }
        }
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                VK_ACCESS_2_SHADER_READ_BIT);
    }

    /**
     * Build each cell's structure from its copied positions and indices.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     * @param frame The frame.
     * @param batch The cells.
     */
    private static void buildStructures(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull Frame frame,
            @NonNull List<Building> batch) {
        final int count = batch.size();
        final long alignment = state.device.physical.accelerationScratchAlignment;
        // The per cell structs go on the heap: a few hundred cells outgrow the thread's stack
        final VkAccelerationStructureGeometryKHR.Buffer geometries =
                VkAccelerationStructureGeometryKHR.calloc(count);
        final VkAccelerationStructureBuildGeometryInfoKHR.Buffer infos =
                VkAccelerationStructureBuildGeometryInfoKHR.calloc(count);
        final VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges =
                VkAccelerationStructureBuildRangeInfoKHR.calloc(count);
        final PointerBuffer rangePointers = MemoryUtil.memAllocPointer(count);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkAccelerationStructureBuildSizesInfoKHR sizes =
                    VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
            final IntBuffer primitives = stack.mallocInt(1);
            final long[] scratchAt = new long[count];
            long scratch = 0;
            for (int i = 0; i < count; ++i) {
                final Building building = batch.get(i);
                final Built cell = building.built;
                final VkAccelerationStructureGeometryKHR g = geometries.get(i);
                g.sType$Default()
                        .geometryType(VK_GEOMETRY_TYPE_TRIANGLES_KHR)
                        // Cut out clusters' triangles go to the ray query's loop, once each
                        .flags(
                                building.cell.cutOut()
                                        ? VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR
                                        : VK_GEOMETRY_OPAQUE_BIT_KHR);
                g.geometry()
                        .triangles()
                        .sType$Default()
                        .vertexFormat(VK_FORMAT_R32G32B32_SFLOAT)
                        .vertexStride(POSITION_SIZE)
                        .maxVertex(cell.vertices - 1)
                        .indexType(VK_INDEX_TYPE_UINT32);
                g.geometry().triangles().vertexData().deviceAddress(cell.data.deviceAddress);
                g.geometry()
                        .triangles()
                        .indexData()
                        .deviceAddress(cell.data.deviceAddress + building.indicesAt);
                infos.get(i)
                        .sType$Default()
                        .type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
                        .flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR)
                        .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
                        // The count isn't set by the setter: without it the structure is empty
                        .geometryCount(1)
                        .pGeometries(VkAccelerationStructureGeometryKHR.create(g.address(), 1));
                primitives.put(0, cell.triangles);
                vkGetAccelerationStructureBuildSizesKHR(
                        state.device.logical,
                        VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,
                        infos.get(i),
                        primitives,
                        sizes);
                cell.storage =
                        SharedBuffer.allocateDeviceLocal(
                                sizes.accelerationStructureSize(),
                                state,
                                VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR);
                try (MemoryStack inner = stack.push()) {
                    cell.handle =
                            RayTracingGeometry.createStructure(
                                    state,
                                    cell.storage,
                                    sizes.accelerationStructureSize(),
                                    VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR,
                                    inner.mallocLong(1),
                                    inner);
                }
                scratchAt[i] = scratch;
                scratch += SharedBuffer.align(sizes.buildScratchSize(), alignment);
                ranges.get(i).primitiveCount(cell.triangles);
            }
            frame.scratch = ensure(state, frame.scratch, scratch + alignment, false, 0);
            final long scratchBase = SharedBuffer.align(frame.scratch.deviceAddress, alignment);
            for (int i = 0; i < count; ++i) {
                final Built cell = batch.get(i).built;
                infos.get(i)
                        .dstAccelerationStructure(cell.handle)
                        .scratchData()
                        .deviceAddress(scratchBase + scratchAt[i]);
                rangePointers.put(i, ranges.get(i).address());
            }
            vkCmdBuildAccelerationStructuresKHR(commandBuffer, infos, rangePointers);
            for (int i = 0; i < count; ++i) {
                final Built cell = batch.get(i).built;
                try (MemoryStack inner = stack.push()) {
                    cell.address = RayTracingGeometry.structureAddress(state, cell.handle, inner);
                }
            }
        } finally {
            geometries.free();
            infos.free();
            ranges.free();
            MemoryUtil.memFree(rangePointers);
        }
        // The top level build reads them
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                VK_ACCESS_2_ACCELERATION_STRUCTURE_WRITE_BIT_KHR,
                VK_PIPELINE_STAGE_2_ACCELERATION_STRUCTURE_BUILD_BIT_KHR,
                VK_ACCESS_2_ACCELERATION_STRUCTURE_READ_BIT_KHR);
    }

    /**
     * Write this frame's hit table and instances, every built cell at its corner from the camera.
     *
     * @param state The Vulkan state.
     * @param frame The frame.
     * @param camera The camera's world position.
     */
    private void writeTables(
            @NonNull VulkanState state, @NonNull Frame frame, @NonNull Vector3dc camera) {
        final int count = built.size();
        frame.instanceCount = count;
        if (count == 0) {
            return;
        }
        frame.table = ensure(state, frame.table, (long) nextSlot * ENTRY_SIZE, true, 0);
        frame.instances =
                ensure(
                        state,
                        frame.instances,
                        (long) count * TopLevel.INSTANCE_SIZE,
                        true,
                        VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
        final ByteBuffer table =
                frame.table.mapped(nextSlot * ENTRY_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        final ByteBuffer instances =
                frame.instances
                        .mapped(count * TopLevel.INSTANCE_SIZE)
                        .order(ByteOrder.LITTLE_ENDIAN);
        int i = 0;
        for (Built cell : built.values()) {
            final int entry = cell.slot * ENTRY_SIZE;
            table.putLong(entry, cell.data.deviceAddress);
            table.putInt(entry + Long.BYTES, cell.vertices);
            table.putInt(entry + Long.BYTES + Integer.BYTES, cell.triangles);
            final int at = i++ * TopLevel.INSTANCE_SIZE;
            // A row-major 3x4: no turn, moved to the cell's corner from the camera
            instances.putFloat(at, 1);
            instances.putFloat(at + Float.BYTES, 0);
            instances.putFloat(at + 2 * Float.BYTES, 0);
            instances.putFloat(at + 3 * Float.BYTES, (float) (cell.corner[0] - camera.x()));
            instances.putFloat(at + 4 * Float.BYTES, 0);
            instances.putFloat(at + 5 * Float.BYTES, 1);
            instances.putFloat(at + 6 * Float.BYTES, 0);
            instances.putFloat(at + 7 * Float.BYTES, (float) (cell.corner[1] - camera.y()));
            instances.putFloat(at + 8 * Float.BYTES, 0);
            instances.putFloat(at + 9 * Float.BYTES, 0);
            instances.putFloat(at + 10 * Float.BYTES, 1);
            instances.putFloat(at + 11 * Float.BYTES, (float) (cell.corner[2] - camera.z()));
            instances.putInt(
                    at + 12 * Float.BYTES,
                    (cell.cutOut ? LOD_CUT_OUT_MASK : LOD_MASK) << 24 | LOD_BIT | cell.slot);
            instances.putInt(
                    at + 12 * Float.BYTES + Integer.BYTES,
                    (VK_GEOMETRY_INSTANCE_TRIANGLE_FACING_CULL_DISABLE_BIT_KHR
                                    | (cell.cutOut ? 0 : VK_GEOMETRY_INSTANCE_FORCE_OPAQUE_BIT_KHR))
                            << 24);
            instances.putLong(at + 12 * Float.BYTES + 2 * Integer.BYTES, cell.address);
        }
    }

    /**
     * A free hit table slot.
     *
     * @return The slot, or null if every one is taken.
     */
    private Integer takeSlot() {
        final Integer free = freeSlots.poll();
        if (free != null) {
            return free;
        }
        if (nextSlot >= MAX_SLOTS) {
            if (!limitReported) {
                log.warn(
                        "Over {} level of detail cells in ray tracing; the rest are left out",
                        MAX_SLOTS);
                limitReported = true;
            }
            return null;
        }
        return nextSlot++;
    }

    /**
     * Grow a buffer to hold a size, putting the old one off until no frame reads it.
     *
     * @param state The Vulkan state.
     * @param buffer The buffer, or null for none yet.
     * @param bytes How many bytes are needed.
     * @param mapped Whether it is written by the CPU, else device local.
     * @param usage Usage besides a storage buffer's.
     * @return The buffer, the same one if it was big enough.
     */
    private static SharedBuffer ensure(
            @NonNull VulkanState state,
            SharedBuffer buffer,
            long bytes,
            boolean mapped,
            int usage) {
        final long needed = Math.max(bytes, PART_ALIGNMENT);
        if (buffer != null && buffer.allocationInfo.size() >= needed) {
            return buffer;
        }
        if (buffer != null) {
            final SharedBuffer old = buffer;
            state.deferFree(() -> SharedBuffer.free(old, state));
        }
        final long size = needed + needed / 2;
        return mapped
                ? SharedBuffer.allocate(size, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | usage)
                : SharedBuffer.allocateDeviceLocal(
                        size, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | usage);
    }

    /**
     * A size rounded up to {@link #PART_ALIGNMENT}.
     *
     * @param bytes The size.
     * @return The size aligned.
     */
    private static long align(long bytes) {
        return (bytes + PART_ALIGNMENT - 1) / PART_ALIGNMENT * PART_ALIGNMENT;
    }

    /**
     * Free a cell's structure and buffer once no frame in flight reads them.
     *
     * @param state The Vulkan state.
     * @param cell The cell.
     */
    private static void release(@NonNull VulkanState state, @NonNull Built cell) {
        final long handle = cell.handle;
        final SharedBuffer storage = cell.storage;
        final SharedBuffer data = cell.data;
        state.deferFree(
                () -> {
                    if (handle != VK_NULL_HANDLE) {
                        vkDestroyAccelerationStructureKHR(state.device.logical, handle, null);
                    }
                    if (storage != null) {
                        SharedBuffer.free(storage, state);
                    }
                    if (data != null) {
                        SharedBuffer.free(data, state);
                    }
                });
        cell.handle = VK_NULL_HANDLE;
        cell.storage = null;
        cell.data = null;
    }

    /**
     * Forget every cell, as when the last world goes.
     *
     * @param state The Vulkan state.
     */
    private void forgetAll(@NonNull VulkanState state) {
        for (Built cell : built.values()) {
            release(state, cell);
        }
        built.clear();
        wanted.clear();
        queue.clear();
        freeSlots.clear();
        nextSlot = 0;
        cutChanged = true;
    }

    /**
     * Whether rays see what level of detail draws: a whole cut has been taken that needed nothing
     * built, or there is no level of detail world. Measurements wait for it, as building cells
     * costs time on the GPU.
     *
     * @param state The Vulkan state.
     * @return True if settled.
     */
    public boolean isSettled(@NonNull VulkanState state) {
        final LodRenderer lods = state.lods;
        return lods == null || !lods.hasWorlds() || !cutChanged && queue.isEmpty();
    }

    /**
     * Free everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (Built cell : built.values()) {
            if (cell.handle != VK_NULL_HANDLE) {
                vkDestroyAccelerationStructureKHR(state.device.logical, cell.handle, null);
            }
            if (cell.storage != null) {
                SharedBuffer.free(cell.storage, state);
            }
            if (cell.data != null) {
                SharedBuffer.free(cell.data, state);
            }
        }
        built.clear();
        wanted.clear();
        queue.clear();
        for (Frame frame : frames) {
            for (SharedBuffer buffer :
                    new SharedBuffer[] {frame.table, frame.jobs, frame.instances, frame.scratch}) {
                if (buffer != null) {
                    SharedBuffer.free(buffer, state);
                }
            }
            frame.table = null;
            frame.jobs = null;
            frame.instances = null;
            frame.scratch = null;
            frame.instanceCount = 0;
        }
        vkDestroyPipeline(state.device.logical, pipeline, null);
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipeline = VK_NULL_HANDLE;
        pipelineLayout = VK_NULL_HANDLE;
    }
}
