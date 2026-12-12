package com.ikalagaming.graphics.lod;

import com.ikalagaming.util.IntArrayList;

import lombok.NonNull;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ForkJoinPool;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;

/**
 * Checks a cut for cracks. Clusters drawn at different levels meet along group borders, which were
 * locked while each group was simplified, so there they share exactly the same edges. A crack is an
 * edge where they don't meet: an edge the cut uses once although the level that drew it uses it
 * twice. An edge the cut uses once that its own level also uses once is that level's rim, the open
 * edge of the input as that level simplified it, which nothing is drawn beyond. This holds whether
 * or not the rim was locked. An edge used more often in the cut than in its own level means parts
 * are drawn twice.
 *
 * <p>Each level's edges are recorded when the check is made, so it compares cuts against the DAG as
 * it was built. A level is every cluster that stands for its part of the input there: those on the
 * level, and those below it whose consumer makes a higher level, as happens where region cells stop
 * at different levels and their parent takes over. In a DAG built in one piece, that is just the
 * level's own clusters. A drawn cluster's edges are judged at its own level, though it stands for
 * levels above it too: a higher level can close an edge by merging what lies around it, as where a
 * wall's foot is buried in a slab whose faces against it were culled, while a finer neighbor drawn
 * beside the cluster shows the edge open as its own level does. Where the cluster meets another
 * cell or group, its own level has the neighbor's border edges, or its finer ones', so a crack
 * there is still found.
 *
 * <p>An edge the lowest level that has it uses once, with nothing there touching it, is the input's
 * own rim, wherever it is drawn: no level closed it by meeting a neighbor along it, so no neighbor
 * drawn at another level can leave a crack there, only show it open as the input is. That is the
 * wall's foot in the slab again, seen from the slab: the wall's level can close the foot where the
 * slab's coarser level comes to rest on it, while the slab is drawn finer.
 *
 * <p>Where parts meet at T-junctions, an edge used once can still be closed: another triangle
 * touches it all along, so the surface goes on past it. Faces that end against the middle of
 * another meet that way, as a slab's side does against a wall, and so do meshes merged on their own
 * that meet without sharing corners. An edge the cut uses once is no crack where another drawn
 * triangle touches it all along, and its level's rim is what nothing in its level touches. Without
 * T-junctions this is the same as counting uses.
 */
public final class CrackCheck {

    /**
     * What a check found.
     *
     * @param openEdges Edges the cut uses once that the level drawing them uses twice: cracks.
     * @param overdrawnEdges Edges drawn twice: for an edge its levels have, more faces than they
     *     have and at least two, of which two from different clusters lie over each other; for any
     *     other, more than one face.
     * @param drawnClusters How many clusters the cut draws.
     * @param nearEdges Open edges not counted as cracks because another drawn triangle lies within
     *     the tolerance all along them.
     * @param coveredEdges Open edges not counted as cracks because drawn volumes cover them.
     */
    public record Result(
            @NonNull List<Grouping.Edge> openEdges,
            @NonNull List<Grouping.Edge> overdrawnEdges,
            int drawnClusters,
            int nearEdges,
            int coveredEdges) {

        /**
         * Whether the cut is crack free.
         *
         * @return True if nothing was found.
         */
        public boolean isClean() {
            return openEdges.isEmpty() && overdrawnEdges.isEmpty();
        }
    }

    /**
     * What a check of a whole world, column by column, found.
     *
     * @param openEdges Cracks: edges the cut uses once that the level drawing them uses twice.
     * @param overdrawnEdges Edges drawn twice: for an edge its levels have, more faces than they
     *     have and at least two, of which two from different clusters lie over each other; for any
     *     other, more than one face.
     * @param drawnClusters How many clusters the cut draws.
     * @param checkedEdges How many distinct edges the cut draws that were checked.
     * @param longEdges Edges longer than a column, which weren't checked.
     * @param excusedEdges Open edges on the box of a section drawn some other way, not counted.
     * @param nearEdges Open edges not counted because another drawn triangle lies within the
     *     tolerance all along them.
     * @param coveredEdges Open edges not counted because drawn volumes cover them.
     * @param examples The middles of up to {@link #EXAMPLES} edges found, x, y, z.
     */
    public record Tiled(
            long openEdges,
            long overdrawnEdges,
            int drawnClusters,
            long checkedEdges,
            long longEdges,
            long excusedEdges,
            long nearEdges,
            long coveredEdges,
            @NonNull List<double[]> examples) {

        /**
         * Whether the cut is crack free.
         *
         * @return True if nothing was found.
         */
        public boolean isClean() {
            return openEdges == 0 && overdrawnEdges == 0;
        }
    }

    /**
     * How far past a column, as a part of its width, edges are counted that may meet the column's
     * edges along a line.
     */
    private static final double NEAR_COLUMN = 0.25;

    /**
     * The share of the larger error on either side a gap may be before a tolerant check counts it:
     * well under a pixel wherever the cut's own error is.
     */
    public static final double TOLERANCE = 0.25;

    /**
     * How many faces an edge may have in a cut, more than its levels have, without being drawn
     * twice: two sides of an ordinary edge. Parts the input has apart, one resting against the
     * other, can be welded where they meet as they simplify, so a cut drawing one level on one side
     * and another on the other joins them along an edge each level uses once.
     */
    private static final int JOINED_USES = 2;

    /**
     * How many faces a cut may draw on an edge without drawing it twice.
     *
     * @param most The most any level drawing the edge uses it.
     * @return At least one, or {@link #JOINED_USES} for an edge its levels have.
     */
    private static int mostAllowed(int most) {
        return most == 0 ? 1 : Math.max(most, JOINED_USES);
    }

    /**
     * How nearly two faces on an edge from different clusters must leave it the same way to lie
     * over each other: the cosine of 5 degrees.
     */
    private static final double OVERLAP_COS = Math.cos(Math.toRadians(5));

    /**
     * How many columns a tiled check works on at once. Each builds what it searches for its own
     * clusters, and in a dense world one column for every core outgrew a 16 GiB heap.
     */
    private static final int COLUMN_THREADS = 4;

    /** How many findings a tiled check keeps as examples. */
    public static final int EXAMPLES = 16;

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Values in a sphere. */
    private static final int SPHERE_VALUES = 4;

    /** How far outside a box an edge's ends may be and still be on it, in world units. */
    private static final double BOX_SLACK = 1e-3;

    /** The low 32 bits of a long. */
    private static final long LOW_BITS = 0xFFFF_FFFFL;

    /** Values in a triangle's corners. */
    private static final int TRIANGLE_VALUES = Clusters.TRIANGLE_VALUES;

    /** How many triangles use each edge in the whole of each level, by level. */
    private final List<Map<Grouping.Edge, Integer>> levelUses = new ArrayList<>();

    /** The triangles of the whole of each level, by level. */
    private final List<Surface> levelSurfaces = new ArrayList<>();

    /** The clusters standing at each level, by level. */
    private final List<List<Integer>> levelClusters = new ArrayList<>();

    /**
     * Triangles to find what touches an edge in, numbered by their clusters' keys and their index
     * in each.
     */
    private static final class Surface {
        /** The triangles. */
        private final TriangleBvh tree;

        /** Where each cluster's triangles start, by its key. */
        private final Map<Integer, Integer> starts = new HashMap<>();

        /** The clusters' keys, in the order their triangles start. */
        private final int[] keysInOrder;

        /** Where each of {@link #keysInOrder} starts. */
        private final int[] startsInOrder;

        /** The largest error of the clusters gathered, set by whoever gathers them. */
        private double largestError;

        /**
         * Gather some clusters' triangles.
         *
         * @param clusters The clusters to pick from.
         * @param keys Which ones, by index in {@code clusters}, which also becomes their key.
         */
        Surface(@NonNull List<LodDag.Cluster> clusters, @NonNull Collection<Integer> keys) {
            int total = 0;
            for (int key : keys) {
                total += clusters.get(key).corners().length;
            }
            final float[] all = new float[total];
            keysInOrder = new int[keys.size()];
            startsInOrder = new int[keys.size()];
            int at = 0;
            int index = 0;
            for (int key : keys) {
                final float[] corners = clusters.get(key).corners();
                starts.put(key, at / TRIANGLE_VALUES);
                keysInOrder[index] = key;
                startsInOrder[index++] = at / TRIANGLE_VALUES;
                System.arraycopy(corners, 0, all, at, corners.length);
                at += corners.length;
            }
            tree = new TriangleBvh(all);
        }

        /**
         * Whether a triangle other than the edge's own touches it all along.
         *
         * @param from The edge's start, x, y, z.
         * @param to Its end.
         * @param key The key of the cluster the edge's triangle is in.
         * @param triangle The triangle's index in it.
         * @param scratch Room for the queries.
         * @return True if it does.
         */
        boolean touches(
                double @NonNull [] from,
                double @NonNull [] to,
                int key,
                int triangle,
                TriangleBvh.@NonNull Scratch scratch) {
            final int skip = starts.get(key) + triangle;
            final double touch = TJunctions.TOUCH * TJunctions.TOUCH;
            final int samples = TJunctions.samples(from, to);
            final double[] point = new double[AXES];
            for (int k = 0; k < samples; ++k) {
                TJunctions.sample(from, to, k, samples, point);
                if (tree.nearest(point, touch, touch, skip, scratch) >= touch) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Whether another triangle lies near an edge all along it, nearer than a share of the
         * larger error of the edge's cluster and the one the triangle is in: a gap the error allows
         * for, such as where a face that touched the edge was simplified a little off it.
         *
         * @param from The edge's start, x, y, z.
         * @param to Its end.
         * @param key The key of the cluster the edge's triangle is in.
         * @param triangle The triangle's index in it.
         * @param share The share of the error a gap may be.
         * @param errorOf Each cluster's error, by its key.
         * @param scratch Room for the queries.
         * @return True if one does.
         */
        boolean near(
                double @NonNull [] from,
                double @NonNull [] to,
                int key,
                int triangle,
                double share,
                @NonNull IntToDoubleFunction errorOf,
                TriangleBvh.@NonNull Scratch scratch) {
            final int skip = starts.get(key) + triangle;
            final double own = errorOf.applyAsDouble(key);
            final double limit = share * largestError;
            final int samples = TJunctions.samples(from, to);
            final double[] point = new double[AXES];
            for (int k = 0; k < samples; ++k) {
                TJunctions.sample(from, to, k, samples, point);
                final double found = tree.nearest(point, limit * limit, 0, skip, scratch);
                if (found >= limit * limit || scratch.triangle < 0) {
                    return false;
                }
                final double allowed =
                        share * Math.max(own, errorOf.applyAsDouble(keyOf(scratch.triangle)));
                if (found > allowed * allowed) {
                    return false;
                }
            }
            return true;
        }

        /**
         * The key of the cluster a triangle is in.
         *
         * @param triangle The triangle's index among all of them.
         * @return Its cluster's key.
         */
        private int keyOf(int triangle) {
            int at = Arrays.binarySearch(startsInOrder, triangle);
            if (at < 0) {
                at = -at - 2;
            }
            // Clusters with no triangles start where the next one does
            while (at + 1 < startsInOrder.length && startsInOrder[at + 1] == triangle) {
                ++at;
            }
            return keysInOrder[at];
        }
    }

    /** The DAG. */
    private final LodDag dag;

    /**
     * Prepare to check cuts of a DAG.
     *
     * @param dag The DAG.
     */
    public CrackCheck(@NonNull LodDag dag) {
        this.dag = dag;
        List<List<Integer>> byLevel = new ArrayList<>();
        for (int level = 0; level < dag.getLevels(); ++level) {
            byLevel.add(new ArrayList<>());
        }
        for (LodDag.Cluster cluster : dag.clusters()) {
            for (int level = cluster.level(); level <= highestStanding(cluster); ++level) {
                byLevel.get(level).add(cluster.id());
            }
        }
        levelClusters.addAll(byLevel);
        for (List<Integer> clusters : byLevel) {
            levelUses.add(Grouping.edgeUses(dag, clusters));
            levelSurfaces.add(new Surface(dag.clusters(), clusters));
        }
    }

    /**
     * A corner's position.
     *
     * @param corners Corner positions.
     * @param at Where the corner starts.
     * @return x, y, z.
     */
    private static double[] point(float @NonNull [] corners, int at) {
        return new double[] {corners[at], corners[at + 1], corners[at + 2]};
    }

    /**
     * The highest level a cluster stands for its part of the input at: below the level its consumer
     * makes, or the top for a root.
     *
     * @param cluster The cluster.
     * @return The level.
     */
    private int highestStanding(LodDag.@NonNull Cluster cluster) {
        final int group = dag.consumer(cluster.id());
        if (group < 0) {
            return dag.getLevels() - 1;
        }
        return dag.groups().get(group).level();
    }

    /**
     * Check the cut of a whole world in vertical columns, so the edges of only one column are held
     * at a time. Each edge is checked in the column its midpoint is in, against every cluster near
     * enough to use it; edges longer than a column are counted and left out. The clusters are any
     * set sharing one origin, such as every cell of a live world, each with the highest level it
     * stands for its part of the input at.
     *
     * @param clusters The clusters.
     * @param highest The highest level each stands at: below the level its consumer makes, or the
     *     top for a root.
     * @param drawn Whether each is drawn.
     * @param column The width of a column, in world units.
     * @param excused Boxes, min x, y, z then max x, y, z, of sections drawn some other way: open
     *     edges with both ends on one are where that drawing takes over, not cracks.
     * @return What was found.
     */
    public static Tiled checkTiled(
            @NonNull List<LodDag.Cluster> clusters,
            int @NonNull [] highest,
            boolean @NonNull [] drawn,
            double column,
            @NonNull Collection<double[]> excused) {
        return checkTiled(clusters, highest, drawn, column, excused, null, 0);
    }

    /**
     * Check the cut of a whole world in vertical columns, as {@link #checkTiled(List, int[],
     * boolean[], double, Collection)} does, not counting open edges that drawn volumes cover or,
     * with a tolerance, gaps under a share of the larger error on either side, as {@link
     * #check(boolean[], double)} does.
     *
     * @param clusters The clusters.
     * @param highest The highest level each stands at.
     * @param drawn Whether each is drawn.
     * @param column The width of a column, in world units.
     * @param excused Boxes of sections drawn some other way.
     * @param volumes The volume each cluster is, or null where it is triangles; null if none is.
     * @param tolerance The share of the larger error on either side a gap may be, or 0 for none.
     * @return What was found.
     */
    public static Tiled checkTiled(
            @NonNull List<LodDag.Cluster> clusters,
            int @NonNull [] highest,
            boolean @NonNull [] drawn,
            double column,
            @NonNull Collection<double[]> excused,
            List<CoverageVolume> volumes,
            double tolerance) {
        // Clusters whose triangles may be elsewhere are loaded a column at a time
        final Source source = clusters instanceof Source given ? given : inMemory(clusters);
        // Each column's clusters, by the box around their spheres widened by a column
        final Map<Long, List<Integer>> columns = new HashMap<>();
        int drawnCount = 0;
        for (int i = 0; i < source.size(); ++i) {
            drawnCount += drawn[i] ? 1 : 0;
            final double[] sphere = source.tight(i);
            final double reach = sphere[SPHERE_VALUES - 1] + column;
            final int x0 = (int) Math.floor((sphere[0] - reach) / column);
            final int x1 = (int) Math.floor((sphere[0] + reach) / column);
            final int z0 = (int) Math.floor((sphere[2] - reach) / column);
            final int z1 = (int) Math.floor((sphere[2] + reach) / column);
            for (int x = x0; x <= x1; ++x) {
                for (int z = z0; z <= z1; ++z) {
                    columns.computeIfAbsent(columnKey(x, z), k -> new ArrayList<>()).add(i);
                }
            }
        }
        // Columns are checked apart, each with what it builds for itself, so they run in parallel,
        // a few at a time; their findings are summed in the columns' order. A list splits evenly
        // among the workers, where the map would split by its buckets, which neighboring columns'
        // keys crowd into
        final List<Map.Entry<Long, List<Integer>>> byColumn = new ArrayList<>(columns.entrySet());
        final int drawnClusters = drawnCount;
        final ForkJoinPool pool = new ForkJoinPool(COLUMN_THREADS);
        try {
            return pool.submit(
                            () ->
                                    byColumn.parallelStream()
                                            .map(
                                                    entry ->
                                                            checkColumn(
                                                                    entry.getKey(),
                                                                    entry.getValue(),
                                                                    source,
                                                                    highest,
                                                                    drawn,
                                                                    column,
                                                                    excused,
                                                                    volumes,
                                                                    tolerance))
                                            .reduce(
                                                    new Tiled(
                                                            0,
                                                            0,
                                                            drawnClusters,
                                                            0,
                                                            0,
                                                            0,
                                                            0,
                                                            0,
                                                            List.of()),
                                                    CrackCheck::sum))
                    .join();
        } finally {
            pool.shutdown();
        }
    }

    /**
     * The clusters a tiled check looks at: their spheres at once, to put them in columns, and their
     * triangles a column at a time, so a check of a whole world never holds them all.
     */
    public interface Source {
        /**
         * How many clusters there are.
         *
         * @return The count.
         */
        int size();

        /**
         * A cluster's tight sphere.
         *
         * @param index The cluster.
         * @return x, y, z, radius.
         */
        double[] tight(int index);

        /**
         * Some clusters with their triangles.
         *
         * @param indices Which.
         * @return They, in the same order.
         */
        List<LodDag.Cluster> load(@NonNull List<Integer> indices);
    }

    /**
     * Clusters already in memory as a source.
     *
     * @param clusters The clusters.
     * @return The source.
     */
    private static Source inMemory(@NonNull List<LodDag.Cluster> clusters) {
        return new Source() {
            @Override
            public int size() {
                return clusters.size();
            }

            @Override
            public double[] tight(int index) {
                return clusters.get(index).tight();
            }

            @Override
            public List<LodDag.Cluster> load(@NonNull List<Integer> indices) {
                final List<LodDag.Cluster> out = new ArrayList<>(indices.size());
                for (int i : indices) {
                    out.add(clusters.get(i));
                }
                return out;
            }
        };
    }

    /**
     * One column's clusters by their indices in the whole check; asking for any other is an error.
     */
    private static final class ColumnClusters extends AbstractList<LodDag.Cluster> {
        /** How many clusters the whole check has. */
        private final int size;

        /** The column's clusters, by index. */
        private final Map<Integer, LodDag.Cluster> byIndex;

        /**
         * Keep a column's clusters.
         *
         * @param size How many clusters the whole check has.
         * @param members The column's indices.
         * @param loaded Their clusters, in the same order.
         */
        ColumnClusters(
                int size, @NonNull List<Integer> members, @NonNull List<LodDag.Cluster> loaded) {
            this.size = size;
            byIndex = new HashMap<>(members.size() * 2);
            for (int i = 0; i < members.size(); ++i) {
                byIndex.put(members.get(i), loaded.get(i));
            }
        }

        @Override
        public LodDag.Cluster get(int index) {
            final LodDag.Cluster cluster = byIndex.get(index);
            if (cluster == null) {
                throw new IndexOutOfBoundsException("Cluster " + index + " isn't in the column");
            }
            return cluster;
        }

        @Override
        public int size() {
            return size;
        }
    }

    /**
     * Two tiled checks' findings together, the first's examples first.
     *
     * @param a One.
     * @param b The other.
     * @return Both, with the first's count of drawn clusters.
     */
    private static Tiled sum(@NonNull Tiled a, @NonNull Tiled b) {
        final List<double[]> examples = new ArrayList<>(a.examples());
        for (double[] example : b.examples()) {
            if (examples.size() < EXAMPLES) {
                examples.add(example);
            }
        }
        return new Tiled(
                a.openEdges() + b.openEdges(),
                a.overdrawnEdges() + b.overdrawnEdges(),
                Math.max(a.drawnClusters(), b.drawnClusters()),
                a.checkedEdges() + b.checkedEdges(),
                a.longEdges() + b.longEdges(),
                a.excusedEdges() + b.excusedEdges(),
                a.nearEdges() + b.nearEdges(),
                a.coveredEdges() + b.coveredEdges(),
                examples);
    }

    /**
     * Check one column of a tiled check: its edges, against every cluster near enough to use them.
     * On any thread: it reads only what it is given, which no column changes.
     *
     * @param key The column.
     * @param members The clusters near enough to it.
     * @param source All clusters, which the column's own are loaded from.
     * @param highest The highest level each stands at.
     * @param drawn Whether each is drawn.
     * @param column The width of a column, in world units.
     * @param excused Boxes of sections drawn some other way.
     * @param volumes The volume each cluster is, or null where it is triangles; null if none is.
     * @param tolerance The share of the larger error on either side a gap may be, or 0 for none.
     * @return What was found there, with no drawn clusters counted.
     */
    private static Tiled checkColumn(
            long key,
            @NonNull List<Integer> members,
            @NonNull Source source,
            int @NonNull [] highest,
            boolean @NonNull [] drawn,
            double column,
            @NonNull Collection<double[]> excused,
            List<CoverageVolume> volumes,
            double tolerance) {
        // Only the column's own clusters, with their triangles, for as long as it is checked
        final List<LodDag.Cluster> clusters =
                new ColumnClusters(source.size(), members, source.load(members));
        final IntToDoubleFunction errorOf = id -> clusters.get(id).error();
        long open = 0;
        long overdrawn = 0;
        long checked = 0;
        long excusedCount = 0;
        long nearCount = 0;
        long coveredCount = 0;
        final List<double[]> examples = new ArrayList<>();
        final long[] longEdges = new long[1];
        // Uses of the edges near the column in each level, and in the cut, with the first
        // triangle using each
        final Map<Integer, Map<Grouping.Edge, Use>> levelUses = new HashMap<>();
        final Map<Grouping.Edge, Use> cutUses = new HashMap<>();
        for (int i : members) {
            final LodDag.Cluster cluster = clusters.get(i);
            final int top = highest[i];
            final boolean inCut = drawn[i];
            final int owner = i;
            forEachEdge(
                    cluster,
                    key,
                    column,
                    null,
                    false,
                    (edge, corners, from, to, triangle) -> {
                        for (int level = cluster.level(); level <= top; ++level) {
                            levelUses
                                    .computeIfAbsent(level, l -> new HashMap<>())
                                    .computeIfAbsent(edge, e -> new Use())
                                    .add(corners, from, to, owner, triangle);
                        }
                        if (inCut) {
                            cutUses.computeIfAbsent(edge, e -> new Use())
                                    .add(corners, from, to, owner, triangle);
                        }
                    });
        }
        // The most the drawing clusters' own levels use an edge, and a level that uses it once
        final Map<Grouping.Edge, Integer> allowed = new HashMap<>();
        final Map<Grouping.Edge, Integer> onceIn = new HashMap<>();
        for (int i : members) {
            if (!drawn[i]) {
                continue;
            }
            final LodDag.Cluster cluster = clusters.get(i);
            forEachEdge(
                    cluster,
                    key,
                    column,
                    null,
                    true,
                    (edge, corners, from, to, triangle) -> {
                        final int level = cluster.level();
                        final Use use = levelUses.get(level).get(edge);
                        final int count = use == null ? 0 : use.count;
                        allowed.merge(edge, count, Math::max);
                        if (count == 1) {
                            onceIn.put(edge, level);
                        }
                    });
        }
        // What touches an edge, in the cut and in each level, made when first needed: first
        // the edges along its line, which settle most, then the triangles
        final TriangleBvh.Scratch scratch = new TriangleBvh.Scratch();
        final TJunctions[] cutLines = new TJunctions[1];
        final Surface[] cutSurface = new Surface[1];
        final Map<Integer, TJunctions> levelLines = new HashMap<>();
        final Map<Integer, Surface> levelSurfaces = new HashMap<>();
        final List<CoverageVolume> cutVolumes = new ArrayList<>();
        for (Map.Entry<Grouping.Edge, Use> edgeUse : cutUses.entrySet()) {
            if (!inColumn(edgeUse.getKey(), key, column)) {
                continue;
            }
            if (tooLong(edgeUse.getKey(), column)) {
                ++longEdges[0];
                continue;
            }
            ++checked;
            final Use use = edgeUse.getValue();
            final int most = allowed.getOrDefault(edgeUse.getKey(), 0);
            if (use.count == 1) {
                // A rim, unless something there touches it: of its level, or of the input
                final IntPredicate rimAt =
                        level -> {
                            final Use own = levelUses.get(level).get(edgeUse.getKey());
                            if (own.count != 1
                                    || levelLines
                                            .computeIfAbsent(level, l -> lines(levelUses.get(l)))
                                            .covered(own.from(), own.to())) {
                                return false;
                            }
                            return !levelSurfaces
                                    .computeIfAbsent(
                                            level,
                                            l -> {
                                                final List<Integer> standing = new ArrayList<>();
                                                for (int i : members) {
                                                    if (clusters.get(i).level() <= l
                                                            && l <= highest[i]) {
                                                        standing.add(i);
                                                    }
                                                }
                                                return new Surface(clusters, standing);
                                            })
                                    .touches(
                                            own.from(), own.to(), own.owner, own.triangle, scratch);
                        };
                if (most == 1 && rimAt.test(onceIn.get(edgeUse.getKey()))) {
                    continue;
                }
                if (cutLines[0] == null) {
                    cutLines[0] = lines(cutUses);
                }
                if (cutLines[0].covered(use.from(), use.to())) {
                    continue;
                }
                if (cutSurface[0] == null) {
                    final List<Integer> inCut = new ArrayList<>();
                    for (int i : members) {
                        if (drawn[i]) {
                            inCut.add(i);
                        }
                    }
                    cutSurface[0] = new Surface(clusters, inCut);
                    for (int i : inCut) {
                        cutSurface[0].largestError =
                                Math.max(cutSurface[0].largestError, clusters.get(i).error());
                        if (volumes != null && volumes.get(i) != null) {
                            cutVolumes.add(volumes.get(i));
                        }
                    }
                }
                if (cutSurface[0].touches(use.from(), use.to(), use.owner, use.triangle, scratch)) {
                    continue;
                }
                if (onAny(edgeUse.getKey(), excused)) {
                    ++excusedCount;
                    continue;
                }
                if (!cutVolumes.isEmpty() && covered(use.from(), use.to(), cutVolumes)) {
                    ++coveredCount;
                    continue;
                }
                if (tolerance > 0
                        && cutSurface[0].near(
                                use.from(),
                                use.to(),
                                use.owner,
                                use.triangle,
                                tolerance,
                                errorOf,
                                scratch)) {
                    ++nearCount;
                    continue;
                }
                int lowest = Integer.MAX_VALUE;
                for (Map.Entry<Integer, Map<Grouping.Edge, Use>> level : levelUses.entrySet()) {
                    if (level.getKey() < lowest && level.getValue().containsKey(edgeUse.getKey())) {
                        lowest = level.getKey();
                    }
                }
                if (lowest != Integer.MAX_VALUE && rimAt.test(lowest)) {
                    continue;
                }
                ++open;
                if (examples.size() < EXAMPLES) {
                    examples.add(middle(edgeUse.getKey()));
                }
            } else if (use.count > mostAllowed(most)
                    && (most == 0 || drawnTwice(edgeUse.getKey(), members, clusters, drawn))) {
                ++overdrawn;
                if (examples.size() < EXAMPLES) {
                    examples.add(middle(edgeUse.getKey()));
                }
            }
        }
        return new Tiled(
                open,
                overdrawn,
                0,
                checked,
                longEdges[0],
                excusedCount,
                nearCount,
                coveredCount,
                examples);
    }

    /**
     * Whether drawn clusters draw an edge twice: two of its faces, from different clusters, leave
     * it the same way, so they lie over each other. Faces leaving it at different angles are
     * surfaces meeting there, such as two parts simplified flat that end on one edge; a sheet's two
     * sides are one cluster's.
     *
     * @param edge The edge.
     * @param members The clusters to look in.
     * @param clusters All clusters.
     * @param drawn Whether each is drawn.
     * @return True if it is drawn twice.
     */
    private static boolean drawnTwice(
            Grouping.@NonNull Edge edge,
            @NonNull List<Integer> members,
            @NonNull List<LodDag.Cluster> clusters,
            boolean @NonNull [] drawn) {
        final List<double[]> leaving = new ArrayList<>();
        final IntArrayList owners = new IntArrayList();
        for (int i : members) {
            if (!drawn[i]) {
                continue;
            }
            addLeaving(edge, i, clusters.get(i), leaving, owners);
        }
        return overlap(leaving, owners);
    }

    /**
     * The ways a cluster's faces on an edge leave it: for each, the unit direction from the edge to
     * its third corner, square to the edge.
     *
     * @param edge The edge.
     * @param key The cluster's key.
     * @param cluster The cluster.
     * @param leaving Receives the directions.
     * @param owners Receives each direction's cluster key.
     */
    private static void addLeaving(
            Grouping.@NonNull Edge edge,
            int key,
            LodDag.@NonNull Cluster cluster,
            @NonNull List<double[]> leaving,
            @NonNull IntArrayList owners) {
        final double[] a = position(edge.a());
        final double[] b = position(edge.b());
        final double[] along = new double[AXES];
        double length = 0;
        for (int axis = 0; axis < AXES; ++axis) {
            along[axis] = b[axis] - a[axis];
            length += along[axis] * along[axis];
        }
        length = Math.sqrt(length);
        for (int axis = 0; axis < AXES; ++axis) {
            along[axis] /= length;
        }
        final float[] corners = cluster.corners();
        for (int t = 0; t < cluster.triangleCount(); ++t) {
            int third = -1;
            boolean hasA = false;
            boolean hasB = false;
            for (int corner = 0; corner < AXES; ++corner) {
                final Grouping.Corner c =
                        Grouping.Corner.of(corners, t * TRIANGLE_VALUES + corner * AXES);
                if (c.equals(edge.a())) {
                    hasA = true;
                } else if (c.equals(edge.b())) {
                    hasB = true;
                } else {
                    third = corner;
                }
            }
            if (!hasA || !hasB || third < 0) {
                continue;
            }
            final double[] out = point(corners, t * TRIANGLE_VALUES + third * AXES);
            double dot = 0;
            for (int axis = 0; axis < AXES; ++axis) {
                out[axis] -= a[axis];
                dot += out[axis] * along[axis];
            }
            double norm = 0;
            for (int axis = 0; axis < AXES; ++axis) {
                out[axis] -= dot * along[axis];
                norm += out[axis] * out[axis];
            }
            norm = Math.sqrt(norm);
            if (norm <= 0) {
                continue;
            }
            for (int axis = 0; axis < AXES; ++axis) {
                out[axis] /= norm;
            }
            leaving.add(out);
            owners.add(key);
        }
    }

    /**
     * Whether two of an edge's faces from different clusters leave it the same way.
     *
     * @param leaving The ways the faces leave it.
     * @param owners Each face's cluster.
     * @return True if two do.
     */
    private static boolean overlap(@NonNull List<double[]> leaving, @NonNull IntArrayList owners) {
        for (int i = 0; i < leaving.size(); ++i) {
            for (int j = i + 1; j < leaving.size(); ++j) {
                if (owners.getInt(i) == owners.getInt(j)) {
                    continue;
                }
                final double[] p = leaving.get(i);
                final double[] q = leaving.get(j);
                if (p[0] * q[0] + p[1] * q[1] + p[2] * q[2] >= OVERLAP_COS) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A column's key.
     *
     * @param x Its x, in columns.
     * @param z Its z, in columns.
     * @return The key.
     */
    private static long columnKey(int x, int z) {
        return ((long) x << Integer.SIZE) | (z & LOW_BITS);
    }

    /** Something done with each edge in a column. */
    @FunctionalInterface
    private interface EdgeVisitor {
        /**
         * Visit an edge.
         *
         * @param edge The edge.
         * @param corners The corners of the cluster using it.
         * @param from Where the corner the triangle runs it from starts in them.
         * @param to Where the corner it runs it to starts.
         * @param triangle The triangle's index in its cluster.
         */
        void visit(
                Grouping.@NonNull Edge edge,
                float @NonNull [] corners,
                int from,
                int to,
                int triangle);
    }

    /** How often an edge is used, and the first triangle using it. */
    private static final class Use {
        /** How many triangles use it. */
        int count;

        /** The corners of the first one's cluster. */
        float[] corners;

        /** Where the corner the first one runs it from starts in them. */
        int start;

        /** Where the corner it runs it to starts. */
        int end;

        /** The key of the first one's cluster. */
        int owner;

        /** The first one's index in its cluster. */
        int triangle;

        /**
         * Count one more use.
         *
         * @param of The corners of its triangle's cluster.
         * @param from Where the corner it runs it from starts in them.
         * @param to Where the corner it runs it to starts.
         * @param cluster The key of its triangle's cluster.
         * @param index Its triangle's index there.
         */
        void add(float @NonNull [] of, int from, int to, int cluster, int index) {
            if (count++ == 0) {
                corners = of;
                start = from;
                end = to;
                owner = cluster;
                triangle = index;
            }
        }

        /**
         * Where the first triangle runs the edge from.
         *
         * @return x, y, z.
         */
        double[] from() {
            return point(corners, start);
        }

        /**
         * Where the first triangle runs the edge to.
         *
         * @return x, y, z.
         */
        double[] to() {
            return point(corners, end);
        }
    }

    /**
     * File edges by line: each the way its first triangle runs it, and the other way too if more
     * than one triangle uses it.
     *
     * @param uses The edges' uses.
     * @return The edges.
     */
    private static TJunctions lines(@NonNull Map<Grouping.Edge, Use> uses) {
        final TJunctions out = new TJunctions();
        for (Use use : uses.values()) {
            final double[] from = use.from();
            final double[] to = use.to();
            out.add(from, to, 0, -1, -1);
            if (use.count > 1) {
                out.add(to, from, 0, -1, -1);
            }
        }
        return out;
    }

    /**
     * Whether an edge's midpoint is in a column.
     *
     * @param edge The edge.
     * @param key The column.
     * @param column The column width.
     * @return True if it is.
     */
    private static boolean inColumn(Grouping.@NonNull Edge edge, long key, double column) {
        final double[] m = middle(edge);
        return columnKey((int) Math.floor(m[0] / column), (int) Math.floor(m[2] / column)) == key;
    }

    /**
     * Whether an edge is longer than a column.
     *
     * @param edge The edge.
     * @param column The column width.
     * @return True if it is.
     */
    private static boolean tooLong(Grouping.@NonNull Edge edge, double column) {
        final double[] a = position(edge.a());
        final double[] b = position(edge.b());
        double d = 0;
        for (int axis = 0; axis < AXES; ++axis) {
            d += (a[axis] - b[axis]) * (a[axis] - b[axis]);
        }
        return d > column * column;
    }

    /**
     * Visit the edges of a cluster whose midpoint is in a column, once per triangle using it: only
     * those to check, or also those near enough to meet them along a line.
     *
     * @param cluster The cluster.
     * @param key The column.
     * @param column The column width.
     * @param longEdges Counts edges in the column too long to check, or null not to count.
     * @param columnOnly Whether to visit only the column's edges, and none too long to check,
     *     rather than every edge whose midpoint is within {@link #NEAR_COLUMN} of it.
     * @param visitor What to do with each.
     */
    private static void forEachEdge(
            LodDag.@NonNull Cluster cluster,
            long key,
            double column,
            long[] longEdges,
            boolean columnOnly,
            @NonNull EdgeVisitor visitor) {
        final float[] corners = cluster.corners();
        final double near = columnOnly ? 0 : NEAR_COLUMN * column;
        final double minX = (key >> Integer.SIZE) * column - near;
        final double minZ = (int) key * column - near;
        final double maxX = minX + column + 2 * near;
        final double maxZ = minZ + column + 2 * near;
        for (int t = 0; t < corners.length; t += TRIANGLE_VALUES) {
            for (int corner = 0; corner < AXES; ++corner) {
                final int p = t + corner * AXES;
                final int q = t + ((corner + 1) % AXES) * AXES;
                final double mx = ((double) corners[p] + corners[q]) / 2;
                final double mz = ((double) corners[p + 2] + corners[q + 2]) / 2;
                if (mx < minX || mx >= maxX || mz < minZ || mz >= maxZ) {
                    continue;
                }
                final double dx = corners[p] - corners[q];
                final double dy = corners[p + 1] - corners[q + 1];
                final double dz = corners[p + 2] - corners[q + 2];
                if (columnOnly && dx * dx + dy * dy + dz * dz > column * column) {
                    if (longEdges != null) {
                        ++longEdges[0];
                    }
                    continue;
                }
                visitor.visit(
                        Grouping.Edge.of(
                                Grouping.Corner.of(corners, p), Grouping.Corner.of(corners, q)),
                        corners,
                        p,
                        q,
                        t / TRIANGLE_VALUES);
            }
        }
    }

    /**
     * Whether both ends of an edge are on one of some boxes.
     *
     * @param edge The edge.
     * @param boxes The boxes, min x, y, z then max x, y, z.
     * @return True if one holds it.
     */
    private static boolean onAny(Grouping.@NonNull Edge edge, @NonNull Collection<double[]> boxes) {
        for (double[] box : boxes) {
            if (inside(edge.a(), box) && inside(edge.b(), box)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The middle of an edge.
     *
     * @param edge The edge.
     * @return x, y, z.
     */
    private static double[] middle(Grouping.@NonNull Edge edge) {
        final double[] a = position(edge.a());
        final double[] b = position(edge.b());
        return new double[] {(a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2};
    }

    /**
     * Where a corner is.
     *
     * @param corner The corner.
     * @return x, y, z.
     */
    private static double[] position(Grouping.@NonNull Corner corner) {
        return new double[] {
            Float.intBitsToFloat(corner.x()),
            Float.intBitsToFloat(corner.y()),
            Float.intBitsToFloat(corner.z())
        };
    }

    /**
     * Whether a corner is in a box, give or take a little.
     *
     * @param corner The corner.
     * @param box The box, min x, y, z then max x, y, z.
     * @return True if it is.
     */
    private static boolean inside(Grouping.@NonNull Corner corner, double @NonNull [] box) {
        final double[] at = position(corner);
        for (int axis = 0; axis < AXES; ++axis) {
            if (at[axis] < box[axis] - BOX_SLACK || at[axis] > box[axis + AXES] + BOX_SLACK) {
                return false;
            }
        }
        return true;
    }

    /**
     * Check a cut. Open edges drawn volumes cover aren't cracks: where a group turned triangles
     * into a volume, the volume is drawn where they were.
     *
     * @param drawn Whether each cluster is drawn.
     * @return What was found.
     */
    public Result check(boolean @NonNull [] drawn) {
        return check(drawn, 0);
    }

    /**
     * Check a cut, counting an open edge as a crack only where it is wider than a share of the
     * error drawn there, and as {@link #check(boolean[])} does where drawn volumes cover it. Where
     * parts meet without sharing corners, a face an edge rests against can be simplified a little
     * off it, within the error both sides already allow.
     *
     * @param drawn Whether each cluster is drawn.
     * @param tolerance The share of the larger error on either side a gap may be, or 0 for none.
     * @return What was found.
     */
    public Result check(boolean @NonNull [] drawn, double tolerance) {
        List<Integer> clusters = new ArrayList<>();
        for (int i = 0; i < drawn.length; ++i) {
            if (drawn[i]) {
                clusters.add(i);
            }
        }
        final Map<Grouping.Edge, Integer> uses = Grouping.edgeUses(dag, clusters);
        // The most the drawing clusters' own levels use an edge, a level that uses it once, and
        // the triangle using each edge used once
        final Map<Grouping.Edge, Integer> allowed = new HashMap<>();
        final Map<Grouping.Edge, Integer> onceIn = new HashMap<>();
        final Map<Grouping.Edge, int[]> owners = new HashMap<>();
        for (int id : clusters) {
            final LodDag.Cluster cluster = dag.clusters().get(id);
            final float[] corners = cluster.corners();
            for (int t = 0; t < cluster.triangleCount(); ++t) {
                for (int corner = 0; corner < AXES; ++corner) {
                    final int p = t * TRIANGLE_VALUES + corner * AXES;
                    final int q = t * TRIANGLE_VALUES + ((corner + 1) % AXES) * AXES;
                    final Grouping.Edge edge =
                            Grouping.Edge.of(
                                    Grouping.Corner.of(corners, p), Grouping.Corner.of(corners, q));
                    if (uses.get(edge) == 1) {
                        owners.put(edge, new int[] {id, t, p, q});
                    }
                    final int level = cluster.level();
                    final int count = levelUses.get(level).getOrDefault(edge, 0);
                    allowed.merge(edge, count, Math::max);
                    if (count == 1) {
                        onceIn.put(edge, level);
                    }
                }
            }
        }
        final Surface cut = new Surface(dag.clusters(), clusters);
        final List<CoverageVolume> volumes = new ArrayList<>();
        for (int id : clusters) {
            cut.largestError = Math.max(cut.largestError, dag.clusters().get(id).error());
            if (dag.volumeOf(id) != null) {
                volumes.add(dag.volumeOf(id));
            }
        }
        final IntToDoubleFunction errorOf = id -> dag.clusters().get(id).error();
        final TriangleBvh.Scratch scratch = new TriangleBvh.Scratch();
        List<Grouping.Edge> open = new ArrayList<>();
        List<Grouping.Edge> overdrawn = new ArrayList<>();
        int near = 0;
        int covered = 0;
        for (Map.Entry<Grouping.Edge, Integer> entry : uses.entrySet()) {
            final int most = allowed.getOrDefault(entry.getKey(), 0);
            if (entry.getValue() == 1) {
                final int[] owner = owners.get(entry.getKey());
                final float[] corners = dag.clusters().get(owner[0]).corners();
                final double[] from = point(corners, owner[2]);
                final double[] to = point(corners, owner[3]);
                // Its level's rim, unless something there touches it
                if (most == 1
                        && !levelSurfaces
                                .get(onceIn.get(entry.getKey()))
                                .touches(from, to, owner[0], owner[1], scratch)) {
                    continue;
                }
                if (cut.touches(from, to, owner[0], owner[1], scratch)) {
                    continue;
                }
                if (!volumes.isEmpty() && covered(from, to, volumes)) {
                    ++covered;
                } else if (tolerance > 0
                        && cut.near(from, to, owner[0], owner[1], tolerance, errorOf, scratch)) {
                    ++near;
                } else if (!inputRim(entry.getKey(), from, to, scratch)) {
                    open.add(entry.getKey());
                }
            } else if (entry.getValue() > mostAllowed(most)) {
                overdrawn.add(entry.getKey());
            }
        }
        if (!overdrawn.isEmpty()) {
            overdrawn = drawnTwice(overdrawn, clusters, allowed);
        }
        return new Result(open, overdrawn, clusters.size(), near, covered);
    }

    /**
     * Whether an edge is the input's rim: the lowest level that has it uses it once, and nothing
     * else there touches it (see the class description).
     *
     * @param edge The edge.
     * @param from Its start.
     * @param to Its end.
     * @param scratch Room for the queries.
     * @return True if it is.
     */
    private boolean inputRim(
            Grouping.@NonNull Edge edge,
            double @NonNull [] from,
            double @NonNull [] to,
            TriangleBvh.@NonNull Scratch scratch) {
        int lowest = 0;
        while (lowest < levelUses.size() && !levelUses.get(lowest).containsKey(edge)) {
            ++lowest;
        }
        if (lowest == levelUses.size() || levelUses.get(lowest).get(edge) != 1) {
            return false;
        }
        // The triangle there that has it, which touches it without going on past it
        for (int id : levelClusters.get(lowest)) {
            final LodDag.Cluster cluster = dag.clusters().get(id);
            final float[] corners = cluster.corners();
            for (int t = 0; t < cluster.triangleCount(); ++t) {
                for (int corner = 0; corner < AXES; ++corner) {
                    final int p = t * TRIANGLE_VALUES + corner * AXES;
                    final int q = t * TRIANGLE_VALUES + ((corner + 1) % AXES) * AXES;
                    if (edge.equals(
                            Grouping.Edge.of(
                                    Grouping.Corner.of(corners, p),
                                    Grouping.Corner.of(corners, q)))) {
                        return !levelSurfaces.get(lowest).touches(from, to, id, t, scratch);
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a point is in a volume's voxel that stops light, or half a voxel along an axis from
     * one.
     *
     * @param volume The volume.
     * @param point The point.
     * @return True if it is.
     */
    private static boolean inOrBeside(@NonNull CoverageVolume volume, double @NonNull [] point) {
        if (volume.indexAt(point) >= 0) {
            return true;
        }
        final double half = volume.voxelSize() / 2;
        final double[] beside = point.clone();
        for (int axis = 0; axis < AXES; ++axis) {
            for (int side = -1; side <= 1; side += 2) {
                beside[axis] = point[axis] + side * half;
                if (volume.indexAt(beside) >= 0) {
                    return true;
                }
            }
            beside[axis] = point[axis];
        }
        return false;
    }

    /**
     * Edges drawn more often than their levels allow that are drawn twice, see {@link #drawnTwice}.
     *
     * @param overdrawn Edges the cut uses more often than their levels do.
     * @param clusters The drawn clusters.
     * @param allowed The most any level drawing each edge uses it.
     * @return Those drawn twice, and any no level has.
     */
    private List<Grouping.Edge> drawnTwice(
            @NonNull List<Grouping.Edge> overdrawn,
            @NonNull List<Integer> clusters,
            @NonNull Map<Grouping.Edge, Integer> allowed) {
        final Set<Grouping.Edge> wanted = new HashSet<>(overdrawn);
        final Map<Grouping.Edge, List<double[]>> leaving = new HashMap<>();
        final Map<Grouping.Edge, IntArrayList> owners = new HashMap<>();
        for (int id : clusters) {
            final LodDag.Cluster cluster = dag.clusters().get(id);
            final float[] corners = cluster.corners();
            final Set<Grouping.Edge> seen = new HashSet<>();
            for (int t = 0; t < cluster.triangleCount(); ++t) {
                for (int corner = 0; corner < AXES; ++corner) {
                    final Grouping.Edge edge =
                            Grouping.Edge.of(
                                    Grouping.Corner.of(
                                            corners, t * TRIANGLE_VALUES + corner * AXES),
                                    Grouping.Corner.of(
                                            corners,
                                            t * TRIANGLE_VALUES + ((corner + 1) % AXES) * AXES));
                    if (wanted.contains(edge) && seen.add(edge)) {
                        addLeaving(
                                edge,
                                id,
                                cluster,
                                leaving.computeIfAbsent(edge, e -> new ArrayList<>()),
                                owners.computeIfAbsent(edge, e -> new IntArrayList()));
                    }
                }
            }
        }
        final List<Grouping.Edge> out = new ArrayList<>();
        for (Grouping.Edge edge : overdrawn) {
            // An edge no level has is drawn wrongly however its faces lie
            if (allowed.getOrDefault(edge, 0) == 0
                    || overlap(leaving.get(edge), owners.get(edge))) {
                out.add(edge);
            }
        }
        return out;
    }

    /**
     * Whether drawn volumes cover an edge all along it: every point checked on it is in a voxel
     * that stops light, of one of them, or within half a voxel of one, since an edge on a voxel's
     * face may lie on the empty side and a volume's error is at least a voxel.
     *
     * @param from The edge's start, x, y, z.
     * @param to Its end.
     * @param volumes The drawn volumes.
     * @return True if they do.
     */
    private static boolean covered(
            double @NonNull [] from, double @NonNull [] to, @NonNull List<CoverageVolume> volumes) {
        final int samples = TJunctions.samples(from, to);
        final double[] point = new double[AXES];
        for (int k = 0; k < samples; ++k) {
            TJunctions.sample(from, to, k, samples, point);
            boolean in = false;
            for (CoverageVolume volume : volumes) {
                if (inOrBeside(volume, point)) {
                    in = true;
                    break;
                }
            }
            if (!in) {
                return false;
            }
        }
        return true;
    }
}
