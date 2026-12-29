package com.ikalagaming.graphics.lod;

import com.ikalagaming.graphics.ThreadStops;

import lombok.Getter;
import lombok.NonNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * The level of detail of a changing world, kept as an octree of region cells so that loading,
 * unloading or editing a section rebuilds only a little of it. A cell at level 0 covers a cube of
 * sections and builds its own DAG from them ({@link DagBuilder#buildCell}); a cell at level k
 * covers two by two by two cells of level k - 1 and builds on from their top clusters ({@link
 * DagBuilder#buildParent}), up to one root cell over everything. Each cell locks its own boundary,
 * so cells meet exactly, and its parent unlocks the planes between its children.
 *
 * <p>A changed section marks its level 0 cell dirty; {@link #rebuild()} builds every dirty cell and
 * then every parent above one, bottom up. {@link #snapshot()} flattens the cells into one {@link
 * LodDag}, so cuts, crack checks and the prototype's views work on it unchanged.
 *
 * <p>With a {@link LodCache}, every cell has a key: a hash of everything it is built from, which
 * for a level 0 cell is its sections' leaf meshes and for a parent its children's keys, along with
 * the builder version and the options. A cell whose key is in the cache is read instead of built,
 * and every cell built is saved, so an area seen before loads without building.
 *
 * <p>Not thread safe: one thread changes and rebuilds it. A rebuild builds several cells at once on
 * workers of its own, each cell from inputs gathered beforehand, so the store's own state is only
 * touched by the thread calling it.
 */
public final class LodStore implements AutoCloseable {

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /**
     * Sections along each side of a level 0 cell by default: 64 m cells built in about a third less
     * time than one DAG over the same terrain, with about as few triangles at the top.
     */
    public static final int DEFAULT_CELL_SECTIONS = 4;

    /** Clusters a cell stops at by default, for its parent to take further. */
    public static final int DEFAULT_STOP_AT = 4;

    /**
     * The version of what building makes, part of every cache key. Bump it whenever a change to the
     * builder, the simplifier or anything else changes the cells built from the same input, so
     * cached cells from before are rebuilt.
     */
    public static final int BUILDER_VERSION = 25;

    /** How many child cells a parent spans along each axis. */
    private static final int BRANCHING = 2;

    /**
     * The options' threads for each cell built at once: a cell's build spends much of its time on
     * serial work and on its slowest groups, keeping well under one core busy, so more cells than
     * cores' worth keep the cores busy.
     */
    private static final int THREADS_PER_CELL_AT_ONCE = 2;

    /**
     * Added to level 0 cell indices so they are positive and parents halve them evenly. Its bits
     * alternate, so the planes between level k cells lie about 2^k / 3 cells from the origin, a
     * different place at each level: a fixed grid would have a plane through the origin at every
     * level, and an area straddling it would never come under one root.
     */
    static final int BIAS = 0x55555;

    /** Murmur3's constants for mixing a block into a hash. */
    private static final int MIX_C1 = 0xCC9E_2D51;

    /** Murmur3's second block constant. */
    private static final int MIX_C2 = 0x1B87_3593;

    /** How far Murmur3 turns a block. */
    private static final int MIX_ROTATE = 15;

    /** How far Murmur3 turns the hash after a block. */
    private static final int MIX_ROTATE_HASH = 13;

    /** Murmur3's per-block multiplier. */
    private static final int MIX_M = 5;

    /** Murmur3's per-block addend. */
    private static final int MIX_N = 0xE654_6B64;

    /** Murmur3's finalizer shifts and multipliers. */
    private static final int FINAL_SHIFT_1 = 16;

    /** Murmur3's finalizer's first multiplier. */
    private static final int FINAL_M1 = 0x85EB_CA6B;

    /** Murmur3's finalizer's middle shift. */
    private static final int FINAL_SHIFT_2 = 13;

    /** Murmur3's finalizer's second multiplier. */
    private static final int FINAL_M2 = 0xC2B2_AE35;

    /**
     * Mix one int into a Murmur3 hash.
     *
     * @param h The hash so far.
     * @param k The int.
     * @return The hash with it.
     */
    private static int mixIn(int h, int k) {
        final int mixed = h ^ Integer.rotateLeft(k * MIX_C1, MIX_ROTATE) * MIX_C2;
        return Integer.rotateLeft(mixed, MIX_ROTATE_HASH) * MIX_M + MIX_N;
    }

    /**
     * A well mixed hash of four ints, Murmur3's, for keys whose fields overlap in range: records'
     * own hashes, 31 times one plus the next, collide all over such keys and turn hash maps'
     * buckets into slow trees, as a cell's key and a group index in the hundreds did.
     *
     * @param a The first.
     * @param b The second.
     * @param c The third.
     * @param d The fourth.
     * @return The hash.
     */
    public static int hashOf(int a, int b, int c, int d) {
        int h = mixIn(mixIn(mixIn(mixIn(0, a), b), c), d);
        h ^= h >>> FINAL_SHIFT_1;
        h *= FINAL_M1;
        h ^= h >>> FINAL_SHIFT_2;
        h *= FINAL_M2;
        h ^= h >>> FINAL_SHIFT_1;
        return h;
    }

    /**
     * A section's place in the world, in sections, and its level: 0 for full detail, or a coarse
     * section of a level above, which covers 2^level sections along each side from its corner and
     * stands in for them at a distance. A coarse section and the sections it stands for can be in
     * the store at once, while one hands over to the other.
     *
     * @param x Along x, the corner's.
     * @param y Along y.
     * @param z Along z.
     * @param level 0 for full detail, higher for coarser.
     */
    public record SectionPos(int x, int y, int z, int level) implements Comparable<SectionPos> {

        @Override
        public int hashCode() {
            return hashOf(x, y, z, level);
        }

        // Written out: a record's own equals goes through method handles, which aren't always
        // inlined, and these are compared in every hash lookup of sections
        @Override
        public boolean equals(Object o) {
            return o instanceof SectionPos other
                    && x == other.x
                    && y == other.y
                    && z == other.z
                    && level == other.level;
        }

        /**
         * A full detail section's place.
         *
         * @param x Along x.
         * @param y Along y.
         * @param z Along z.
         */
        public SectionPos(int x, int y, int z) {
            this(x, y, z, 0);
        }

        @Override
        public int compareTo(@NonNull SectionPos o) {
            // Field by field, as comparing arrays made two each time
            int c = Integer.compare(x, o.x);
            if (c == 0) {
                c = Integer.compare(y, o.y);
            }
            if (c == 0) {
                c = Integer.compare(z, o.z);
            }
            return c != 0 ? c : Integer.compare(level, o.level);
        }

        /**
         * The place packed into a long, for maps keyed without objects: {@link #key(int, int, int,
         * int)} of its fields.
         *
         * @return The key.
         */
        public long key() {
            return key(x, y, z, level);
        }

        /**
         * A place packed into a long: 19 bits for each axis and 6 for the level, so places within
         * 2^18 sections of the origin along each axis (about 4,190 km) and levels below 64 have
         * keys of their own.
         *
         * @param x Along x.
         * @param y Along y.
         * @param z Along z.
         * @param level The level.
         * @return The key.
         */
        public static long key(int x, int y, int z, int level) {
            return (x & KEY_AXIS_MASK)
                    | (y & KEY_AXIS_MASK) << KEY_AXIS_BITS
                    | (z & KEY_AXIS_MASK) << (2 * KEY_AXIS_BITS)
                    | (level & KEY_LEVEL_MASK) << (3 * KEY_AXIS_BITS);
        }

        /** Bits of each axis in a {@link #key()}. */
        private static final int KEY_AXIS_BITS = 19;

        /** Keeps an axis's bits. */
        private static final long KEY_AXIS_MASK = (1L << KEY_AXIS_BITS) - 1;

        /** Keeps the level's bits. */
        private static final long KEY_LEVEL_MASK = (1L << (Long.SIZE - 3 * KEY_AXIS_BITS)) - 1;
    }

    /**
     * A cell: its level and its place among the cells of that level.
     *
     * @param level 0 for cells built from sections.
     * @param x Along x, in cells of its level, offset by {@link #BIAS} at level 0.
     * @param y Along y.
     * @param z Along z.
     */
    public record CellKey(int level, int x, int y, int z) implements Comparable<CellKey> {

        /**
         * The cell above this one.
         *
         * @return The parent's key.
         */
        public CellKey parent() {
            return new CellKey(
                    level + 1,
                    Math.floorDiv(x, BRANCHING),
                    Math.floorDiv(y, BRANCHING),
                    Math.floorDiv(z, BRANCHING));
        }

        // Written out: a record's own equals goes through method handles, which aren't always
        // inlined, and level of detail streaming compares cell keys thousands of times a batch
        @Override
        public boolean equals(Object o) {
            return o instanceof CellKey(int otherLevel, int otherX, int otherY, int otherZ)
                    && level == otherLevel
                    && x == otherX
                    && y == otherY
                    && z == otherZ;
        }

        @Override
        public int compareTo(@NonNull CellKey o) {
            // Field by field, as comparing arrays made two each time
            int c = Integer.compare(level, o.level);
            if (c == 0) {
                c = Integer.compare(x, o.x);
            }
            if (c == 0) {
                c = Integer.compare(y, o.y);
            }
            return c != 0 ? c : Integer.compare(z, o.z);
        }
    }

    /**
     * One built cell.
     *
     * @param dag Its DAG. A parent's first clusters are its children's tops.
     * @param inputs Which child cluster each of a parent's first clusters is, empty at level 0.
     * @param leafEdge The average leaf edge length under it.
     * @param sections The section each leaf's section index stands for, empty above level 0.
     */
    record Cell(
            @NonNull LodDag dag,
            @NonNull List<Input> inputs,
            double leafEdge,
            @NonNull List<SectionPos> sections) {

        /**
         * Its top clusters: those nothing in it was made from.
         *
         * @return Their ids in its DAG.
         */
        int[] tops() {
            final List<Integer> out = new ArrayList<>();
            for (int id = 0; id < dag.clusters().size(); ++id) {
                if (dag.consumer(id) < 0) {
                    out.add(id);
                }
            }
            return out.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    /**
     * Which child cluster one of a parent's first clusters is.
     *
     * @param child The child cell.
     * @param cluster The cluster's id in the child's DAG.
     */
    record Input(@NonNull CellKey child, int cluster) {
        // Written out: a record's own equals goes through method handles, which aren't always
        // inlined, and inputs are looked up for every top cluster of every piece
        @Override
        public boolean equals(Object o) {
            return o instanceof Input(CellKey otherChild, int otherCluster)
                    && cluster == otherCluster
                    && child.equals(otherChild);
        }
    }

    /** Where positions are measured from, in the world. */
    private final double[] origin;

    /** Sections along each side of a level 0 cell. */
    @Getter private final int cellSections;

    /** The section size, in world units. */
    private final double sectionSize;

    /** Stop building a cell once this many clusters or fewer are left. */
    private final int stopAt;

    /** How to build, on all the threads the store was given. */
    private final DagBuilder.Options options;

    /** The sections, as leaf meshes. */
    private final SortedMap<SectionPos, LodMesh> sections = new TreeMap<>();

    /** The built cells. */
    private final SortedMap<CellKey, Cell> cells = new TreeMap<>();

    /** Where built cells are read from and saved, or null. */
    private final LodCache cache;

    /** Each built cell's cache key. */
    private final Map<CellKey, String> keys = new HashMap<>();

    /** Cells whose clusters' triangles are kept only in the cache, see {@link #page}. */
    private final Map<CellKey, Paged> pages = new HashMap<>();

    /**
     * How many cells were built rather than read from the cache. -- GETTER -- Cells built.
     *
     * @return The count.
     */
    private final AtomicInteger builtCount = new AtomicInteger();

    /**
     * How many cells were read from the cache. -- GETTER -- Cells read.
     *
     * @return The count.
     */
    private final AtomicInteger loadedCount = new AtomicInteger();

    /**
     * How many cells are built at once. -- GETTER -- Cells built at once.
     *
     * @return The count.
     */
    @Getter private final int cellsAtOnce;

    /**
     * How long a worker of {@link #cellWorkers} or {@link #groupWorkers} waits for more work before
     * it ends, in seconds: long enough to outlast the gaps while a world streams, so its scratch
     * memory is used again, and an idle or dropped store holds no threads.
     */
    private static final int WORKER_IDLE_SECONDS = 30;

    /**
     * The workers cells are built on, kept between builds: a new pool for each batch meant new
     * threads, so the per-thread scratch of reading and simplifying was made over and over.
     */
    private final ExecutorService cellWorkers;

    /**
     * The workers every cell's groups are built on, kept between builds like {@link #cellWorkers}.
     */
    private final ExecutorService groupWorkers;

    /** Level 0 cells whose sections changed since they were built. */
    private final SortedSet<CellKey> dirty = new TreeSet<>();

    /**
     * Cells rebuilt or removed since their parents were last built: level 0 cells, and higher ones
     * whose own parents had to wait, see {@link #rebuild(int, double[], Predicate, Predicate,
     * Collection)}.
     */
    private final SortedSet<CellKey> unparented = new TreeSet<>();

    /**
     * How many times building a cell is tried before it is left as it is until a section under it
     * changes: a failure may pass, as running out of memory does, but one that doesn't would be
     * tried forever.
     */
    static final int MAX_ATTEMPTS = 3;

    /**
     * How many times in a row building each cell failed, for cells it failed for. A changed section
     * forgets the failures of the cells over it.
     */
    private final Map<CellKey, Integer> failures = new HashMap<>();

    /** How many sections each level 0 cell holds, for cells holding any. */
    private final Map<CellKey, Integer> sectionCounts = new HashMap<>();

    /**
     * What one rebuild did.
     *
     * @param built The cells built, bottom up.
     * @param removed The cells taken out.
     * @param stale Cells left in place that stand on children that changed since they were built,
     *     because their level 0 cells aren't all rebuilt yet: every ancestor of a changed level 0
     *     cell that is still there.
     * @param emptied Level 0 cells whose sections all went before they were ever built, so there
     *     was nothing to take out: their sections' removals are done with all the same.
     * @param failed The cells that couldn't be built, which are left as they were.
     */
    public record Rebuilt(
            @NonNull List<CellKey> built,
            @NonNull List<CellKey> removed,
            @NonNull SortedSet<CellKey> stale,
            @NonNull List<CellKey> emptied,
            @NonNull List<Failure> failed) {}

    /**
     * A cell that couldn't be built.
     *
     * @param key The cell.
     * @param cause What went wrong.
     * @param retried Whether a later rebuild tries again, or it is left as it is until a section
     *     under it changes.
     */
    public record Failure(@NonNull CellKey key, @NonNull Throwable cause, boolean retried) {}

    /**
     * One of a cell's own clusters, as the GPU takes it: what it gives way to, and which section a
     * leaf came from.
     *
     * @param local Its id in the cell's DAG.
     * @param info What the cluster is, without its triangles.
     * @param body The cluster with its triangles, or null where the store keeps them only in its
     *     cache, see {@link #body()}.
     * @param parentError The error of the group that consumed it, infinity if none has.
     * @param parentBound That group's sphere, or the cluster's own if none has.
     * @param parentCell The cell holding that group, or null if none has.
     * @param parentGroup That group's id in its cell's DAG, or -1 if none has.
     * @param section The section a leaf came from, or null above level 0.
     * @param volume The coverage volume it is, or null if it is triangles.
     * @param file Where its triangles are in the cache, or null if it holds them.
     */
    public record PieceCluster(
            int local,
            @NonNull ClusterInfo info,
            LodDag.Cluster body,
            double parentError,
            double @NonNull [] parentBound,
            CellKey parentCell,
            int parentGroup,
            SectionPos section,
            CoverageVolume volume,
            ClusterFile file) {

        /**
         * The cluster with its triangles, read from the cache if the store dropped them. Reading is
         * safe from any thread, but slow enough to keep off the render thread.
         *
         * @return The cluster.
         */
        @Override
        public LodDag.Cluster body() {
            return body != null ? body : file.read();
        }

        /**
         * Whether its triangles are only in the cache, to be read by {@link #body()}.
         *
         * @return True if they are.
         */
        public boolean paged() {
            return body == null;
        }

        /**
         * Whether another is consumed by the same group, with the same error and bound. A cell's
         * tops are sent again whenever a cell above it is rebuilt, but most are consumed by a
         * parent that wasn't, and nothing about them changed.
         *
         * @param other The other, such as this cluster as it was before.
         * @return True if their consumers are the same.
         */
        public boolean sameConsumer(@NonNull PieceCluster other) {
            return parentGroup == other.parentGroup
                    && Double.compare(parentError, other.parentError) == 0
                    && Objects.equals(parentCell, other.parentCell)
                    && Arrays.equals(parentBound, other.parentBound);
        }
    }

    /**
     * Start an empty store.
     *
     * @param origin Where positions are measured from, in the world: a section corner, so that
     *     section corners are exact.
     * @param sectionSize The section size, in world units.
     * @param cellSections Sections along each side of a level 0 cell.
     * @param stopAt Stop building a cell once this many clusters or fewer are left.
     * @param options How to build each cell; the lineage is never kept.
     */
    public LodStore(
            double @NonNull [] origin,
            double sectionSize,
            int cellSections,
            int stopAt,
            DagBuilder.@NonNull Options options) {
        this(origin, sectionSize, cellSections, stopAt, options, null);
    }

    /**
     * Start an empty store that reads and saves its cells in a cache.
     *
     * @param origin Where positions are measured from, in the world: a section corner, so that
     *     section corners are exact.
     * @param sectionSize The section size, in world units.
     * @param cellSections Sections along each side of a level 0 cell.
     * @param stopAt Stop building a cell once this many clusters or fewer are left.
     * @param options How to build each cell; the lineage is never kept.
     * @param cache Where cells are read from and saved, or null for none.
     */
    public LodStore(
            double @NonNull [] origin,
            double sectionSize,
            int cellSections,
            int stopAt,
            DagBuilder.@NonNull Options options,
            LodCache cache) {
        this.cache = cache;
        this.origin = origin.clone();
        this.sectionSize = sectionSize;
        this.cellSections = cellSections;
        this.stopAt = stopAt;
        // The options' threads go to cells built at once, each with a few for its groups; together
        // more threads than that, since most of them wait most of the time
        cellsAtOnce = Math.max(1, options.threads() / THREADS_PER_CELL_AT_ONCE);
        cellWorkers = lasting(cellsAtOnce, "LOD cell");
        groupWorkers = lasting(options.threads(), "LOD build");
        this.options =
                new DagBuilder.Options(
                                options.virtualEdgeFactor(),
                                options.lockOpenBorder(),
                                options.threads(),
                                false,
                                options.visibilityReach())
                        .withMergePlanar(options.mergePlanar())
                        .withAverages(options.averages())
                        .withVolumes(options.volumes());
    }

    /**
     * Stop its workers, interrupting a rebuild in progress, and wait a little for them to end. The
     * store can't rebuild afterward. From the thread that rebuilds it, or with that thread stopped.
     */
    @Override
    public void close() {
        // Cells hand their groups to the group workers, so the cells stop first
        ThreadStops.stop(cellWorkers, ThreadStops.STOP_WAIT, "LOD cell workers");
        ThreadStops.stop(groupWorkers, ThreadStops.STOP_WAIT, "LOD build workers");
    }

    /**
     * Add or replace a section's leaf mesh.
     *
     * @param position The section.
     * @param leaves Its mesh, whose origin is the section's corner.
     */
    public void put(@NonNull SectionPos position, @NonNull LodMesh leaves) {
        final CellKey cell = cellOf(position);
        if (sections.put(position, leaves) == null) {
            sectionCounts.merge(cell, 1, Integer::sum);
        }
        forgetFailures(cell);
        dirty.add(cell);
    }

    /**
     * Take a section out.
     *
     * @param position The section.
     * @return True if it was there.
     */
    public boolean remove(@NonNull SectionPos position) {
        if (sections.remove(position) == null) {
            return false;
        }
        final CellKey cell = cellOf(position);
        sectionCounts.computeIfPresent(cell, (key, count) -> count > 1 ? count - 1 : null);
        forgetFailures(cell);
        dirty.add(cell);
        return true;
    }

    /**
     * Forget that building a level 0 cell and those above it failed, as what they are built from
     * changed.
     *
     * @param cell The level 0 cell.
     */
    private void forgetFailures(@NonNull CellKey cell) {
        if (failures.isEmpty()) {
            return;
        }
        for (CellKey up = cell; up.level() <= MAX_LEVELS; up = up.parent()) {
            failures.remove(up);
        }
    }

    /**
     * Count a failure to build a cell.
     *
     * @param failure Which cell, and why.
     * @param failed Receives the failure, with whether the cell is tried again.
     * @return True if it is.
     */
    private boolean countFailure(@NonNull Outcome failure, @NonNull List<Failure> failed) {
        final boolean retried = failures.merge(failure.key(), 1, Integer::sum) < MAX_ATTEMPTS;
        failed.add(new Failure(failure.key(), failure.problem(), retried));
        return retried;
    }

    /**
     * Take a cell out, with everything kept about it.
     *
     * @param key The cell.
     * @return True if it was built.
     */
    private boolean drop(@NonNull CellKey key) {
        keys.remove(key);
        // Pieces handed out already read their triangles without this, see ClusterFile
        pages.remove(key);
        return cells.remove(key) != null;
    }

    /**
     * Put a cell just built in, in place of any there.
     *
     * @param key The cell.
     * @param cell What was built.
     * @param cacheKey Its cache key, or null without one.
     */
    private void keep(@NonNull CellKey key, @NonNull Cell cell, String cacheKey) {
        cells.put(key, cell);
        // Of the cell that was there before
        pages.remove(key);
        failures.remove(key);
        if (cacheKey != null) {
            keys.put(key, cacheKey);
        }
    }

    /**
     * The parents that failed to build too often and every cell above them, which can't be built
     * without them.
     *
     * @return The cells, which may be added to.
     */
    private Set<CellKey> givenUp() {
        final Set<CellKey> out = new HashSet<>();
        for (Map.Entry<CellKey, Integer> failure : failures.entrySet()) {
            if (failure.getKey().level() > 0 && failure.getValue() >= MAX_ATTEMPTS) {
                addWithAbove(out, failure.getKey());
            }
        }
        return out;
    }

    /**
     * Add a cell and every one a rebuild may build above it.
     *
     * @param out Receives the cells; one already there has those above it there too.
     * @param key The cell.
     */
    private static void addWithAbove(@NonNull Set<CellKey> out, @NonNull CellKey key) {
        // Every level a rebuild may build, not only those built so far, as on a first load
        for (CellKey up = key; up.level() <= MAX_LEVELS && out.add(up); up = up.parent()) {
            // Added by the condition
        }
    }

    /**
     * Whether a level 0 cell holds no sections, so building it only takes it out.
     *
     * @param key The cell.
     * @return True if it holds none.
     */
    public boolean isEmpty(@NonNull CellKey key) {
        return !sectionCounts.containsKey(key);
    }

    /**
     * The level 0 cells whose sections changed since they were built.
     *
     * @return The cells, a view.
     */
    public Set<CellKey> dirtyCells() {
        return Collections.unmodifiableSet(dirty);
    }

    /**
     * How far a point is from a cell, to its nearest point.
     *
     * @param key The cell, at any level.
     * @param point The point, in the world.
     * @return The distance, 0 inside it.
     */
    public double distanceTo(@NonNull CellKey key, double @NonNull [] point) {
        final double[][] box = box(key);
        double sum = 0;
        for (int axis = 0; axis < AXES; ++axis) {
            final double p = point[axis] - origin[axis];
            final double d = Math.max(0, Math.max(box[0][axis] - p, p - box[1][axis]));
            sum += d * d;
        }
        return Math.sqrt(sum);
    }

    /**
     * Whether anything changed since the last rebuild.
     *
     * @return True if a rebuild has work to do.
     */
    public boolean isDirty() {
        return !dirty.isEmpty();
    }

    /**
     * Whether a rebuild has anything it may do now: a dirty level 0 cell that is ready, or parents
     * to build once no cell is left dirty.
     *
     * @param ready Which cells may be built now.
     * @param parentsReady Whether parents may be built.
     * @return True if a rebuild would build or take out a cell.
     */
    public boolean hasWork(@NonNull Predicate<CellKey> ready, boolean parentsReady) {
        if (dirty.isEmpty()) {
            return parentsReady && hasParentsToBuild(Set.of());
        }
        for (CellKey key : dirty) {
            if (ready.test(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a rebuild has anything it may do now: a dirty level 0 cell that is ready, or a parent
     * to build that nothing holds back, see {@link #rebuild(int, double[], Predicate, Predicate,
     * Collection)}.
     *
     * @param ready Which cells may be built now.
     * @param holds Which dirty level 0 cells hold back the cells above them.
     * @param waiting Level 0 cells that also hold back the cells above them, such as cells with
     *     sections on the way.
     * @return True if a rebuild would build or take out a cell.
     */
    public boolean hasWork(
            @NonNull Predicate<CellKey> ready,
            @NonNull Predicate<CellKey> holds,
            @NonNull Collection<CellKey> waiting) {
        for (CellKey key : dirty) {
            if (ready.test(key)) {
                return true;
            }
        }
        return !unparented.isEmpty() && hasParentsToBuild(heldBack(holds, waiting));
    }

    /**
     * Whether any parent above a changed cell may be built now.
     *
     * @param held Cells that wait.
     * @return True if one may, neither waiting nor given up on.
     */
    private boolean hasParentsToBuild(@NonNull Set<CellKey> held) {
        final Set<CellKey> givenUp = givenUp();
        for (CellKey key : unparented) {
            final CellKey parent = key.parent();
            if (!held.contains(parent) && !givenUp.contains(parent)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The cells above the level 0 cells that hold them back: dirty cells that hold, and the waiting
     * ones.
     *
     * @param holds Which dirty level 0 cells hold back the cells above them.
     * @param waiting Level 0 cells that also hold back the cells above them.
     * @return Every cell above them.
     */
    private Set<CellKey> heldBack(
            @NonNull Predicate<CellKey> holds, @NonNull Collection<CellKey> waiting) {
        final Set<CellKey> held = new HashSet<>();
        final List<CellKey> from = new ArrayList<>(waiting);
        for (CellKey key : dirty) {
            if (holds.test(key)) {
                from.add(key);
            }
        }
        for (CellKey key : from) {
            addWithAbove(held, key.parent());
        }
        return held;
    }

    /** More levels than a store ever builds: cell coordinates are ints, halved at each level. */
    private static final int MAX_LEVELS = Integer.SIZE;

    /**
     * How many cells are built.
     *
     * @return The count, over all levels.
     */
    public int cellCount() {
        return cells.size();
    }

    /**
     * The level 0 cell a section is in.
     *
     * @param position The section.
     * @return The cell.
     */
    public CellKey cellOf(@NonNull SectionPos position) {
        return new CellKey(
                0,
                Math.floorDiv(position.x(), cellSections) + BIAS,
                Math.floorDiv(position.y(), cellSections) + BIAS,
                Math.floorDiv(position.z(), cellSections) + BIAS);
    }

    /**
     * Build every dirty cell, then every parent above a rebuilt or vanished cell, up to the root.
     *
     * @return The keys of the cells built, bottom up.
     * @throws IllegalStateException If a cell failed to build. The others are built all the same.
     */
    public List<CellKey> rebuild() {
        final Rebuilt rebuilt = rebuild(Integer.MAX_VALUE, new double[AXES]);
        if (!rebuilt.failed().isEmpty()) {
            throw new IllegalStateException(
                    "A level of detail cell failed to build", rebuilt.failed().getFirst().cause());
        }
        return rebuilt.built();
    }

    /**
     * Build up to some of the dirty level 0 cells, nearest a point first, and once none is left
     * dirty, every parent above a cell rebuilt or removed since parents were last built, up to the
     * root. Until then, the parents of changed cells are left as they were and reported stale.
     *
     * @param maxCells The most level 0 cells to build.
     * @param near The point to build nearest to, in the world.
     * @return What was built and taken out, and which cells are stale.
     */
    public Rebuilt rebuild(int maxCells, double @NonNull [] near) {
        return rebuild(maxCells, near, key -> true, true);
    }

    /**
     * Build up to some of the dirty level 0 cells that are ready, nearest a point first, and once
     * none is left dirty and parents may be built, every parent above a cell rebuilt or removed
     * since parents were last built, up to the root. Cells that aren't ready stay dirty, and their
     * parents wait for them.
     *
     * @param maxCells The most level 0 cells to build.
     * @param near The point to build nearest to, in the world.
     * @param ready Which dirty level 0 cells may be built now.
     * @param parentsReady Whether parents may be built, such as when no section is still to come.
     * @return What was built and taken out, and which cells are stale.
     */
    public Rebuilt rebuild(
            int maxCells,
            double @NonNull [] near,
            @NonNull Predicate<CellKey> ready,
            boolean parentsReady) {
        return rebuild(maxCells, near, ready, parentsReady ? key -> true : null, List.of(), true);
    }

    /**
     * Build up to some of the dirty level 0 cells that are ready, nearest a point first, then the
     * parents above cells rebuilt or removed that nothing holds back: a parent waits while a level
     * 0 cell under it is dirty and holds, or waiting, so it is built once over all of them rather
     * than again for each. Parents elsewhere go ahead, so a world that keeps changing in one place,
     * such as one streamed around a moving camera, still has its parents built everywhere else.
     * Cells that aren't ready stay dirty.
     *
     * <p>A cell that fails to build is left as it was and doesn't hold up the others. The next
     * rebuilds try it again, up to {@link #MAX_ATTEMPTS} times in all.
     *
     * @param maxCells The most level 0 cells to build.
     * @param near The point to build nearest to, in the world.
     * @param ready Which dirty level 0 cells may be built now.
     * @param holds Which dirty level 0 cells hold back the cells above them: those that will be
     *     built soon, not those left for later, such as far ones.
     * @param waiting Level 0 cells that also hold back the cells above them, such as cells with
     *     sections on the way.
     * @return What was built and taken out, and which cells are stale.
     */
    public Rebuilt rebuild(
            int maxCells,
            double @NonNull [] near,
            @NonNull Predicate<CellKey> ready,
            @NonNull Predicate<CellKey> holds,
            @NonNull Collection<CellKey> waiting) {
        return rebuild(maxCells, near, ready, holds, waiting, false);
    }

    /**
     * See {@link #rebuild(int, double[], Predicate, Predicate, Collection)}.
     *
     * @param maxCells The most level 0 cells to build.
     * @param near The point to build nearest to, in the world.
     * @param ready Which dirty level 0 cells may be built now.
     * @param holds Which dirty level 0 cells hold back the cells above them, or null to build no
     *     parents.
     * @param waiting Level 0 cells that also hold back the cells above them.
     * @param wholeLevels Whether parents wait until no level 0 cell is dirty, as they always did.
     * @return What was built and taken out, and which cells are stale.
     */
    private Rebuilt rebuild(
            int maxCells,
            double @NonNull [] near,
            @NonNull Predicate<CellKey> ready,
            Predicate<CellKey> holds,
            @NonNull Collection<CellKey> waiting,
            boolean wholeLevels) {
        final List<CellKey> built = new ArrayList<>();
        final List<CellKey> removed = new ArrayList<>();
        final List<CellKey> emptied = new ArrayList<>();
        final List<Failure> failed = new ArrayList<>();
        final List<CellKey> order = new ArrayList<>();
        for (CellKey key : dirty) {
            if (ready.test(key)) {
                order.add(key);
            }
        }
        order.sort(Comparator.comparingDouble(key -> distanceSquared(key, near)));
        // What each cell is built from, gathered here, since the workers don't touch the store
        final List<LeafJob> jobs = new ArrayList<>();
        for (CellKey key : order) {
            // Cells left with no sections only need taking out, which costs nothing, so they
            // don't count toward the cells built: a world streamed around a moving observer
            // empties cells behind it as fast as it fills cells ahead
            final boolean empty = isEmpty(key);
            if (!empty && jobs.size() >= maxCells) {
                continue;
            }
            dirty.remove(key);
            final List<SectionPos> positions = new ArrayList<>();
            final List<LodMesh> inside = empty ? List.of() : sectionsIn(key, positions);
            if (inside.isEmpty()) {
                sectionCounts.remove(key);
                if (drop(key)) {
                    unparented.add(key);
                    removed.add(key);
                } else {
                    emptied.add(key);
                }
                continue;
            }
            final String cacheKey = cache == null ? null : leafKey(key, inside, positions);
            jobs.add(new LeafJob(key, inside, List.copyOf(positions), cacheKey, box(key)));
        }
        for (Outcome leaf : buildAll(jobs, this::buildLeaf)) {
            if (leaf.cell() == null) {
                if (countFailure(leaf, failed)) {
                    dirty.add(leaf.key());
                }
                continue;
            }
            keep(leaf.key(), leaf.cell(), leaf.cacheKey());
            unparented.add(leaf.key());
            built.add(leaf.key());
        }
        if (holds != null && !unparented.isEmpty() && (!wholeLevels || dirty.isEmpty())) {
            buildParents(built, removed, failed, heldBack(holds, waiting));
        }
        final SortedSet<CellKey> stale = new TreeSet<>();
        for (CellKey key : unparented) {
            for (CellKey up = key.parent(); cells.containsKey(up); up = up.parent()) {
                stale.add(up);
            }
        }
        return new Rebuilt(built, removed, stale, emptied, failed);
    }

    /**
     * How far a point is from a level 0 cell's center, squared.
     *
     * @param key The cell.
     * @param point The point, in the world.
     * @return The distance squared.
     */
    private double distanceSquared(@NonNull CellKey key, double @NonNull [] point) {
        final double[][] box = box(key);
        double sum = 0;
        for (int axis = 0; axis < AXES; ++axis) {
            final double d = (box[0][axis] + box[1][axis]) / 2 + origin[axis] - point[axis];
            sum += d * d;
        }
        return sum;
    }

    /**
     * Build every parent above a level 0 cell changed since parents were last built, level by
     * level, until one cell covers everything.
     *
     * @param built Receives the cells built.
     * @param removed Receives the cells taken out.
     * @param failed Receives the cells that couldn't be built. Those above them wait, and the cells
     *     under them stay unparented, so the next rebuild tries them again.
     * @param held Cells that wait: they aren't built, and the cells changed under them stay
     *     unparented.
     */
    private void buildParents(
            @NonNull List<CellKey> built,
            @NonNull List<CellKey> removed,
            @NonNull List<Failure> failed,
            @NonNull Set<CellKey> held) {
        final SortedSet<CellKey> changed = new TreeSet<>(unparented);
        final SortedSet<CellKey> waiting = new TreeSet<>();
        // What failed to build and all above it, which is left as it is
        final Set<CellKey> blocked = givenUp();
        // Whether a cell of a level so far failed and isn't there, so one cell needn't be the root
        boolean lacking = false;
        for (int level = 0; ; ++level) {
            final List<CellKey> atLevel = keysAt(level);
            if (atLevel.isEmpty() && level > 0) {
                // Every parent of the level below waits: the cells above wait with them
                break;
            }
            if (atLevel.size() <= 1 && !lacking) {
                // This is the root, or there is nothing: no cell above it is needed any more
                final int root = atLevel.isEmpty() ? -1 : level;
                final Iterator<CellKey> it = cells.tailMap(firstAt(root + 1)).keySet().iterator();
                while (it.hasNext()) {
                    final CellKey key = it.next();
                    // A held cell above only waits for the cells under it to come
                    if (!held.contains(key)) {
                        it.remove();
                        keys.remove(key);
                        pages.remove(key);
                        removed.add(key);
                    }
                }
                // One that failed and also waits stays, so what changed under it is kept in mind
                for (CellKey key : changed) {
                    if (key.level() == level
                            && blocked.contains(key.parent())
                            && held.contains(key.parent())) {
                        waiting.add(key);
                    }
                }
                // The others that failed above the root aren't needed any more either
                failures.keySet()
                        .removeIf(key -> key.level() > Math.max(root, 0) && !held.contains(key));
                break;
            }
            final SortedSet<CellKey> parents = new TreeSet<>();
            for (CellKey key : atLevel) {
                parents.add(key.parent());
            }
            final SortedSet<CellKey> nextChanged = new TreeSet<>();
            for (CellKey key : changed) {
                if (key.level() != level) {
                    continue;
                }
                if (held.contains(key.parent()) || blocked.contains(key.parent())) {
                    waiting.add(key);
                } else {
                    nextChanged.add(key.parent());
                }
            }
            // Parents no child needs any more, whose own parents then change
            for (CellKey key : keysAt(level + 1)) {
                if (!parents.contains(key)) {
                    drop(key);
                    removed.add(key);
                    changed.add(key);
                }
            }
            final List<ParentJob> jobs = new ArrayList<>();
            for (CellKey parent : parents) {
                if (held.contains(parent)
                        || blocked.contains(parent)
                        || (cells.containsKey(parent) && !nextChanged.contains(parent))) {
                    continue;
                }
                jobs.add(parentJob(parent));
            }
            // The parents of a level stand on the level below, done, and not on each other
            for (Outcome outcome : buildAll(jobs, this::buildParent)) {
                final CellKey parent = outcome.key();
                if (outcome.cell() == null) {
                    countFailure(outcome, failed);
                    addWithAbove(blocked, parent);
                    for (CellKey key : atLevel) {
                        if (key.parent().equals(parent)) {
                            waiting.add(key);
                        }
                    }
                    continue;
                }
                keep(parent, outcome.cell(), outcome.cacheKey());
                changed.add(parent);
                built.add(parent);
            }
            for (CellKey parent : parents) {
                lacking |= blocked.contains(parent) && !cells.containsKey(parent);
            }
        }
        unparented.clear();
        unparented.addAll(waiting);
    }

    /**
     * A built cell.
     *
     * @param key The cell.
     * @return It, or null if it isn't built.
     */
    Cell built(@NonNull CellKey key) {
        return cells.get(key);
    }

    /**
     * A built cell's cache key.
     *
     * @param key The cell.
     * @return Its key, or null without a cache.
     */
    String cacheKey(@NonNull CellKey key) {
        return keys.get(key);
    }

    /**
     * Whether a cell is built.
     *
     * @param key The cell.
     * @return True if it is.
     */
    public boolean contains(@NonNull CellKey key) {
        return cells.containsKey(key);
    }

    /**
     * Roughly how many bytes it holds: its sections' meshes and its cells' DAGs, for memory
     * reports. Whoever owns the store calls it.
     *
     * @return The bytes.
     */
    public long heldBytes() {
        long bytes = 0;
        for (LodMesh mesh : sections.values()) {
            bytes += mesh.heldBytes();
        }
        for (Cell cell : cells.values()) {
            bytes += cell.dag().heldBytes();
        }
        return bytes;
    }

    /**
     * The built cells' keys.
     *
     * @return The keys, in order. Don't modify them.
     */
    public Set<CellKey> cellKeys() {
        return Collections.unmodifiableSet(cells.keySet());
    }

    /**
     * A cell's own clusters, as the GPU takes them: everything but its first clusters, which are
     * its children's, each with the group that consumed it, in this cell or above it. A cluster
     * that is a top of a cell and of its parent too is consumed further up, if anywhere.
     *
     * @param key The cell, which must be built.
     * @return Its clusters, in id order.
     */
    public List<PieceCluster> piece(@NonNull CellKey key) {
        final Cell cell = cells.get(key);
        final List<PieceCluster> out = new ArrayList<>();
        final LodDag dag = cell.dag();
        final Map<CellKey, Map<Input, Integer>> inputIndices = new HashMap<>();
        for (int local = cell.inputs().size(); local < dag.clusters().size(); ++local) {
            out.add(pieceCluster(key, cell, local, inputIndices));
        }
        return out;
    }

    /**
     * How many of a cell's first clusters are its children's, which its piece leaves out.
     *
     * @param key The cell, which must be built.
     * @return The count.
     */
    public int inputCount(@NonNull CellKey key) {
        return cells.get(key).inputs().size();
    }

    /**
     * The top clusters whose consumer may have changed in a rebuild, with what consumes them now,
     * by cell, for the cells that weren't rebuilt themselves. A top's consumer is found going up
     * the cells that take it in as an input until one consumes it, so it changes only if one of
     * those was rebuilt or taken out: those of a rebuilt cell's inputs, followed down to the cell
     * whose own cluster each is, and every top of the cells under one taken out. Sending every
     * cell's tops after any parent was rebuilt, as most streaming batches rebuild the root, was
     * thousands a batch.
     *
     * @param built The cells just built.
     * @param removed The cells just taken out.
     * @return The tops, by cell in key order, each cell's in id order.
     */
    public SortedMap<CellKey, List<PieceCluster>> changedTops(
            @NonNull Set<CellKey> built, @NonNull Collection<CellKey> removed) {
        final Map<CellKey, BitSet> affected = new HashMap<>();
        for (CellKey key : built) {
            final Cell cell = key.level() > 0 ? cells.get(key) : null;
            if (cell == null) {
                continue;
            }
            for (Input input : cell.inputs()) {
                // Down through the children that pass it on, to the cell it is its own in
                Input at = input;
                Cell child = cells.get(at.child());
                while (child != null && at.cluster() < child.inputs().size()) {
                    at = child.inputs().get(at.cluster());
                    child = cells.get(at.child());
                }
                if (child != null && !built.contains(at.child())) {
                    affected.computeIfAbsent(at.child(), k -> new BitSet()).set(at.cluster());
                }
            }
        }
        final Set<CellKey> gone = new HashSet<>();
        int highest = 0;
        for (CellKey key : removed) {
            if (key.level() > 0) {
                gone.add(key);
                highest = Math.max(highest, key.level());
            }
        }
        if (!gone.isEmpty()) {
            for (Map.Entry<CellKey, Cell> entry : cells.headMap(firstAt(highest)).entrySet()) {
                if (built.contains(entry.getKey()) || !isUnder(entry.getKey(), gone, highest)) {
                    continue;
                }
                final Cell cell = entry.getValue();
                final BitSet own = affected.computeIfAbsent(entry.getKey(), k -> new BitSet());
                for (int local : cell.tops()) {
                    if (local >= cell.inputs().size()) {
                        own.set(local);
                    }
                }
            }
        }
        final SortedMap<CellKey, List<PieceCluster>> out = new TreeMap<>();
        final Map<CellKey, Map<Input, Integer>> inputIndices = new HashMap<>();
        for (Map.Entry<CellKey, BitSet> entry : affected.entrySet()) {
            final Cell cell = cells.get(entry.getKey());
            final BitSet locals = entry.getValue();
            final List<PieceCluster> tops = new ArrayList<>(locals.cardinality());
            for (int local = locals.nextSetBit(0);
                    local >= 0;
                    local = locals.nextSetBit(local + 1)) {
                tops.add(pieceCluster(entry.getKey(), cell, local, inputIndices));
            }
            if (!tops.isEmpty()) {
                out.put(entry.getKey(), tops);
            }
        }
        return out;
    }

    /**
     * Whether a cell is under any of some cells.
     *
     * @param key The cell.
     * @param above The cells that might be above it.
     * @param highest The highest level among them.
     * @return True if one of them is an ancestor of it.
     */
    private static boolean isUnder(@NonNull CellKey key, @NonNull Set<CellKey> above, int highest) {
        for (CellKey up = key.parent(); up.level() <= highest; up = up.parent()) {
            if (above.contains(up)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Where a cluster is among a cell's inputs, looked up through an index of them made once per
     * cell for the caller, since cells hold thousands.
     *
     * @param inputIndices The caller's indices, by cell.
     * @param key The cell.
     * @param cell The cell's data.
     * @param input The cluster, as an input.
     * @return Its place, or -1 if it isn't one.
     */
    private static int inputIndex(
            @NonNull Map<CellKey, Map<Input, Integer>> inputIndices,
            @NonNull CellKey key,
            @NonNull Cell cell,
            @NonNull Input input) {
        final Map<Input, Integer> index =
                inputIndices.computeIfAbsent(
                        key,
                        k -> {
                            final List<Input> inputs = cell.inputs();
                            final Map<Input, Integer> made = new HashMap<>(inputs.size() * 2);
                            for (int i = 0; i < inputs.size(); ++i) {
                                // The first place, as indexOf found it
                                made.putIfAbsent(inputs.get(i), i);
                            }
                            return made;
                        });
        return index.getOrDefault(input, -1);
    }

    /**
     * A cell whose clusters' triangles, but for its tops', are kept only in its cache file.
     *
     * @param cell The cell, as it was when its clusters were dropped.
     * @param file Its cache file.
     * @param starts Where each cluster's record starts in the file, then where the last ends.
     * @param infos What each cluster is.
     * @param hollow Which clusters' triangles were dropped.
     */
    private record Paged(
            @NonNull Cell cell,
            java.nio.file.@NonNull Path file,
            long @NonNull [] starts,
            @NonNull ClusterInfo @NonNull [] infos,
            boolean @NonNull [] hollow) {}

    /**
     * Keep a built cell's clusters' triangles only in its cache file, all but its tops, which its
     * parent is built from: what the renderer needs of the rest it reads back when it makes their
     * meshes, see {@link PieceCluster#body()}. The file is kept from eviction. Nothing happens
     * without a cache, or if the cell's file can't be found or doesn't match it.
     *
     * @param key The cell.
     * @return True if its triangles were dropped.
     */
    public boolean page(@NonNull CellKey key) {
        final Cell cell = cells.get(key);
        final String cacheKey = keys.get(key);
        if (cache == null || cell == null || cacheKey == null || paged(key, cell) != null) {
            return false;
        }
        final java.nio.file.Path file = cache.fileOf(cacheKey);
        final long[] starts;
        try {
            starts = LodCellFile.clusterPlaces(file);
        } catch (RuntimeException e) {
            return false;
        }
        final LodDag dag = cell.dag();
        if (starts.length != dag.clusters().size() + 1) {
            return false;
        }
        final ClusterInfo[] infos = new ClusterInfo[dag.clusters().size()];
        final boolean[] hollow = new boolean[infos.length];
        Arrays.fill(hollow, true);
        for (int top : cell.tops()) {
            hollow[top] = false;
        }
        cache.pin(file);
        for (int id = 0; id < infos.length; ++id) {
            infos[id] = ClusterInfo.of(dag.clusters().get(id));
            if (hollow[id]) {
                dag.hollow(id);
            }
        }
        pages.put(key, new Paged(cell, file, starts, infos, hollow));
        return true;
    }

    /**
     * How many cells it keeps the paging of, see {@link #page}, for tests.
     *
     * @return The count.
     */
    int pageCount() {
        return pages.size();
    }

    /**
     * A cell's paging, if it is the cell paged.
     *
     * @param key The cell.
     * @param cell Its data now.
     * @return How it is paged, or null if it isn't.
     */
    private Paged paged(@NonNull CellKey key, @NonNull Cell cell) {
        final Paged paged = pages.get(key);
        if (paged == null) {
            return null;
        }
        if (paged.cell() != cell) {
            // Built again since
            pages.remove(key);
            return null;
        }
        return paged;
    }

    /**
     * One of a cell's own clusters with the group that consumed it.
     *
     * @param key The cell.
     * @param cell The cell's data.
     * @param local The cluster's id in it.
     * @param inputIndices The caller's indices of cells' inputs, see {@link #inputIndex}.
     * @return The cluster.
     */
    private PieceCluster pieceCluster(
            @NonNull CellKey key,
            @NonNull Cell cell,
            int local,
            @NonNull Map<CellKey, Map<Input, Integer>> inputIndices) {
        final Paged paged = paged(key, cell);
        final boolean hollow = paged != null && paged.hollow()[local];
        final LodDag.Cluster stored = cell.dag().clusters().get(local);
        final ClusterInfo info = paged != null ? paged.infos()[local] : ClusterInfo.of(stored);
        final LodDag.Cluster cluster = hollow ? null : stored;
        final ClusterFile file =
                hollow
                        ? new ClusterFile(
                                paged.file(), paged.starts()[local], paged.starts()[local + 1])
                        : null;
        final CoverageVolume volume = cell.dag().volumeOf(local);
        final SectionPos section =
                key.level() == 0 && info.section() >= 0
                        ? cell.sections().get(info.section())
                        : null;
        // Up the cells until one consumes it
        CellKey at = key;
        Cell atCell = cell;
        int atLocal = local;
        while (true) {
            final int group = atCell.dag().consumer(atLocal);
            if (group >= 0) {
                final LodDag.Group g = atCell.dag().groups().get(group);
                return new PieceCluster(
                        local, info, cluster, g.error(), g.bound(), at, group, section, volume,
                        file);
            }
            final CellKey up = at.parent();
            final Cell upCell = cells.get(up);
            final int upLocal =
                    upCell == null
                            ? -1
                            : inputIndex(inputIndices, up, upCell, new Input(at, atLocal));
            if (upLocal < 0) {
                return new PieceCluster(
                        local,
                        info,
                        cluster,
                        Double.POSITIVE_INFINITY,
                        info.bound(),
                        null,
                        -1,
                        section,
                        volume,
                        file);
            }
            at = up;
            atCell = upCell;
            atLocal = upLocal;
        }
    }

    /** What a cell is built from. */
    private interface Job {
        /**
         * The cell.
         *
         * @return Its key.
         */
        CellKey key();

        /**
         * The cell's cache key.
         *
         * @return The key, or null without a cache.
         */
        String cacheKey();
    }

    /**
     * What came of building a cell.
     *
     * @param key The cell.
     * @param cacheKey Its cache key, or null without a cache.
     * @param cell The cell, or null if it failed.
     * @param problem Why it failed, or null if it didn't.
     */
    private record Outcome(@NonNull CellKey key, String cacheKey, Cell cell, Throwable problem) {}

    /**
     * What a level 0 cell is built from.
     *
     * @param key The cell.
     * @param inside Its sections' meshes, in position order.
     * @param positions Their positions.
     * @param cacheKey Its cache key, or null without a cache.
     * @param box Its box, relative to the origin.
     */
    private record LeafJob(
            @NonNull CellKey key,
            @NonNull List<LodMesh> inside,
            @NonNull List<SectionPos> positions,
            String cacheKey,
            double @NonNull [] @NonNull [] box)
            implements Job {}

    /**
     * What a parent cell is built from.
     *
     * @param key The parent.
     * @param tops Its children's tops.
     * @param inputs Where each top came from.
     * @param leafEdge Its children's average leaf edge.
     * @param cacheKey Its cache key, or null without a cache.
     * @param box Its box, relative to the origin.
     */
    private record ParentJob(
            @NonNull CellKey key,
            @NonNull List<LodDag.Cluster> tops,
            @NonNull List<CoverageVolume> volumes,
            @NonNull List<Input> inputs,
            double leafEdge,
            String cacheKey,
            double @NonNull [] @NonNull [] box)
            implements Job {}

    /**
     * Build cells, several at once on workers of their own when there is more than one, the results
     * in the same order. One that fails doesn't stop the others. Interrupting the calling thread
     * stops them all.
     *
     * @param jobs What each cell is built from.
     * @param build Builds one cell on the workers given, and must not touch the store's state.
     * @param <J> The kind of job.
     * @return What came of each.
     * @throws CancellationException If the calling thread was interrupted.
     */
    private <J extends Job> List<Outcome> buildAll(
            @NonNull List<J> jobs, @NonNull BiFunction<J, Workers, Cell> build) {
        final List<Outcome> out = new ArrayList<>(jobs.size());
        // Every cell's groups go to one pool of all the threads, so the cells still building when
        // others are done get their workers, rather than each keeping its share to the end
        final Workers each = new Workers(options, groupWorkers);
        if (jobs.size() <= 1 || cellsAtOnce <= 1) {
            for (J job : jobs) {
                try {
                    out.add(outcome(job, build.apply(job, each), null));
                } catch (RuntimeException e) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw interrupted();
                    }
                    out.add(outcome(job, null, e));
                }
            }
            return out;
        }
        final List<Future<Cell>> futures = new ArrayList<>(jobs.size());
        try {
            for (J job : jobs) {
                futures.add(cellWorkers.submit(() -> build.apply(job, each)));
            }
            for (int i = 0; i < futures.size(); ++i) {
                try {
                    out.add(outcome(jobs.get(i), futures.get(i).get(), null));
                } catch (ExecutionException e) {
                    out.add(outcome(jobs.get(i), null, e.getCause()));
                }
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw interrupted();
        } finally {
            // Interrupts the cells still building if this thread was interrupted; each cancels its
            // own groups, see DagBuilder.cancelAll
            DagBuilder.cancelAll(futures);
        }
    }

    /**
     * What came of a job.
     *
     * @param job The job.
     * @param cell The cell, or null if it failed.
     * @param problem Why it failed, or null if it didn't.
     * @return The outcome.
     */
    private static Outcome outcome(@NonNull Job job, Cell cell, Throwable problem) {
        return new Outcome(job.key(), job.cacheKey(), cell, problem);
    }

    /**
     * What building throws when its thread was interrupted, which is no cell's failure.
     *
     * @return The exception.
     */
    private static CancellationException interrupted() {
        return new CancellationException("Building level of detail cells was interrupted");
    }

    /**
     * Make a pool whose workers end once idle for {@link #WORKER_IDLE_SECONDS}.
     *
     * @param threads How many workers at most.
     * @param name What its threads are called.
     * @return The pool.
     */
    private static ExecutorService lasting(int threads, @NonNull String name) {
        final ThreadPoolExecutor pool =
                new ThreadPoolExecutor(
                        threads,
                        threads,
                        WORKER_IDLE_SECONDS,
                        TimeUnit.SECONDS,
                        new LinkedBlockingQueue<>(),
                        DagBuilder.daemonThreads(name));
        pool.allowCoreThreadTimeOut(true);
        return ThreadStops.track(pool);
    }

    /**
     * How to build a cell, and on what.
     *
     * @param options How to build.
     * @param groups The workers its groups are built on, shared with the other cells built at once,
     *     or null for workers of its own.
     */
    private record Workers(DagBuilder.@NonNull Options options, ExecutorService groups) {}

    /**
     * Build a level 0 cell, or read it from the cache. On a worker.
     *
     * @param job What it is built from.
     * @param each How to build it, and on what.
     * @return The cell.
     */
    private Cell buildLeaf(@NonNull LeafJob job, @NonNull Workers each) {
        final Cell loaded = cached(job.key(), job.cacheKey());
        if (loaded != null) {
            return loaded;
        }
        final LodDag dag =
                each.groups() == null
                        ? DagBuilder.buildCell(
                                job.inside(),
                                origin,
                                job.box()[0],
                                job.box()[1],
                                stopAt,
                                each.options())
                        : DagBuilder.buildCell(
                                job.inside(),
                                origin,
                                job.box()[0],
                                job.box()[1],
                                stopAt,
                                each.options(),
                                each.groups());
        final Cell cell = new Cell(dag, List.of(), dag.getLeafEdge(), job.positions());
        builtCount.incrementAndGet();
        save(job.key(), job.cacheKey(), cell);
        return cell;
    }

    /**
     * Gather what a parent cell is built from: its children's tops, which must all be built.
     *
     * @param key The parent.
     * @return What it is built from.
     */
    private ParentJob parentJob(@NonNull CellKey key) {
        final String cacheKey = cache == null ? null : parentKey(key);
        final List<LodDag.Cluster> tops = new ArrayList<>();
        final List<CoverageVolume> volumes = new ArrayList<>();
        final List<Input> inputs = new ArrayList<>();
        double edges = 0;
        final List<CellKey> children = childrenOf(key);
        for (CellKey child : children) {
            final Cell cell = cells.get(child);
            for (int id : cell.tops()) {
                tops.add(cell.dag().clusters().get(id));
                volumes.add(cell.dag().volumeOf(id));
                inputs.add(new Input(child, id));
            }
            edges += cell.leafEdge();
        }
        return new ParentJob(
                key, tops, volumes, inputs, edges / children.size(), cacheKey, box(key));
    }

    /**
     * Build a parent cell from its children's tops, or read it from the cache. On a worker.
     *
     * @param job What it is built from.
     * @param each How to build it, and on what.
     * @return The cell.
     */
    private Cell buildParent(@NonNull ParentJob job, @NonNull Workers each) {
        final Cell loaded = cached(job.key(), job.cacheKey());
        if (loaded != null) {
            return loaded;
        }
        final LodDag dag =
                each.groups() == null
                        ? DagBuilder.buildParent(
                                job.tops(),
                                job.volumes(),
                                job.leafEdge(),
                                origin,
                                job.box()[0],
                                job.box()[1],
                                stopAt,
                                each.options())
                        : DagBuilder.buildParent(
                                job.tops(),
                                job.volumes(),
                                job.leafEdge(),
                                origin,
                                job.box()[0],
                                job.box()[1],
                                stopAt,
                                each.options(),
                                each.groups());
        final Cell cell = new Cell(dag, List.copyOf(job.inputs()), job.leafEdge(), List.of());
        builtCount.incrementAndGet();
        save(job.key(), job.cacheKey(), cell);
        return cell;
    }

    /**
     * How many cells were built rather than read from the cache.
     *
     * @return The count.
     */
    public int getBuiltCount() {
        return builtCount.get();
    }

    /**
     * How many cells were read from the cache.
     *
     * @return The count.
     */
    public int getLoadedCount() {
        return loadedCount.get();
    }

    /**
     * Read a cell from the cache, if it is there and is the cell asked for.
     *
     * @param key The cell.
     * @param cacheKey Its cache key, or null without a cache.
     * @return The cell, or null.
     */
    private Cell cached(@NonNull CellKey key, String cacheKey) {
        if (cacheKey == null) {
            return null;
        }
        final LodCellFile.Stored stored = cache.load(cacheKey, BUILDER_VERSION);
        if (stored == null || !stored.key().equals(key)) {
            return null;
        }
        loadedCount.incrementAndGet();
        return stored.cell();
    }

    /**
     * Save a cell built, if there is a cache.
     *
     * @param key The cell.
     * @param cacheKey Its cache key, or null without a cache.
     * @param cell The cell.
     */
    private void save(@NonNull CellKey key, String cacheKey, @NonNull Cell cell) {
        if (cacheKey != null) {
            cache.save(cacheKey, BUILDER_VERSION, key, cell);
        }
    }

    /**
     * A level 0 cell's cache key: the builder version, the options, the cell, and every one of its
     * sections' leaf meshes, whole.
     *
     * @param key The cell.
     * @param inside Its sections' meshes, in position order.
     * @param positions Their positions.
     * @return The key.
     */
    private String leafKey(
            @NonNull CellKey key,
            @NonNull List<LodMesh> inside,
            @NonNull List<SectionPos> positions) {
        final KeyHash hash = startKey(key);
        hash.putInt(inside.size());
        for (int i = 0; i < inside.size(); ++i) {
            final SectionPos position = positions.get(i);
            hash.putInt(position.x()).putInt(position.y()).putInt(position.z());
            hash.putInt(position.level());
            putMesh(hash, inside.get(i));
        }
        // What the leaves' materials average to, as far-out groups blend it: a changed texture
        // changes them
        putAverages(hash, options.averages(), inside);
        return hash.hex();
    }

    /**
     * Feed a mesh to a cache key whole.
     *
     * @param hash The key's hash.
     * @param mesh The mesh.
     */
    static void putMesh(@NonNull KeyHash hash, @NonNull LodMesh mesh) {
        hash.putDouble(mesh.getLeafError());
        for (double value : mesh.getOrigin()) {
            hash.putDouble(value);
        }
        hash.putInt(mesh.getVertexCount());
        for (int v = 0; v < mesh.getVertexCount() * AXES; ++v) {
            hash.putFloat(mesh.positions[v]);
        }
        for (int v = 0; v < mesh.getVertexCount(); ++v) {
            hash.putInt(mesh.locked[v] ? 1 : 0);
        }
        hash.putInt(mesh.getTriangleCount());
        for (int t = 0; t < mesh.getTriangleCount() * LodMesh.CORNERS; ++t) {
            hash.putInt(mesh.triangles[t]);
        }
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            hash.putInt(mesh.materials[t]);
            hash.putFloat(mesh.visibility[t]);
        }
        final int[] attributes = mesh.attributes;
        hash.putInt(attributes == null ? 0 : attributes.length);
        if (attributes != null) {
            for (int value : attributes) {
                hash.putInt(value);
            }
        }
    }

    /**
     * Feed what meshes' materials average to to a cache key.
     *
     * @param hash The key's hash.
     * @param averages The averages, or null.
     * @param meshes The meshes.
     */
    static void putAverages(
            @NonNull KeyHash hash, MaterialAverages averages, @NonNull List<LodMesh> meshes) {
        hash.putInt(averages == null ? 0 : 1);
        if (averages == null) {
            return;
        }
        for (int material : materialsOf(meshes)) {
            hash.putInt(material);
            final float[] average = averages.average(material);
            hash.putInt(average == null ? 0 : average.length);
            if (average != null) {
                for (float value : average) {
                    hash.putFloat(value);
                }
            }
        }
    }

    /**
     * Every material meshes' triangles have.
     *
     * @param meshes The meshes.
     * @return The materials, in order.
     */
    static TreeSet<Integer> materialsOf(@NonNull List<LodMesh> meshes) {
        final TreeSet<Integer> materials = new TreeSet<>();
        for (LodMesh mesh : meshes) {
            for (int t = 0; t < mesh.getTriangleCount(); ++t) {
                materials.add(mesh.materials[t]);
            }
        }
        return materials;
    }

    /**
     * A parent cell's cache key: the builder version, the options, the cell, and its children's
     * keys, in order.
     *
     * @param key The parent.
     * @return The key, or null if a child has none.
     */
    private String parentKey(@NonNull CellKey key) {
        final KeyHash hash = startKey(key);
        for (CellKey child : childrenOf(key)) {
            final String childKey = keys.get(child);
            if (childKey == null) {
                return null;
            }
            hash.putInt(child.level()).putInt(child.x()).putInt(child.y()).putInt(child.z());
            hash.putString(childKey);
        }
        return hash.hex();
    }

    /**
     * Start a cache key with what every cell's key holds.
     *
     * @param key The cell.
     * @return The hash so far.
     */
    private KeyHash startKey(@NonNull CellKey key) {
        final KeyHash hash = new KeyHash();
        hash.putInt(BUILDER_VERSION);
        hash.putDouble(options.virtualEdgeFactor());
        hash.putInt(options.lockOpenBorder() ? 1 : 0);
        hash.putDouble(options.visibilityReach());
        hash.putInt(options.mergePlanar() ? 1 : 0);
        hash.putInt(options.volumes() ? 1 : 0);
        hash.putDouble(sectionSize).putInt(cellSections).putInt(stopAt);
        for (double value : origin) {
            hash.putDouble(value);
        }
        hash.putInt(key.level()).putInt(key.x()).putInt(key.y()).putInt(key.z());
        return hash;
    }

    /** A SHA-256 hash fed values in little endian, through a buffer. */
    static final class KeyHash {
        /** Bytes buffered before they go to the digest. */
        private static final int BUFFER = 8192;

        /** The digest. */
        private final MessageDigest digest;

        /** Values waiting for the digest. */
        private final ByteBuffer buffer =
                ByteBuffer.allocate(BUFFER).order(ByteOrder.LITTLE_ENDIAN);

        /** Start a hash. */
        KeyHash() {
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 isn't available", e);
            }
        }

        /**
         * Make room for some bytes.
         *
         * @param bytes How many.
         */
        private void room(int bytes) {
            if (buffer.remaining() < bytes) {
                digest.update(buffer.array(), 0, buffer.position());
                buffer.clear();
            }
        }

        /**
         * Add an int.
         *
         * @param value The value.
         * @return This hash.
         */
        KeyHash putInt(int value) {
            room(Integer.BYTES);
            buffer.putInt(value);
            return this;
        }

        /**
         * Add a float, by its bits.
         *
         * @param value The value.
         * @return This hash.
         */
        KeyHash putFloat(float value) {
            room(Float.BYTES);
            buffer.putInt(Float.floatToIntBits(value));
            return this;
        }

        /**
         * Add a double, by its bits.
         *
         * @param value The value.
         * @return This hash.
         */
        KeyHash putDouble(double value) {
            room(Double.BYTES);
            buffer.putLong(Double.doubleToLongBits(value));
            return this;
        }

        /**
         * Add a string, with its length.
         *
         * @param value The value.
         * @return This hash.
         */
        KeyHash putString(@NonNull String value) {
            final byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            putInt(bytes.length);
            for (byte b : bytes) {
                room(1);
                buffer.put(b);
            }
            return this;
        }

        /**
         * Finish the hash.
         *
         * @return It, in lowercase hex.
         */
        String hex() {
            digest.update(buffer.array(), 0, buffer.position());
            return HexFormat.of().formatHex(digest.digest());
        }
    }

    /**
     * The cells of one level.
     *
     * @param level The level.
     * @return Their keys, in order.
     */
    private List<CellKey> keysAt(int level) {
        return new ArrayList<>(cells.subMap(firstAt(level), firstAt(level + 1)).keySet());
    }

    /**
     * A key before every cell of a level and after those of the levels below, to find a level's
     * cells by, as cells are sorted by level first.
     *
     * @param level The level.
     * @return The key.
     */
    private static CellKey firstAt(int level) {
        return new CellKey(level, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
    }

    /**
     * The built cells just under a cell.
     *
     * @param key The cell.
     * @return Their keys, in order.
     */
    private List<CellKey> childrenOf(@NonNull CellKey key) {
        final List<CellKey> out = new ArrayList<>();
        for (int x = 0; x < BRANCHING; ++x) {
            for (int y = 0; y < BRANCHING; ++y) {
                final int childX = key.x() * BRANCHING + x;
                final int childY = key.y() * BRANCHING + y;
                final int childZ = key.z() * BRANCHING;
                final CellKey from = new CellKey(key.level() - 1, childX, childY, childZ);
                final CellKey to = new CellKey(key.level() - 1, childX, childY, childZ + BRANCHING);
                out.addAll(cells.subMap(from, to).keySet());
            }
        }
        return out;
    }

    /**
     * The sections inside a level 0 cell.
     *
     * @param key The cell.
     * @param positions Receives their positions, in the same order.
     * @return Their meshes, in position order.
     */
    private List<LodMesh> sectionsIn(@NonNull CellKey key, @NonNull List<SectionPos> positions) {
        final SectionPos from =
                new SectionPos(
                        (key.x() - BIAS) * cellSections,
                        (key.y() - BIAS) * cellSections,
                        (key.z() - BIAS) * cellSections);
        final List<LodMesh> out = new ArrayList<>();
        for (Map.Entry<SectionPos, LodMesh> entry : sections.tailMap(from).entrySet()) {
            final SectionPos position = entry.getKey();
            if (position.x() >= from.x() + cellSections) {
                break;
            }
            if (cellOf(position).equals(key)) {
                out.add(entry.getValue());
                positions.add(position);
            }
        }
        return out;
    }

    /**
     * A cell's corners, relative to the origin.
     *
     * @param key The cell.
     * @return The minimum corner, then the maximum.
     */
    private double[][] box(@NonNull CellKey key) {
        final double cell = sectionSize * cellSections;
        final long span = 1L << key.level();
        final int[] at = {key.x(), key.y(), key.z()};
        final double[] min = new double[AXES];
        final double[] max = new double[AXES];
        for (int axis = 0; axis < AXES; ++axis) {
            // The level 0 cells it covers, without the bias
            final long first = at[axis] * span - BIAS;
            min[axis] = first * cell;
            max[axis] = (first + span) * cell;
        }
        return new double[][] {min, max};
    }

    /**
     * Flatten every cell into one DAG: a parent's first clusters become the child clusters they
     * stand for, so each child top is consumed by the parent group that took it.
     *
     * @return The DAG, empty if there are no cells.
     */
    public LodDag snapshot() {
        final LodDag out = new LodDag(origin.clone());
        final Map<CellKey, int[]> globalIds = new HashMap<>();
        double edges = 0;
        for (Map.Entry<CellKey, Cell> entry : cells.entrySet()) {
            final Cell cell = entry.getValue();
            final LodDag dag = cell.dag();
            final int[] ids = new int[dag.clusters().size()];
            final int groupBase = out.groups().size();
            for (int local = 0; local < ids.length; ++local) {
                if (local < cell.inputs().size()) {
                    final Input input = cell.inputs().get(local);
                    ids[local] = globalIds.get(input.child())[input.cluster()];
                    continue;
                }
                final Paged paged = paged(entry.getKey(), cell);
                final LodDag.Cluster c =
                        paged != null && paged.hollow()[local]
                                ? LodCellFile.readCluster(
                                        paged.file(),
                                        paged.starts()[local],
                                        paged.starts()[local + 1])
                                : dag.clusters().get(local);
                ids[local] = out.clusters().size();
                out.add(
                        new LodDag.Cluster(
                                ids[local],
                                c.level(),
                                c.corners(),
                                c.materials(),
                                c.visibility(),
                                c.attributes(),
                                c.error(),
                                c.bound(),
                                c.tight(),
                                c.producer() < 0 ? -1 : groupBase + c.producer(),
                                c.section()));
            }
            for (LodDag.Group g : dag.groups()) {
                out.add(
                        new LodDag.Group(
                                groupBase + g.id(),
                                g.level(),
                                remap(g.children(), ids),
                                remap(g.outputs(), ids),
                                g.error(),
                                g.bound(),
                                g.simplifyError(),
                                g.quadricError(),
                                g.trianglesIn(),
                                g.trianglesOut(),
                                g.borderEdges(),
                                g.edges(),
                                g.virtualEdges(),
                                g.rejectedFlips(),
                                g.rejectedLinks(),
                                g.buildNanos(),
                                g.bakeTiles()));
            }
            globalIds.put(entry.getKey(), ids);
            edges += cell.leafEdge();
        }
        out.setLeafEdge(cells.isEmpty() ? 1 : edges / cells.size());
        out.setStopReason(cells.size() + " cells");
        return out;
    }

    /**
     * Map local ids to global ones.
     *
     * @param local The local ids.
     * @param ids Each local id's global one.
     * @return The global ids.
     */
    private static int[] remap(int @NonNull [] local, int @NonNull [] ids) {
        final int[] out = new int[local.length];
        for (int i = 0; i < local.length; ++i) {
            out[i] = ids[local[i]];
        }
        return out;
    }
}
