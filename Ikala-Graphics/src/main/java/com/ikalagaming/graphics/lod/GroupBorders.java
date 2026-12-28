package com.ikalagaming.graphics.lod;

import com.ikalagaming.util.IntArrayList;
import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

import java.util.*;
import java.util.concurrent.*;

/**
 * Where a level's groups meet each other and their region cell's neighbors, and what {@link
 * DagBuilder} locks there so that clusters of different levels meet without cracks. One for a
 * build, since faces that edges of other groups rested on stay locked in later levels.
 */
final class GroupBorders {
    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Values in a triangle's corners. */
    private static final int TRIANGLE_VALUES = Clusters.TRIANGLE_VALUES;

    /** The DAG being built. */
    private final LodDag dag;

    /** How many workers there are. */
    private final int threads;

    /** Runs of edges per worker the face contacts are searched in, so uneven runs even out. */
    private static final int RUNS_PER_THREAD = 4;

    /**
     * Faces' corners that an edge of another group rested on, with what the group that simplified
     * the edge away is drawn by. Until that group is drawn too, the edge may still be, so a face's
     * corners stay locked in later groups too, not only the level the contact was found, until a
     * group is sure to give way no sooner. Written between levels only.
     */
    private final Map<Grouping.Corner, Resting> heldContacts = new HashMap<>();

    /**
     * The minimum corner of the region cell being built, relative to the DAG's origin, or null when
     * not building a cell.
     */
    private double[] cellMin;

    /** The maximum corner of the region cell being built, or null. */
    private double[] cellMax;

    /**
     * Set up for a build.
     *
     * @param dag The DAG being built.
     * @param threads How many workers there are.
     */
    GroupBorders(@NonNull LodDag dag, int threads) {
        this.dag = dag;
        this.threads = threads;
    }

    /**
     * Say what region cell is being built.
     *
     * @param min Its minimum corner, relative to the DAG's origin.
     * @param max Its maximum corner.
     */
    void setCell(double @NonNull [] min, double @NonNull [] max) {
        cellMin = min.clone();
        cellMax = max.clone();
    }

    /**
     * Whether a region cell is being built.
     *
     * @return True if so.
     */
    boolean isInCell() {
        return cellMin != null;
    }

    /**
     * Keep a face's corner locked in later levels, see {@link #lockHeldContacts}. Between levels
     * only.
     *
     * @param corner The corner.
     * @param error The error of the group that simplified the edge resting there away.
     * @param bound That group's sphere.
     */
    void hold(Grouping.@NonNull Corner corner, double error, double @NonNull [] bound) {
        heldContacts.merge(corner, new Resting(error, bound), Resting::with);
    }

    /**
     * In a region cell, lock a group's vertices on the cell's planes and tell the simplifier which
     * those are.
     *
     * @param merged The group's merged mesh, whose locks change.
     * @param simplify How it will be simplified.
     * @return How to simplify it, the same outside a cell.
     */
    Simplifier.Options withinCell(@NonNull LodMesh merged, Simplifier.@NonNull Options simplify) {
        if (cellMin == null) {
            return simplify;
        }
        final int[] planes = cellPlanes(merged);
        for (int v = 0; v < planes.length; ++v) {
            if (planes[v] != 0) {
                merged.setLocked(v, true);
            }
        }
        return simplify.withinCell(
                planes,
                new double[] {
                    cellMin[0], cellMin[1], cellMin[2], cellMax[0], cellMax[1], cellMax[2]
                });
    }

    /**
     * Lock a region cell's boundary: every corner on one of its six planes. What lies across a
     * plane is built separately, so no group here knows its open edges; the simplifier keeps every
     * collapse from joining two corners on a plane by a new edge, the way closing a slit or an ear
     * would, or moving a corner onto a plane (see {@link Simplifier.Options#withinCell}), so the
     * plane's edges stay exactly as the input has them until the parent cell unlocks them. The
     * corners beside the plane simplify freely.
     *
     * @param owners Which group uses each corner, -1 for locked; the boundary's corners become -1.
     * @param active This level's clusters.
     */
    void lockCellBoundary(@NonNull Map<Grouping.Corner, Integer> owners, int @NonNull [] active) {
        final Set<Grouping.Corner> lock = new HashSet<>();
        for (int id : active) {
            final float[] corners = dag.clusters().get(id).corners();
            for (int at = 0; at < corners.length; at += AXES) {
                if (onCellPlane(corners, at)) {
                    lock.add(Grouping.Corner.of(corners, at));
                }
            }
        }
        lock.forEach(corner -> owners.put(corner, -1));
    }

    /**
     * Which of the cell's planes each vertex of a group's mesh lies on, welded vertices included.
     *
     * @param mesh The mesh.
     * @return A bit per plane for each vertex: min x, y, z, then max x, y, z.
     */
    private int[] cellPlanes(@NonNull LodMesh mesh) {
        final int[] planes = new int[mesh.getVertexCount()];
        for (int v = 0; v < planes.length; ++v) {
            for (int axis = 0; axis < AXES; ++axis) {
                final float value = mesh.position(v, axis);
                if (value == (float) cellMin[axis]) {
                    planes[v] |= 1 << axis;
                }
                if (value == (float) cellMax[axis]) {
                    planes[v] |= 1 << (axis + AXES);
                }
            }
        }
        return planes;
    }

    /**
     * Whether a corner lies on one of the cell's planes.
     *
     * @param corners Corner positions.
     * @param at Where the corner starts.
     * @return True if it does.
     */
    private boolean onCellPlane(float @NonNull [] corners, int at) {
        for (int axis = 0; axis < AXES; ++axis) {
            final float value = corners[at + axis];
            if (value == (float) cellMin[axis] || value == (float) cellMax[axis]) {
                return true;
            }
        }
        return false;
    }

    /**
     * Which group uses each corner this level: the group's index, or -1 for corners more than one
     * group uses, which are locked.
     *
     * @param groups The groups.
     * @return The owner of each corner.
     */
    Map<Grouping.Corner, Integer> owners(int @NonNull [][] groups) {
        Map<Grouping.Corner, Integer> owners = new HashMap<>();
        for (int g = 0; g < groups.length; ++g) {
            for (int id : groups[g]) {
                final float[] corners = dag.clusters().get(id).corners();
                for (int i = 0; i < corners.length; i += AXES) {
                    owners.merge(Grouping.Corner.of(corners, i), g, (a, b) -> a.equals(b) ? a : -1);
                }
            }
        }
        return owners;
    }

    /**
     * The groups using each corner more than one group uses.
     *
     * @param groups The groups.
     * @return Each such corner's groups, sorted.
     */
    Map<Grouping.Corner, int[]> sharers(int @NonNull [][] groups) {
        final Map<Grouping.Corner, int[]> out = new HashMap<>();
        for (int g = 0; g < groups.length; ++g) {
            final int group = g;
            for (int id : groups[g]) {
                final float[] corners = dag.clusters().get(id).corners();
                for (int i = 0; i < corners.length; i += AXES) {
                    out.merge(
                            Grouping.Corner.of(corners, i),
                            new int[] {group},
                            (a, b) -> {
                                if (Arrays.binarySearch(a, group) >= 0) {
                                    return a;
                                }
                                final int[] both = Arrays.copyOf(a, a.length + 1);
                                both[a.length] = group;
                                Arrays.sort(both);
                                return both;
                            });
                }
            }
        }
        out.values().removeIf(groupsThere -> groupsThere.length < 2);
        return out;
    }

    /**
     * A level's edges, each once per triangle using it, in the direction that triangle runs.
     *
     * @param active The level's clusters.
     * @param tags Receives each edge's cluster's index in {@code active}.
     * @param open Receives whether each is open, used by one triangle.
     * @param triangles Receives each edge's triangle, numbered through all of {@code active}'s
     *     triangles in order.
     * @return The edges, x, y, z of the start then the end.
     */
    private List<float[]> edges(
            int @NonNull [] active,
            @NonNull IntArrayList tags,
            @NonNull List<Boolean> open,
            @NonNull IntArrayList triangles) {
        // How many triangles use each edge
        int edgeCount = 0;
        for (int id : active) {
            edgeCount += dag.clusters().get(id).corners().length / AXES;
        }
        final Grouping.EdgeTable uses = Grouping.EdgeTable.take(edgeCount);
        for (int id : active) {
            final float[] corners = dag.clusters().get(id).corners();
            for (int t = 0; t < corners.length; t += TRIANGLE_VALUES) {
                for (int corner = 0; corner < AXES; ++corner) {
                    uses.count(corners, t + corner * AXES, t + ((corner + 1) % AXES) * AXES);
                }
            }
        }
        final List<float[]> out = new ArrayList<>(edgeCount);
        int triangle = 0;
        for (int i = 0; i < active.length; ++i) {
            final float[] corners = dag.clusters().get(active[i]).corners();
            for (int t = 0; t < corners.length; t += TRIANGLE_VALUES, ++triangle) {
                for (int corner = 0; corner < AXES; ++corner) {
                    final int p = t + corner * AXES;
                    final int q = t + ((corner + 1) % AXES) * AXES;
                    out.add(
                            new float[] {
                                corners[p],
                                corners[p + 1],
                                corners[p + 2],
                                corners[q],
                                corners[q + 1],
                                corners[q + 2]
                            });
                    tags.addInt(i);
                    open.add(uses.get(corners, p, q) == 1);
                    triangles.addInt(triangle);
                }
            }
        }
        Grouping.EdgeTable.give(uses);
        return out;
    }

    /**
     * A level's clusters in group order and their edges, which the locking steps share.
     *
     * @param active The clusters, group by group.
     * @param groupOf Each one's group.
     * @param edges Their edges, each once per triangle using it, see {@link #edges}.
     * @param tags Each edge's cluster's index in {@code active}.
     * @param open Whether each edge is open.
     * @param triangles Each edge's triangle, numbered through all of {@code active}'s triangles.
     */
    record GroupedEdges(
            int @NonNull [] active,
            int @NonNull [] groupOf,
            @NonNull List<float[]> edges,
            @NonNull IntArrayList tags,
            @NonNull List<Boolean> open,
            @NonNull IntArrayList triangles) {}

    /**
     * Put a level's clusters in group order and find their edges, once for every locking step.
     *
     * @param groups The groups.
     * @return The clusters and edges.
     */
    GroupedEdges groupedEdges(int @NonNull [][] groups) {
        int total = 0;
        for (int[] group : groups) {
            total += group.length;
        }
        final int[] active = new int[total];
        final int[] groupOf = new int[total];
        int at = 0;
        for (int g = 0; g < groups.length; ++g) {
            for (int id : groups[g]) {
                active[at] = id;
                groupOf[at++] = g;
            }
        }
        final IntArrayList tags = new IntArrayList();
        final List<Boolean> open = new ArrayList<>();
        final IntArrayList triangles = new IntArrayList();
        final List<float[]> edges = edges(active, tags, open, triangles);
        return new GroupedEdges(active, groupOf, edges, tags, open, triangles);
    }

    /**
     * Lock where groups meet without sharing corners: both ends of every edge that shares a stretch
     * of its line with another group's edge. Both groups then keep every point where either's edges
     * end along the line, so neither moves its side off it, nor drops a corner the other's edges
     * still meet. Edges the groups share exactly are locked already, by their corners.
     *
     * @param owners Which group uses each corner; the corners found become -1.
     * @param grouped The level's clusters and edges.
     * @param pool The workers.
     * @return Where groups meet.
     */
    Meetings lockTJunctions(
            @NonNull Map<Grouping.Corner, Integer> owners,
            @NonNull GroupedEdges grouped,
            @NonNull ExecutorService pool) {
        final int[] groupOf = grouped.groupOf();
        final IntArrayList tags = grouped.tags();
        final List<float[]> edges = grouped.edges();
        final TJunctions index = new TJunctions(edges.size());
        // Each edge placed once, for filing and for the search, a run of them on each worker
        final TJunctions.Placed[] placed = new TJunctions.Placed[edges.size()];
        final int runs = Math.max(1, Math.min(edges.size(), threads * RUNS_PER_THREAD));
        final List<Future<?>> placing = new ArrayList<>(runs);
        for (int run = 0; run < runs; ++run) {
            final int from = (int) ((long) edges.size() * run / runs);
            final int to = (int) ((long) edges.size() * (run + 1) / runs);
            placing.add(
                    pool.submit(
                            () -> {
                                for (int i = from; i < to; ++i) {
                                    placed[i] = TJunctions.place(edges.get(i));
                                }
                            }));
        }
        for (Future<?> future : placing) {
            try {
                future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                DagBuilder.cancelAll(placing);
                return new Meetings(Set.of(), index);
            } catch (ExecutionException e) {
                DagBuilder.cancelAll(placing);
                throw new IllegalStateException("Placing edges failed", e.getCause());
            }
        }
        for (int i = 0; i < edges.size(); ++i) {
            index.add(placed[i], groupOf[tags.getInt(i)], -1, -1);
        }
        final Set<Grouping.Edge> meetings = new HashSet<>();
        for (int i = 0; i < edges.size(); ++i) {
            final float[] edge = edges.get(i);
            if (index.overlapsOther(placed[i], groupOf[tags.getInt(i)])) {
                final Grouping.Corner a = Grouping.Corner.of(edge, 0);
                final Grouping.Corner b = Grouping.Corner.of(edge, AXES);
                owners.put(a, -1);
                owners.put(b, -1);
                meetings.add(Grouping.Edge.of(a, b));
            }
        }
        // Sorted here, as the groups read it from many threads at once
        return new Meetings(meetings, index.ready());
    }

    /**
     * Where a level's groups meet.
     *
     * @param edges The edges that share a stretch of their line with another group's, those shared
     *     exactly too.
     * @param lines Every edge, filed by its line and tagged with its group's index, to find whether
     *     a segment runs along another group's edge. Read only once made, from any thread.
     */
    record Meetings(@NonNull Set<Grouping.Edge> edges, @NonNull TJunctions lines) {}

    /**
     * Lock where a group's open edge ends against the inside of another group's face, as a slab's
     * side does against a wall: the face's corners, so the face stays where the edge meets it, and
     * the edge's ends, so the edge stays on the face. Where the edge runs along one of the face's
     * edges instead, {@link #lockTJunctions} keeps it. The face's corners stay locked at later
     * levels as well, see {@link #lockHeldContacts}: the resting edge's group may still be drawn
     * after the edge is simplified away.
     *
     * <p>The open edges are searched on the workers, a run of them each, and what they find is
     * locked in edge order, so the result doesn't depend on how they were split.
     *
     * @param owners Which group uses each corner; the corners found become -1.
     * @param grouped The level's clusters and edges.
     * @param pool The workers.
     * @return Each face corner found, with the groups of the edges resting on it.
     */
    Map<Grouping.Corner, Set<Integer>> lockFaceContacts(
            @NonNull Map<Grouping.Corner, Integer> owners,
            @NonNull GroupedEdges grouped,
            @NonNull ExecutorService pool) {
        final Map<Grouping.Corner, Set<Integer>> faces = new HashMap<>();
        final int[] active = grouped.active();
        final int[] groupOf = grouped.groupOf();
        // Every triangle of the level, with its cluster's index in active
        int corners = 0;
        for (int id : active) {
            corners += dag.clusters().get(id).corners().length;
        }
        final float[] all = new float[corners];
        final int[] clusterOf = new int[corners / TRIANGLE_VALUES];
        int at = 0;
        for (int i = 0; i < active.length; ++i) {
            final float[] own = dag.clusters().get(active[i]).corners();
            System.arraycopy(own, 0, all, at, own.length);
            Arrays.fill(clusterOf, at / TRIANGLE_VALUES, (at + own.length) / TRIANGLE_VALUES, i);
            at += own.length;
        }
        final TriangleBvh tree = new TriangleBvh(all);
        final IntArrayList tags = grouped.tags();
        final List<Boolean> open = grouped.open();
        final IntArrayList triangles = grouped.triangles();
        final List<float[]> edges = grouped.edges();
        final int runs = Math.max(1, Math.min(edges.size(), threads * RUNS_PER_THREAD));
        final List<Future<List<Contact>>> futures = new ArrayList<>(runs);
        for (int run = 0; run < runs; ++run) {
            final int from = (int) ((long) edges.size() * run / runs);
            final int to = (int) ((long) edges.size() * (run + 1) / runs);
            futures.add(
                    pool.submit(
                            () ->
                                    faceContacts(
                                            from, to, edges, open, tags, triangles, tree, all,
                                            clusterOf, groupOf)));
        }
        for (Future<List<Contact>> future : futures) {
            final List<Contact> found;
            try {
                found = future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                DagBuilder.cancelAll(futures);
                return faces;
            } catch (ExecutionException e) {
                DagBuilder.cancelAll(futures);
                throw new IllegalStateException("Finding face contacts failed", e.getCause());
            }
            for (Contact contact : found) {
                owners.put(contact.corner(), -1);
                if (contact.restingGroup() >= 0) {
                    faces.computeIfAbsent(contact.corner(), k -> new HashSet<>())
                            .add(contact.restingGroup());
                }
            }
        }
        return faces;
    }

    /**
     * A corner a face contact locks.
     *
     * @param corner The corner.
     * @param restingGroup For a corner of the face, the group of the edge resting on it; -1 for the
     *     edge's own ends.
     */
    private record Contact(Grouping.@NonNull Corner corner, int restingGroup) {}

    /**
     * What a group that simplified a resting edge away is drawn by: its error and sphere, or for
     * several such groups, the largest error and a sphere around all of theirs.
     *
     * @param error The error.
     * @param bound The sphere, x, y, z, radius.
     */
    private record Resting(double error, double @NonNull [] bound) {
        /**
         * This and another together.
         *
         * @param other The other.
         * @return The largest error and a sphere around both.
         */
        Resting with(@NonNull Resting other) {
            return new Resting(
                    Math.max(error, other.error), Clusters.enclose(List.of(bound, other.bound)));
        }

        /**
         * Whether a sphere holds this one's.
         *
         * @param other The sphere, x, y, z, radius.
         * @return True if so.
         */
        boolean heldBy(double @NonNull [] other) {
            double sum = 0;
            for (int axis = 0; axis < AXES; ++axis) {
                final double d = bound[axis] - other[axis];
                sum += d * d;
            }
            return Math.sqrt(sum) + bound[AXES] <= other[AXES];
        }
    }

    /**
     * Lock the faces' corners that earlier levels' contacts hold, in groups with less error than
     * the group that simplified the resting edge away, and let the rest go. A group projects to its
     * error from its sphere, so one with no less error and a sphere around the resting group's
     * gives way no sooner from anywhere: a group let go has its sphere grown to hold the resting
     * group's where it doesn't already.
     *
     * @param owners Which group uses each corner; the corners held become -1.
     * @param groups This level's groups.
     * @return For each group, the spheres its own must hold too.
     */
    List<List<double[]>> lockHeldContacts(
            @NonNull Map<Grouping.Corner, Integer> owners, int @NonNull [][] groups) {
        final List<List<double[]>> hold = new ArrayList<>(groups.length);
        for (int g = 0; g < groups.length; ++g) {
            hold.add(new ArrayList<>());
        }
        if (heldContacts.isEmpty()) {
            return hold;
        }
        // A group's error is at least its children's, and its sphere holds theirs
        final double[] childErrors = new double[groups.length];
        final double[][] childBounds = new double[groups.length][];
        for (int g = 0; g < groups.length; ++g) {
            final List<double[]> spheres = new ArrayList<>(groups[g].length);
            for (int id : groups[g]) {
                childErrors[g] = Math.max(childErrors[g], dag.clusters().get(id).error());
                spheres.add(dag.clusters().get(id).bound());
            }
            childBounds[g] = Clusters.enclose(spheres);
        }
        final Iterator<Map.Entry<Grouping.Corner, Resting>> it = heldContacts.entrySet().iterator();
        while (it.hasNext()) {
            final Map.Entry<Grouping.Corner, Resting> held = it.next();
            final Integer owner = owners.get(held.getKey());
            if (owner == null) {
                // The face is gone
                it.remove();
            } else if (owner >= 0) {
                final Resting resting = held.getValue();
                if (childErrors[owner] < resting.error()) {
                    owners.put(held.getKey(), -1);
                } else {
                    if (!resting.heldBy(childBounds[owner])) {
                        hold.get(owner).add(resting.bound());
                    }
                    it.remove();
                }
            }
        }
        return hold;
    }

    /**
     * Find where a run of open edges ends against the inside of another group's face, see {@link
     * #lockFaceContacts}. On a worker.
     *
     * @param from The first edge.
     * @param to Past the last edge.
     * @param edges Every edge of the level.
     * @param open Whether each is open.
     * @param tags Each one's cluster's index in the active clusters.
     * @param triangles Each one's own triangle, which its search skips.
     * @param tree Every triangle of the level.
     * @param all Their corners.
     * @param clusterOf Each triangle's cluster's index in the active clusters.
     * @param groupOf Each active cluster's group.
     * @return The corners to lock, in edge order.
     */
    private static List<Contact> faceContacts(
            int from,
            int to,
            @NonNull List<float[]> edges,
            @NonNull List<Boolean> open,
            @NonNull IntArrayList tags,
            @NonNull IntArrayList triangles,
            @NonNull TriangleBvh tree,
            float @NonNull [] all,
            int @NonNull [] clusterOf,
            int @NonNull [] groupOf) {
        final List<Contact> found = new ArrayList<>();
        final TriangleBvh.Scratch scratch = new TriangleBvh.Scratch();
        final double touch = TJunctions.TOUCH * TJunctions.TOUCH;
        final double[] point = new double[AXES];
        for (int i = from; i < to; ++i) {
            if (!open.get(i)) {
                continue;
            }
            final float[] edge = edges.get(i);
            final double[] a = start(edge);
            final double[] b = end(edge);
            final int mine = tags.getInt(i);
            final int samples = TJunctions.samples(a, b);
            boolean contact = false;
            for (int k = 0; k < samples; ++k) {
                TJunctions.sample(a, b, k, samples, point);
                if (tree.nearest(point, touch, touch, triangles.getInt(i), scratch) >= touch) {
                    continue;
                }
                final int other = clusterOf[scratch.triangle];
                if (groupOf[other] == groupOf[mine]
                        || onTriangleEdge(all, scratch.triangle, point)) {
                    continue;
                }
                contact = true;
                for (int corner = 0; corner < AXES; ++corner) {
                    found.add(
                            new Contact(
                                    Grouping.Corner.of(
                                            all,
                                            scratch.triangle * TRIANGLE_VALUES + corner * AXES),
                                    groupOf[mine]));
                }
            }
            if (contact) {
                found.add(new Contact(Grouping.Corner.of(edge, 0), -1));
                found.add(new Contact(Grouping.Corner.of(edge, AXES), -1));
            }
        }
        return found;
    }

    /**
     * Whether a point is on one of a triangle's edges.
     *
     * @param corners Every triangle's corners.
     * @param triangle The triangle.
     * @param point The point.
     * @return True if it is within touching distance of one.
     */
    private static boolean onTriangleEdge(
            float @NonNull [] corners, int triangle, double @NonNull [] point) {
        final int base = triangle * TRIANGLE_VALUES;
        for (int corner = 0; corner < AXES; ++corner) {
            final int p = base + corner * AXES;
            final int q = base + ((corner + 1) % AXES) * AXES;
            final double[] from = {corners[p], corners[p + 1], corners[p + 2]};
            final double[] to = {corners[q], corners[q + 1], corners[q + 2]};
            if (Geometry.segmentDistanceSquared(from, to, point, point)
                    < TJunctions.TOUCH * TJunctions.TOUCH) {
                return true;
            }
        }
        return false;
    }

    /**
     * An open edge's start.
     *
     * @param edge The edge, start then end.
     * @return x, y, z.
     */
    private static double[] start(float @NonNull [] edge) {
        return new double[] {edge[0], edge[1], edge[2]};
    }

    /**
     * An open edge's end.
     *
     * @param edge The edge, start then end.
     * @return x, y, z.
     */
    private static double[] end(float @NonNull [] edge) {
        return new double[] {edge[AXES], edge[AXES + 1], edge[AXES + 2]};
    }

    /**
     * A level's open edges: those only one of its triangles uses, optionally less those that edges
     * running the other way cover, which are where parts meet at T-junctions rather than the edge
     * of the input. Ears along a border can be anywhere an edge is open, so guarding them takes
     * every open edge.
     *
     * @param active The level's clusters.
     * @param seamless Whether to leave out edges where parts meet at T-junctions.
     * @return The edges.
     */
    List<Grouping.Edge> rim(int @NonNull [] active, boolean seamless) {
        List<Grouping.Edge> out = new ArrayList<>();
        final List<Boolean> open = new ArrayList<>();
        final List<float[]> edges = edges(active, new IntArrayList(), open, new IntArrayList());
        // Only a seamless rim needs to know which open edges others cover
        final TJunctions index = seamless ? new TJunctions(edges.size()) : null;
        if (seamless) {
            for (float[] edge : edges) {
                index.add(edge, 0, -1, -1);
            }
        }
        for (int i = 0; i < edges.size(); ++i) {
            final float[] edge = edges.get(i);
            if (open.get(i) && !(seamless && index.covered(edge))) {
                out.add(
                        Grouping.Edge.of(
                                Grouping.Corner.of(edge, 0), Grouping.Corner.of(edge, AXES)));
            }
        }
        return out;
    }

    /**
     * Lock the rim vertices next to corners that groups share. A rim vertex beside a shared corner
     * can be the tip of an ear, the only triangle on its group's side of a border edge the groups
     * share; collapsing the tip would take that triangle and leave the other group's edge facing
     * nothing. Keeping these vertices also stops a rim from collapsing onto the shared corners,
     * while the rest of it still simplifies.
     *
     * @param owners Which group uses each corner, -1 for shared; rim corners to lock become -1.
     * @param rim This level's open edges.
     */
    static void lockRimNearBorders(
            @NonNull Map<Grouping.Corner, Integer> owners, @NonNull List<Grouping.Edge> rim) {
        List<Grouping.Corner> lock = new ArrayList<>();
        for (Grouping.Edge edge : rim) {
            final boolean aShared = owners.getOrDefault(edge.a(), -1) < 0;
            final boolean bShared = owners.getOrDefault(edge.b(), -1) < 0;
            if (aShared && !bShared) {
                lock.add(edge.b());
            } else if (bShared && !aShared) {
                lock.add(edge.a());
            }
        }
        lock.forEach(corner -> owners.put(corner, -1));
    }

    /**
     * Lock the far end of every open edge of a group's merged mesh that has one end locked, the way
     * {@link #lockRimNearBorders} does for the level's rim. Welding T-junctions leaves open edges
     * the level never had, and an ear's tip on one of them, collapsed, would take the only triangle
     * on the group's side of a locked border edge with it.
     *
     * @param mesh The merged mesh, whose locks change.
     */
    static void lockEars(@NonNull LodMesh mesh) {
        final LongIntMap uses = KeptMaps.take(EAR_USES, mesh.getTriangleCount() * AXES);
        final IntArrayList counts = new IntArrayList();
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            for (int corner = 0; corner < AXES; ++corner) {
                final int v = mesh.corner(t, corner);
                final int w = mesh.corner(t, (corner + 1) % AXES);
                final long key = LodMesh.edgeKey(v, w);
                final int at = uses.putIfAbsent(key, counts.size());
                if (at == LongIntMap.MISSING) {
                    counts.addInt(1);
                } else {
                    counts.setInt(at, counts.getInt(at) + 1);
                }
            }
        }
        final IntArrayList lock = new IntArrayList();
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            for (int corner = 0; corner < AXES; ++corner) {
                final int v = mesh.corner(t, corner);
                final int w = mesh.corner(t, (corner + 1) % AXES);
                if (counts.getInt(uses.get(LodMesh.edgeKey(v, w))) != 1
                        || mesh.isLocked(v) == mesh.isLocked(w)) {
                    continue;
                }
                lock.addInt(mesh.isLocked(v) ? w : v);
            }
        }
        for (int i = 0; i < lock.size(); ++i) {
            mesh.setLocked(lock.getInt(i), true);
        }
    }

    /**
     * The edges a group must not create: open edges of other groups between two corners it shares
     * with them. A hole or slit in the input can have its sides in two groups, one with the edge
     * a–b and the other with the path a–w–b. If the second closed it with its own a–b, a cut
     * drawing its coarser level next to the first group would leave a–w–b uncovered.
     *
     * @param builder The builder of the group's merged mesh, to find corners by position.
     * @param merged The merged mesh.
     * @param rim The level's open edges.
     * @return The edges, as packed vertex pairs of the merged mesh.
     */
    static long[] keepOpen(
            LodMesh.@NonNull Builder builder,
            @NonNull LodMesh merged,
            @NonNull List<Grouping.Edge> rim) {
        final LongIntMap own = KeptMaps.take(OWN_EDGES, merged.getTriangleCount() * AXES);
        for (int t = 0; t < merged.getTriangleCount(); ++t) {
            for (int corner = 0; corner < AXES; ++corner) {
                final int v = merged.corner(t, corner);
                final int w = merged.corner(t, (corner + 1) % AXES);
                own.putIfAbsent(LodMesh.edgeKey(v, w), 0);
            }
        }
        final IntArrayList out = new IntArrayList();
        for (Grouping.Edge edge : rim) {
            final int a = find(builder, edge.a());
            final int b = find(builder, edge.b());
            if (a >= 0 && b >= 0) {
                final long key = LodMesh.edgeKey(a, b);
                if (own.get(key) == LongIntMap.MISSING) {
                    out.addInt(Math.min(a, b));
                    out.addInt(Math.max(a, b));
                }
            }
        }
        final long[] keys = new long[out.size() / 2];
        for (int i = 0; i < keys.length; ++i) {
            keys[i] = LongIntMap.pair(out.getInt(2 * i), out.getInt(2 * i + 1));
        }
        return keys;
    }

    /**
     * The merged mesh's edges where its group meets others.
     *
     * @param merged The merged mesh.
     * @param meetings The level's edges where groups meet.
     * @return The edges, as packed vertex pairs of the merged mesh, lower vertex first.
     */
    static long[] meetingsIn(@NonNull LodMesh merged, @NonNull Set<Grouping.Edge> meetings) {
        final LongIntMap out = KeptMaps.take(MEETING_EDGES, merged.getTriangleCount() * AXES);
        final IntArrayList pairs = new IntArrayList();
        for (int t = 0; t < merged.getTriangleCount(); ++t) {
            for (int corner = 0; corner < AXES; ++corner) {
                final int v = merged.corner(t, corner);
                final int w = merged.corner(t, (corner + 1) % AXES);
                final long key = LodMesh.edgeKey(v, w);
                if (out.get(key) == LongIntMap.MISSING
                        && meetings.contains(
                                Grouping.Edge.of(cornerOf(merged, v), cornerOf(merged, w)))) {
                    out.putIfAbsent(key, 0);
                    pairs.addInt(Math.min(v, w));
                    pairs.addInt(Math.max(v, w));
                }
            }
        }
        final long[] keys = new long[pairs.size() / 2];
        for (int i = 0; i < keys.length; ++i) {
            keys[i] = LongIntMap.pair(pairs.getInt(2 * i), pairs.getInt(2 * i + 1));
        }
        return keys;
    }

    /**
     * The other groups sharing each merged mesh vertex's corner.
     *
     * @param merged The merged mesh.
     * @param index The group's index in its level.
     * @param sharers The groups using each corner more than one uses.
     * @return For each vertex, the other groups, sorted.
     */
    static int[][] sharersOf(
            @NonNull LodMesh merged, int index, @NonNull Map<Grouping.Corner, int[]> sharers) {
        final int[][] out = new int[merged.getVertexCount()][];
        for (int v = 0; v < out.length; ++v) {
            final int[] there = sharers.get(cornerOf(merged, v));
            if (there == null) {
                out[v] = new int[0];
                continue;
            }
            final IntArrayList others = new IntArrayList(there.length);
            for (int group : there) {
                if (group != index) {
                    others.addInt(group);
                }
            }
            out[v] = others.toIntArray();
        }
        return out;
    }

    /**
     * A merged mesh vertex's corner.
     *
     * @param merged The merged mesh.
     * @param v The vertex.
     * @return Its corner.
     */
    private static Grouping.Corner cornerOf(@NonNull LodMesh merged, int v) {
        return new Grouping.Corner(
                Float.floatToIntBits(merged.position(v, 0) + 0f),
                Float.floatToIntBits(merged.position(v, 1) + 0f),
                Float.floatToIntBits(merged.position(v, 2) + 0f));
    }

    /**
     * The merged mesh's vertex at a corner.
     *
     * @param builder The builder.
     * @param corner The corner.
     * @return The vertex, or -1 if the group has none there.
     */
    private static int find(LodMesh.@NonNull Builder builder, Grouping.@NonNull Corner corner) {
        return builder.find(
                Float.intBitsToFloat(corner.x()),
                Float.intBitsToFloat(corner.y()),
                Float.intBitsToFloat(corner.z()));
    }

    /** Each thread's map for lockEars. */
    private static final ThreadLocal<LongIntMap> EAR_USES = KeptMaps.perThread();

    /** Each thread's map for meetingsIn. */
    private static final ThreadLocal<LongIntMap> MEETING_EDGES = KeptMaps.perThread();

    /** Each thread's map for keepOpen. */
    private static final ThreadLocal<LongIntMap> OWN_EDGES = KeptMaps.perThread();
}
