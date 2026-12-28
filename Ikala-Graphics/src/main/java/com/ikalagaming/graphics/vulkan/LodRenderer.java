package com.ikalagaming.graphics.vulkan;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK12.vkCmdDrawIndexedIndirectCount;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.ThreadStops;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.lod.ClusterBodies;
import com.ikalagaming.graphics.lod.ClusterFile;
import com.ikalagaming.graphics.lod.ClusterInfo;
import com.ikalagaming.graphics.lod.ClusterMeshes;
import com.ikalagaming.graphics.lod.CoverageBricks;
import com.ikalagaming.graphics.lod.CoverageShells;
import com.ikalagaming.graphics.lod.CoverageVolume;
import com.ikalagaming.graphics.lod.LiveLod;
import com.ikalagaming.graphics.lod.LodCut;
import com.ikalagaming.graphics.lod.LodDag;
import com.ikalagaming.graphics.lod.LodResidency;
import com.ikalagaming.graphics.lod.LodStore;
import com.ikalagaming.graphics.lod.LodVertex;
import com.ikalagaming.graphics.scene.Observer;
import com.ikalagaming.graphics.scene.debug.DebugVisualizers;
import com.ikalagaming.graphics.vulkan.stages.InstanceDrawUpdate;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.SortedSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Keeps level of detail worlds on the GPU and draws the cut the culling pass picks for them.
 *
 * <p>A world is a set of pieces, one per region cell of a live world ({@link LiveLod}) or one for a
 * whole DAG. Each piece's clusters live in their own geometry arena in the {@link LodVertex}
 * format, one mesh each, with an entry each in the cluster table that {@code lod_cull.comp} reads
 * (see {@link LodCullMath}). Changes come as batches, whose meshes are uploaded first; a batch is
 * applied in one frame once all of them are resident, so cells that replace each other never show
 * together or leave a gap.
 *
 * <p>Only what a cut near the observer can need is on the GPU. A world's clusters are kept in
 * streaming units, each the clusters one group consumes, and {@link LodResidency} decides a few
 * times a second which units are wanted, from a cut at half the threshold: those are uploaded,
 * parents first and nearest first within a budget, and the rest evicted after a delay. Every mesh
 * stays in memory on the CPU meanwhile. While a unit is missing, the cut draws the coarser clusters
 * it has, see {@link LodCullMath}.
 *
 * <p>Each frame the culling pass picks every world's cut, culls it against each view and writes
 * compacted draw commands and their counts, one list per view, which the scene and shadow stages
 * draw with one call each. Cells marked stale and sections marked hidden change the cut, see {@link
 * LodCullMath}.
 *
 * <p>Adding worlds, publishing batches and setting a world up are safe from any thread. Applying
 * batches, overrides, uploads and the frame's tables happen on the render thread.
 */
@Slf4j
public class LodRenderer {

    /** Corners in a triangle. */
    private static final int CORNERS = 3;

    /** Bytes in a mebibyte, for messages. */
    private static final long BYTES_PER_MIB = 1L << 20;

    /** The budget scale is kept in the residency numbers in thousandths. */
    private static final int SCALE_PER_UNIT = 1000;

    /** How many workers make streamed units' meshes. */
    private static final int STREAM_THREADS = 2;

    /** The most units whose meshes are being made at once, for each world. */
    private static final int MAX_FETCHING = 32;

    /** The workers that make streamed units' meshes, or null until needed. Render thread. */
    private ExecutorService streamer;

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Bytes in a draw command. */
    private static final int COMMAND_SIZE = InstanceDrawUpdate.DRAW_COMMAND_SIZE;

    /**
     * The draw lists, which are the same as the instance culling's up to the translucent one: the
     * early scene, the late scene, then one per shadow cascade.
     */
    public static final int LIST_COUNT = InstanceDrawUpdate.LIST_TRANSLUCENT;

    /**
     * Where each list's cut out share starts: clusters with {@link LodCullMath#FLAG_CUT_OUT} go to
     * their list plus this, to be drawn with an alpha test.
     */
    public static final int CUT_OUT_LISTS = LIST_COUNT;

    /**
     * Where each list's volume share starts: clusters with {@link LodCullMath#FLAG_VOLUME} go to
     * their list plus this, to be drawn by walking their bricks.
     */
    public static final int VOLUME_LISTS = 2 * LIST_COUNT;

    /** Every list, opaque, cut out, then volumes. */
    public static final int LIST_SLOTS = 3 * LIST_COUNT;

    /** The counter of clusters in the cut, after one count per list. */
    public static final int COUNTER_SELECTED = LIST_SLOTS;

    /** The counter of triangles in the cut. */
    public static final int COUNTER_TRIANGLES = COUNTER_SELECTED + 1;

    /** The counter of clusters in the cut outside the scene's frustum. */
    public static final int COUNTER_OUTSIDE = COUNTER_TRIANGLES + 1;

    /** The counter of clusters in the cut the occlusion test hid. */
    public static final int COUNTER_OCCLUDED = COUNTER_OUTSIDE + 1;

    /**
     * The first level counters: for each level up to {@link #LEVEL_COUNTERS}, the cut's clusters,
     * its triangles, and its triangles inside the scene's frustum.
     */
    public static final int COUNTER_LEVELS = COUNTER_OCCLUDED + 1;

    /** How many levels have counters; deeper ones count as the last. */
    public static final int LEVEL_COUNTERS = 32;

    /** Counters per level. */
    public static final int COUNTERS_PER_LEVEL = 3;

    /** How many counters there are. */
    public static final int COUNTER_COUNT = COUNTER_LEVELS + LEVEL_COUNTERS * COUNTERS_PER_LEVEL;

    /**
     * The size of the lists' layout, which the culling pass reads: how many commands each list may
     * hold, see {@link LodCullMath#listRoom}, then where each starts in the commands.
     */
    public static final int LIST_LAYOUT_BYTES = 2 * LIST_SLOTS * Integer.BYTES;

    /** How many words of coverage volume bricks the brick table starts with room for. */
    private static final int INITIAL_BRICK_WORDS = 4096;

    /** How many clusters the tables start with room for. */
    private static final int INITIAL_CLUSTERS = 1024;

    /** How many cells and words of sections the flag tables start with room for. */
    private static final int INITIAL_SLOTS = 64;

    /** Bytes in a history, cell flag or hidden word entry. */
    private static final int WORD_SIZE = Integer.BYTES;

    /** The most levels of cells an override marks stale above its section. */
    private static final int MAX_CELL_LEVELS = 32;

    /** The key of a lone DAG's one piece. */
    private static final LodStore.CellKey WHOLE = new LodStore.CellKey(-1, 0, 0, 0);

    /** Nanoseconds in a millisecond. */
    private static final double NANOS_PER_MILLI = 1e6;

    /** How often each world's residency is worked out again. */
    private static final long RESIDENCY_INTERVAL_NANOS = 100_000_000L;

    /**
     * The longest a newly added world or model waits for its first cut to be resident before it is
     * drawn anyway, coarse levels standing in for what hasn't loaded, as when its wanted units
     * don't fit the byte cap.
     */
    private static final long SETTLE_NANOS = 2_000_000_000L;

    /**
     * The clusters' geometry. -- GETTER -- The arena.
     *
     * @return The arena.
     */
    @Getter private final GeometryArena arena;

    /** The pages baked clusters' tiles are in, which load and unload with their units. */
    private final LodBakes bakes;

    /**
     * Each cluster's entry, see {@link LodCullMath}. -- GETTER -- The cluster table.
     *
     * @return The cluster table.
     */
    @Getter private final DeviceTable clusters;

    /**
     * Whether each cluster was visible last frame, written by the culling pass, indexed like the
     * cluster table. -- GETTER -- The visibility history.
     *
     * @return The history.
     */
    @Getter private final DeviceTable history;

    /**
     * Each cell slot's flags, {@link LodCullMath#FLAG_STALE}. -- GETTER -- The cell flags.
     *
     * @return The cell flags.
     */
    @Getter private final DeviceTable cellFlags;

    /**
     * One bit per section slot, set while the section draws itself. -- GETTER -- The hidden
     * sections.
     *
     * @return The hidden section set.
     */
    @Getter private final DeviceTable hiddenSections;

    /**
     * One bit per streaming unit slot, set while the unit's clusters may be drawn. -- GETTER -- The
     * shown units.
     *
     * @return The shown unit set.
     */
    @Getter private final DeviceTable shownUnits;

    /** Where what the clusters draw changed, for cached shadow maps. */
    private final ShadowInvalidation shadows;

    /** Where each piece's clusters are in the tables. Render thread. */
    private final RangeAllocator ranges = new RangeAllocator(INITIAL_CLUSTERS, Integer.MAX_VALUE);

    /** Ranges of removed pieces, freed next frame so no frame writes an entry twice. */
    private final List<int[]> freeNextFrame = new ArrayList<>();

    /** Cell slots, shared by every world. Render thread. */
    private final Slots cellSlots = new Slots();

    /** Section slots, shared by every world. Render thread. */
    private final Slots sectionSlots = new Slots();

    /** World slots. Guarded by {@link #lock}. */
    private final Slots worldSlots = new Slots();

    /** Streaming unit slots, shared by every world. Render thread. */
    private final Slots unitSlots = new Slots();

    /** How many draw commands each list has room for, see {@link LodCullMath#listRoom}. */
    private final int[] listRooms = new int[LIST_SLOTS];

    /** When this frame's mesh registration stops, see {@link #REGISTER_NANOS_PER_FRAME}. */
    private long registerUntil;

    /**
     * Whether each material index cuts holes, as looked up this frame: {@link #MATERIAL_UNKNOWN},
     * {@link #MATERIAL_CUT_OUT} or {@link #MATERIAL_SOLID}. Render thread.
     */
    private byte[] cutOutMaterials = new byte[0];

    /** The shown unit words as uploaded. Render thread. */
    private int[] unitWords = new int[INITIAL_SLOTS];

    /** Shown unit words that changed since the last upload. Render thread. */
    private final BitSet dirtyUnitWords = new BitSet();

    /** The cell flags as uploaded. Render thread. */
    private int[] flags = new int[INITIAL_SLOTS];

    /** The hidden section words as uploaded. Render thread. */
    private int[] hiddenWords = new int[INITIAL_SLOTS];

    /** Cell slots whose flags changed since the last upload. Render thread. */
    private final BitSet dirtyFlags = new BitSet();

    /** Hidden words that changed since the last upload. Render thread. */
    private final BitSet dirtyWords = new BitSet();

    /** Cluster entries changed this frame, uploaded by {@link #record}. Render thread. */
    private DeviceTable.Entries clusterEntries =
            new DeviceTable.Entries(LodCullMath.CLUSTER_ENTRY_SIZE);

    /** History entries cleared this frame. Render thread. */
    private DeviceTable.Entries historyEntries = new DeviceTable.Entries(WORD_SIZE);

    /** Cell flag words changed this frame, filled by {@link #record}. Render thread. */
    private DeviceTable.Entries flagEntries = new DeviceTable.Entries(WORD_SIZE);

    /** Hidden section words changed this frame, filled by {@link #record}. Render thread. */
    private DeviceTable.Entries wordEntries = new DeviceTable.Entries(WORD_SIZE);

    /** Shown unit words changed this frame, filled by {@link #record}. Render thread. */
    private DeviceTable.Entries unitEntries = new DeviceTable.Entries(WORD_SIZE);

    /** Guards the worlds. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The worlds by id, in the order they were added. */
    private final Map<Long, World> worlds = new LinkedHashMap<>();

    /** Removed worlds whose pieces are taken out on the render thread. */
    private final Queue<World> removedWorlds = new ConcurrentLinkedQueue<>();

    /** The next world's or instance's id. */
    private long nextId = 1;

    /** Instances of models by id, in the order they were placed. Guarded by {@link #lock}. */
    private final Map<Long, Instance> instances = new LinkedHashMap<>();

    /** Removed instances whose pairs are taken out on the render thread. */
    private final Queue<Instance> removedInstances = new ConcurrentLinkedQueue<>();

    /** Where each instance's pairs are in the pair table. Render thread. */
    private final RangeAllocator pairRanges = new RangeAllocator(INITIAL_SLOTS, Integer.MAX_VALUE);

    /** Pair ranges of removed instances, freed next frame so no frame writes an entry twice. */
    private final List<int[]> freePairsNextFrame = new ArrayList<>();

    /**
     * Each instance's pairs, a pair per cluster of its model, see {@link LodCullMath}. -- GETTER --
     * The pair table.
     *
     * @return The pair table.
     */
    @Getter private final DeviceTable pairs;

    /**
     * The coverage volumes' bricks, see {@link CoverageBricks}, word by word, each volume's
     * together. -- GETTER -- The brick table.
     *
     * @return The table.
     */
    @Getter private final DeviceTable bricks;

    /** Brick table entries changed this frame. */
    private DeviceTable.Entries brickEntries = new DeviceTable.Entries(CoverageBricks.WORD_BYTES);

    /** The brick table's words, a range for each registered volume. */
    private final RangeAllocator brickWords =
            new RangeAllocator(INITIAL_BRICK_WORDS, Integer.MAX_VALUE);

    /** Where each registered volume mesh's words start and how many, given back with it. */
    private final Map<MeshHandle, int[]> brickRangeOf = new IdentityHashMap<>();

    /** Pair entries changed this frame, uploaded by {@link #record}. Render thread. */
    private DeviceTable.Entries pairEntries = new DeviceTable.Entries(LodCullMath.PAIR_ENTRY_SIZE);

    /**
     * What the culling pass did, the last time its counts were read. -- GETTER -- Recent counts.
     *
     * @return The counts.
     */
    @Getter private volatile Stats stats = Stats.NONE;

    /**
     * What the culling pass did in a frame, over every world.
     *
     * @param selectedClusters Clusters in the cut.
     * @param selectedTriangles Triangles in the cut.
     * @param outside Clusters in the cut outside the scene's frustum.
     * @param occluded Clusters in the cut the occlusion test hid.
     * @param early Clusters the scene drew before the depth pyramid.
     * @param late Clusters the scene drew after it.
     * @param levelClusters Clusters in the cut at each level, the last counting any deeper.
     * @param levelTriangles Triangles in the cut at each level.
     * @param levelInView Triangles in the cut inside the scene's frustum at each level.
     */
    public record Stats(
            int selectedClusters,
            int selectedTriangles,
            int outside,
            int occluded,
            int early,
            int late,
            int @NonNull [] levelClusters,
            int @NonNull [] levelTriangles,
            int @NonNull [] levelInView) {
        /** Nothing culled yet. */
        public static final Stats NONE =
                new Stats(0, 0, 0, 0, 0, 0, new int[0], new int[0], new int[0]);
    }

    /** How many frames apart new stats are made at most, about a tenth of a second. */
    private static final int STATS_FRAMES = 16;

    /** Frames since stats were last made. Render thread. */
    private int framesSinceStats;

    /**
     * Whether stats hold the counts read back, so they needn't be made again.
     *
     * @param stats The stats.
     * @param counts The counters.
     * @return True if every count is the same.
     */
    private static boolean sameStats(@NonNull Stats stats, @NonNull IntBuffer counts) {
        if (stats.selectedClusters() != counts.get(COUNTER_SELECTED)
                || stats.selectedTriangles() != counts.get(COUNTER_TRIANGLES)
                || stats.outside() != counts.get(COUNTER_OUTSIDE)
                || stats.occluded() != counts.get(COUNTER_OCCLUDED)
                || stats.early()
                        != counts.get(InstanceDrawUpdate.LIST_SCENE_EARLY)
                                + counts.get(CUT_OUT_LISTS + InstanceDrawUpdate.LIST_SCENE_EARLY)
                || stats.late()
                        != counts.get(InstanceDrawUpdate.LIST_SCENE_LATE)
                                + counts.get(CUT_OUT_LISTS + InstanceDrawUpdate.LIST_SCENE_LATE)) {
            return false;
        }
        int levels = 0;
        for (int level = 0; level < LEVEL_COUNTERS; ++level) {
            if (counts.get(COUNTER_LEVELS + level * COUNTERS_PER_LEVEL) != 0) {
                levels = level + 1;
            }
        }
        return sameLevels(stats.levelClusters(), counts, 0, levels)
                && sameLevels(stats.levelTriangles(), counts, 1, levels)
                && sameLevels(stats.levelInView(), counts, 2, levels);
    }

    /**
     * Whether one of the stats' per level counts holds the counters read back.
     *
     * @param kept The stats' counts.
     * @param counts The counters.
     * @param which Which count of each level.
     * @param levels How many levels have counts.
     * @return True if they are the same.
     */
    private static boolean sameLevels(
            int @NonNull [] kept, @NonNull IntBuffer counts, int which, int levels) {
        if (kept.length != levels) {
            return false;
        }
        for (int level = 0; level < levels; ++level) {
            if (kept[level] != counts.get(COUNTER_LEVELS + level * COUNTERS_PER_LEVEL + which)) {
                return false;
            }
        }
        return true;
    }

    /**
     * One of each level's counters, up to the deepest level counted.
     *
     * @param counts The counters.
     * @param which Which of a level's counters: clusters, triangles, or triangles in view.
     * @return Each level's count.
     */
    private static int[] levelCounts(@NonNull IntBuffer counts, int which) {
        int levels = 0;
        for (int level = 0; level < LEVEL_COUNTERS; ++level) {
            if (counts.get(COUNTER_LEVELS + level * COUNTERS_PER_LEVEL) != 0) {
                levels = level + 1;
            }
        }
        final int[] out = new int[levels];
        for (int level = 0; level < levels; ++level) {
            out[level] = counts.get(COUNTER_LEVELS + level * COUNTERS_PER_LEVEL + which);
        }
        return out;
    }

    /**
     * How a live world is keeping up.
     *
     * @param pieces Cells on the GPU.
     * @param pendingBatches Batches waiting for their meshes to upload.
     * @param batches Batches applied so far.
     * @param staleCells Cells marked stale by the last batch or by overrides.
     * @param hiddenSections Sections drawing themselves instead of their leaves.
     * @param lastBuildMillis How long the last applied batch took to build.
     * @param lastLatencyMillis From the oldest change in the last applied batch to applying it.
     * @param units Its streaming units.
     * @param shownUnits Units whose clusters may be drawn.
     * @param loadedBytes Mesh bytes on the GPU.
     * @param wantedBytes Mesh bytes of the units the observer wants.
     * @param totalBytes Mesh bytes of every unit; the store keeps their triangles in its cache.
     * @param loads Units loaded so far.
     * @param evictions Units evicted so far.
     * @param budgetScale How many times the error threshold the GPU budget made the cut where it
     *     had to, 1 where everything wanted fit (see {@link LodResidency#budgetScale()}).
     */
    public record LiveStats(
            int pieces,
            int pendingBatches,
            long batches,
            int staleCells,
            int hiddenSections,
            double lastBuildMillis,
            double lastLatencyMillis,
            int units,
            int shownUnits,
            long loadedBytes,
            long wantedBytes,
            long totalBytes,
            long loads,
            long evictions,
            double budgetScale) {}

    /** Small integers handed out and taken back, lowest free first. */
    private static final class Slots {
        /** Slots given back. */
        private final ArrayDeque<Integer> free = new ArrayDeque<>();

        /** The next slot never handed out. */
        private int next;

        /**
         * Hand out a slot.
         *
         * @return The slot.
         */
        int take() {
            final Integer reused = free.poll();
            return reused != null ? reused : next++;
        }

        /**
         * Take a slot back.
         *
         * @param slot The slot.
         */
        void give(int slot) {
            free.add(slot);
        }

        /**
         * One past the highest slot ever handed out.
         *
         * @return The bound.
         */
        int bound() {
            return next;
        }
    }

    /** One cell of a world: its clusters, in the tables, with whichever meshes are on the GPU. */
    private static final class Piece {
        /** Its cell. */
        final LodStore.CellKey key;

        /** How many of its cell's first clusters aren't its own. */
        final int inputs;

        /**
         * Where its clusters start in the tables, or -1 until it is placed: a piece is made ahead,
         * while its batch uploads.
         */
        int first = -1;

        /** Its clusters, with what each gives way to; tops are updated as parents are rebuilt. */
        final LodStore.PieceCluster[] clusters;

        /**
         * How many triangles each cluster's mesh has, which may be fewer than the cluster's where
         * some collapse on the vertex grid. The meshes themselves aren't kept: one streamed out is
         * made again from its cluster when it comes back.
         */
        final int[] meshTriangles;

        /** How many vertices each cluster's mesh has. */
        final int[] meshVertices;

        /** Each cluster's volume's shell, kept on the CPU with its mesh, or null where none. */
        final List<CoverageShells.Shell> shells;

        /** Each cluster's mesh on the GPU, or null while it isn't or it has no triangles. */
        final MeshHandle[] meshes;

        /** Each cluster's section, or null above the leaves. */
        final LodStore.SectionPos[] sections;

        /**
         * Keep a piece, not yet placed.
         *
         * @param added The piece as built.
         * @param meshes Its meshes on the GPU so far, filled in as they are registered.
         */
        Piece(LiveLod.@NonNull Piece added, @NonNull MeshHandle[] meshes) {
            this.key = added.key();
            this.inputs = added.inputs();
            this.clusters = added.clusters().toArray(new LodStore.PieceCluster[0]);
            this.meshTriangles = new int[clusters.length];
            this.meshVertices = new int[clusters.length];
            for (int i = 0; i < clusters.length; ++i) {
                meshTriangles[i] = added.meshes().get(i).triangleCount();
                meshVertices[i] = added.meshes().get(i).vertexCount();
            }
            this.shells = added.shells();
            this.meshes = meshes;
            this.sections = new LodStore.SectionPos[clusters.length];
            for (int i = 0; i < clusters.length; ++i) {
                sections[i] = clusters[i].section();
            }
        }
    }

    /**
     * A streaming unit's key: the group that consumes it, by its cell and its id there, or the root
     * unit.
     *
     * @param cell The group's cell, or null for the root unit.
     * @param group The group's id in its cell, or -1 for the root unit.
     */
    private record UnitKey(LodStore.CellKey cell, int group) {
        /** The root unit, of the clusters nothing consumes. */
        static final UnitKey ROOT = new UnitKey(null, -1);

        @Override
        public int hashCode() {
            return cell == null
                    ? group
                    : LodStore.hashOf(cell.hashCode(), cell.level(), group, cell.x());
        }

        // Written out: a record's own equals goes through method handles, and wasn't inlined
        // here, where applying a batch looks up three keys for every cluster
        @Override
        public boolean equals(Object o) {
            return o instanceof UnitKey other
                    && group == other.group
                    && Objects.equals(cell, other.cell);
        }
    }

    /**
     * One cluster of a unit.
     *
     * @param piece Its piece.
     * @param index Its index there.
     */
    private record Member(@NonNull Piece piece, int index) {}

    /**
     * What a streaming unit is made of, kept as pieces come and go so the units needn't be worked
     * out again from every cluster after each batch. Render thread.
     */
    private static final class UnitState {
        /** Its key. */
        final UnitKey key;

        /** Its index, kept while it lasts so a rebuild only works out changed units again. */
        final int index;

        /** The bound of the group that consumes its clusters. */
        final double[] bound;

        /** That group's error. */
        final double error;

        /** Its clusters. */
        final Set<Member> members = new LinkedHashSet<>();

        /** Its clusters' mesh bytes. */
        long bytes;

        /** Whether its clusters or parents changed since the last rebuild. */
        boolean dirty = true;

        /**
         * A unit state.
         *
         * @param key Its key.
         * @param index Its index.
         * @param bound The consuming group's bound.
         * @param error The consuming group's error.
         */
        UnitState(@NonNull UnitKey key, int index, double @NonNull [] bound, double error) {
            this.key = key;
            this.index = index;
            this.bound = bound;
            this.error = error;
        }
    }

    /** A batch whose meshes are being registered and uploaded. Render thread. */
    private static final class Uploading {
        /** The batch, merged from every batch waiting when it was taken. */
        final LiveLod.Batch batch;

        /** Each added piece's meshes, null where a cluster has no triangles or isn't yet in. */
        final MeshHandle[][] meshes;

        /** The piece whose meshes are registered next. */
        int piece;

        /** The cluster of that piece registered next. */
        int cluster;

        /** The piece {@link #isResident(Uploading)} looks at next. */
        int residentPiece;

        /** The cluster of that piece it looks at next. */
        int residentCluster;

        /**
         * Each added piece, made while the batch uploads so the frame that applies it needn't, or
         * null until it is. See {@link #prepare}.
         */
        final Piece[] prepared;

        /**
         * Each added piece's table entries but for their meshes and slots, written while the batch
         * uploads, see {@link LodCullMath#putClusterShape}; null until they are.
         */
        final ByteBuffer[] staged;

        /** The piece prepared next. */
        int preparing;

        /**
         * Start uploading a batch.
         *
         * @param batch The batch.
         */
        Uploading(LiveLod.@NonNull Batch batch) {
            this.batch = batch;
            meshes = new MeshHandle[batch.added().size()][];
            for (int p = 0; p < meshes.length; ++p) {
                meshes[p] = new MeshHandle[batch.added().get(p).meshes().size()];
            }
            prepared = new Piece[meshes.length];
            staged = new ByteBuffer[meshes.length];
        }

        /**
         * Whether every mesh has been registered.
         *
         * @return True once they all have.
         */
        boolean registered() {
            return piece >= meshes.length;
        }
    }

    /**
     * The most mesh bytes registered for level of detail in a frame, so a big batch is staged a
     * part at a time instead of overflowing the staging ring.
     */
    private static final long REGISTER_BYTES_PER_FRAME = 8L * 1024 * 1024;

    /**
     * The most time spent registering level of detail meshes in a frame, over every world. Each
     * mesh costs a few microseconds whatever its size, so a burst of small ones, as when the camera
     * jumps, would otherwise take several milliseconds a frame for many frames. Each world still
     * registers at least one mesh a frame.
     */
    private static final long REGISTER_NANOS_PER_FRAME = 2_000_000L;

    /**
     * How long each frame a world prepares the batch it uploads, see {@link #prepare}: a batch
     * applied in one frame touches thousands of clusters, and most of the work for each needs
     * nothing the frame changes.
     */
    private static final long PREPARE_NANOS_PER_FRAME = 1_000_000L;

    /**
     * The most time spent releasing evicted clusters' meshes in a frame, in each world. The units
     * are hidden at once; their meshes go over the next frames.
     */
    private static final long EVICT_NANOS_PER_FRAME = 1_000_000L;

    /** A material not looked up yet this frame. */
    private static final byte MATERIAL_UNKNOWN = 0;

    /** A material with holes cut out by its texture. */
    private static final byte MATERIAL_CUT_OUT = 1;

    /** A material without holes. */
    private static final byte MATERIAL_SOLID = 2;

    /** One world. */
    private static final class World {
        /** Its id. */
        final long id;

        /** The plugin that owns it. */
        final String owner;

        /** Its baked clusters, or null if it has none. */
        final LodBakes.Plan bakes;

        /** Where its positions are measured from, in the world. */
        final double[] origin;

        /** Its slot in the world table. */
        final int slot;

        /** The level 0 cell a section is in, or null for a lone DAG. */
        final Function<LodStore.SectionPos, LodStore.CellKey> cellOf;

        /** Batches published and not yet taken, in order. */
        final Queue<LiveLod.Batch> incoming = new ConcurrentLinkedQueue<>();

        /** The batch being uploaded, or null. Render thread. */
        Uploading uploading;

        /** Whether a batch is being uploaded, for other threads. */
        volatile boolean busy;

        /** Its pieces by cell. Render thread. */
        final Map<LodStore.CellKey, Piece> pieces = new HashMap<>();

        /** Each cell's slot, while it has a piece. Render thread. */
        final Map<LodStore.CellKey, Integer> cells = new HashMap<>();

        /** Each section's slot and how many clusters use it. Render thread. */
        final Map<LodStore.SectionPos, int[]> sections = new HashMap<>();

        /** Cells the last batch left stale. Render thread. */
        Set<LodStore.CellKey> batchStale = Set.of();

        /** Sections drawing themselves, from the overrides. Render thread. */
        Set<LodStore.SectionPos> hidden = Set.of();

        /** Cells stale because of the overrides. Render thread. */
        Set<LodStore.CellKey> overrideStale = Set.of();

        /** The newest generation of each section the pieces show. Render thread. */
        final Map<LodStore.SectionPos, Long> covered = new HashMap<>();

        /**
         * The sections whose generation in {@link #covered} changed since the section manager last
         * took them. Render thread.
         */
        final List<LodStore.SectionPos> coveredChanges = new ArrayList<>();

        /** Whether it is drawn. */
        volatile boolean visible = true;

        /** The view it is drawn in, 0 for the world or a preview's view ID. */
        volatile int viewID;

        /** The most error a drawn cluster may have, in pixels. */
        volatile double thresholdPixels;

        /** Whether it has any pieces, for other threads. */
        volatile boolean shown;

        /**
         * Whether it has been drawn yet: not before its first cut is resident, so a camera near it
         * never sees only its coarsest levels while the rest streams in, see {@link #SETTLE_NANOS}.
         */
        volatile boolean settled;

        /** When it first wanted any units, from {@link System#nanoTime()}, or 0 until it has. */
        long firstWanted;

        /** How many pieces it has, for other threads. */
        volatile int pieceCount;

        /** Batches applied. */
        volatile long batches;

        /** How long the last applied batch took to build. */
        volatile double lastBuildMillis;

        /** From the oldest change in the last applied batch to applying it. */
        volatile double lastLatencyMillis;

        /** Stale cells, last counted. */
        volatile int staleCount;

        /** Hidden sections, last counted. */
        volatile int hiddenCount;

        /** Which units are on the GPU, or null before the first batch. Render thread. */
        LodResidency residency;

        /** Each unit's makeup, by key, in a stable order. Render thread. */
        final Map<UnitKey, UnitState> unitStates = new LinkedHashMap<>();

        /**
         * For each unit key, the units of the clusters its group produced, counted: its parents.
         * Render thread.
         */
        final Map<UnitKey, Map<UnitKey, Integer>> unitParents = new HashMap<>();

        /** Each unit by its index, null where an index is free. Render thread. */
        final List<UnitState> unitByIndex = new ArrayList<>();

        /** Unit indices free to reuse. Render thread. */
        final ArrayDeque<Integer> freeUnitIndices = new ArrayDeque<>();

        /** Each unit as the last rebuild gave it to residency, by index. Render thread. */
        LodResidency.Unit[] units = new LodResidency.Unit[0];

        /** Each unit's slot, by unit index. Render thread. */
        int[] unitSlotOf = new int[0];

        /**
         * Keys whose slots may have no unit any more, given back at the next rebuild if so. Render
         * thread.
         */
        final Set<UnitKey> slotChecks = new HashSet<>();

        /** Each unit key's slot. Render thread. */
        final Map<UnitKey, Integer> unitSlotByKey = new HashMap<>();

        /** Units to load, most needed first. Render thread. */
        final ArrayDeque<Integer> loadQueue = new ArrayDeque<>();

        /** Units whose meshes are registered, waiting for them to be uploaded. Render thread. */
        final Set<Integer> uploadingUnits = new LinkedHashSet<>();

        /** Whether a unit joined {@link #uploadingUnits} since they were last looked at. */
        boolean uploadingJoined;

        /** The registry's resident marks when the uploading units were last looked at. */
        long lookedResident = -1;

        /** The bakes' baked marks when the uploading units were last looked at. */
        long lookedBaked = -1;

        /**
         * Whether the geometry arena or brick table had no room for a mesh, so no more are asked
         * for until a unit is evicted. Render thread.
         */
        boolean full;

        /** Whether the last residency update cut coarser for the budget. Render thread. */
        boolean overBudget;

        /**
         * Bytes of meshes first uploads registered, which stop at the budget, leaving the rest to
         * streaming by need. Render thread.
         */
        long firstBytes;

        /** Units whose meshes a worker is making. Render thread. */
        final Set<Integer> fetchingUnits = new HashSet<>();

        /**
         * Clusters of evicted units whose meshes are still to be released, a few milliseconds'
         * worth a frame: evicting thousands at once took 50 ms of one frame. Render thread.
         */
        final ArrayDeque<Member> evicting = new ArrayDeque<>();

        /** Meshes workers have made, for the render thread to register. */
        final Queue<Fetched> fetched = new ConcurrentLinkedQueue<>();

        /**
         * Bumped whenever the units are worked out again, so meshes made for the old ones are
         * dropped. Render thread.
         */
        int streamGeneration;

        /**
         * Whether a unit was made, emptied or changed since the units were last worked out. Many
         * batches change none, only covering sections, and working out every unit again for them
         * took milliseconds and dropped the meshes on their way. Render thread.
         */
        boolean unitsChanged;

        /** When residency was last worked out. Render thread. */
        long lastResidency;

        /** The observer, from its origin, as of the last frame. Render thread. */
        double[] eye = new double[3];

        /**
         * Where the observers residency works from are, from its origin: the observer, or for a
         * model the observer as each of its shown instances sees it. Render thread.
         */
        double[][] eyes = {eye};

        /** How many clusters it has if it is a model, which only its instances draw; else -1. */
        volatile int modelClusters = -1;

        /** A model's sphere around everything it draws, from its origin, or null. */
        volatile double[] modelBound;

        /** Pixels per unit at distance 1, as of the last frame. Render thread. */
        double pixelsPerUnit;

        /** Residency numbers, for other threads. */
        volatile long[] residencyNumbers = new long[6];

        /** Units loaded so far. */
        volatile long loads;

        /** Units evicted so far. */
        volatile long evictions;

        /**
         * Keep a world.
         *
         * @param id Its id.
         * @param owner The owner.
         * @param bakes Its baked clusters, or null.
         * @param origin The origin.
         * @param slot Its slot.
         * @param cellOf The level 0 cell a section is in, or null.
         * @param thresholdPixels Its error threshold.
         */
        World(
                long id,
                String owner,
                LodBakes.Plan bakes,
                double[] origin,
                int slot,
                Function<LodStore.SectionPos, LodStore.CellKey> cellOf,
                double thresholdPixels) {
            this.id = id;
            this.owner = owner;
            this.bakes = bakes;
            this.origin = origin;
            this.slot = slot;
            this.cellOf = cellOf;
            this.thresholdPixels = thresholdPixels;
        }
    }

    /**
     * Set up the renderer.
     *
     * @param state The Vulkan state.
     */
    public LodRenderer(@NonNull VulkanState state) {
        bakes = state.lodBakes;
        arena = new GeometryArena(state, LodVertex.SIZE);
        clusters =
                new DeviceTable(
                        state, "lod cluster", LodCullMath.CLUSTER_ENTRY_SIZE, INITIAL_CLUSTERS);
        history = new DeviceTable(state, "lod history", WORD_SIZE, INITIAL_CLUSTERS);
        cellFlags = new DeviceTable(state, "lod cell flags", WORD_SIZE, INITIAL_SLOTS);
        hiddenSections = new DeviceTable(state, "lod hidden sections", WORD_SIZE, INITIAL_SLOTS);
        shownUnits = new DeviceTable(state, "lod shown units", WORD_SIZE, INITIAL_SLOTS);
        pairs = new DeviceTable(state, "lod pairs", LodCullMath.PAIR_ENTRY_SIZE, INITIAL_SLOTS);
        bricks =
                new DeviceTable(
                        state, "lod volume bricks", CoverageBricks.WORD_BYTES, INITIAL_BRICK_WORDS);
        shadows =
                state.shadowInvalidation != null
                        ? state.shadowInvalidation
                        : new ShadowInvalidation();
    }

    /**
     * Add a whole DAG as a world, uploading every cluster. Safe from any thread.
     *
     * @param state The Vulkan state.
     * @param owner The key of the plugin that owns it.
     * @param dag The world.
     * @param meshes Each cluster's mesh, by cluster id.
     * @param thresholdPixels The most error a drawn cluster may have, in pixels.
     * @param bakes Its baked clusters, whose tiles load with them, or null if it has none.
     * @return The world's id.
     */
    public long add(
            @NonNull VulkanState state,
            @NonNull String owner,
            @NonNull LodDag dag,
            @NonNull List<ClusterMeshes.Mesh> meshes,
            double thresholdPixels,
            LodBakes.Plan bakes) {
        return addDag(state, owner, dag, meshes, thresholdPixels, bakes, false);
    }

    /**
     * Add a whole DAG as a model, which draws nothing itself: its instances, from {@link #place},
     * each draw their own cut of its clusters, which are on the GPU once for all of them. Safe from
     * any thread.
     *
     * @param state The Vulkan state.
     * @param owner The key of the plugin that owns it.
     * @param dag The model.
     * @param meshes Each cluster's mesh, by cluster id.
     * @param thresholdPixels The most error a drawn cluster may have, in pixels.
     * @param bakes Its baked clusters, naming materials, or null.
     * @return The model's id.
     * @throws IllegalArgumentException If it has more clusters than an instanced draw can name.
     */
    public long addModel(
            @NonNull VulkanState state,
            @NonNull String owner,
            @NonNull LodDag dag,
            @NonNull List<ClusterMeshes.Mesh> meshes,
            double thresholdPixels,
            LodBakes.Plan bakes) {
        if (dag.clusters().size() > LodCullMath.MAX_MODEL_CLUSTERS) {
            throw new IllegalArgumentException(
                    "A model can have at most "
                            + LodCullMath.MAX_MODEL_CLUSTERS
                            + " clusters, not "
                            + dag.clusters().size());
        }
        return addDag(state, owner, dag, meshes, thresholdPixels, bakes, true);
    }

    /**
     * Add a whole DAG as a world or a model.
     *
     * @param state The Vulkan state.
     * @param owner The key of the plugin that owns it.
     * @param dag The DAG.
     * @param meshes Each cluster's mesh, by cluster id.
     * @param thresholdPixels The most error a drawn cluster may have, in pixels.
     * @param bakes Its baked clusters, or null.
     * @param model Whether it is a model, drawn only by its instances.
     * @return Its id.
     */
    private long addDag(
            @NonNull VulkanState state,
            @NonNull String owner,
            @NonNull LodDag dag,
            @NonNull List<ClusterMeshes.Mesh> meshes,
            double thresholdPixels,
            LodBakes.Plan bakes,
            boolean model) {
        final long id = newWorld(owner, dag.getOrigin(), null, thresholdPixels, bakes);
        if (model) {
            final World world = world(id);
            world.visible = false;
            world.modelBound = rootBound(dag);
            world.modelClusters = dag.clusters().size();
        }
        final List<LodStore.PieceCluster> clusterList = new ArrayList<>(meshes.size());
        // Shells are built here, on the caller's thread, not when their meshes register
        final List<CoverageShells.Shell> shells = new ArrayList<>(meshes.size());
        for (int i = 0; i < meshes.size(); ++i) {
            final CoverageVolume volume = dag.volumeOf(i);
            shells.add(volume == null ? null : CoverageShells.of(volume, model));
            final boolean consumed = dag.consumer(i) >= 0;
            clusterList.add(
                    new LodStore.PieceCluster(
                            i,
                            ClusterInfo.of(dag.clusters().get(i)),
                            dag.clusters().get(i),
                            dag.parentError(i),
                            dag.parentBound(i),
                            consumed ? WHOLE : null,
                            dag.consumer(i),
                            null,
                            dag.volumeOf(i),
                            null));
        }
        publish(
                state,
                id,
                new LiveLod.Batch(
                        List.of(new LiveLod.Piece(WHOLE, 0, clusterList, meshes, shells)),
                        List.of(),
                        List.of(),
                        Collections.emptySortedSet(),
                        Map.of(),
                        0,
                        System.nanoTime()));
        return id;
    }

    /**
     * A sphere around a DAG's roots, which cover everything it draws.
     *
     * @param dag The DAG.
     * @return The sphere, x, y, z from its origin, radius.
     */
    private static double[] rootBound(@NonNull LodDag dag) {
        final double[] center = new double[AXES];
        int roots = 0;
        for (LodDag.Cluster cluster : dag.clusters()) {
            if (dag.consumer(cluster.id()) < 0) {
                for (int axis = 0; axis < AXES; ++axis) {
                    center[axis] += cluster.tight()[axis];
                }
                ++roots;
            }
        }
        for (int axis = 0; axis < AXES; ++axis) {
            center[axis] /= Math.max(1, roots);
        }
        double radius = 0;
        for (LodDag.Cluster cluster : dag.clusters()) {
            if (dag.consumer(cluster.id()) < 0) {
                final double[] tight = cluster.tight();
                double sum = 0;
                for (int axis = 0; axis < AXES; ++axis) {
                    final double d = tight[axis] - center[axis];
                    sum += d * d;
                }
                radius = Math.max(radius, Math.sqrt(sum) + tight[AXES]);
            }
        }
        return new double[] {center[0], center[1], center[2], radius};
    }

    /**
     * Where an instance puts its model: the model's frame turned, scaled and moved.
     *
     * @param position Where the model's frame goes, in the world.
     * @param rotation Its turn.
     * @param scale Its scale.
     */
    private record Placement(
            double @NonNull [] position, @NonNull Quaterniond rotation, double scale) {}

    /** One instance of a model. */
    private static final class Instance {
        /** Its id. */
        final long id;

        /** The plugin that owns it. */
        final String owner;

        /** Its model. */
        final World model;

        /** Its world slot, whose world table entry is its own. */
        final int slot;

        /** Where it is. */
        volatile Placement placement;

        /** Material indices it draws with others, each a pair: what it replaces, and with what. */
        volatile int[][] remaps = new int[0][];

        /** Whether it is drawn. */
        volatile boolean visible = true;

        /** Where its pairs start, or -1 until it has them. Render thread. */
        int firstPair = -1;

        /** Where cached shadows last saw it, or null. Render thread. */
        Placement shadowed;

        /**
         * Keep an instance.
         *
         * @param id Its id.
         * @param owner Its owner.
         * @param model Its model.
         * @param slot Its world slot.
         * @param placement Where it is.
         */
        Instance(long id, String owner, World model, int slot, Placement placement) {
            this.id = id;
            this.owner = owner;
            this.model = model;
            this.slot = slot;
            this.placement = placement;
        }
    }

    /**
     * Place an instance of a model. Safe from any thread.
     *
     * @param owner The key of the plugin that owns it.
     * @param model The model's id, from {@link #addModel}.
     * @param position Where the model's frame goes, in the world.
     * @param rotation Its turn.
     * @param scale Its scale.
     * @return The instance's id.
     * @throws IllegalArgumentException If there is no such model.
     * @throws IllegalStateException If there are too many worlds and instances.
     */
    public long place(
            @NonNull String owner,
            long model,
            double @NonNull [] position,
            @NonNull Quaterniondc rotation,
            double scale) {
        lock.lock();
        try {
            final World world = worlds.get(model);
            if (world == null || world.modelClusters < 0) {
                throw new IllegalArgumentException("There is no model " + model);
            }
            final int slot = worldSlots.take();
            if (slot >= LodCullMath.MAX_INSTANCE_SLOTS) {
                worldSlots.give(slot);
                throw new IllegalStateException("Out of level of detail instance slots");
            }
            final long id = nextId++;
            instanceSnapshot = null;
            instances.put(
                    id,
                    new Instance(
                            id,
                            owner,
                            world,
                            slot,
                            new Placement(position.clone(), new Quaterniond(rotation), scale)));
            return id;
        } finally {
            lock.unlock();
        }
    }

    /**
     * An instance by id.
     *
     * @param id The instance.
     * @return It, or null if there is no such instance.
     */
    private Instance instance(long id) {
        lock.lock();
        try {
            return instances.get(id);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Move an instance. Safe from any thread.
     *
     * @param id The instance.
     * @param position Where the model's frame goes, in the world.
     * @param rotation Its turn.
     * @param scale Its scale.
     */
    public void move(
            long id, double @NonNull [] position, @NonNull Quaterniondc rotation, double scale) {
        final Instance instance = instance(id);
        if (instance != null) {
            instance.placement = new Placement(position.clone(), new Quaterniond(rotation), scale);
        }
    }

    /**
     * Draw one of an instance's model's materials with another. Safe from any thread.
     *
     * @param id The instance.
     * @param from The model's material index to replace.
     * @param to The index to draw it with, or -1 to draw it as the model does again.
     * @throws IllegalStateException If the instance would replace too many materials.
     */
    public void setInstanceMaterial(long id, int from, int to) {
        final Instance instance = instance(id);
        if (instance == null) {
            return;
        }
        final List<int[]> kept = new ArrayList<>();
        for (int[] remap : instance.remaps) {
            if (remap[0] != from) {
                kept.add(remap);
            }
        }
        if (to >= 0) {
            kept.add(new int[] {from, to});
        }
        if (kept.size() > LodCullMath.MAX_REMAPS) {
            throw new IllegalStateException(
                    "An instance can replace at most " + LodCullMath.MAX_REMAPS + " materials");
        }
        instance.remaps = kept.toArray(new int[0][]);
    }

    /**
     * Show or hide an instance. Safe from any thread.
     *
     * @param id The instance.
     * @param visible Whether it is drawn.
     */
    public void setInstanceVisible(long id, boolean visible) {
        final Instance instance = instance(id);
        if (instance != null) {
            instance.visible = visible;
        }
    }

    /**
     * Remove an instance. Safe from any thread.
     *
     * @param id The instance.
     * @param owner The plugin asking, which must own it.
     * @return True if it was removed.
     */
    public boolean removeInstance(long id, @NonNull String owner) {
        lock.lock();
        try {
            final Instance instance = instances.get(id);
            if (instance == null || !instance.owner.equals(owner)) {
                return false;
            }
            instances.remove(id);
            instanceSnapshot = null;
            removedInstances.add(instance);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Take out the instances of models that are gone. Lock held.
     *
     * @param model Whether an instance's model is going.
     */
    private void removeInstancesOf(@NonNull java.util.function.Predicate<World> model) {
        final Iterator<Instance> it = instances.values().iterator();
        while (it.hasNext()) {
            final Instance instance = it.next();
            if (model.test(instance.model)) {
                removedInstances.add(instance);
                it.remove();
                instanceSnapshot = null;
            }
        }
    }

    /**
     * The instances, copied after they last changed. Not to be changed.
     *
     * @return The instances.
     */
    private List<Instance> snapshotInstances() {
        lock.lock();
        try {
            // Copied again only after the instances change, as this is asked every frame
            List<Instance> snapshot = instanceSnapshot;
            if (snapshot == null) {
                snapshot = List.copyOf(instances.values());
                instanceSnapshot = snapshot;
            }
            return snapshot;
        } finally {
            lock.unlock();
        }
    }

    /** The instances as last copied, or null after they change. Guarded by the lock. */
    private List<Instance> instanceSnapshot;

    /**
     * A buffer over a frame's mapped world table, the one made last time while the mapping and size
     * are the same, as this is asked every frame.
     *
     * @param frame The frame in flight.
     * @param address The mapped table.
     * @param bytes Its size in bytes.
     * @return The buffer.
     */
    private ByteBuffer worldTable(int frame, long address, int bytes) {
        final ByteBuffer kept = worldTables[frame];
        if (kept != null && MemoryUtil.memAddress(kept) == address && kept.capacity() == bytes) {
            return kept;
        }
        final ByteBuffer made = MemoryUtil.memByteBuffer(address, bytes);
        worldTables[frame] = made;
        return made;
    }

    /** Each frame's world table buffer, kept. Render thread. */
    private final ByteBuffer[] worldTables = new ByteBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** No instances, for views other than the world. */
    private static final List<Instance> NO_INSTANCES = List.of();

    /**
     * Give new instances their pairs and take removed ones' out. Render thread, at the start of a
     * frame.
     */
    private void updateInstances() {
        for (int i = 0; i < freePairsNextFrame.size(); ++i) {
            final int[] range = freePairsNextFrame.get(i);
            pairRanges.free(range[0], range[1]);
        }
        freePairsNextFrame.clear();
        Instance removed;
        while ((removed = removedInstances.poll()) != null) {
            if (removed.firstPair >= 0) {
                writePairs(removed.firstPair, removed.model.modelClusters, 0);
                freePairsNextFrame.add(new int[] {removed.firstPair, removed.model.modelClusters});
            }
            if (removed.shadowed != null) {
                invalidate(removed, removed.shadowed);
            }
            lock.lock();
            try {
                worldSlots.give(removed.slot);
            } finally {
                lock.unlock();
            }
        }
        final List<Instance> snapshot = snapshotInstances();
        for (int instanceIndex = 0; instanceIndex < snapshot.size(); ++instanceIndex) {
            final Instance instance = snapshot.get(instanceIndex);
            if (instance.firstPair < 0) {
                instance.firstPair = pairRanges.allocate(instance.model.modelClusters);
                writePairs(instance.firstPair, instance.model.modelClusters, instance.slot + 1);
            }
        }
    }

    /**
     * Write a run of pair entries, each not yet visible.
     *
     * @param first The first pair.
     * @param count How many.
     * @param slot The world slot + 1 they name, 0 for none.
     */
    private void writePairs(int first, int count, int slot) {
        for (int i = 0; i < count; ++i) {
            final ByteBuffer out = pairEntries.next(first + i);
            out.putInt(out.position(), slot);
            out.putInt(out.position() + Integer.BYTES, 0);
        }
    }

    /**
     * Report where an instance's model is drawn as changed, for cached shadow maps.
     *
     * @param instance The instance.
     * @param placement Where it was or is.
     */
    private void invalidate(@NonNull Instance instance, @NonNull Placement placement) {
        final double[] bound = instance.model.modelBound;
        if (bound == null) {
            return;
        }
        shadows.addLevelOfDetail(
                new double[AXES],
                LodCullMath.instanceSphere(
                        bound,
                        placement.position(),
                        placement.rotation(),
                        placement.scale(),
                        instance.model.origin));
    }

    /**
     * Add an empty world that a live world fills with its batches, through {@link #publish}. Safe
     * from any thread.
     *
     * @param owner The key of the plugin that owns it.
     * @param origin Where its positions are measured from, in the world.
     * @param cellOf The level 0 cell a section is in.
     * @param thresholdPixels The most error a drawn cluster may have, in pixels.
     * @return The world's id.
     */
    public long addLive(
            @NonNull String owner,
            double @NonNull [] origin,
            @NonNull Function<LodStore.SectionPos, LodStore.CellKey> cellOf,
            double thresholdPixels) {
        return newWorld(owner, origin, cellOf, thresholdPixels, null);
    }

    /**
     * Make a world.
     *
     * @param owner The owner.
     * @param origin Its origin.
     * @param cellOf The level 0 cell a section is in, or null for a lone DAG.
     * @param thresholdPixels Its error threshold.
     * @param bakes Its baked clusters, or null.
     * @return Its id.
     */
    private long newWorld(
            @NonNull String owner,
            double @NonNull [] origin,
            Function<LodStore.SectionPos, LodStore.CellKey> cellOf,
            double thresholdPixels,
            LodBakes.Plan bakes) {
        lock.lock();
        try {
            final long id = nextId++;
            worldSnapshot = null;
            flagsDirty = true;
            worlds.put(
                    id,
                    new World(
                            id,
                            owner,
                            bakes,
                            origin.clone(),
                            worldSlots.take(),
                            cellOf,
                            thresholdPixels));
            return id;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Take a batch for a world. Its meshes are uploaded over the next frames and it is applied once
     * they all are; batches that pile up meanwhile are merged into one. Safe from any thread;
     * batches of one world are applied in the order they come.
     *
     * @param state The Vulkan state.
     * @param id The world.
     * @param batch The batch.
     */
    public void publish(@NonNull VulkanState state, long id, LiveLod.@NonNull Batch batch) {
        final World world = world(id);
        if (world != null) {
            world.incoming.add(batch);
        }
    }

    /**
     * Merge batches in the order they came, as if they were one: later pieces replace earlier ones
     * of the same cell, and later parents update the clusters of pieces still in the merge.
     *
     * @param batches The batches, oldest first.
     * @return The merged batch.
     */
    static LiveLod.Batch merge(@NonNull List<LiveLod.Batch> batches) {
        if (batches.size() == 1) {
            return batches.getFirst();
        }
        final Map<LodStore.CellKey, LiveLod.Piece> added = new LinkedHashMap<>();
        final Set<LodStore.CellKey> removed = new LinkedHashSet<>();
        final Map<LodStore.CellKey, Map<Integer, LodStore.PieceCluster>> tops = new HashMap<>();
        final Map<LodStore.CellKey, Integer> topInputs = new HashMap<>();
        final Map<LodStore.SectionPos, Long> covered = new HashMap<>();
        SortedSet<LodStore.CellKey> stale = Collections.emptySortedSet();
        long buildNanos = 0;
        long oldest = Long.MAX_VALUE;
        for (LiveLod.Batch batch : batches) {
            for (LodStore.CellKey key : batch.removed()) {
                added.remove(key);
                tops.remove(key);
                removed.add(key);
            }
            for (LiveLod.Piece piece : batch.added()) {
                added.put(piece.key(), piece);
                tops.remove(piece.key());
            }
            for (LiveLod.Piece top : batch.tops()) {
                final LiveLod.Piece piece = added.get(top.key());
                if (piece != null) {
                    // Still in the merge: update its clusters in place
                    final List<LodStore.PieceCluster> clusters = new ArrayList<>(piece.clusters());
                    for (LodStore.PieceCluster cluster : top.clusters()) {
                        clusters.set(cluster.local() - piece.inputs(), cluster);
                    }
                    added.put(
                            top.key(),
                            new LiveLod.Piece(
                                    piece.key(),
                                    piece.inputs(),
                                    clusters,
                                    piece.meshes(),
                                    piece.shells()));
                } else {
                    topInputs.put(top.key(), top.inputs());
                    final Map<Integer, LodStore.PieceCluster> byLocal =
                            tops.computeIfAbsent(top.key(), key -> new HashMap<>());
                    for (LodStore.PieceCluster cluster : top.clusters()) {
                        byLocal.put(cluster.local(), cluster);
                    }
                }
            }
            for (Map.Entry<LodStore.SectionPos, Long> entry : batch.covered().entrySet()) {
                covered.merge(entry.getKey(), entry.getValue(), Math::max);
            }
            stale = batch.stale();
            buildNanos += batch.buildNanos();
            oldest = Math.min(oldest, batch.oldestChangeNanos());
        }
        final List<LiveLod.Piece> topPieces = new ArrayList<>();
        for (Map.Entry<LodStore.CellKey, Map<Integer, LodStore.PieceCluster>> entry :
                tops.entrySet()) {
            topPieces.add(
                    new LiveLod.Piece(
                            entry.getKey(),
                            topInputs.get(entry.getKey()),
                            new ArrayList<>(entry.getValue().values()),
                            List.of(),
                            List.of()));
        }
        return new LiveLod.Batch(
                new ArrayList<>(added.values()),
                new ArrayList<>(removed),
                topPieces,
                stale,
                covered,
                buildNanos,
                oldest);
    }

    /**
     * Register the next meshes of a batch, up to the frame's budget. Render thread.
     *
     * @param state The Vulkan state.
     * @param world The world.
     * @param uploading The batch.
     */
    private void registerSome(
            @NonNull VulkanState state, @NonNull World world, @NonNull Uploading uploading) {
        long bytes = 0;
        while (!uploading.registered() && withinBudget(bytes)) {
            final LiveLod.Piece piece = uploading.batch.added().get(uploading.piece);
            final List<ClusterMeshes.Mesh> pieceMeshes = piece.meshes();
            if (uploading.cluster >= pieceMeshes.size()) {
                uploading.piece += 1;
                uploading.cluster = 0;
                continue;
            }
            final ClusterMeshes.Mesh mesh = pieceMeshes.get(uploading.cluster);
            // Only what the observer wants now, and for new level 0 cells within the budget; the
            // rest streams in once the batch is applied. A parent cell's units are parents of
            // units already shown, a cell built again replaces one drawn now, and clusters with no
            // parent cell yet join the one root unit every unit hangs from: their units must be
            // there when the batch is applied, or everything under them goes undrawn until
            // streaming loads them, flashing out whole stretches of ground, or all of it.
            // Streaming evicts what is over the budget afterwards.
            final boolean holdsUp =
                    piece.key().level() > 0
                            || world.pieces.containsKey(piece.key())
                            || piece.clusters().get(uploading.cluster).parentCell() == null;
            if ((mesh.triangleCount() > 0 || isVolume(piece.clusters().get(uploading.cluster)))
                    && isWanted(world, piece.clusters().get(uploading.cluster))
                    && (holdsUp
                            || world.firstBytes + bytes(mesh)
                                    <= GraphicsManager.getSettings().lodResidentBytes)) {
                uploading.meshes[uploading.piece][uploading.cluster] =
                        tryRegisterDrawn(
                                state,
                                world,
                                piece.clusters().get(uploading.cluster),
                                mesh,
                                piece.shells().get(uploading.cluster));
                bytes += bytes(mesh);
                world.firstBytes += bytes(mesh);
            }
            uploading.cluster += 1;
        }
    }

    /**
     * Whether more meshes may be registered this frame.
     *
     * @param bytes The bytes a world registered so far this frame.
     * @return True if none yet, or it is within both budgets.
     */
    private boolean withinBudget(long bytes) {
        return bytes == 0 || bytes < REGISTER_BYTES_PER_FRAME && System.nanoTime() < registerUntil;
    }

    /**
     * Whether the observer wants a cluster's unit, by the rule {@link LodResidency} follows.
     *
     * @param world The world.
     * @param cluster The cluster.
     * @return True if it is wanted, or streaming is off.
     */
    private static boolean isWanted(@NonNull World world, LodStore.@NonNull PieceCluster cluster) {
        if (!GraphicsManager.getSettings().lodStreaming || cluster.parentCell() == null) {
            return true;
        }
        // Any of the observers, as a model's instances each see it
        for (double[] eye : world.eyes) {
            if (LodCut.projected(
                            cluster.parentError(), cluster.parentBound(), eye, world.pixelsPerUnit)
                    > world.thresholdPixels * LodResidency.PREFETCH) {
                return true;
            }
        }
        return false;
    }

    /**
     * A cluster's mesh as it is drawn: a baked cluster takes a tile, and draws from it once it is
     * baked. Render thread.
     *
     * @param world The world.
     * @param cluster The cluster.
     * @param mesh Its mesh as built.
     * @return The mesh to register.
     */
    private ClusterMeshes.Mesh drawn(
            @NonNull World world,
            LodStore.@NonNull PieceCluster cluster,
            ClusterMeshes.@NonNull Mesh mesh) {
        final LodBakes.Baked baked = baked(world, cluster);
        return baked == null ? mesh : bakes.load(world.id, baked);
    }

    /**
     * Register a cluster's mesh as it is drawn: a coverage volume's brick boxes, its bricks taking
     * slots in the brick table, or its triangles, from its tile if it is baked. Render thread.
     *
     * @param state The Vulkan state.
     * @param world The world.
     * @param cluster The cluster.
     * @param mesh Its mesh as built.
     * @param shell Its volume's shell as built off the render thread, or null to build it here.
     * @return Its handle.
     */
    private MeshHandle registerDrawn(
            @NonNull VulkanState state,
            @NonNull World world,
            LodStore.@NonNull PieceCluster cluster,
            ClusterMeshes.@NonNull Mesh mesh,
            CoverageShells.Shell shell) {
        final CoverageVolume volume = cluster.volume();
        if (volume == null) {
            try {
                return register(state, world.owner, drawn(world, cluster, mesh));
            } catch (IllegalStateException e) {
                // A baked cluster took its tile first
                if (baked(world, cluster) != null) {
                    bakes.unload(world.id, cluster.info().id());
                }
                throw e;
            }
        }
        // Coverage volumes draw as the boxes of their bricks; a model's name their materials, since
        // its instances may draw it with others
        final List<CoverageBricks.Brick> list = CoverageBricks.of(volume, world.modelClusters >= 0);
        // Its bricks together, each as long as the voxels it holds
        int words = 0;
        for (CoverageBricks.Brick brick : list) {
            words += brick.words();
        }
        final int first = brickWords.allocate(words);
        if (first < 0) {
            throw new IllegalStateException("No room for " + words + " more brick words");
        }
        final int[] offsets = new int[list.size()];
        int at = first;
        for (int b = 0; b < offsets.length; ++b) {
            offsets[b] = at;
            final ByteBuffer data = list.get(b).data();
            for (int w = 0; w < list.get(b).words(); ++w) {
                brickEntries
                        .next(at + w)
                        .put(
                                data.duplicate()
                                        .position(w * CoverageBricks.WORD_BYTES)
                                        .limit((w + 1) * CoverageBricks.WORD_BYTES));
            }
            at += list.get(b).words();
        }
        ClusterMeshes.Mesh drawn = CoverageBricks.mesh(volume, list, offsets);
        // Then its shell, drawn in place of the boxes once it is small on screen; a model's names
        // its materials too, so its instances' remaps reach it
        drawn =
                withShell(
                        drawn,
                        shell != null
                                ? shell
                                : CoverageShells.of(volume, world.modelClusters >= 0));
        final MeshHandle handle;
        try {
            handle = register(state, world.owner, drawn);
        } catch (IllegalStateException e) {
            brickWords.free(first, words);
            throw e;
        }
        brickRangeOf.put(handle, new int[] {first, words});
        return handle;
    }

    /**
     * Register a cluster's mesh as it is drawn, as {@link #registerDrawn} does, or leave it out if
     * the geometry arena or the brick table is full: the cluster stays unloaded, its ancestors
     * drawn in its place, and residency asks for it again. Render thread.
     *
     * @param state The Vulkan state.
     * @param world The world.
     * @param cluster The cluster.
     * @param mesh Its mesh as built.
     * @param shell Its volume's shell as built off the render thread, or null to build it here.
     * @return Its handle, or null if there was no room.
     */
    private MeshHandle tryRegisterDrawn(
            @NonNull VulkanState state,
            @NonNull World world,
            LodStore.@NonNull PieceCluster cluster,
            ClusterMeshes.@NonNull Mesh mesh,
            CoverageShells.Shell shell) {
        try {
            return registerDrawn(state, world, cluster, mesh, shell);
        } catch (IllegalStateException e) {
            if (!world.full) {
                log.warn(
                        "No room on the GPU for more level of detail meshes, drawing coarser ones"
                                + " instead: {}",
                        e.getMessage());
            }
            world.full = true;
            return null;
        }
    }

    /**
     * A volume's brick boxes with its shell after them, in one mesh.
     *
     * @param boxes The boxes.
     * @param shell The shell.
     * @return The mesh.
     */
    private static ClusterMeshes.Mesh withShell(
            ClusterMeshes.@NonNull Mesh boxes, CoverageShells.@NonNull Shell shell) {
        if (shell.triangles() == 0) {
            return boxes;
        }
        final int triangles = shell.triangles();
        final ClusterMeshes.Mesh hull =
                ClusterMeshes.of(
                        new LodDag.Cluster(
                                -1,
                                0,
                                shell.corners(),
                                shell.materials(),
                                new float[triangles],
                                shell.attributes(),
                                0,
                                new double[4],
                                new double[4],
                                -1,
                                -1));
        final int vertexCount = boxes.vertexCount() + hull.vertexCount();
        final ByteBuffer vertices =
                ByteBuffer.allocate(vertexCount * LodVertex.SIZE).order(ByteOrder.LITTLE_ENDIAN);
        vertices.put(
                boxes.vertices().duplicate().clear().limit(boxes.vertexCount() * LodVertex.SIZE));
        vertices.put(
                hull.vertices().duplicate().clear().limit(hull.vertexCount() * LodVertex.SIZE));
        vertices.flip();
        final int[] indices = new int[boxes.indices().length + hull.indices().length];
        System.arraycopy(boxes.indices(), 0, indices, 0, boxes.indices().length);
        for (int i = 0; i < hull.indices().length; ++i) {
            indices[boxes.indices().length + i] = boxes.vertexCount() + hull.indices()[i];
        }
        final float[] min = boxes.min().clone();
        final float[] max = boxes.max().clone();
        for (int axis = 0; axis < min.length; ++axis) {
            min[axis] = Math.min(min[axis], hull.min()[axis]);
            max[axis] = Math.max(max[axis], hull.max()[axis]);
        }
        return new ClusterMeshes.Mesh(vertices, vertexCount, indices, min, max);
    }

    /**
     * Whether a cluster is a coverage volume.
     *
     * @param cluster The cluster.
     * @return True if it is.
     */
    private static boolean isVolume(LodStore.@NonNull PieceCluster cluster) {
        return cluster.volume() != null;
    }

    /**
     * Release a cluster's mesh, and its bricks' words if it is a volume. Render thread.
     *
     * @param mesh The mesh.
     */
    private void release(@NonNull MeshHandle mesh) {
        arena.release(mesh);
        final int[] range = brickRangeOf.remove(mesh);
        if (range != null) {
            brickWords.free(range[0], range[1]);
        }
    }

    /**
     * A cluster's bake.
     *
     * @param world The world.
     * @param cluster The cluster.
     * @return Its bake, or null if it isn't baked.
     */
    private static LodBakes.Baked baked(
            @NonNull World world, LodStore.@NonNull PieceCluster cluster) {
        return world.bakes == null ? null : world.bakes.of(cluster.info().id());
    }

    /**
     * The bytes a mesh takes on the GPU.
     *
     * @param mesh The mesh.
     * @return The bytes.
     */
    private static long bytes(ClusterMeshes.@NonNull Mesh mesh) {
        return (long) mesh.vertexCount() * LodVertex.SIZE
                + (long) mesh.indices().length * Integer.BYTES;
    }

    /**
     * Register one cluster's mesh in the arena.
     *
     * @param state The Vulkan state.
     * @param owner The owner.
     * @param mesh The mesh.
     * @return Its handle.
     */
    private MeshHandle register(
            @NonNull VulkanState state, @NonNull String owner, ClusterMeshes.@NonNull Mesh mesh) {
        final ByteBuffer vertices = MemoryUtil.memAlloc(mesh.vertexCount() * LodVertex.SIZE);
        final ByteBuffer indices = MemoryUtil.memAlloc(mesh.indices().length * Integer.BYTES);
        try {
            // The vertex bytes are already little endian, as the GPU wants
            vertices.put(0, mesh.vertices(), 0, mesh.vertexCount() * LodVertex.SIZE);
            indices.asIntBuffer().put(mesh.indices());
            return arena.register(
                    state,
                    owner,
                    vertices,
                    indices,
                    new Vector3f(mesh.min()[0], mesh.min()[1], mesh.min()[2]),
                    new Vector3f(mesh.max()[0], mesh.max()[1], mesh.max()[2]));
        } finally {
            MemoryUtil.memFree(indices);
            MemoryUtil.memFree(vertices);
        }
    }

    /**
     * A world by id.
     *
     * @param id The world.
     * @return The world, or null.
     */
    private World world(long id) {
        lock.lock();
        try {
            return worlds.get(id);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether there are any worlds or instances of models. Safe from any thread.
     *
     * @return True if there are.
     */
    public boolean hasWorlds() {
        lock.lock();
        try {
            return !worlds.isEmpty() || !instances.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Set the most error a world's drawn clusters may have.
     *
     * @param id The world.
     * @param thresholdPixels The error, in pixels.
     */
    public void setThreshold(long id, double thresholdPixels) {
        final World world = world(id);
        if (world != null) {
            world.thresholdPixels = thresholdPixels;
        }
    }

    /**
     * Draw a world in one view only: the world's, 0, or a preview's. Its cut and streaming follow
     * that view's camera.
     *
     * @param id The world.
     * @param viewID The view.
     */
    public void setView(long id, int viewID) {
        final World world = world(id);
        if (world != null) {
            world.viewID = viewID;
        }
    }

    /**
     * Show or hide a world. A model stays hidden, drawn only by its instances.
     *
     * @param id The world.
     * @param visible Whether it is drawn.
     */
    public void setVisible(long id, boolean visible) {
        final World world = world(id);
        // A model is only drawn by its instances, which are shown or hidden one by one
        if (world != null && world.modelClusters < 0) {
            world.visible = visible;
        }
    }

    /**
     * Whether a world has every batch published so far on the GPU, something to draw, and is drawn:
     * its first cut has streamed in, see {@link World#settled}.
     *
     * @param id The world.
     * @return False while a batch is uploading, before it settles, or if there is no such world.
     */
    public boolean isResident(long id) {
        final World world = world(id);
        return world != null
                && world.shown
                && world.settled
                && !world.busy
                && world.incoming.isEmpty();
    }

    /**
     * How many batches a world took and hasn't applied yet. Safe from any thread.
     *
     * @param id The world.
     * @return The count, 0 if there is no such world.
     */
    public int backlog(long id) {
        final World world = world(id);
        return world == null ? 0 : world.incoming.size() + (world.busy ? 1 : 0);
    }

    /**
     * How a world is keeping up.
     *
     * @param id The world.
     * @return Its numbers, or null if there is no such world.
     */
    public LiveStats liveStats(long id) {
        final World world = world(id);
        if (world == null) {
            return null;
        }
        return new LiveStats(
                world.pieceCount,
                world.incoming.size() + (world.busy ? 1 : 0),
                world.batches,
                world.staleCount,
                world.hiddenCount,
                world.lastBuildMillis,
                world.lastLatencyMillis,
                (int) world.residencyNumbers[0],
                (int) world.residencyNumbers[1],
                world.residencyNumbers[2],
                world.residencyNumbers[3],
                world.residencyNumbers[4],
                world.loads,
                world.evictions,
                world.residencyNumbers[5] == 0
                        ? 1
                        : world.residencyNumbers[5] / (double) SCALE_PER_UNIT);
    }

    /**
     * Remove a world, releasing its clusters.
     *
     * @param id The world.
     * @param owner The plugin asking, which must own it.
     * @return True if it was removed.
     */
    public boolean remove(long id, @NonNull String owner) {
        lock.lock();
        try {
            final World world = worlds.get(id);
            if (world == null || !world.owner.equals(owner)) {
                return false;
            }
            worlds.remove(id);
            worldSnapshot = null;
            flagsDirty = true;
            removedWorlds.add(world);
            removeInstancesOf(model -> model == world);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove every world a plugin owns.
     *
     * @param owner The plugin.
     * @return How many were removed.
     */
    public int removeAllOwnedBy(@NonNull String owner) {
        int count = 0;
        lock.lock();
        try {
            final Iterator<World> it = worlds.values().iterator();
            while (it.hasNext()) {
                final World world = it.next();
                if (world.owner.equals(owner)) {
                    removedWorlds.add(world);
                    it.remove();
                    worldSnapshot = null;
                    ++count;
                }
            }
            // Instances it owns, and every instance of a model it owned
            final Iterator<Instance> placed = instances.values().iterator();
            while (placed.hasNext()) {
                final Instance instance = placed.next();
                if (instance.owner.equals(owner) || instance.model.owner.equals(owner)) {
                    removedInstances.add(instance);
                    placed.remove();
                    instanceSnapshot = null;
                }
            }
        } finally {
            lock.unlock();
        }
        return count;
    }

    /**
     * Take out removed worlds, register the next meshes of each world's batch, and apply each batch
     * whose meshes are all resident. Render thread, at the start of a frame, before the overrides
     * are set.
     *
     * @param state The Vulkan state.
     */
    public void applyReady(@NonNull VulkanState state) {
        registerUntil = System.nanoTime() + REGISTER_NANOS_PER_FRAME;
        // Materials may change between frames
        Arrays.fill(cutOutMaterials, MATERIAL_UNKNOWN);
        for (int i = 0; i < freeNextFrame.size(); ++i) {
            final int[] range = freeNextFrame.get(i);
            ranges.free(range[0], range[1]);
        }
        freeNextFrame.clear();
        updateInstances();
        World removed;
        while ((removed = removedWorlds.poll()) != null) {
            for (Piece piece : removed.pieces.values()) {
                invalidate(removed, piece);
                retire(removed, piece);
            }
            removed.pieces.clear();
            for (int slot : removed.cells.values()) {
                setFlag(slot, 0);
                cellSlots.give(slot);
            }
            removed.cells.clear();
            flagsDirty = true;
            for (int slot : removed.unitSlotByKey.values()) {
                setUnitBit(slot, false);
                unitSlots.give(slot);
            }
            removed.unitSlotByKey.clear();
            removed.unitStates.clear();
            removed.unitParents.clear();
            removed.unitByIndex.clear();
            removed.freeUnitIndices.clear();
            removed.units = new LodResidency.Unit[0];
            removed.slotChecks.clear();
            removed.residency = null;
            removed.incoming.clear();
            if (removed.bakes != null) {
                bakes.release(removed.id);
            }
            if (removed.uploading != null) {
                releaseAll(removed.uploading.meshes);
                removed.uploading = null;
            }
            lock.lock();
            try {
                worldSlots.give(removed.slot);
            } finally {
                lock.unlock();
            }
        }
        final List<World> worldList = snapshotWorlds();
        for (int worldIndex = 0; worldIndex < worldList.size(); ++worldIndex) {
            final World world = worldList.get(worldIndex);
            if (world.uploading == null && !world.incoming.isEmpty()) {
                final List<LiveLod.Batch> waiting = new ArrayList<>();
                LiveLod.Batch next;
                while ((next = world.incoming.poll()) != null) {
                    waiting.add(next);
                }
                world.uploading = new Uploading(merge(waiting));
                world.busy = true;
            }
            final Uploading uploading = world.uploading;
            if (uploading != null && !uploading.registered()) {
                registerSome(state, world, uploading);
                prepare(world, uploading, System.nanoTime() + PREPARE_NANOS_PER_FRAME);
            } else if (uploading != null && isResident(uploading)) {
                // One batch a frame, and no streaming that frame, so no entry is written twice
                world.uploading = null;
                world.busy = false;
                // Whatever the frames it waited didn't get to
                prepare(world, uploading, Long.MAX_VALUE);
                apply(world, uploading);
                if (world.unitsChanged) {
                    rebuildUnits(world);
                }
                continue;
            } else if (uploading != null) {
                prepare(world, uploading, System.nanoTime() + PREPARE_NANOS_PER_FRAME);
            }
            stream(state, world);
        }
    }

    /**
     * Rebuild a world's streaming units from its pieces, after a batch, keeping what is on the GPU.
     * Render thread.
     *
     * @param world The world.
     */
    private void rebuildUnits(@NonNull World world) {
        world.unitsChanged = false;
        final int n = world.unitByIndex.size();
        final LodResidency before = world.residency;
        final LodResidency.Unit[] units = Arrays.copyOf(world.units, n);
        final boolean[] loaded = new boolean[n];
        if (world.unitSlotOf.length < n) {
            world.unitSlotOf =
                    Arrays.copyOf(world.unitSlotOf, Math.max(n, 2 * world.unitSlotOf.length));
        }
        for (int i = 0; i < n; ++i) {
            final UnitState state = world.unitByIndex.get(i);
            if (state == null) {
                units[i] = null;
            } else if (state.dirty || units[i] == null || before == null || i >= before.size()) {
                units[i] =
                        new LodResidency.Unit(
                                state.error, state.bound, state.bytes, parentsOf(world, state.key));
                loaded[i] = isLoaded(world, state.members);
                world.unitSlotOf[i] = unitSlot(world, state.key);
                state.dirty = false;
            } else {
                // Unchanged units are as the last residency had them
                loaded[i] = before.isLoaded(i);
            }
        }
        world.units = units;
        world.residency = new LodResidency(Arrays.asList(units), loaded);
        // Slots stay with their keys; the ones gone are given back
        for (UnitKey key : world.slotChecks) {
            if (!world.unitStates.containsKey(key)) {
                final Integer slot = world.unitSlotByKey.remove(key);
                if (slot != null) {
                    setUnitBit(slot, false);
                    unitSlots.give(slot);
                }
            }
        }
        world.slotChecks.clear();
        for (int i = 0; i < n; ++i) {
            if (units[i] != null) {
                setUnitBit(world.unitSlotOf[i], world.residency.isShown(i));
            }
        }
        world.loadQueue.clear();
        world.uploadingUnits.clear();
        // Meshes on their way were made for the old units
        world.fetchingUnits.clear();
        world.fetched.clear();
        world.streamGeneration += 1;
        // Plan again next frame
        world.lastResidency = 0;
    }

    /**
     * The indices of a unit's parents.
     *
     * @param world The world.
     * @param key The unit.
     * @return The indices of the parents that are units.
     */
    private static int[] parentsOf(@NonNull World world, @NonNull UnitKey key) {
        final Map<UnitKey, Integer> parentKeys = world.unitParents.get(key);
        if (parentKeys == null) {
            return new int[0];
        }
        final int[] parents = new int[parentKeys.size()];
        int count = 0;
        for (UnitKey parent : parentKeys.keySet()) {
            final UnitState state = world.unitStates.get(parent);
            if (state != null) {
                parents[count++] = state.index;
            }
        }
        return count == parents.length ? parents : Arrays.copyOf(parents, count);
    }

    /**
     * A new unit, at a free index.
     *
     * @param world The world.
     * @param key Its key.
     * @param cluster A cluster in it.
     * @return The unit.
     */
    private static UnitState newUnit(
            @NonNull World world, @NonNull UnitKey key, LodStore.@NonNull PieceCluster cluster) {
        final Integer free = world.freeUnitIndices.poll();
        final int index = free != null ? free : world.unitByIndex.size();
        final UnitState state =
                new UnitState(key, index, cluster.parentBound(), cluster.parentError());
        if (free != null) {
            world.unitByIndex.set(index, state);
        } else {
            world.unitByIndex.add(state);
        }
        world.unitsChanged = true;
        return state;
    }

    /**
     * Note that a unit's parents changed, if it is a unit.
     *
     * @param world The world.
     * @param key The unit.
     */
    private static void markDirty(@NonNull World world, @NonNull UnitKey key) {
        final UnitState state = world.unitStates.get(key);
        if (state != null) {
            state.dirty = true;
            world.unitsChanged = true;
        }
    }

    /**
     * Count a piece's cluster into its unit, and its unit into its producer's parents.
     *
     * @param world The world.
     * @param piece The piece.
     * @param i The cluster's index in it.
     */
    private void joinUnits(@NonNull World world, @NonNull Piece piece, int i) {
        final LodStore.PieceCluster cluster = piece.clusters[i];
        final UnitKey own = ownUnitKey(cluster);
        final UnitState state =
                world.unitStates.computeIfAbsent(own, key -> newUnit(world, key, cluster));
        state.members.add(new Member(piece, i));
        state.bytes += bytes(world, piece, i);
        state.dirty = true;
        world.unitsChanged = true;
        final int producer = cluster.info().producer();
        if (producer >= 0) {
            final UnitKey made = new UnitKey(piece.key, producer);
            world.unitParents
                    .computeIfAbsent(made, key -> new HashMap<>())
                    .merge(own, 1, Integer::sum);
            markDirty(world, made);
        }
    }

    /**
     * Take a piece's cluster out of its unit and its producer's parents, as {@link #joinUnits}
     * counted it.
     *
     * @param world The world.
     * @param piece The piece.
     * @param i The cluster's index in it.
     */
    private void leaveUnits(@NonNull World world, @NonNull Piece piece, int i) {
        final LodStore.PieceCluster cluster = piece.clusters[i];
        final UnitKey own = ownUnitKey(cluster);
        final UnitState state = world.unitStates.get(own);
        if (state != null && state.members.remove(new Member(piece, i))) {
            state.bytes -= bytes(world, piece, i);
            state.dirty = true;
            world.unitsChanged = true;
            if (state.members.isEmpty()) {
                world.unitStates.remove(own);
                world.unitByIndex.set(state.index, null);
                world.freeUnitIndices.add(state.index);
                world.slotChecks.add(own);
            }
        }
        final int producer = cluster.info().producer();
        if (producer >= 0) {
            final UnitKey made = new UnitKey(piece.key, producer);
            final Map<UnitKey, Integer> parents = world.unitParents.get(made);
            if (parents != null) {
                parents.computeIfPresent(own, (key, n) -> n > 1 ? n - 1 : null);
                if (parents.isEmpty()) {
                    world.unitParents.remove(made);
                }
            }
            markDirty(world, made);
        }
    }

    /**
     * The key of the unit a cluster is in.
     *
     * @param cluster The cluster.
     * @return Its unit's key.
     */
    private static UnitKey ownUnitKey(LodStore.@NonNull PieceCluster cluster) {
        return cluster.parentCell() == null
                ? UnitKey.ROOT
                : new UnitKey(cluster.parentCell(), cluster.parentGroup());
    }

    /**
     * A unit key's slot, perhaps handing one out if it has none.
     *
     * @param world The world.
     * @param key The key.
     * @param allocate Whether to hand one out, else a key with none gives {@link LodCullMath#NONE}.
     * @return The slot.
     */
    private int unitSlot(@NonNull World world, @NonNull UnitKey key, boolean allocate) {
        final Integer known = world.unitSlotByKey.get(key);
        return known != null || allocate ? unitSlot(world, key) : LodCullMath.NONE;
    }

    /**
     * A unit's slot, given one if it has none.
     *
     * @param world The world.
     * @param key The unit.
     * @return Its slot.
     */
    private int unitSlot(@NonNull World world, @NonNull UnitKey key) {
        Integer slot = world.unitSlotByKey.get(key);
        if (slot == null) {
            slot = unitSlots.take();
            world.unitSlotByKey.put(key, slot);
            if (!world.unitStates.containsKey(key)) {
                world.slotChecks.add(key);
            }
        }
        return slot;
    }

    /**
     * The bytes a piece's cluster takes on the GPU: its mesh, and its tile if it is baked.
     *
     * @param world The world.
     * @param piece The piece.
     * @param i The cluster's index in it.
     * @return The bytes.
     */
    private static long bytes(@NonNull World world, @NonNull Piece piece, int i) {
        final LodBakes.Baked baked = baked(world, piece.clusters[i]);
        final long mesh =
                (long) piece.meshVertices[i] * LodVertex.SIZE
                        + (long) piece.meshTriangles[i] * CORNERS * Integer.BYTES;
        return mesh + (baked == null ? 0 : baked.bytes());
    }

    /**
     * Whether every mesh of a unit is on the GPU, and every tile of it baked.
     *
     * @param world The world.
     * @param members The unit's clusters.
     * @return True if all with triangles are uploaded.
     */
    private boolean isLoaded(@NonNull World world, @NonNull Collection<Member> members) {
        for (Member member : members) {
            if (member.piece().meshTriangles[member.index()] == 0) {
                continue;
            }
            final MeshHandle mesh = member.piece().meshes[member.index()];
            if (mesh == null || !arena.getRegistry().isResident(mesh)) {
                return false;
            }
            final LodStore.PieceCluster cluster = member.piece().clusters[member.index()];
            if (baked(world, cluster) != null && !bakes.isBaked(world.id, cluster.info().id())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Load and evict a world's units: work out what is wanted every so often, register the next
     * wanted meshes within the budget, and show units once they and their parents are uploaded.
     * Render thread.
     *
     * @param state The Vulkan state.
     * @param world The world.
     */
    private void stream(@NonNull VulkanState state, @NonNull World world) {
        final LodResidency residency = world.residency;
        if (residency == null) {
            world.settled = true;
            return;
        }
        // Room the last evictions free, before registering more
        releaseEvicted(world);
        final long now = System.nanoTime();
        if (now - world.lastResidency >= RESIDENCY_INTERVAL_NANOS) {
            world.lastResidency = now;
            residency.update(
                    world.eyes,
                    world.pixelsPerUnit,
                    world.thresholdPixels,
                    now,
                    GraphicsManager.getSettings().lodStreaming,
                    GraphicsManager.getSettings().lodResidentBytes);
            if (residency.budgetScale() > 1 && !world.overBudget) {
                log.info(
                        "Level of detail is over its {} MiB budget on the GPU; cutting at {}"
                                + " times the error threshold where needed",
                        GraphicsManager.getSettings().lodResidentBytes / BYTES_PER_MIB,
                        String.format("%.1f", residency.budgetScale()));
            }
            world.overBudget = residency.budgetScale() > 1;
            // By index, as the lists are often empty and an empty list's iterator is an object
            final List<Integer> evicted =
                    residency.toEvict(now, GraphicsManager.getSettings().lodResidentBytes);
            for (int i = 0; i < evicted.size(); ++i) {
                evict(world, evicted.get(i));
            }
            world.loadQueue.clear();
            final List<Integer> toLoad = residency.toLoad();
            for (int i = 0; i < toLoad.size(); ++i) {
                final int unit = toLoad.get(i);
                if (!world.uploadingUnits.contains(unit) && !world.fetchingUnits.contains(unit)) {
                    world.loadQueue.add(unit);
                }
            }
        }
        // Register the meshes workers have made, within the budget
        long bytes = 0;
        Fetched done;
        while (withinBudget(bytes) && (done = world.fetched.poll()) != null) {
            world.fetchingUnits.remove(done.unit());
            if (done.generation() != world.streamGeneration) {
                // Made for units worked out before
                continue;
            }
            if (done.meshes() == null) {
                // Its clusters couldn't be read; residency asks for it again
                continue;
            }
            boolean complete = true;
            for (int i = 0; i < done.members().size(); ++i) {
                final Member member = done.members().get(i);
                final Piece piece = member.piece();
                if (world.pieces.get(piece.key) != piece || piece.meshes[member.index()] != null) {
                    // Replaced or loaded meanwhile
                    continue;
                }
                final ClusterMeshes.Mesh mesh = done.meshes().get(i);
                piece.meshes[member.index()] =
                        tryRegisterDrawn(
                                state,
                                world,
                                piece.clusters[member.index()],
                                mesh,
                                piece.shells.get(member.index()));
                if (piece.meshes[member.index()] == null) {
                    // No room: the unit stays unloaded until evicting makes some
                    complete = false;
                    continue;
                }
                writeEntry(world, piece, member.index());
                bytes += bytes(mesh);
            }
            if (complete) {
                world.uploadingUnits.add(done.unit());
                world.uploadingJoined = true;
            }
        }
        // Have workers make the next wanted units' meshes: read their clusters the store keeps
        // only in its cache, and encode them, off this thread
        while (!world.full
                && world.fetchingUnits.size() < MAX_FETCHING
                && !world.loadQueue.isEmpty()) {
            final int unit = world.loadQueue.poll();
            if (world.fetchingUnits.contains(unit)) {
                continue;
            }
            final List<Member> needed = new ArrayList<>();
            for (Member member : world.unitByIndex.get(unit).members) {
                final Piece piece = member.piece();
                if (piece.meshes[member.index()] == null
                        && (piece.meshTriangles[member.index()] > 0
                                || isVolume(piece.clusters[member.index()]))) {
                    needed.add(member);
                }
            }
            if (needed.isEmpty()) {
                world.uploadingUnits.add(unit);
                world.uploadingJoined = true;
                continue;
            }
            world.fetchingUnits.add(unit);
            final int generation = world.streamGeneration;
            final Queue<Fetched> into = world.fetched;
            streamer().execute(() -> into.add(fetch(unit, generation, needed)));
        }
        // Units whose meshes have arrived, then show what can be. Only once a mesh became resident
        // or a cluster baked, or a unit joined, since the last look: each unit's members are
        // checked one by one, which added up every frame while a load was in flight
        final long resident = arena.getRegistry().residentMarks();
        final long baked = bakes.bakedMarks();
        final boolean look =
                world.uploadingJoined
                        || resident != world.lookedResident
                        || baked != world.lookedBaked;
        world.uploadingJoined = false;
        world.lookedResident = resident;
        world.lookedBaked = baked;
        final Iterator<Integer> it =
                world.uploadingUnits.isEmpty() || !look
                        ? java.util.Collections.emptyIterator()
                        : world.uploadingUnits.iterator();
        while (it.hasNext()) {
            final int unit = it.next();
            if (isLoaded(world, world.unitByIndex.get(unit).members)) {
                residency.setLoaded(unit);
                world.loads += 1;
                it.remove();
            }
        }
        final List<Integer> toShow = residency.toShow();
        for (int i = 0; i < toShow.size(); ++i) {
            final int unit = toShow.get(i);
            if (setUnitBit(world.unitSlotOf[unit], true)) {
                invalidateSwap(world, world.unitByIndex.get(unit).members);
            }
        }
        // Drawn once the first cut is all there, or once it has waited long enough
        if (!world.settled && residency.anyWanted()) {
            if (world.firstWanted == 0) {
                world.firstWanted = now;
            }
            world.settled = residency.wantedAllShown() || now - world.firstWanted >= SETTLE_NANOS;
        }
        // A new array only when a number changed, as other threads read it
        final long[] numbers = world.residencyNumbers;
        final long count = residency.count();
        final long shown = residency.shownCount();
        final long loaded = residency.loadedBytes();
        final long wanted = residency.wantedBytes();
        final long total = residency.totalBytes();
        final long scale = Math.round(residency.budgetScale() * SCALE_PER_UNIT);
        if (numbers[0] != count
                || numbers[1] != shown
                || numbers[2] != loaded
                || numbers[3] != wanted
                || numbers[4] != total
                || numbers[5] != scale) {
            world.residencyNumbers = new long[] {count, shown, loaded, wanted, total, scale};
        }
    }

    /**
     * A unit's meshes, made by a worker.
     *
     * @param unit The unit.
     * @param generation The world's stream generation when it was asked for.
     * @param members The members the meshes are for.
     * @param meshes Each member's mesh, or null if its clusters couldn't be read.
     */
    private record Fetched(
            int unit, int generation, List<Member> members, List<ClusterMeshes.Mesh> meshes) {}

    /**
     * Make a unit's meshes: read its clusters the store keeps only in its cache, together, and
     * encode them as the builder did. On a worker.
     *
     * @param unit The unit.
     * @param generation The world's stream generation.
     * @param members Its members that need meshes.
     * @return The meshes.
     */
    private static Fetched fetch(int unit, int generation, @NonNull List<Member> members) {
        try {
            final List<ClusterFile> paged = new ArrayList<>();
            for (Member member : members) {
                final LodStore.PieceCluster cluster = member.piece().clusters[member.index()];
                if (cluster.paged()) {
                    paged.add(cluster.file());
                }
            }
            final Iterator<LodDag.Cluster> read = ClusterFile.readAll(paged).iterator();
            final List<ClusterMeshes.Mesh> meshes = new ArrayList<>(members.size());
            for (Member member : members) {
                final LodStore.PieceCluster cluster = member.piece().clusters[member.index()];
                meshes.add(ClusterMeshes.of(cluster.paged() ? read.next() : cluster.body()));
            }
            return new Fetched(unit, generation, members, meshes);
        } catch (RuntimeException e) {
            log.warn("A level of detail unit's clusters couldn't be read: {}", e.toString());
            return new Fetched(unit, generation, members, null);
        }
    }

    /**
     * The workers that make streamed units' meshes, started when first needed.
     *
     * @return The workers.
     */
    private ExecutorService streamer() {
        if (streamer == null) {
            final AtomicInteger count = new AtomicInteger();
            streamer =
                    ThreadStops.track(
                            Executors.newFixedThreadPool(
                                    STREAM_THREADS,
                                    runnable -> {
                                        final Thread thread =
                                                new Thread(
                                                        runnable,
                                                        "LOD stream " + count.incrementAndGet());
                                        thread.setDaemon(true);
                                        thread.setPriority(Thread.MIN_PRIORITY);
                                        return thread;
                                    }));
        }
        return streamer;
    }

    /**
     * Take a unit off the GPU: hide it, clear its clusters' meshes from their entries, and release
     * them. Render thread.
     *
     * @param world The world.
     * @param unit The unit.
     */
    private void evict(@NonNull World world, int unit) {
        if (setUnitBit(world.unitSlotOf[unit], false)) {
            invalidateSwap(world, world.unitByIndex.get(unit).members);
        }
        world.evicting.addAll(world.unitByIndex.get(unit).members);
        world.evictions += 1;
        world.full = false;
    }

    /**
     * Release evicted clusters' meshes, within this frame's time for it. A cluster whose piece was
     * replaced since, or whose unit was loaded again, is left as it is. Render thread.
     *
     * @param world The world.
     */
    private void releaseEvicted(@NonNull World world) {
        if (world.evicting.isEmpty()) {
            return;
        }
        final long until = System.nanoTime() + EVICT_NANOS_PER_FRAME;
        Member member;
        int done = 0;
        while ((member = world.evicting.poll()) != null) {
            final Piece piece = member.piece();
            final int index = member.index();
            if (world.pieces.get(piece.key) == piece && !loadedAgain(world, piece, index)) {
                final MeshHandle mesh = piece.meshes[index];
                if (mesh != null) {
                    piece.meshes[index] = null;
                    release(mesh);
                    writeEntry(world, piece, index);
                    world.full = false;
                }
                if (baked(world, piece.clusters[index]) != null) {
                    bakes.unload(world.id, piece.clusters[index].info().id());
                }
            }
            // The clock is read every few clusters, as reading it costs about as much as one
            if (++done % 16 == 0 && System.nanoTime() >= until) {
                break;
            }
        }
    }

    /**
     * Whether an evicted cluster's unit is loaded again, so its mesh stays.
     *
     * @param world The world.
     * @param piece The cluster's piece.
     * @param index The cluster's index in it.
     * @return True if its unit is loaded.
     */
    private static boolean loadedAgain(@NonNull World world, @NonNull Piece piece, int index) {
        final UnitState unit = world.unitStates.get(ownUnitKey(piece.clusters[index]));
        return unit != null
                && world.residency != null
                && unit.index < world.residency.size()
                && world.residency.isLoaded(unit.index);
    }

    /**
     * Set or clear a unit slot's shown bit, noting the change.
     *
     * @param slot The slot.
     * @param shown Whether its clusters may be drawn.
     * @return True if the bit changed.
     */
    private boolean setUnitBit(int slot, boolean shown) {
        final int word = slot / LodCullMath.BITS_PER_WORD;
        final int bit = 1 << (slot % LodCullMath.BITS_PER_WORD);
        if (word >= unitWords.length) {
            if (!shown) {
                return false;
            }
            unitWords = Arrays.copyOf(unitWords, Math.max(word + 1, unitWords.length * 2));
        }
        final int value = shown ? unitWords[word] | bit : unitWords[word] & ~bit;
        if (unitWords[word] != value) {
            unitWords[word] = value;
            dirtyUnitWords.set(word);
            return true;
        }
        return false;
    }

    /**
     * Report where a piece's clusters are as changed, for cached shadow maps.
     *
     * @param world The world.
     * @param piece The piece, or null for none.
     */
    private void invalidate(@NonNull World world, Piece piece) {
        if (piece == null || piece.clusters.length == 0) {
            return;
        }
        // One box an octant around the piece's middle rather than one a cluster: a batch replaces
        // cells up to the root with hundreds of clusters each, which flooded the caches with tens
        // of thousands of boxes, while eight boxes still keep a big cell's empty parts out
        final double[] middle = octantMiddle;
        Arrays.fill(middle, 0);
        for (LodStore.PieceCluster cluster : piece.clusters) {
            final double[] sphere = cluster.info().tight();
            for (int axis = 0; axis < AXES; ++axis) {
                middle[axis] += sphere[axis];
            }
        }
        for (int axis = 0; axis < AXES; ++axis) {
            middle[axis] /= piece.clusters.length;
        }
        final double[] min = octantMin;
        final double[] max = octantMax;
        Arrays.fill(min, Double.MAX_VALUE);
        Arrays.fill(max, -Double.MAX_VALUE);
        for (LodStore.PieceCluster cluster : piece.clusters) {
            final double[] sphere = cluster.info().tight();
            final double radius = sphere[AXES];
            int octant = 0;
            for (int axis = 0; axis < AXES; ++axis) {
                if (sphere[axis] >= middle[axis]) {
                    octant |= 1 << axis;
                }
            }
            for (int axis = 0; axis < AXES; ++axis) {
                final int at = octant * AXES + axis;
                min[at] = Math.min(min[at], world.origin[axis] + sphere[axis] - radius);
                max[at] = Math.max(max[at], world.origin[axis] + sphere[axis] + radius);
            }
        }
        final double[] boxMin = swapMin;
        final double[] boxMax = swapMax;
        for (int octant = 0; octant < OCTANTS; ++octant) {
            if (min[octant * AXES] > max[octant * AXES]) {
                continue;
            }
            System.arraycopy(min, octant * AXES, boxMin, 0, AXES);
            System.arraycopy(max, octant * AXES, boxMax, 0, AXES);
            shadows.addLevelOfDetailBox(boxMin, boxMax);
        }
    }

    /** Octants a piece's changed clusters are boxed by. */
    private static final int OCTANTS = 8;

    /** The middle of a piece's clusters, for {@link #invalidate(World, Piece)}. Render thread. */
    private final double[] octantMiddle = new double[AXES];

    /** Each octant's box's minimum corner, by octant then axis. */
    private final double[] octantMin = new double[OCTANTS * AXES];

    /** Each octant's box's maximum corner. */
    private final double[] octantMax = new double[OCTANTS * AXES];

    /**
     * Report where a unit shown or hidden by streaming is, for cached shadow maps: only a swap
     * between its clusters and their coarser parents, within the parents' error.
     *
     * @param world The world.
     * @param members The unit's clusters.
     */
    private void invalidateSwap(@NonNull World world, @NonNull Collection<Member> members) {
        // One box around the unit's clusters, which lie together: a burst of units shown at once
        // otherwise sends tens of thousands of boxes, and the caches taking swaps only grow one
        // area or test their reach against them
        final double[] min = swapMin;
        final double[] max = swapMax;
        Arrays.fill(min, Double.MAX_VALUE);
        Arrays.fill(max, -Double.MAX_VALUE);
        for (Member member : members) {
            final double[] sphere = member.piece().clusters[member.index()].info().tight();
            final double radius = sphere[AXES];
            for (int axis = 0; axis < AXES; ++axis) {
                min[axis] = Math.min(min[axis], world.origin[axis] + sphere[axis] - radius);
                max[axis] = Math.max(max[axis], world.origin[axis] + sphere[axis] + radius);
            }
        }
        if (min[0] <= max[0]) {
            shadows.addSwapBox(min, max);
        }
    }

    /** The box {@link #invalidateSwap} gathers a unit into; render thread. */
    private final double[] swapMin = new double[AXES];

    /** The box's maximum corner. */
    private final double[] swapMax = new double[AXES];

    /**
     * Report the pieces of cells that became stale or stopped being, for cached shadow maps.
     *
     * @param world The world.
     * @param before The stale cells before.
     * @param after The stale cells after.
     */
    private void invalidateChanged(
            @NonNull World world,
            @NonNull Set<LodStore.CellKey> before,
            @NonNull Set<LodStore.CellKey> after) {
        for (LodStore.CellKey key : before) {
            if (!after.contains(key)) {
                invalidate(world, world.pieces.get(key));
            }
        }
        for (LodStore.CellKey key : after) {
            if (!before.contains(key)) {
                invalidate(world, world.pieces.get(key));
            }
        }
    }

    /**
     * The worlds, copied.
     *
     * @return The worlds.
     */
    private List<World> snapshotWorlds() {
        lock.lock();
        try {
            // Made again only after the worlds change, as this is asked every frame
            List<World> snapshot = worldSnapshot;
            if (snapshot == null) {
                snapshot = List.copyOf(worlds.values());
                worldSnapshot = snapshot;
            }
            return snapshot;
        } finally {
            lock.unlock();
        }
    }

    /** The worlds as last copied, or null after they change. Guarded by the lock. */
    private List<World> worldSnapshot;

    /**
     * Whether every mesh is uploaded.
     *
     * @param uploading The batch.
     * @return True if all are.
     */
    private boolean isResident(@NonNull Uploading uploading) {
        // From where the last look stopped: a mesh once resident stays so while the batch waits,
        // and looking from the start each frame went through the whole batch every frame
        final MeshHandle[][] meshes = uploading.meshes;
        for (; uploading.residentPiece < meshes.length; ++uploading.residentPiece) {
            final MeshHandle[] piece = meshes[uploading.residentPiece];
            for (; uploading.residentCluster < piece.length; ++uploading.residentCluster) {
                final MeshHandle mesh = piece[uploading.residentCluster];
                if (mesh != null && !arena.getRegistry().isResident(mesh)) {
                    return false;
                }
            }
            uploading.residentCluster = 0;
        }
        return true;
    }

    /**
     * Release every mesh of a batch that won't be applied.
     *
     * @param meshes The meshes.
     */
    private void releaseAll(@NonNull MeshHandle[][] meshes) {
        for (MeshHandle[] piece : meshes) {
            for (MeshHandle mesh : piece) {
                if (mesh != null) {
                    release(mesh);
                }
            }
        }
    }

    /**
     * Apply one batch. Render thread.
     *
     * @param world The world.
     * @param uploading The batch, its meshes resident and its pieces prepared.
     */
    private void apply(@NonNull World world, @NonNull Uploading uploading) {
        final LiveLod.Batch batch = uploading.batch;
        // Out with what is replaced or removed
        final Set<LodStore.CellKey> going = new HashSet<>(batch.removed());
        for (LiveLod.Piece piece : batch.added()) {
            going.add(piece.key());
        }
        for (LodStore.CellKey key : going) {
            final Piece old = world.pieces.remove(key);
            if (old != null) {
                for (int i = 0; i < old.clusters.length; ++i) {
                    leaveUnits(world, old, i);
                }
                invalidate(world, old);
                retire(world, old);
            }
        }
        // Every new cell has its slot before any entry names it as a parent
        for (LiveLod.Piece piece : batch.added()) {
            world.cells.computeIfAbsent(piece.key(), key -> cellSlots.take());
            flagsDirty = true;
        }
        for (LodStore.CellKey key : batch.removed()) {
            final Integer slot = world.cells.get(key);
            if (slot != null && !world.pieces.containsKey(key) && !isAdded(batch, key)) {
                world.cells.remove(key);
                flagsDirty = true;
                setFlag(slot, 0);
                cellSlots.give(slot);
            }
        }
        for (int p = 0; p < batch.added().size(); ++p) {
            place(world, uploading, p);
            invalidate(world, world.pieces.get(batch.added().get(p).key()));
        }
        for (LiveLod.Piece tops : batch.tops()) {
            final Piece piece = world.pieces.get(tops.key());
            if (piece == null) {
                continue;
            }
            for (LodStore.PieceCluster cluster : tops.clusters()) {
                final int index = cluster.local() - piece.inputs;
                if (cluster.sameConsumer(piece.clusters[index])) {
                    // Consumed as before, by a parent that wasn't rebuilt: its unit, entry and
                    // shadows are as they were. Most tops are, and every cell's come with any
                    // batch that rebuilds the root
                    piece.clusters[index] = cluster;
                    continue;
                }
                leaveUnits(world, piece, index);
                piece.clusters[index] = cluster;
                joinUnits(world, piece, index);
                writeEntry(world, piece, index);
                shadows.addLevelOfDetail(world.origin, cluster.info().tight());
            }
        }
        invalidateChanged(world, world.batchStale, batch.stale());
        world.batchStale = new HashSet<>(batch.stale());
        flagsDirty = true;
        for (Map.Entry<LodStore.SectionPos, Long> entry : batch.covered().entrySet()) {
            world.covered.merge(entry.getKey(), entry.getValue(), Math::max);
            world.coveredChanges.add(entry.getKey());
        }
        world.shown = !world.pieces.isEmpty();
        world.pieceCount = world.pieces.size();
        world.batches += 1;
        world.lastBuildMillis = batch.buildNanos() / NANOS_PER_MILLI;
        world.lastLatencyMillis = (System.nanoTime() - batch.oldestChangeNanos()) / NANOS_PER_MILLI;
    }

    /**
     * Whether a batch adds a cell.
     *
     * @param batch The batch.
     * @param key The cell.
     * @return True if it does.
     */
    private static boolean isAdded(LiveLod.@NonNull Batch batch, LodStore.@NonNull CellKey key) {
        for (LiveLod.Piece piece : batch.added()) {
            if (piece.key().equals(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Make the next pieces of a batch being uploaded, and write what their entries hold that needs
     * nothing the frame they are applied changes, until a time. Render thread.
     *
     * @param world The world.
     * @param uploading The batch.
     * @param until When to stop, by {@link System#nanoTime()}; at least one piece is prepared.
     */
    private void prepare(@NonNull World world, @NonNull Uploading uploading, long until) {
        final int pieces = uploading.prepared.length;
        while (uploading.preparing < pieces) {
            final int p = uploading.preparing++;
            final Piece piece = new Piece(uploading.batch.added().get(p), uploading.meshes[p]);
            final ByteBuffer staged =
                    ByteBuffer.allocate(piece.clusters.length * LodCullMath.CLUSTER_ENTRY_SIZE)
                            .order(ByteOrder.nativeOrder());
            for (int i = 0; i < piece.clusters.length; ++i) {
                putShape(world, piece, i, staged, i * LodCullMath.CLUSTER_ENTRY_SIZE);
            }
            uploading.prepared[p] = piece;
            uploading.staged[p] = staged;
            if (System.nanoTime() >= until) {
                return;
            }
        }
    }

    /**
     * Put a prepared piece in the tables. Render thread.
     *
     * @param world The world.
     * @param uploading Its batch, prepared.
     * @param p Which of the batch's added pieces.
     */
    private void place(@NonNull World world, @NonNull Uploading uploading, int p) {
        final LiveLod.Piece added = uploading.batch.added().get(p);
        final Piece piece = uploading.prepared[p];
        final ByteBuffer staged = uploading.staged[p];
        final int count = piece.clusters.length;
        final int first = ranges.allocate(count);
        if (first < 0) {
            throw new IllegalStateException("No room for " + count + " more LOD clusters");
        }
        piece.first = first;
        for (int i = 0; i < count; ++i) {
            final LodStore.SectionPos section = piece.sections[i];
            if (section != null) {
                final int[] slot = world.sections.get(section);
                if (slot == null) {
                    world.sections.put(section, new int[] {sectionSlots.take(), 1});
                    flagsDirty = true;
                } else {
                    slot[1] += 1;
                }
            }
            // The prepared part, then what only now is known
            final ByteBuffer out = clusterEntries.next(first + i);
            final int base = out.position();
            out.put(
                    base,
                    staged,
                    i * LodCullMath.CLUSTER_ENTRY_SIZE,
                    LodCullMath.CLUSTER_ENTRY_SIZE);
            putSlots(world, piece, i, out, base, true);
            historyEntries.next(first + i);
        }
        world.pieces.put(added.key(), piece);
        for (int i = 0; i < piece.clusters.length; ++i) {
            joinUnits(world, piece, i);
        }
    }

    /**
     * Write one cluster's entry. Render thread.
     *
     * @param world The world.
     * @param piece The cluster's piece.
     * @param index The cluster's index in the piece.
     */
    private void writeEntry(@NonNull World world, @NonNull Piece piece, int index) {
        putEntry(world, piece, index, clusterEntries.next(piece.first + index));
    }

    /**
     * Write one cluster's entry somewhere. Render thread.
     *
     * @param world The world.
     * @param piece The cluster's piece.
     * @param index The cluster's index in the piece.
     * @param out Where it goes, from its position.
     */
    private void putEntry(
            @NonNull World world, @NonNull Piece piece, int index, @NonNull ByteBuffer out) {
        putEntry(world, piece, index, out, true);
    }

    /**
     * Write a cluster's entry, see {@link #putEntry(World, Piece, int, ByteBuffer)}, perhaps
     * without giving any unit a slot. Render thread.
     *
     * @param world The world.
     * @param piece The cluster's piece.
     * @param index The cluster's index in the piece.
     * @param out Where it goes, from its position.
     * @param allocate Whether a unit with no slot gets one, else it is written as {@link
     *     LodCullMath#NONE}, as a slot of a unit not shown would read: for looking at the cut
     *     without changing what streams.
     */
    private void putEntry(
            @NonNull World world,
            @NonNull Piece piece,
            int index,
            @NonNull ByteBuffer out,
            boolean allocate) {
        final int base = out.position();
        putShape(world, piece, index, out, base);
        putSlots(world, piece, index, out, base, allocate);
    }

    /**
     * Write the part of a cluster's entry that needs nothing a frame changes, see {@link
     * LodCullMath#putClusterShape}. Render thread.
     *
     * @param world The world.
     * @param piece The cluster's piece.
     * @param index The cluster's index in the piece.
     * @param out Where it goes.
     * @param base Where the entry starts in it.
     */
    private void putShape(
            @NonNull World world,
            @NonNull Piece piece,
            int index,
            @NonNull ByteBuffer out,
            int base) {
        final LodStore.PieceCluster cluster = piece.clusters[index];
        LodCullMath.putClusterShape(
                out,
                base,
                cluster.info(),
                cluster.parentError(),
                cluster.parentBound(),
                world.slot,
                // Counted from the finest: the cell's own level plus the level within it
                piece.key.level() + cluster.info().level(),
                (cutOut(cluster.info()) ? LodCullMath.FLAG_CUT_OUT : 0)
                        | (cluster.volume() != null ? volumeFlags(cluster.volume()) : 0));
    }

    /**
     * Write a cluster entry's mesh and slots, see {@link LodCullMath#putClusterSlots}. Render
     * thread.
     *
     * @param world The world.
     * @param piece The cluster's piece.
     * @param index The cluster's index in the piece.
     * @param out Where it goes.
     * @param base Where the entry starts in it.
     * @param allocate Whether a unit with no slot gets one, see {@link #unitSlot(World, UnitKey,
     *     boolean)}.
     */
    private void putSlots(
            @NonNull World world,
            @NonNull Piece piece,
            int index,
            @NonNull ByteBuffer out,
            int base,
            boolean allocate) {
        final LodStore.PieceCluster cluster = piece.clusters[index];
        final MeshHandle mesh = piece.meshes[index];
        final Integer cell = world.cells.get(piece.key);
        final int producer = cluster.info().producer();
        final Integer parentCell =
                cluster.parentCell() == null ? null : world.cells.get(cluster.parentCell());
        final int[] section =
                cluster.section() == null ? null : world.sections.get(cluster.section());
        LodCullMath.putClusterSlots(
                out,
                base,
                mesh == null ? LodCullMath.NO_MESH : mesh.slot(),
                mesh == null ? 0 : mesh.generation(),
                cell == null ? LodCullMath.NONE : cell,
                parentCell == null ? LodCullMath.NONE : parentCell,
                section == null ? LodCullMath.NONE : section[0],
                unitSlot(world, ownUnitKey(cluster), allocate),
                producer < 0
                        ? LodCullMath.NONE
                        : unitSlot(world, new UnitKey(piece.key, producer), allocate));
    }

    /**
     * A coverage volume cluster's flags: that it is one, and, if it has a shell after its boxes,
     * how many of its mesh's indices the boxes take, see {@link LodCullMath#SHELL_SHIFT}.
     *
     * @param volume The volume.
     * @return The flags.
     */
    private static int volumeFlags(@NonNull CoverageVolume volume) {
        final int boxes = CoverageBricks.count(volume) * CoverageBricks.BOX_INDICES;
        return LodCullMath.FLAG_VOLUME | boxes << LodCullMath.SHELL_SHIFT;
    }

    /**
     * Whether any of a cluster's triangles has a material with holes cut out by its texture.
     *
     * @param cluster What the cluster is.
     * @return True if one has.
     */
    private boolean cutOut(@NonNull ClusterInfo cluster) {
        for (int material : cluster.materials()) {
            if (cutOut(material)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a material has holes cut out by its texture, looked up once a frame, since the
     * material cache takes a lock for each lookup and a batch asks for thousands of clusters.
     *
     * @param material The material's index.
     * @return True if it has.
     */
    private boolean cutOut(int material) {
        if (material < 0) {
            return lookUpCutOut(material);
        }
        if (material >= cutOutMaterials.length) {
            cutOutMaterials =
                    Arrays.copyOf(
                            cutOutMaterials, Math.max(material + 1, 2 * cutOutMaterials.length));
        }
        if (cutOutMaterials[material] == MATERIAL_UNKNOWN) {
            cutOutMaterials[material] = lookUpCutOut(material) ? MATERIAL_CUT_OUT : MATERIAL_SOLID;
        }
        return cutOutMaterials[material] == MATERIAL_CUT_OUT;
    }

    /**
     * Whether a material has holes cut out by its texture, from the material cache.
     *
     * @param material The material's index.
     * @return True if it has.
     */
    private static boolean lookUpCutOut(int material) {
        final Material found = GraphicsManager.getScene().getMaterialCache().getMaterial(material);
        return found != null && found.getTransparency() == Material.Transparency.CUTOUT;
    }

    /**
     * The cut of a live world as the GPU picks it from the observer of the last frame, before
     * culling, worked out on the CPU from the same entries, flags and shown units, for checking.
     *
     * @param clusters Every cluster of the world's cells, all at its origin.
     * @param highest The highest level each stands for its part of the input at: below the level
     *     its consumer makes, or the top for a root.
     * @param drawn Whether each is drawn. One picked whose mesh has no triangles counts as drawn,
     *     since there is nothing of it to draw.
     * @param missing How many were picked with triangles but no mesh on the GPU: holes.
     * @param hidden The sections drawing themselves instead.
     * @param triangles The triangles of the meshes drawn.
     */
    public record Cut(
            @NonNull List<LodDag.Cluster> clusters,
            int @NonNull [] highest,
            boolean @NonNull [] drawn,
            int missing,
            @NonNull Set<LodStore.SectionPos> hidden,
            long triangles,
            @NonNull List<CoverageVolume> volumes) {}

    /**
     * Work out the cut of a world as the GPU picks it from the last frame's observer. Render
     * thread.
     *
     * @param id The world.
     * @return The cut, or null if there is no such world.
     */
    public Cut cut(long id) {
        final World world = world(id);
        if (world == null) {
            return null;
        }
        // The level each group was simplified at, below its outputs
        final Map<UnitKey, Integer> groupLevels = new HashMap<>();
        int count = 0;
        int top = 0;
        for (Piece piece : world.pieces.values()) {
            for (LodStore.PieceCluster cluster : piece.clusters) {
                final ClusterInfo c = cluster.info();
                top = Math.max(top, c.level());
                if (c.producer() >= 0) {
                    groupLevels.merge(
                            new UnitKey(piece.key, c.producer()), c.level() - 1, Math::max);
                }
            }
            count += piece.clusters.length;
        }
        final ByteBuffer entry =
                ByteBuffer.allocate(LodCullMath.CLUSTER_ENTRY_SIZE).order(ByteOrder.nativeOrder());
        final float[] eye = {(float) world.eye[0], (float) world.eye[1], (float) world.eye[2]};
        final List<LodStore.PieceCluster> pieces = new ArrayList<>(count);
        final List<CoverageVolume> volumes = new ArrayList<>(count);
        final int[] highest = new int[count];
        final boolean[] drawn = new boolean[count];
        int missing = 0;
        long triangles = 0;
        int k = 0;
        for (Piece piece : world.pieces.values()) {
            for (int i = 0; i < piece.clusters.length; ++i, ++k) {
                final LodStore.PieceCluster cluster = piece.clusters[i];
                pieces.add(cluster);
                volumes.add(cluster.volume());
                highest[k] =
                        cluster.parentCell() == null
                                ? top
                                : groupLevels.getOrDefault(
                                        new UnitKey(cluster.parentCell(), cluster.parentGroup()),
                                        top);
                entry.clear();
                putEntry(world, piece, i, entry);
                if (!LodCullMath.selected(
                        entry,
                        0,
                        eye,
                        (float) world.pixelsPerUnit,
                        (float) world.thresholdPixels,
                        flags,
                        hiddenWords,
                        unitWords)) {
                    continue;
                }
                final int meshTriangles = piece.meshTriangles[i];
                final MeshHandle mesh = piece.meshes[i];
                if (meshTriangles == 0) {
                    drawn[k] = true;
                } else if (mesh != null && arena.getRegistry().isResident(mesh)) {
                    drawn[k] = true;
                    triangles += meshTriangles;
                } else {
                    ++missing;
                }
            }
        }
        // Triangles the store keeps only in its cache are read by whoever checks the cut, off this
        // thread
        return new Cut(
                new ClusterBodies(pieces),
                highest,
                drawn,
                missing,
                world.hidden,
                triangles,
                volumes);
    }

    /**
     * The clusters a world's cut draws within one bucket of space, for ray tracing, see {@link
     * #rayCut}.
     *
     * @param world The world.
     * @param bucket The bucket, see {@link #rayBucket}, its lowest bit set for cut out clusters.
     * @param origin Where the world's positions are measured from, in the world.
     * @param meshes Each drawn cluster's mesh.
     * @param fingerprint A hash of which meshes, so a bucket whose clusters didn't change is known.
     * @param cutOut Whether its clusters are of cut out materials, such as leaves, which rays test
     *     against their textures; a bucket holds only one kind.
     */
    public record RayCell(
            long world,
            long bucket,
            double @NonNull [] origin,
            @NonNull MeshHandle[] meshes,
            long fingerprint,
            boolean cutOut) {}

    /** The edge of a bucket of space clusters are grouped into for ray tracing, in meters. */
    public static final int RAY_BUCKET_SIZE = 32;

    /** Bits of each axis in a bucket's key. */
    private static final int RAY_BUCKET_BITS = 21;

    /** A ray tracing bucket being filled. */
    private static final class RayBucket {
        /** Its world's origin. */
        final double[] origin;

        /** Its clusters' meshes. */
        final List<MeshHandle> meshes = new ArrayList<>();

        /** A hash of {@link #meshes}. */
        long fingerprint;

        /** Whether its clusters are of cut out materials. */
        final boolean cutOut;

        /**
         * A bucket.
         *
         * @param origin Its world's origin.
         * @param key Its key, which starts the hash.
         * @param cutOut Whether its clusters are of cut out materials.
         */
        RayBucket(double @NonNull [] origin, long key, boolean cutOut) {
            this.origin = origin;
            this.cutOut = cutOut;
            fingerprint = key;
        }
    }

    /** The pieces the ray cut in progress goes through, see {@link #rayCut}. Render thread. */
    private final List<Piece> rayPieces = new ArrayList<>();

    /** The world of each of {@link #rayPieces}. */
    private final List<World> rayWorlds = new ArrayList<>();

    /** The next of {@link #rayPieces} to look at. */
    private int rayPiece;

    /** The next cluster of that piece to look at. */
    private int rayCluster;

    /** The buckets the ray cut in progress has filled, by world, then bucket. */
    private final Map<Long, Map<Long, RayBucket>> rayBuckets = new LinkedHashMap<>();

    /**
     * Go on working out, bucket of space by bucket, the clusters the GPU draws of every world drawn
     * in the main view, as {@link #cut} does, for ray tracing to see the same surfaces the camera
     * does. Only resident clusters count: coverage volumes are left out, and so are models, which
     * only their instances draw. Clusters of cut out materials, such as far leaves, go in buckets
     * of their own, which rays test against their textures. The work is spread over frames, a
     * number of clusters at a time: a whole world's cut, tens of thousands of clusters, took about
     * 3 ms. Render thread.
     *
     * @param budget How many clusters to look at this call, at least 1.
     * @return Every bucket with clusters drawn, once a pass over every world is done; else null.
     */
    public List<RayCell> rayCut(int budget) {
        if (rayPiece >= rayPieces.size()) {
            startRayPass();
        }
        final ByteBuffer entry =
                ByteBuffer.allocate(LodCullMath.CLUSTER_ENTRY_SIZE).order(ByteOrder.nativeOrder());
        final float[] eye = new float[3];
        final MeshRegistry registry = arena.getRegistry();
        int left = Math.max(1, budget);
        while (left > 0 && rayPiece < rayPieces.size()) {
            final Piece piece = rayPieces.get(rayPiece);
            final World world = rayWorlds.get(rayPiece);
            // A piece taken out or replaced since the pass started is passed over
            if (worlds.get(world.id) != world
                    || world.pieces.get(piece.key) != piece
                    || piece.first < 0
                    || rayCluster >= piece.clusters.length) {
                ++rayPiece;
                rayCluster = 0;
                continue;
            }
            eye[0] = (float) world.eye[0];
            eye[1] = (float) world.eye[1];
            eye[2] = (float) world.eye[2];
            final Map<Long, RayBucket> buckets =
                    rayBuckets.computeIfAbsent(world.id, id -> new LinkedHashMap<>());
            for (; rayCluster < piece.clusters.length && left > 0; ++rayCluster, --left) {
                final int i = rayCluster;
                final MeshHandle mesh = piece.meshes[i];
                final LodStore.PieceCluster cluster = piece.clusters[i];
                if (mesh == null
                        || piece.meshTriangles[i] == 0
                        || cluster.volume() != null
                        || !registry.isResident(mesh)) {
                    continue;
                }
                entry.clear();
                putEntry(world, piece, i, entry, false);
                if (!LodCullMath.selected(
                        entry,
                        0,
                        eye,
                        (float) world.pixelsPerUnit,
                        (float) world.thresholdPixels,
                        flags,
                        hiddenWords,
                        unitWords)) {
                    continue;
                }
                final boolean cut = cutOut(cluster.info());
                final long key = rayBucket(mesh) << 1 | (cut ? 1 : 0);
                final RayBucket bucket =
                        buckets.computeIfAbsent(key, k -> new RayBucket(world.origin, k, cut));
                bucket.meshes.add(mesh);
                bucket.fingerprint = bucket.fingerprint * 31 + mesh.slot();
                bucket.fingerprint = bucket.fingerprint * 31 + mesh.generation();
            }
            if (rayCluster >= piece.clusters.length) {
                ++rayPiece;
                rayCluster = 0;
            }
        }
        if (rayPiece < rayPieces.size()) {
            return null;
        }
        final List<RayCell> result = new ArrayList<>();
        for (Map.Entry<Long, Map<Long, RayBucket>> world : rayBuckets.entrySet()) {
            for (Map.Entry<Long, RayBucket> entryOf : world.getValue().entrySet()) {
                final RayBucket bucket = entryOf.getValue();
                result.add(
                        new RayCell(
                                world.getKey(),
                                entryOf.getKey(),
                                bucket.origin,
                                bucket.meshes.toArray(new MeshHandle[0]),
                                bucket.fingerprint,
                                bucket.cutOut));
            }
        }
        rayBuckets.clear();
        rayPieces.clear();
        rayWorlds.clear();
        rayPiece = 0;
        rayCluster = 0;
        return result;
    }

    /** Start a pass of {@link #rayCut} over the pieces of every world drawn in the main view. */
    private void startRayPass() {
        rayPieces.clear();
        rayWorlds.clear();
        rayBuckets.clear();
        rayPiece = 0;
        rayCluster = 0;
        for (World world : worlds.values()) {
            if (!world.visible || world.viewID != 0 || world.modelClusters >= 0 || !world.shown) {
                continue;
            }
            for (Piece piece : world.pieces.values()) {
                if (piece.first >= 0) {
                    rayPieces.add(piece);
                    rayWorlds.add(world);
                }
            }
        }
    }

    /**
     * The bucket of space a cluster goes in for ray tracing: by its least corner, in steps of
     * {@link #RAY_BUCKET_SIZE}, each axis's step in {@value #RAY_BUCKET_BITS} bits.
     *
     * @param mesh The cluster's mesh.
     * @return The bucket's key.
     */
    private static long rayBucket(@NonNull MeshHandle mesh) {
        final long mask = (1L << RAY_BUCKET_BITS) - 1;
        final long x = (long) Math.floor(mesh.aabbMin().x() / RAY_BUCKET_SIZE) & mask;
        final long y = (long) Math.floor(mesh.aabbMin().y() / RAY_BUCKET_SIZE) & mask;
        final long z = (long) Math.floor(mesh.aabbMin().z() / RAY_BUCKET_SIZE) & mask;
        return x << (2 * RAY_BUCKET_BITS) | y << RAY_BUCKET_BITS | z;
    }

    /**
     * Whether a world has nothing waiting: no batch uploading or queued, and no unit loading.
     * Render thread.
     *
     * @param id The world.
     * @return True if it is settled, or there is no such world.
     */
    public boolean isSettled(long id) {
        final World world = world(id);
        return world == null
                || (world.uploading == null
                        && world.incoming.isEmpty()
                        && world.loadQueue.isEmpty()
                        && world.fetchingUnits.isEmpty()
                        && world.uploadingUnits.isEmpty());
    }

    /**
     * Take a piece out of the tables and release its meshes. Render thread.
     *
     * @param world The world.
     * @param piece The piece.
     */
    private void retire(@NonNull World world, @NonNull Piece piece) {
        final int count = piece.meshes.length;
        for (int i = 0; i < count; ++i) {
            // An empty entry, which the culling pass skips
            clusterEntries.next(piece.first + i);
            if (piece.meshes[i] != null) {
                release(piece.meshes[i]);
            }
            if (baked(world, piece.clusters[i]) != null) {
                bakes.unload(world.id, piece.clusters[i].info().id());
            }
            final LodStore.SectionPos section = piece.sections[i];
            if (section != null) {
                final int[] slot = world.sections.get(section);
                if (slot != null && --slot[1] == 0) {
                    world.sections.remove(section);
                    flagsDirty = true;
                    setHidden(slot[0], false);
                    sectionSlots.give(slot[0]);
                }
            }
        }
        freeNextFrame.add(new int[] {piece.first, count});
    }

    /**
     * The newest generation of a section a live world shows. Render thread.
     *
     * @param id The world.
     * @param section The section.
     * @return The generation, or -1 if it shows none.
     */
    public long coveredGeneration(long id, LodStore.@NonNull SectionPos section) {
        final World world = world(id);
        if (world == null) {
            return -1;
        }
        final Long generation = world.covered.get(section);
        return generation == null ? -1 : generation;
    }

    /**
     * Hand over the sections whose newest generation shown changed since the last call, so the
     * section manager looks at only those again rather than at every section it waits on. Render
     * thread.
     *
     * @param id The world.
     * @param into Receives each section, possibly more than once.
     */
    public void takeCoveredChanges(long id, @NonNull Consumer<LodStore.SectionPos> into) {
        final World world = world(id);
        if (world == null) {
            return;
        }
        // Most frames have none, so no iterator is made for them
        if (world.coveredChanges.isEmpty()) {
            return;
        }
        for (LodStore.SectionPos section : world.coveredChanges) {
            into.accept(section);
        }
        world.coveredChanges.clear();
    }

    /**
     * Forget the generations shown of sections no longer around. Render thread.
     *
     * @param id The world.
     * @param section The section.
     */
    public void forgetCovered(long id, LodStore.@NonNull SectionPos section) {
        final World world = world(id);
        if (world != null) {
            world.covered.remove(section);
        }
    }

    /**
     * Set which sections of a live world draw themselves this frame: their leaves are hidden, and
     * their cells and every cell above them are stale, so nothing coarser covers them. Render
     * thread, after {@link #applyReady(VulkanState)} and before {@link #record}.
     *
     * @param id The world.
     * @param overrides The sections.
     */
    public void setOverrides(long id, @NonNull Set<LodStore.SectionPos> overrides) {
        final World world = world(id);
        if (world == null || world.cellOf == null) {
            return;
        }
        // The same overrides make the same stale cells: usually the case, frame after frame
        if (overrides.equals(world.hidden)) {
            return;
        }
        final Set<LodStore.CellKey> stale = new HashSet<>();
        for (LodStore.SectionPos section : overrides) {
            LodStore.CellKey key = world.cellOf.apply(section);
            for (int level = 0; level < MAX_CELL_LEVELS; ++level) {
                if (!stale.add(key)) {
                    break;
                }
                key = key.parent();
            }
        }
        world.hidden = Set.copyOf(overrides);
        invalidateChanged(world, world.overrideStale, stale);
        world.overrideStale = stale;
        flagsDirty = true;
    }

    /**
     * Bring the cell flags and hidden sections up to date with every world's batches and overrides.
     * Render thread.
     */
    private void updateFlags() {
        final int flagCount = cellSlots.bound();
        final int wordCount =
                (sectionSlots.bound() + LodCullMath.BITS_PER_WORD - 1) / LodCullMath.BITS_PER_WORD;
        if (wantFlagsScratch.length < flagCount) {
            wantFlagsScratch = new int[Math.max(flagCount, wantFlagsScratch.length * 2)];
        }
        if (wantWordsScratch.length < wordCount) {
            wantWordsScratch = new int[Math.max(wordCount, wantWordsScratch.length * 2)];
        }
        final int[] wantFlags = wantFlagsScratch;
        final int[] wantWords = wantWordsScratch;
        Arrays.fill(wantFlags, 0, flagCount, 0);
        Arrays.fill(wantWords, 0, wordCount, 0);
        final List<World> worldList = snapshotWorlds();
        for (int worldIndex = 0; worldIndex < worldList.size(); ++worldIndex) {
            final World world = worldList.get(worldIndex);
            int stale = 0;
            for (Map.Entry<LodStore.CellKey, Integer> entry : world.cells.entrySet()) {
                if (world.batchStale.contains(entry.getKey())
                        || world.overrideStale.contains(entry.getKey())) {
                    wantFlags[entry.getValue()] |= LodCullMath.FLAG_STALE;
                    ++stale;
                }
            }
            int hidden = 0;
            // Most frames hide nothing, so no iterator is made for them
            for (LodStore.SectionPos section :
                    world.hidden.isEmpty()
                            ? java.util.Collections.<LodStore.SectionPos>emptySet()
                            : world.hidden) {
                final int[] slot = world.sections.get(section);
                if (slot != null) {
                    wantWords[slot[0] / LodCullMath.BITS_PER_WORD] |=
                            1 << (slot[0] % LodCullMath.BITS_PER_WORD);
                    ++hidden;
                }
            }
            world.staleCount = stale;
            world.hiddenCount = hidden;
        }
        for (int slot = 0; slot < Math.max(flagCount, flags.length); ++slot) {
            setFlag(slot, slot < flagCount ? wantFlags[slot] : 0);
        }
        for (int word = 0; word < Math.max(wordCount, hiddenWords.length); ++word) {
            setWord(word, word < wordCount ? wantWords[word] : 0);
        }
    }

    /**
     * Whether the cells, stale cells, hidden sections or worlds changed since {@link #updateFlags}
     * last ran.
     */
    private volatile boolean flagsDirty = true;

    /** What {@link #updateFlags} wants each cell slot's flags to be, kept between frames. */
    private int[] wantFlagsScratch = new int[0];

    /** What {@link #updateFlags} wants each hidden section word to be, kept between frames. */
    private int[] wantWordsScratch = new int[0];

    /**
     * Set a cell slot's flags, noting the change.
     *
     * @param slot The slot.
     * @param value The flags.
     */
    private void setFlag(int slot, int value) {
        if (slot >= flags.length) {
            if (value == 0) {
                return;
            }
            flags = Arrays.copyOf(flags, Math.max(slot + 1, flags.length * 2));
        }
        if (flags[slot] != value) {
            flags[slot] = value;
            dirtyFlags.set(slot);
        }
    }

    /**
     * Set or clear a section slot's hidden bit, noting the change.
     *
     * @param slot The slot.
     * @param hidden Whether it is hidden.
     */
    private void setHidden(int slot, boolean hidden) {
        final int word = slot / LodCullMath.BITS_PER_WORD;
        final int bit = 1 << (slot % LodCullMath.BITS_PER_WORD);
        final int old = word < hiddenWords.length ? hiddenWords[word] : 0;
        setWord(word, hidden ? old | bit : old & ~bit);
    }

    /**
     * Set a hidden section word, noting the change.
     *
     * @param word The word.
     * @param value Its bits.
     */
    private void setWord(int word, int value) {
        if (word >= hiddenWords.length) {
            if (value == 0) {
                return;
            }
            hiddenWords = Arrays.copyOf(hiddenWords, Math.max(word + 1, hiddenWords.length * 2));
        }
        if (hiddenWords[word] != value) {
            hiddenWords[word] = value;
            dirtyWords.set(word);
        }
    }

    /**
     * Upload waiting clusters, free released ones, and copy this frame's changed entries and flags
     * into the tables. Render thread, after the overrides are set.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer.
     */
    public void record(@NonNull VulkanState state, @NonNull VkCommandBuffer commandBuffer) {
        arena.record(state, commandBuffer);
        // Only after something they come from changed, as they go through every cell
        if (flagsDirty) {
            flagsDirty = false;
            updateFlags();
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (int slot = dirtyFlags.nextSetBit(0);
                    slot >= 0;
                    slot = dirtyFlags.nextSetBit(slot + 1)) {
                final ByteBuffer out = flagEntries.next(slot);
                out.putInt(out.position(), flags[slot]);
            }
            dirtyFlags.clear();
            for (int word = dirtyWords.nextSetBit(0);
                    word >= 0;
                    word = dirtyWords.nextSetBit(word + 1)) {
                final ByteBuffer out = wordEntries.next(word);
                out.putInt(out.position(), hiddenWords[word]);
            }
            dirtyWords.clear();
            for (int word = dirtyUnitWords.nextSetBit(0);
                    word >= 0;
                    word = dirtyUnitWords.nextSetBit(word + 1)) {
                final ByteBuffer out = unitEntries.next(word);
                out.putInt(out.position(), unitWords[word]);
            }
            dirtyUnitWords.clear();
            final int capacity = ranges.getCapacity();
            // Every slot handed out is covered, so the culling pass never reads past the end
            final int flagCapacity = Math.max(1, Math.max(flags.length, cellSlots.bound()));
            final int wordCapacity =
                    Math.max(
                            1,
                            Math.max(
                                    hiddenWords.length,
                                    (sectionSlots.bound() + LodCullMath.BITS_PER_WORD - 1)
                                            / LodCullMath.BITS_PER_WORD));
            final int unitCapacity =
                    Math.max(
                            1,
                            Math.max(
                                    unitWords.length,
                                    (unitSlots.bound() + LodCullMath.BITS_PER_WORD - 1)
                                            / LodCullMath.BITS_PER_WORD));
            final int pairCapacity = Math.max(1, pairRanges.getCapacity());
            final int brickCapacity = Math.max(1, brickWords.getCapacity());
            if (!clusters.hasWork(capacity, clusterEntries)
                    && !bricks.hasWork(brickCapacity, brickEntries)
                    && !pairs.hasWork(pairCapacity, pairEntries)
                    && !history.hasWork(capacity, historyEntries)
                    && !cellFlags.hasWork(flagCapacity, flagEntries)
                    && !hiddenSections.hasWork(wordCapacity, wordEntries)
                    && !shownUnits.hasWork(unitCapacity, unitEntries)) {
                return;
            }
            DeviceTable.barrierBefore(commandBuffer, stack);
            clusters.record(state, commandBuffer, capacity, clusterEntries, stack);
            history.record(state, commandBuffer, capacity, historyEntries, stack);
            pairs.record(state, commandBuffer, pairCapacity, pairEntries, stack);
            cellFlags.record(state, commandBuffer, flagCapacity, flagEntries, stack);
            hiddenSections.record(state, commandBuffer, wordCapacity, wordEntries, stack);
            shownUnits.record(state, commandBuffer, unitCapacity, unitEntries, stack);
            bricks.record(state, commandBuffer, brickCapacity, brickEntries, stack);
            DeviceTable.barrierAfter(commandBuffer, stack);
        } finally {
            // Kept for the next frame, which fills them again
            unitEntries.clear();
            wordEntries.clear();
            flagEntries.clear();
            clusterEntries.clear();
            historyEntries.clear();
            pairEntries.clear();
            brickEntries.clear();
        }
    }

    /**
     * Write this frame's world table and clear its draw counts, after reading the counts the GPU
     * left there the last time this frame's data was used. Render thread, before anything culls or
     * draws.
     *
     * @param state The Vulkan state.
     * @param frameData The frame's data, which the GPU is done with.
     * @param camera The camera's position, in the world.
     * @param observer Where the cut is seen from, which may be frozen away from the camera.
     * @param heightPixels The height the scene is drawn at.
     * @param colors What the clusters are colored by, for debugging.
     * @param viewID The view being drawn, 0 for the world: only its worlds are drawn, and only
     *     theirs follow the camera. Instances of models are the world's.
     */
    public void prepare(
            @NonNull VulkanState state,
            @NonNull PerFrameData frameData,
            @NonNull Vector3dc camera,
            @NonNull Observer observer,
            int heightPixels,
            DebugVisualizers.@NonNull LodColors colors,
            int viewID) {
        frameData.lodCounts.ensureCapacity((long) COUNTER_COUNT * Integer.BYTES, state);
        final IntBuffer counts = frameData.lodCounts.mappedInts(COUNTER_COUNT);
        final int slotCount = ranges.getCapacity() + Math.max(1, pairRanges.getCapacity());
        for (int list = 0; list < LIST_SLOTS; ++list) {
            final int count = frameData.lodWorldCount > 0 ? counts.get(list) : 0;
            if (count > frameData.lodListRooms[list] && frameData.lodListRooms[list] > 0) {
                log.debug(
                        "Level of detail list {} wanted {} commands with room for {}",
                        list,
                        count,
                        frameData.lodListRooms[list]);
            }
            listRooms[list] = LodCullMath.listRoom(listRooms[list], count, slotCount);
        }
        // After a camera cut the occlusion history is stale, and most of the cut moves from the
        // early lists to the late ones, which are otherwise small: each late list keeps room for
        // what its early one draws
        for (int kind = 0; kind < LIST_SLOTS; kind += LIST_COUNT) {
            listRooms[kind + InstanceDrawUpdate.LIST_SCENE_LATE] =
                    Math.max(
                            listRooms[kind + InstanceDrawUpdate.LIST_SCENE_LATE],
                            listRooms[kind + InstanceDrawUpdate.LIST_SCENE_EARLY]);
        }
        // A new record only when the counts changed, and then at most every few frames: the
        // culling's counts move a little most frames, and only the debug views and gate read them
        if (frameData.lodWorldCount > 0
                && (++framesSinceStats >= STATS_FRAMES || stats == Stats.NONE)
                && !sameStats(stats, counts)) {
            framesSinceStats = 0;
            stats =
                    new Stats(
                            counts.get(COUNTER_SELECTED),
                            counts.get(COUNTER_TRIANGLES),
                            counts.get(COUNTER_OUTSIDE),
                            counts.get(COUNTER_OCCLUDED),
                            counts.get(InstanceDrawUpdate.LIST_SCENE_EARLY)
                                    + counts.get(
                                            CUT_OUT_LISTS + InstanceDrawUpdate.LIST_SCENE_EARLY),
                            counts.get(InstanceDrawUpdate.LIST_SCENE_LATE)
                                    + counts.get(
                                            CUT_OUT_LISTS + InstanceDrawUpdate.LIST_SCENE_LATE),
                            levelCounts(counts, 0),
                            levelCounts(counts, 1),
                            levelCounts(counts, 2));
        }
        for (int i = 0; i < COUNTER_COUNT; ++i) {
            counts.put(i, 0);
        }

        // m11 is 1 / tan(fov / 2), negative with Vulkan's y flip
        final float pixelsPerUnit =
                Math.abs(observer.getProjectionMatrix().m11()) * heightPixels / 2;
        final Vector3dc eye = observer.getPosition();
        final List<World> all = snapshotWorlds();
        final List<Instance> placed = viewID == 0 ? snapshotInstances() : NO_INSTANCES;
        int slots = 0;
        int drawn = 0;
        for (int worldIndex = 0; worldIndex < all.size(); ++worldIndex) {
            final World world = all.get(worldIndex);
            slots = Math.max(slots, world.slot + 1);
            if (world.viewID == viewID && world.visible && world.shown && world.settled) {
                ++drawn;
            }
        }
        for (int instanceIndex = 0; instanceIndex < placed.size(); ++instanceIndex) {
            final Instance instance = placed.get(instanceIndex);
            slots = Math.max(slots, instance.slot + 1);
        }
        final int capacity = ranges.getCapacity();
        final int pairCapacity = Math.max(1, pairRanges.getCapacity());
        frameData.lodCapacity = capacity;
        frameData.lodPairCapacity = pairCapacity;
        long commands = 0;
        for (int list = 0; list < LIST_SLOTS; ++list) {
            final int room = Math.min(listRooms[list], Math.max(1, capacity) + pairCapacity);
            frameData.lodListRooms[list] = room;
            frameData.lodListStarts[list] = (int) commands;
            commands += room;
        }
        frameData.lodWorlds.ensureCapacity(
                (long) Math.max(1, slots) * LodCullMath.WORLD_ENTRY_SIZE, state);
        frameData.lodDrawCommands.ensureCapacity(commands * COMMAND_SIZE, state);
        final ByteBuffer table =
                worldTable(
                        state.frameIndex,
                        frameData.lodWorlds.allocationInfo.pMappedData(),
                        Math.max(1, slots) * LodCullMath.WORLD_ENTRY_SIZE);
        MemoryUtil.memSet(MemoryUtil.memAddress(table), 0, table.capacity());
        for (int worldIndex = 0; worldIndex < all.size(); ++worldIndex) {
            final World world = all.get(worldIndex);
            // A world of another view keeps the eye its own view last gave it, and isn't drawn
            final boolean inView = world.viewID == viewID;
            boolean eyeMoved = false;
            if (inView) {
                // A new array only when the eye moved, as other threads read it
                final double x = eye.x() - world.origin[0];
                final double y = eye.y() - world.origin[1];
                final double z = eye.z() - world.origin[2];
                final double[] last = world.eye;
                if (last[0] != x || last[1] != y || last[2] != z) {
                    world.eye = new double[] {x, y, z};
                    eyeMoved = true;
                }
                world.pixelsPerUnit = pixelsPerUnit;
            }
            putWorld(
                    table,
                    world.slot * LodCullMath.WORLD_ENTRY_SIZE,
                    world,
                    camera,
                    eye,
                    inView && world.visible && world.shown && world.settled,
                    (float) world.thresholdPixels,
                    pixelsPerUnit,
                    colors);
            if (inView
                    && world.modelClusters < 0
                    && (eyeMoved || world.eyes.length != 1 || world.eyes[0] != world.eye)) {
                world.eyes = new double[][] {world.eye};
            }
        }
        // Each instance's entry, and its model's observers for residency
        // Most frames place no instances, so make the map only when some are
        final Map<World, List<double[]>> modelEyes =
                placed.isEmpty() ? Map.of() : new java.util.IdentityHashMap<>();
        final double[] from = {eye.x(), eye.y(), eye.z()};
        for (int instanceIndex = 0; instanceIndex < placed.size(); ++instanceIndex) {
            final Instance instance = placed.get(instanceIndex);
            final World model = instance.model;
            final Placement placement = instance.placement;
            final double[] modelEye =
                    LodCullMath.modelEye(
                            from,
                            placement.position(),
                            placement.rotation(),
                            placement.scale(),
                            model.origin);
            final List<double[]> eyes = modelEyes.computeIfAbsent(model, key -> new ArrayList<>());
            if (!instance.visible) {
                continue;
            }
            eyes.add(modelEye);
            final Piece piece = model.pieces.get(WHOLE);
            if (piece == null || instance.firstPair < 0 || !model.settled) {
                continue;
            }
            ++drawn;
            putInstance(
                    table,
                    instance.slot * LodCullMath.WORLD_ENTRY_SIZE,
                    instance,
                    placement,
                    piece.first,
                    camera,
                    modelEye,
                    (float) model.thresholdPixels,
                    pixelsPerUnit,
                    colors);
            if (instance.shadowed != placement) {
                if (instance.shadowed != null) {
                    invalidate(instance, instance.shadowed);
                }
                invalidate(instance, placement);
                instance.shadowed = placement;
            }
        }
        // Instances are the world's, so a preview leaves their models' eyes as they were
        if (viewID == 0) {
            for (int worldIndex = 0; worldIndex < all.size(); ++worldIndex) {
                final World world = all.get(worldIndex);
                if (world.modelClusters >= 0) {
                    world.eyes = modelEyes.getOrDefault(world, List.of()).toArray(new double[0][]);
                }
            }
        }
        frameData.lodWorldCount = drawn;
    }

    /**
     * Write an instance's entry in the world table, see {@link LodCullMath}.
     *
     * @param out The table.
     * @param base Where the entry starts.
     * @param instance The instance.
     * @param placement Where it is.
     * @param firstEntry Its model's first cluster entry.
     * @param camera The camera's position, in the world.
     * @param modelEye The observer in the model's frame, from its origin.
     * @param thresholdPixels The error threshold.
     * @param pixelsPerUnit Pixels per world unit at distance 1.
     * @param colors What its clusters are colored by, for debugging.
     */
    private static void putInstance(
            @NonNull ByteBuffer out,
            int base,
            @NonNull Instance instance,
            @NonNull Placement placement,
            int firstEntry,
            @NonNull Vector3dc camera,
            double @NonNull [] modelEye,
            float thresholdPixels,
            float pixelsPerUnit,
            DebugVisualizers.@NonNull LodColors colors) {
        // Where the model's origin lands
        final double[] origin =
                LodCullMath.instanceSphere(
                        new double[AXES + 1],
                        placement.position(),
                        placement.rotation(),
                        placement.scale(),
                        instance.model.origin);
        final double[] at = {camera.x(), camera.y(), camera.z()};
        for (int axis = 0; axis < AXES; ++axis) {
            out.putFloat(
                    base + LodCullMath.WORLD_RENDER_OFFSET_OFFSET + axis * Float.BYTES,
                    (float) (origin[axis] - at[axis]));
            out.putFloat(
                    base + LodCullMath.WORLD_EYE_OFFSET + axis * Float.BYTES,
                    (float) modelEye[axis]);
        }
        out.putFloat(
                base + LodCullMath.WORLD_RENDER_OFFSET_OFFSET + AXES * Float.BYTES,
                (float) placement.scale());
        out.putFloat(
                base + LodCullMath.WORLD_EYE_OFFSET + AXES * Float.BYTES,
                GraphicsManager.getSettings().lodShellPixels);
        out.putInt(base + LodCullMath.WORLD_INFO_OFFSET, colors.ordinal());
        out.putInt(base + LodCullMath.WORLD_INFO_OFFSET + Integer.BYTES, 1);
        out.putFloat(base + LodCullMath.WORLD_INFO_OFFSET + 2 * Integer.BYTES, thresholdPixels);
        out.putFloat(base + LodCullMath.WORLD_INFO_OFFSET + 3 * Integer.BYTES, pixelsPerUnit);
        final Quaterniond rotation = placement.rotation();
        out.putFloat(base + LodCullMath.WORLD_ROTATION_OFFSET, (float) rotation.x);
        out.putFloat(base + LodCullMath.WORLD_ROTATION_OFFSET + Float.BYTES, (float) rotation.y);
        out.putFloat(
                base + LodCullMath.WORLD_ROTATION_OFFSET + 2 * Float.BYTES, (float) rotation.z);
        out.putFloat(
                base + LodCullMath.WORLD_ROTATION_OFFSET + 3 * Float.BYTES, (float) rotation.w);
        final int[][] remaps = instance.remaps;
        out.putInt(base + LodCullMath.WORLD_MODEL_OFFSET, firstEntry + 1);
        out.putInt(
                base + LodCullMath.WORLD_MODEL_OFFSET + Integer.BYTES,
                instance.model.modelClusters);
        out.putInt(base + LodCullMath.WORLD_MODEL_OFFSET + 2 * Integer.BYTES, instance.firstPair);
        out.putInt(base + LodCullMath.WORLD_MODEL_OFFSET + 3 * Integer.BYTES, remaps.length);
        for (int i = 0; i < remaps.length; ++i) {
            out.putInt(
                    base + LodCullMath.WORLD_REMAP_FROM_OFFSET + i * Integer.BYTES, remaps[i][0]);
            out.putInt(base + LodCullMath.WORLD_REMAP_TO_OFFSET + i * Integer.BYTES, remaps[i][1]);
        }
    }

    /**
     * Write a world's entry in the world table.
     *
     * @param out The table.
     * @param base Where the entry starts.
     * @param world The world.
     * @param camera The camera's position, in the world.
     * @param eye The observer's position, in the world.
     * @param drawn Whether it is drawn.
     * @param thresholdPixels The world's error threshold.
     * @param pixelsPerUnit Pixels per world unit at distance 1.
     * @param colors What its clusters are colored by, for debugging.
     */
    private static void putWorld(
            @NonNull ByteBuffer out,
            int base,
            @NonNull World world,
            @NonNull Vector3dc camera,
            @NonNull Vector3dc eye,
            boolean drawn,
            float thresholdPixels,
            float pixelsPerUnit,
            DebugVisualizers.@NonNull LodColors colors) {
        final double[] at = {camera.x(), camera.y(), camera.z()};
        final double[] from = {eye.x(), eye.y(), eye.z()};
        for (int axis = 0; axis < AXES; ++axis) {
            final double relative = at[axis] - world.origin[axis];
            final double step = Math.floor(relative * LodVertex.STEPS_PER_UNIT);
            out.putFloat(
                    base + LodCullMath.WORLD_RENDER_OFFSET_OFFSET + axis * Float.BYTES,
                    (float) -relative);
            out.putFloat(
                    base + LodCullMath.WORLD_EYE_OFFSET + axis * Float.BYTES,
                    (float) (from[axis] - world.origin[axis]));
            out.putInt(
                    base + LodCullMath.WORLD_CAMERA_GRID_OFFSET + axis * Integer.BYTES, (int) step);
            out.putFloat(
                    base + LodCullMath.WORLD_CAMERA_FRACTION_OFFSET + axis * Float.BYTES,
                    (float) (relative - step / LodVertex.STEPS_PER_UNIT));
        }
        // How small a coverage volume must be on screen to be drawn as its shell
        out.putFloat(
                base + LodCullMath.WORLD_EYE_OFFSET + AXES * Float.BYTES,
                GraphicsManager.getSettings().lodShellPixels);
        out.putInt(base + LodCullMath.WORLD_INFO_OFFSET, colors.ordinal());
        out.putInt(base + LodCullMath.WORLD_INFO_OFFSET + Integer.BYTES, drawn ? 1 : 0);
        out.putFloat(base + LodCullMath.WORLD_INFO_OFFSET + 2 * Integer.BYTES, thresholdPixels);
        out.putFloat(base + LodCullMath.WORLD_INFO_OFFSET + 3 * Integer.BYTES, pixelsPerUnit);
    }

    /**
     * Whether a frame has any worlds to cull and draw.
     *
     * @param frameData The frame's data.
     * @return True if there are.
     */
    public static boolean hasDraws(@NonNull PerFrameData frameData) {
        return frameData.lodWorldCount > 0;
    }

    /**
     * Draw one list of the frame's clusters with a bound pipeline: as many commands as the culling
     * pass counted, in one call.
     *
     * @param commandBuffer The command buffer, inside the rendering, with the pipeline bound.
     * @param frameData The frame's data.
     * @param pipelineLayout The pipeline's layout.
     * @param worldsOffset Where the world table's address goes in its vertex push constants; the
     *     cluster table's goes right after it.
     * @param list Which list to draw, plus {@link #CUT_OUT_LISTS} for its cut out share or {@link
     *     #VOLUME_LISTS} for its volumes.
     */
    public void draw(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull PerFrameData frameData,
            long pipelineLayout,
            int worldsOffset,
            int list) {
        if (!hasDraws(frameData) || list < 0 || list >= LIST_SLOTS) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindIndexBuffer(commandBuffer, arena.getIndices().buffer, 0, VK_INDEX_TYPE_UINT32);
            Commands.bindVertexBuffer(commandBuffer, 0, arena.getVertices().buffer, 0);
            final ByteBuffer constants = stack.malloc(2 * Long.BYTES);
            constants.putLong(0, frameData.lodWorlds.deviceAddress);
            constants.putLong(Long.BYTES, clusters.getBuffer().deviceAddress);
            vkCmdPushConstants(
                    commandBuffer,
                    pipelineLayout,
                    VK_SHADER_STAGE_VERTEX_BIT,
                    worldsOffset,
                    constants);
            vkCmdDrawIndexedIndirectCount(
                    commandBuffer,
                    frameData.lodDrawCommands.buffer,
                    (long) frameData.lodListStarts[list] * COMMAND_SIZE,
                    frameData.lodCounts.buffer,
                    (long) list * Integer.BYTES,
                    frameData.lodListRooms[list],
                    COMMAND_SIZE);
        }
    }

    /**
     * Free everything. Render thread, with the device idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        if (streamer != null) {
            // Its tasks read the worlds' pieces, so they end before those are dropped
            ThreadStops.stop(streamer, ThreadStops.STOP_WAIT, "LOD streamers");
            streamer = null;
        }
        lock.lock();
        try {
            worlds.clear();
            worldSnapshot = null;
            flagsDirty = true;
            instances.clear();
            instanceSnapshot = null;
        } finally {
            lock.unlock();
        }
        removedWorlds.clear();
        removedInstances.clear();
        pairEntries.free();
        pairEntries = new DeviceTable.Entries(LodCullMath.PAIR_ENTRY_SIZE);
        pairs.cleanup(state);
        clusterEntries.free();
        historyEntries.free();
        clusterEntries = new DeviceTable.Entries(LodCullMath.CLUSTER_ENTRY_SIZE);
        historyEntries = new DeviceTable.Entries(WORD_SIZE);
        shownUnits.cleanup(state);
        hiddenSections.cleanup(state);
        cellFlags.cleanup(state);
        history.cleanup(state);
        clusters.cleanup(state);
        bricks.cleanup(state);
        brickEntries.free();
        brickEntries = new DeviceTable.Entries(CoverageBricks.WORD_BYTES);
        flagEntries.free();
        flagEntries = new DeviceTable.Entries(WORD_SIZE);
        wordEntries.free();
        wordEntries = new DeviceTable.Entries(WORD_SIZE);
        unitEntries.free();
        unitEntries = new DeviceTable.Entries(WORD_SIZE);
        brickRangeOf.clear();
        arena.cleanup(state);
    }
}
