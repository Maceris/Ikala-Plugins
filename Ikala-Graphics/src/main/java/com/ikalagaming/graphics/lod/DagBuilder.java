package com.ikalagaming.graphics.lod;

import com.ikalagaming.util.IntArrayList;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

/**
 * Builds a level of detail DAG the way Nanite does (Karis et al., <i>Nanite: A Deep Dive</i>,
 * 2021): split the input into clusters, then level by level, group clusters, merge each group,
 * simplify it to half with its outer border locked, and split it back into clusters, until one
 * cluster is left or a level stops halving.
 *
 * <p>Input is a list of meshes, each with its own origin: the sections of a world, or one mesh.
 * Leaf clusters never span two input meshes, so editing a section only dirties its own leaves.
 * Groups in a level are built in parallel.
 *
 * <p>Locked vertices: those a group shares with clusters in other groups of the same level, so
 * clusters of different levels meet exactly along group borders, which is what {@link CrackCheck}
 * tests. The input's open border (edges with one triangle, such as the rim of the loaded area) is
 * simplified like any other edge unless asked to lock it: nothing is drawn beyond it, and when what
 * lies beyond loads, the sections along it are rebaked and their groups rebuilt anyway.
 */
@Slf4j
public final class DagBuilder {

    /** What the build's worker threads are called. */
    private static final String BUILD_THREAD_NAME = "LOD build";

    /** Levels at most, as a safety net. */
    private static final int MAX_LEVELS = 32;

    /** A level whose triangles are at least this share of the last has stopped halving. */
    private static final double STALLED = 0.95;

    /**
     * A region cell's level whose triangles are at least this share of the last has stopped
     * halving: what is left is mostly on the cell's planes, locked until its parent, and further
     * levels would each take a little off at the cost of a whole round, while the parent, where
     * those planes lie inside, simplifies them instead.
     */
    private static final double CELL_STALLED = 0.85;

    /** The default visibility reach, in leaf edges. */
    private static final double DEFAULT_VISIBILITY_REACH = 12;

    /** Nanoseconds in a millisecond. */
    private static final double NANOS_PER_MILLI = 1e6;

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /**
     * How to build.
     *
     * @param virtualEdgeFactor r for virtual edges as a multiple of each group's average edge
     *     length; 0 for none.
     * @param lockOpenBorder Whether the input's open border is locked at every level, keeping it at
     *     full resolution.
     * @param threads Worker threads for building groups.
     * @param keepLineage Whether to keep where every triangle came from, for {@link Fidelity}. It
     *     holds every group's collapse history.
     * @param visibilityReach How far a leaf triangle's rays must get to count as seen from outside,
     *     as a multiple of the leaves' average edge length; 0 to treat every triangle as open (see
     *     {@link Visibility}).
     * @param mergePlanar Whether to merge each input's coplanar triangles of a material first,
     *     which leaves the surface exactly as it was with fewer triangles (see {@link
     *     PlanarMerge}).
     * @param averages What each material looks like averaged, so groups far enough out that
     *     textures can't be told apart blend their input's look per vertex instead of keeping one
     *     material a triangle (see {@link AverageTransfer}); null to keep materials at every level.
     * @param bakeTile The side, in texels, of the texture tile an output cluster of a baking group
     *     is expected to need; 0 never to bake. A group of textured triangles bakes once a tile
     *     that size is fine enough for its error (see {@link #bakes}), and then simplifies its
     *     geometry alone, with no seams or material borders held. Each cluster's tile is then as
     *     small as its error allows, with sides up to twice this.
     * @param bakeDensity Texels across a baked cluster's error: 1 for texels as wide as the error,
     *     which then cover as many pixels as the error threshold where the cluster is drawn; more
     *     for sharper tiles, at that squared in texels.
     * @param cutOut Which materials have holes cut out by their textures, like leaves, or null for
     *     none. A group holding such triangles neither blends its look per vertex nor bakes, either
     *     of which would fill the holes, so it keeps its textures and their seams.
     * @param volumes Whether groups turn what is finer than their resolution into coverage volumes
     *     (see {@link MacroSurfaces} and {@link CoverageVoxelizer}) where the voxels cost less than
     *     the triangles they stand for.
     * @param named Whether blended corners name the material they mostly blend and a shade against
     *     its average, rather than carry a color, as a model's must: its instances may draw it with
     *     other materials (see {@link Attributes#namedAverage}).
     */
    public record Options(
            double virtualEdgeFactor,
            boolean lockOpenBorder,
            int threads,
            boolean keepLineage,
            double visibilityReach,
            boolean mergePlanar,
            MaterialAverages averages,
            int bakeTile,
            double bakeDensity,
            IntPredicate cutOut,
            boolean volumes,
            boolean named) {

        /** Texels across a baked cluster's error, unless asked otherwise. */
        public static final double DEFAULT_BAKE_DENSITY = 2;

        /**
         * Options with no cut out materials.
         *
         * @param virtualEdgeFactor r for virtual edges, as a multiple of the average edge length.
         * @param lockOpenBorder Whether the input's open border is locked at every level.
         * @param threads Worker threads.
         * @param keepLineage Whether to keep where every triangle came from.
         * @param visibilityReach How far a leaf triangle's rays must get to count as seen.
         * @param mergePlanar Whether to merge each input's coplanar triangles first.
         * @param averages What each material looks like averaged, or null.
         * @param bakeTile The side of the tile a baked cluster is expected to need, 0 never to
         *     bake.
         * @param bakeDensity Texels across a baked cluster's error.
         */
        public Options(
                double virtualEdgeFactor,
                boolean lockOpenBorder,
                int threads,
                boolean keepLineage,
                double visibilityReach,
                boolean mergePlanar,
                MaterialAverages averages,
                int bakeTile,
                double bakeDensity) {
            this(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    bakeDensity,
                    null,
                    false);
        }

        /**
         * Options that bake at the default density.
         *
         * @param virtualEdgeFactor r for virtual edges, as a multiple of the average edge length.
         * @param lockOpenBorder Whether the input's open border is locked at every level.
         * @param threads Worker threads.
         * @param keepLineage Whether to keep where every triangle came from.
         * @param visibilityReach How far a leaf triangle's rays must get to count as seen.
         * @param mergePlanar Whether to merge each input's coplanar triangles first.
         * @param averages What each material looks like averaged, or null.
         * @param bakeTile The side of the tile a baked cluster is expected to need, 0 never to
         *     bake.
         */
        public Options(
                double virtualEdgeFactor,
                boolean lockOpenBorder,
                int threads,
                boolean keepLineage,
                double visibilityReach,
                boolean mergePlanar,
                MaterialAverages averages,
                int bakeTile) {
            this(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    DEFAULT_BAKE_DENSITY);
        }

        /**
         * Options that never bake.
         *
         * @param virtualEdgeFactor r for virtual edges, as a multiple of the average edge length.
         * @param lockOpenBorder Whether the input's open border is locked at every level.
         * @param threads Worker threads.
         * @param keepLineage Whether to keep where every triangle came from.
         * @param visibilityReach How far a leaf triangle's rays must get to count as seen.
         * @param mergePlanar Whether to merge each input's coplanar triangles first.
         * @param averages What each material looks like averaged, or null.
         */
        public Options(
                double virtualEdgeFactor,
                boolean lockOpenBorder,
                int threads,
                boolean keepLineage,
                double visibilityReach,
                boolean mergePlanar,
                MaterialAverages averages) {
            this(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    0);
        }

        /**
         * Options that keep materials at every level.
         *
         * @param virtualEdgeFactor r for virtual edges, as a multiple of the average edge length.
         * @param lockOpenBorder Whether the input's open border is locked at every level.
         * @param threads Worker threads.
         * @param keepLineage Whether to keep where every triangle came from.
         * @param visibilityReach How far a leaf triangle's rays must get to count as seen.
         * @param mergePlanar Whether to merge each input's coplanar triangles first.
         */
        public Options(
                double virtualEdgeFactor,
                boolean lockOpenBorder,
                int threads,
                boolean keepLineage,
                double visibilityReach,
                boolean mergePlanar) {
            this(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    null);
        }

        /**
         * Options that merge coplanar triangles first.
         *
         * @param virtualEdgeFactor r for virtual edges, as a multiple of the average edge length.
         * @param lockOpenBorder Whether the input's open border is locked at every level.
         * @param threads Worker threads.
         * @param keepLineage Whether to keep where every triangle came from.
         * @param visibilityReach How far a leaf triangle's rays must get to count as seen.
         */
        public Options(
                double virtualEdgeFactor,
                boolean lockOpenBorder,
                int threads,
                boolean keepLineage,
                double visibilityReach) {
            this(virtualEdgeFactor, lockOpenBorder, threads, keepLineage, visibilityReach, true);
        }

        /**
         * The same options, on some other number of threads.
         *
         * @param count The threads.
         * @return The options.
         */
        public Options withThreads(int count) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    count,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    bakeDensity,
                    cutOut,
                    volumes,
                    named);
        }

        /**
         * The same options, averaging materials far out by these averages, or not if null.
         *
         * @param materialAverages The averages, or null.
         * @return The options.
         */
        public Options withAverages(MaterialAverages materialAverages) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    materialAverages,
                    bakeTile,
                    bakeDensity,
                    cutOut,
                    volumes,
                    named);
        }

        /**
         * The same options, merging coplanar triangles or not.
         *
         * @param merge Whether to merge them.
         * @return The options.
         */
        public Options withMergePlanar(boolean merge) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    merge,
                    averages,
                    bakeTile,
                    bakeDensity,
                    cutOut,
                    volumes,
                    named);
        }

        /**
         * The same options, baking far textured groups into tiles of a size, or never if 0.
         *
         * @param tile The tile's side, in texels.
         * @return The options.
         */
        public Options withBakeTile(int tile) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    tile,
                    bakeDensity,
                    cutOut,
                    volumes,
                    named);
        }

        /**
         * The same options, baking with some other number of texels across a cluster's error.
         *
         * @param density The texels, at least 1.
         * @return The options.
         */
        public Options withBakeDensity(double density) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    density,
                    cutOut,
                    volumes,
                    named);
        }

        /**
         * Options with no volumes.
         *
         * @param virtualEdgeFactor r for virtual edges, as a multiple of the average edge length.
         * @param lockOpenBorder Whether the input's open border is locked at every level.
         * @param threads Worker threads.
         * @param keepLineage Whether to keep where every triangle came from.
         * @param visibilityReach How far a leaf triangle's rays must get to count as seen.
         * @param mergePlanar Whether to merge each input's coplanar triangles first.
         * @param averages What each material looks like averaged, or null.
         * @param bakeTile The side of the tile a baked cluster is expected to need, 0 never to
         *     bake.
         * @param bakeDensity Texels across a baked cluster's error.
         * @param cutOut Which materials are cut out, or null for none.
         */
        public Options(
                double virtualEdgeFactor,
                boolean lockOpenBorder,
                int threads,
                boolean keepLineage,
                double visibilityReach,
                boolean mergePlanar,
                MaterialAverages averages,
                int bakeTile,
                double bakeDensity,
                IntPredicate cutOut) {
            this(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    bakeDensity,
                    cutOut,
                    false);
        }

        /**
         * Options as given, blended corners carrying colors.
         *
         * @param virtualEdgeFactor See the record.
         * @param lockOpenBorder See the record.
         * @param threads See the record.
         * @param keepLineage See the record.
         * @param visibilityReach See the record.
         * @param mergePlanar See the record.
         * @param averages See the record.
         * @param bakeTile See the record.
         * @param bakeDensity See the record.
         * @param cutOut See the record.
         * @param volumes See the record.
         */
        public Options(
                double virtualEdgeFactor,
                boolean lockOpenBorder,
                int threads,
                boolean keepLineage,
                double visibilityReach,
                boolean mergePlanar,
                MaterialAverages averages,
                int bakeTile,
                double bakeDensity,
                IntPredicate cutOut,
                boolean volumes) {
            this(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    bakeDensity,
                    cutOut,
                    volumes,
                    false);
        }

        /**
         * The same options, blended corners naming materials, or carrying colors.
         *
         * @param turn Whether they name materials.
         * @return The options.
         */
        public Options withNamed(boolean turn) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    bakeDensity,
                    cutOut,
                    volumes,
                    turn);
        }

        /**
         * The same options, turning what is finer than each group's resolution into volumes, or
         * not.
         *
         * @param turn Whether to.
         * @return The options.
         */
        public Options withVolumes(boolean turn) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    bakeDensity,
                    cutOut,
                    turn,
                    named);
        }

        /**
         * The same options, with some materials cut out.
         *
         * @param materials Which materials have holes cut out by their textures, or null for none.
         * @return The options.
         */
        public Options withCutOut(IntPredicate materials) {
            return new Options(
                    virtualEdgeFactor,
                    lockOpenBorder,
                    threads,
                    keepLineage,
                    visibilityReach,
                    mergePlanar,
                    averages,
                    bakeTile,
                    bakeDensity,
                    materials,
                    volumes,
                    named);
        }

        /**
         * Whether a material has holes cut out by its texture.
         *
         * @param material The material.
         * @return True if it does.
         */
        public boolean isCutOut(int material) {
            return cutOut != null && cutOut.test(material);
        }

        /**
         * The defaults: r half the leaves' edge length, the open border simplified, every core but
         * one, the lineage kept, and visibility out to 12 leaf edges, about 13 blocks on block
         * terrain.
         *
         * @return The options.
         */
        public static Options defaults() {
            return new Options(
                    0.5,
                    false,
                    Math.max(1, Runtime.getRuntime().availableProcessors() - 1),
                    true,
                    DEFAULT_VISIBILITY_REACH);
        }
    }

    /** The options. */
    private final Options options;

    /**
     * The base triangles each cluster stands for, by cluster id, each packed by {@link
     * GroupBuilder#base}: the triangles of the clusters the build started from, which are the
     * leaves, or a parent cell's inputs. When a group splits its output into clusters, each of its
     * base triangles goes to the output cluster nearest it, so the clusters share them out exactly.
     * A group's error is measured against its base triangles rather than added up level by level,
     * so it stays the true distance from them. Written between levels only, so the workers can read
     * it while they build.
     */
    private final List<long[]> basis = new ArrayList<>();

    /** The DAG being built. */
    private final LodDag dag;

    /** Where a level's groups meet, and what is locked there. */
    private final GroupBorders borders;

    /** Corners on the input's open border, never moved. */
    private final Set<Grouping.Corner> openBorder = new HashSet<>();

    /** The leaves' average edge length, which virtual edge radii scale from. */
    private double leafEdge;

    /** Stop once this many clusters or fewer are left. */
    private int stopAt = 1;

    /**
     * Set up a build.
     *
     * @param origin The DAG's origin.
     * @param options How to build.
     */
    private DagBuilder(double @NonNull [] origin, @NonNull Options options) {
        this.options = options;
        dag = new LodDag(origin);
        borders = new GroupBorders(dag, options.threads());
        if (options.keepLineage()) {
            dag.setLineage(new Lineage(dag));
        }
    }

    /**
     * Build a DAG.
     *
     * @param inputs The meshes, each with its own origin. Leaf clusters stay within one.
     * @param options How to build.
     * @return The DAG.
     * @throws IllegalArgumentException If there is nothing to build from.
     */
    public static LodDag build(@NonNull List<LodMesh> inputs, @NonNull Options options) {
        if (inputs.isEmpty()) {
            throw new IllegalArgumentException("A DAG needs at least one mesh");
        }
        DagBuilder builder = new DagBuilder(inputs.getFirst().getOrigin().clone(), options);
        ExecutorService pool =
                Executors.newFixedThreadPool(options.threads(), daemonThreads(BUILD_THREAD_NAME));
        try {
            builder.leaves(inputs, pool);
            builder.levels(pool);
        } finally {
            pool.shutdownNow();
        }
        return builder.dag;
    }

    /**
     * Build the DAG of one region cell from its sections. The cell's boundary planes are locked
     * (see {@link GroupBorders#lockCellBoundary}), so that whatever is built on the other side of a
     * plane meets this cell exactly at every level. Building stops once few clusters are left, for
     * the parent cell to take further.
     *
     * @param sections The cell's section meshes, each with its own origin.
     * @param origin Where the DAG's positions are measured from.
     * @param cellMin The cell's minimum corner, relative to the origin.
     * @param cellMax The cell's maximum corner, relative to the origin.
     * @param stopAt Stop once this many clusters or fewer are left.
     * @param options How to build.
     * @return The DAG.
     * @throws IllegalArgumentException If there is nothing to build from.
     */
    public static LodDag buildCell(
            @NonNull List<LodMesh> sections,
            double @NonNull [] origin,
            double @NonNull [] cellMin,
            double @NonNull [] cellMax,
            int stopAt,
            @NonNull Options options) {
        final ExecutorService pool =
                Executors.newFixedThreadPool(options.threads(), daemonThreads(BUILD_THREAD_NAME));
        try {
            return buildCell(sections, origin, cellMin, cellMax, stopAt, options, pool);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Build the DAG of one region cell from its sections, as {@link #buildCell(List, double[],
     * double[], double[], int, Options)} does, its groups on workers shared with other builds.
     *
     * @param sections The cell's section meshes, each with its own origin.
     * @param origin Where the DAG's positions are measured from.
     * @param cellMin The cell's minimum corner, relative to the origin.
     * @param cellMax The cell's maximum corner, relative to the origin.
     * @param stopAt Stop once this many clusters or fewer are left.
     * @param options How to build.
     * @param pool The workers, which stay running.
     * @return The DAG.
     * @throws IllegalArgumentException If there is nothing to build from.
     */
    public static LodDag buildCell(
            @NonNull List<LodMesh> sections,
            double @NonNull [] origin,
            double @NonNull [] cellMin,
            double @NonNull [] cellMax,
            int stopAt,
            @NonNull Options options,
            @NonNull ExecutorService pool) {
        if (sections.isEmpty()) {
            throw new IllegalArgumentException("A cell needs at least one section");
        }
        DagBuilder builder = new DagBuilder(origin.clone(), options);
        builder.borders.setCell(cellMin, cellMax);
        builder.stopAt = stopAt;
        builder.leaves(sections, pool);
        builder.levels(pool);
        return builder.dag;
    }

    /**
     * Build the DAG of a parent region cell from its children's top clusters, which become its
     * first clusters, keeping their levels, errors and spheres. Only the parent's own boundary is
     * locked, so the planes between its children simplify from here on.
     *
     * @param tops The children's top clusters, relative to the origin; their ids are ignored.
     * @param volumes The coverage volume each top is, or null where it is triangles; empty if none
     *     is.
     * @param leafEdge The leaves' average edge length, which scales virtual edges and sampling.
     * @param origin Where the DAG's positions are measured from.
     * @param cellMin The cell's minimum corner, relative to the origin.
     * @param cellMax The cell's maximum corner, relative to the origin.
     * @param stopAt Stop once this many clusters or fewer are left.
     * @param options How to build.
     * @return The DAG, whose first clusters are the tops in order.
     * @throws IllegalArgumentException If there is nothing to build from.
     */
    public static LodDag buildParent(
            @NonNull List<LodDag.Cluster> tops,
            @NonNull List<CoverageVolume> volumes,
            double leafEdge,
            double @NonNull [] origin,
            double @NonNull [] cellMin,
            double @NonNull [] cellMax,
            int stopAt,
            @NonNull Options options) {
        final ExecutorService pool =
                Executors.newFixedThreadPool(options.threads(), daemonThreads(BUILD_THREAD_NAME));
        try {
            return buildParent(
                    tops, volumes, leafEdge, origin, cellMin, cellMax, stopAt, options, pool);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Build the DAG of a parent region cell from its children's top clusters, as {@link
     * #buildParent(List, List, double, double[], double[], double[], int, Options)} does, its
     * groups on workers shared with other builds.
     *
     * @param tops The children's top clusters, relative to the origin; their ids are ignored.
     * @param volumes The coverage volume each top is, or null where it is triangles; empty if none
     *     is.
     * @param leafEdge The leaves' average edge length, which scales virtual edges and sampling.
     * @param origin Where the DAG's positions are measured from.
     * @param cellMin The cell's minimum corner, relative to the origin.
     * @param cellMax The cell's maximum corner, relative to the origin.
     * @param stopAt Stop once this many clusters or fewer are left.
     * @param options How to build.
     * @param pool The workers, which stay running.
     * @return The DAG, whose first clusters are the tops in order.
     * @throws IllegalArgumentException If there is nothing to build from.
     */
    public static LodDag buildParent(
            @NonNull List<LodDag.Cluster> tops,
            @NonNull List<CoverageVolume> volumes,
            double leafEdge,
            double @NonNull [] origin,
            double @NonNull [] cellMin,
            double @NonNull [] cellMax,
            int stopAt,
            @NonNull Options options,
            @NonNull ExecutorService pool) {
        if (tops.isEmpty()) {
            throw new IllegalArgumentException("A parent cell needs at least one cluster");
        }
        DagBuilder builder = new DagBuilder(origin.clone(), options);
        builder.borders.setCell(cellMin, cellMax);
        builder.stopAt = stopAt;
        builder.leafEdge = leafEdge;
        builder.dag.setLeafEdge(leafEdge);
        for (LodDag.Cluster top : tops) {
            builder.dag.add(
                    new LodDag.Cluster(
                            builder.dag.clusters().size(),
                            top.level(),
                            top.corners(),
                            top.materials(),
                            top.visibility(),
                            top.attributes(),
                            top.error(),
                            top.bound(),
                            top.tight(),
                            -1,
                            -1));
            final int added = builder.dag.clusters().size() - 1;
            if (added < volumes.size() && volumes.get(added) != null) {
                // A volume stands for leaves this cell doesn't have: groups take it in as it is
                builder.dag.setVolume(added, volumes.get(added));
            }
            if (builder.dag.getLineage() != null) {
                builder.dag.getLineage().addCluster(null);
            }
        }
        builder.levels(pool);
        return builder.dag;
    }

    /**
     * Name the worker threads, make them daemons, and give them the lowest priority, so building in
     * the background never takes the CPU from the render thread.
     *
     * @param prefix The name prefix.
     * @return The factory.
     */
    static ThreadFactory daemonThreads(@NonNull String prefix) {
        final AtomicInteger count = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + " " + count.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        };
    }

    /**
     * Cancel futures, interrupting the ones running, for a wait that gave up: their pool may be
     * shared and kept, so nothing else stops them.
     *
     * @param futures The futures; the finished ones are left alone.
     */
    static void cancelAll(@NonNull List<? extends Future<?>> futures) {
        for (Future<?> future : futures) {
            future.cancel(true);
        }
    }

    /**
     * Give up on work whose waiting thread was interrupted: cancel it, leave the thread interrupted
     * for whoever runs it, and make what to throw. Throwing keeps a mesh that is only partly built
     * from being taken, and cached, as a finished one.
     *
     * @param futures The work.
     * @return What to throw.
     */
    static CancellationException interrupted(@NonNull List<? extends Future<?>> futures) {
        Thread.currentThread().interrupt();
        cancelAll(futures);
        return new CancellationException("Building level of detail was interrupted");
    }

    /**
     * Merge each input's coplanar triangles, on the workers.
     *
     * @param inputs The meshes.
     * @param pool The workers.
     * @return The merged meshes, in the same order.
     */
    private static List<LodMesh> merged(
            @NonNull List<LodMesh> inputs, @NonNull ExecutorService pool) {
        final List<java.util.concurrent.Future<LodMesh>> futures = new ArrayList<>();
        for (LodMesh mesh : inputs) {
            futures.add(pool.submit(() -> PlanarMerge.merge(mesh)));
        }
        final List<LodMesh> out = new ArrayList<>(inputs.size());
        for (java.util.concurrent.Future<LodMesh> future : futures) {
            try {
                out.add(future.get());
            } catch (InterruptedException e) {
                throw interrupted(futures);
            } catch (java.util.concurrent.ExecutionException e) {
                cancelAll(futures);
                throw new IllegalStateException("Merging planar triangles failed", e.getCause());
            }
        }
        return out;
    }

    /**
     * Split each input into leaf clusters, work out how visible their triangles are, and find the
     * open border.
     *
     * @param given The meshes.
     * @param pool The workers.
     */
    private void leaves(@NonNull List<LodMesh> given, @NonNull ExecutorService pool) {
        final List<LodMesh> inputs = options.mergePlanar() ? merged(given, pool) : given;
        double edgeLength = 0;
        long edgeCount = 0;
        for (int section = 0; section < inputs.size(); ++section) {
            final LodMesh mesh = inputs.get(section);
            final float[] offset = new float[AXES];
            for (int axis = 0; axis < AXES; ++axis) {
                offset[axis] = (float) (mesh.getOrigin()[axis] - dag.getOrigin()[axis]);
            }
            for (int[] triangles : leafClusters(mesh)) {
                final float[] corners = Clusters.corners(mesh, triangles, offset);
                final int[] materials = new int[triangles.length];
                final float[] visibility = new float[triangles.length];
                for (int i = 0; i < triangles.length; ++i) {
                    materials[i] = mesh.material(triangles[i]);
                    visibility[i] = mesh.visibility(triangles[i]);
                }
                final double[] tight = Clusters.tightSphere(corners);
                dag.add(
                        new LodDag.Cluster(
                                dag.clusters().size(),
                                0,
                                corners,
                                materials,
                                visibility,
                                Clusters.attributes(mesh, triangles),
                                mesh.getLeafError(),
                                tight,
                                tight,
                                -1,
                                section));
                if (dag.getLineage() != null) {
                    dag.getLineage().addCluster(null);
                }
            }
            for (int t = 0; t < mesh.getTriangleCount(); ++t) {
                for (int corner = 0; corner < AXES; ++corner) {
                    final int v = mesh.corner(t, corner);
                    final int w = mesh.corner(t, (corner + 1) % AXES);
                    double d = 0;
                    for (int axis = 0; axis < AXES; ++axis) {
                        final double delta = mesh.position(v, axis) - mesh.position(w, axis);
                        d += delta * delta;
                    }
                    edgeLength += Math.sqrt(d);
                    ++edgeCount;
                }
            }
        }
        leafEdge = edgeCount == 0 ? 1 : edgeLength / edgeCount;
        dag.setLeafEdge(leafEdge);
        if (options.visibilityReach() > 0) {
            leafVisibility(options.visibilityReach() * leafEdge, pool);
        }
        if (options.lockOpenBorder()) {
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < dag.clusters().size(); ++i) {
                all.add(i);
            }
            for (Grouping.Edge edge :
                    borders.rim(all.stream().mapToInt(Integer::intValue).toArray(), true)) {
                openBorder.add(edge.a());
                openBorder.add(edge.b());
            }
        }
    }

    /**
     * Work out how visible every leaf triangle is from outside, against all the leaves, and store
     * it in the leaves.
     *
     * @param reach How far a ray must get to escape, in world units.
     * @param pool The workers.
     */
    private void leafVisibility(double reach, @NonNull ExecutorService pool) {
        final long start = System.nanoTime();
        int total = 0;
        for (LodDag.Cluster cluster : dag.clusters()) {
            total += cluster.corners().length;
        }
        final float[] all = new float[total];
        int at = 0;
        for (LodDag.Cluster cluster : dag.clusters()) {
            System.arraycopy(cluster.corners(), 0, all, at, cluster.corners().length);
            at += cluster.corners().length;
        }
        final float[] seen = Visibility.compute(all, reach, pool);
        int t = 0;
        for (LodDag.Cluster cluster : dag.clusters()) {
            System.arraycopy(seen, t, cluster.visibility(), 0, cluster.triangleCount());
            t += cluster.triangleCount();
        }
        dag.setVisibilityMillis((System.nanoTime() - start) / NANOS_PER_MILLI);
    }

    /**
     * Build level after level.
     *
     * @param pool The workers.
     */
    private void levels(@NonNull ExecutorService pool) {
        int[] active = new int[dag.clusters().size()];
        for (int i = 0; i < active.length; ++i) {
            active[i] = i;
        }
        // Each cluster the build starts from stands for its own triangles
        while (basis.size() < dag.clusters().size()) {
            final int id = basis.size();
            final long[] own = new long[dag.clusters().get(id).triangleCount()];
            for (int t = 0; t < own.length; ++t) {
                own[t] = GroupBuilder.base(id, t);
            }
            basis.add(own);
        }
        final GroupBuilder builder =
                new GroupBuilder(options, dag, basis, openBorder, borders, leafEdge);
        int round = 0;
        while (true) {
            final int top = dag.getLevels() - 1;
            if (active.length <= stopAt) {
                dag.setStopReason(
                        (active.length == 1 ? "one cluster" : active.length + " clusters")
                                + " left at level "
                                + top);
                return;
            }
            if (round >= MAX_LEVELS) {
                dag.setStopReason("reached " + MAX_LEVELS + " levels");
                return;
            }
            final int[][] groups = group(active, builder);
            final Map<Grouping.Corner, Integer> owners = borders.owners(groups);
            if (borders.isInCell()) {
                borders.lockCellBoundary(owners, active);
            }
            // Corners a group shares with another or with the cell's neighbors, before the locks
            // that only keep borders crack free join them: a part with one of these goes on past
            // its group, so it never folds away
            final Set<Grouping.Corner> shared = new HashSet<>();
            for (Map.Entry<Grouping.Corner, Integer> entry : owners.entrySet()) {
                if (entry.getValue() < 0) {
                    shared.add(entry.getKey());
                }
            }
            final GroupBorders.GroupedEdges grouped = borders.groupedEdges(groups);
            final GroupBorders.Meetings meetings = borders.lockTJunctions(owners, grouped, pool);
            final Map<Grouping.Corner, Set<Integer>> contacts =
                    borders.lockFaceContacts(owners, grouped, pool);
            final List<List<double[]>> mustHold = borders.lockHeldContacts(owners, groups);
            final List<Grouping.Edge> rim = borders.rim(active, false);
            GroupBorders.lockRimNearBorders(owners, rim);
            List<Future<GroupBuilder.Built>> futures = new ArrayList<>();
            final Map<Grouping.Corner, int[]> sharers = borders.sharers(groups);
            for (int g = 0; g < groups.length; ++g) {
                final int[] group = groups[g];
                final int index = g;
                final List<double[]> hold = mustHold.get(g);
                futures.add(
                        pool.submit(
                                () ->
                                        builder.build(
                                                group, index, owners, shared, rim, meetings,
                                                sharers, hold)));
            }
            int trianglesIn = 0;
            int trianglesOut = 0;
            IntArrayList next = new IntArrayList();
            // Every group finishes before any is added, since adding writes what the workers read
            final List<GroupBuilder.Built> builts = new ArrayList<>(futures.size());
            for (Future<GroupBuilder.Built> future : futures) {
                try {
                    builts.add(future.get());
                } catch (InterruptedException e) {
                    throw interrupted(futures);
                } catch (ExecutionException e) {
                    cancelAll(futures);
                    throw new IllegalStateException("A LOD group failed to build", e.getCause());
                }
            }
            for (GroupBuilder.Built built : builts) {
                trianglesIn += built.trianglesIn();
                trianglesOut += built.trianglesOut();
                add(built, next);
            }
            for (Map.Entry<Grouping.Corner, Set<Integer>> contact : contacts.entrySet()) {
                for (int g : contact.getValue()) {
                    final GroupBuilder.Built resting = builts.get(g);
                    borders.hold(contact.getKey(), resting.error(), resting.bound());
                }
            }
            active = next.toIntArray();
            ++round;
            if (trianglesOut >= (borders.isInCell() ? CELL_STALLED : STALLED) * trianglesIn) {
                dag.setStopReason(
                        String.format(
                                "stopped halving at level %d (%d of %d triangles)",
                                dag.getLevels() - 1, trianglesOut, trianglesIn));
                return;
            }
        }
    }

    /**
     * Split an input into leaf clusters, cut out triangles apart from the rest, so no cluster mixes
     * them: a cut out cluster is drawn alpha tested, and its groups can't blend or bake.
     *
     * @param mesh The input.
     * @return The triangles of each cluster.
     */
    private int[][] leafClusters(@NonNull LodMesh mesh) {
        if (options.cutOut() == null) {
            return Clusters.split(mesh, Clusters.MAX_TRIANGLES, options.threads());
        }
        final IntArrayList cut = new IntArrayList();
        final IntArrayList rest = new IntArrayList();
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            (options.isCutOut(mesh.material(t)) ? cut : rest).addInt(t);
        }
        if (cut.isEmpty()) {
            return Clusters.split(mesh, Clusters.MAX_TRIANGLES, options.threads());
        }
        final List<int[]> out = new ArrayList<>();
        for (IntArrayList kind : List.of(rest, cut)) {
            if (!kind.isEmpty()) {
                out.addAll(
                        List.of(
                                Clusters.split(
                                        mesh,
                                        Clusters.MAX_TRIANGLES,
                                        options.threads(),
                                        kind.toIntArray())));
            }
        }
        return out.toArray(new int[0][]);
    }

    /**
     * Group a level's clusters, cut out ones apart from the rest, so the rest still blend and bake
     * where cut out triangles would stop them.
     *
     * @param active The level's clusters.
     * @param builder What knows which clusters are cut out.
     * @return The groups.
     */
    private int[][] group(int @NonNull [] active, @NonNull GroupBuilder builder) {
        if (options.cutOut() == null) {
            return Grouping.group(dag, active);
        }
        final IntArrayList cut = new IntArrayList();
        final IntArrayList rest = new IntArrayList();
        for (int id : active) {
            (builder.anyCutOut(new int[] {id}) ? cut : rest).addInt(id);
        }
        final List<int[]> out = new ArrayList<>();
        for (IntArrayList kind : List.of(rest, cut)) {
            if (!kind.isEmpty()) {
                out.addAll(List.of(Grouping.group(dag, kind.toIntArray())));
            }
        }
        return out.toArray(new int[0][]);
    }

    /**
     * Add a built group and its clusters to the DAG.
     *
     * @param built The group.
     * @param next Where the new clusters' ids go.
     */
    private void add(@NonNull GroupBuilder.Built built, @NonNull IntArrayList next) {
        final int level = built.level();
        final int groupId = dag.groups().size();
        final int[] outputs = new int[built.corners().size()];
        for (int i = 0; i < outputs.length; ++i) {
            outputs[i] = dag.clusters().size();
            basis.add(built.bases().get(i));
            dag.add(
                    new LodDag.Cluster(
                            outputs[i],
                            level + 1,
                            built.corners().get(i),
                            built.materials().get(i),
                            built.visibility().get(i),
                            built.attributes().get(i),
                            built.error(),
                            built.bound(),
                            built.tight().get(i),
                            groupId,
                            -1));
            next.addInt(outputs[i]);
            if (i < built.bakes().size()) {
                dag.setBake(outputs[i], built.bakes().get(i));
            }
            if (i == 0) {
                built.volumeKinds().forEach(dag::setVolumeKinds);
            }
            if (built.volume() != null && i == outputs.length - 1) {
                dag.setVolume(outputs[i], built.volume());
            }
            if (dag.getLineage() != null) {
                dag.getLineage().addCluster(built.faces().get(i));
            }
        }
        if (dag.getLineage() != null) {
            dag.getLineage().addGroup(built.lineage());
        }
        dag.add(
                new LodDag.Group(
                        groupId,
                        level,
                        built.children(),
                        outputs,
                        built.error(),
                        built.bound(),
                        built.simplifyError(),
                        built.quadricError(),
                        built.trianglesIn(),
                        built.trianglesOut(),
                        built.borderEdges(),
                        built.edges(),
                        built.virtualEdges(),
                        built.rejectedFlips(),
                        built.rejectedLinks(),
                        built.nanos(),
                        built.bakeTiles()));
    }
}
