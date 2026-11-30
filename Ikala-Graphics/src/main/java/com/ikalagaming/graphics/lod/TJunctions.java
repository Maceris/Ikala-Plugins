package com.ikalagaming.graphics.lod;

import com.ikalagaming.util.IntArrayList;
import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds where open edges meet along a line without sharing corners: T-junctions, as two meshes
 * leave when each merged its side of a shared border its own way. Open edges are filed by the line
 * they lie on, so an edge can be tested against the others on its line. Where a surface meets
 * itself, its two sides run along the line in opposite directions, so an open edge is closed where
 * open edges running the other way cover it, and open where nothing does.
 */
public final class TJunctions {

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Vertices in a triangle. */
    private static final int CORNERS = 3;

    /** Where a piece being welded keeps whether each edge is still its triangle's own. */
    private static final int OWN = CORNERS + 1;

    /** The step directions are rounded to when filing lines. */
    private static final double DIRECTION_STEP = 1e-5;

    /** The step a line's nearest point to the origin is rounded to when filing lines, in units. */
    private static final double POINT_STEP = 1e-3;

    /** How far along a line two points may be apart and still be the same, in units. */
    static final double ALONG_SLACK = 1e-4;

    /** How near a triangle must be to an edge to touch it, in units. */
    static final double TOUCH = 1e-3;

    /** How far apart an edge is sampled when finding what touches it, in units. */
    private static final double SAMPLE_SPACING = 0.25;

    /** Samples along an edge at most. */
    private static final int MAX_SAMPLES = 16;

    /**
     * How many points to sample an edge at when finding what touches it.
     *
     * @param from Its start, x, y, z.
     * @param to Its end.
     * @return The count, at least 1.
     */
    static int samples(double @NonNull [] from, double @NonNull [] to) {
        final double length = Math.sqrt(Geometry.distanceSquared(from, to));
        return Math.clamp((long) Math.ceil(length / SAMPLE_SPACING), 1, MAX_SAMPLES);
    }

    /**
     * One of the points an edge is sampled at, spread evenly with none at the ends.
     *
     * @param from Its start, x, y, z.
     * @param to Its end.
     * @param k Which sample.
     * @param samples How many there are.
     * @param out Receives the point.
     */
    static void sample(
            double @NonNull [] from,
            double @NonNull [] to,
            int k,
            int samples,
            double @NonNull [] out) {
        final double t = (k + 0.5) / samples;
        for (int axis = 0; axis < AXES; ++axis) {
            out[axis] = from[axis] + t * (to[axis] - from[axis]);
        }
    }

    /**
     * A line, by its rounded direction, pointing to the positive side of its largest axis, and its
     * rounded point nearest the origin.
     *
     * @param dx The direction's x, in steps.
     * @param dy Its y.
     * @param dz Its z.
     * @param px The nearest point's x, in steps.
     * @param py Its y.
     * @param pz Its z.
     */
    record Line(long dx, long dy, long dz, long px, long py, long pz) {
        @Override
        public int hashCode() {
            return hash(dx, dy, dz, px, py, pz);
        }
    }

    /**
     * A line's hash, the same for a {@link Line} and a {@link Probe} on it.
     *
     * @param dx The direction's x, in steps.
     * @param dy Its y.
     * @param dz Its z.
     * @param px The nearest point's x, in steps.
     * @param py Its y.
     * @param pz Its z.
     * @return The hash.
     */
    private static int hash(long dx, long dy, long dz, long px, long py, long pz) {
        // The steps are small and alike, so mix them well rather than sum them
        long h = dx * 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 29) ^ dy) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 31) ^ dz) * 0x94D049BB133111EBL;
        h = (h ^ (h >>> 29) ^ px) * 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 31) ^ py) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 29) ^ pz) * 0x94D049BB133111EBL;
        return (int) (h ^ (h >>> 32));
    }

    /**
     * Where an edge lies, worked out into a reused object to look its line up with: equal to the
     * {@link Line} it lies on, with the same hash, so the map of filed lines finds it. Simplifiers
     * ask whether edges are covered for every collapse they consider, and a {@link Placed} and
     * {@link Line} for each were a large share of what building level of detail allocated. One per
     * thread, since cells are built on many at once.
     */
    private static final class Probe {
        /** The line's direction and nearest point, in steps, as in {@link Line}. */
        long dx;

        /** Its direction's y. */
        long dy;

        /** Its direction's z. */
        long dz;

        /** Its nearest point's x. */
        long px;

        /** Its nearest point's y. */
        long py;

        /** Its nearest point's z. */
        long pz;

        /** Where the edge starts along the line. */
        double from;

        /** Where it ends, past the start. */
        double to;

        /** Whether it runs along the line's direction. */
        boolean forward;

        @Override
        public boolean equals(Object other) {
            return other instanceof Line line
                    && line.dx() == dx
                    && line.dy() == dy
                    && line.dz() == dz
                    && line.px() == px
                    && line.py() == py
                    && line.pz() == pz;
        }

        @Override
        public int hashCode() {
            return hash(dx, dy, dz, px, py, pz);
        }

        /**
         * The line as a key to keep.
         *
         * @return The line.
         */
        Line line() {
            return new Line(dx, dy, dz, px, py, pz);
        }
    }

    /** Each thread's probe. */
    private static final ThreadLocal<Probe> PROBES = ThreadLocal.withInitial(Probe::new);

    /**
     * Each thread's probe for {@link #place(double[], double[])}, apart from {@link #PROBES} so
     * placing never overwrites a probe in use.
     */
    private static final ThreadLocal<Probe> PLACE_PROBES = ThreadLocal.withInitial(Probe::new);

    /**
     * An edge on a line.
     *
     * @param from Where it starts along the line.
     * @param to Where it ends, past the start.
     * @param forward Whether it runs along the line's direction.
     * @param tag Who it belongs to.
     * @param first The vertex at its start.
     * @param last The vertex at its end.
     */
    private record Segment(double from, double to, boolean forward, int tag, int first, int last) {}

    /**
     * Where an edge lies.
     *
     * @param line Its line.
     * @param from Where it starts along the line.
     * @param to Where it ends, past the start.
     * @param forward Whether it runs along the line's direction.
     */
    record Placed(Line line, double from, double to, boolean forward) {}

    /** The edges on one line, and once asked for, them sorted. */
    private static final class Filed {
        /** The segments, in the order filed. */
        final List<Segment> segments = new ArrayList<>();

        /** The segments sorted by start, or null until asked for since the last was filed. */
        Sorted sorted;
    }

    /** The edges filed by line. */
    private final Map<Line, Filed> lines = new HashMap<>();

    /**
     * A line's segments sorted by where they start, with the longest one's length, for finding
     * overlaps without walking every segment on a long line. Made when first asked for.
     *
     * @param from Each segment's start, in order.
     * @param segments The segments in the same order.
     * @param longest The longest segment's length.
     */
    private record Sorted(double @NonNull [] from, @NonNull Segment[] segments, double longest) {}

    /**
     * Where an edge between two points lies.
     *
     * @param a One end, x, y, z.
     * @param b The other.
     * @return Where it lies, or null if it has no length.
     */
    static Placed place(double @NonNull [] a, double @NonNull [] b) {
        final Probe probe = PLACE_PROBES.get();
        if (!place(a[0], a[1], a[2], b[0], b[1], b[2], probe)) {
            return null;
        }
        return new Placed(probe.line(), probe.from, probe.to, probe.forward);
    }

    /**
     * Where an edge lies, from its ends as floats, without copying them out.
     *
     * @param edge The edge, start x, y, z then end x, y, z.
     * @return Where it lies, or null if it has no length.
     */
    static Placed place(float @NonNull [] edge) {
        final Probe probe = PLACE_PROBES.get();
        if (!place(edge[0], edge[1], edge[2], edge[3], edge[4], edge[5], probe)) {
            return null;
        }
        return new Placed(probe.line(), probe.from, probe.to, probe.forward);
    }

    /**
     * Where an edge between two points lies, into a probe.
     *
     * @param a One end, x, y, z.
     * @param b The other.
     * @param out Receives the line and where the edge lies on it.
     * @return False if it has no length, and nothing was written.
     */
    private static boolean place(double @NonNull [] a, double @NonNull [] b, @NonNull Probe out) {
        return place(a[0], a[1], a[2], b[0], b[1], b[2], out);
    }

    /**
     * Where an edge between two points lies, into a probe, from the points' coordinates.
     *
     * @param ax One end's x.
     * @param ay Its y.
     * @param az Its z.
     * @param bx The other end's x.
     * @param by Its y.
     * @param bz Its z.
     * @param out Receives the line and where the edge lies on it.
     * @return False if it has no length, and nothing was written.
     */
    @SuppressWarnings("java:S107") // Six coordinates, so no arrays are made for them
    private static boolean place(
            double ax, double ay, double az, double bx, double by, double bz, @NonNull Probe out) {
        // In locals rather than arrays: edges are placed for every collapse a simplifier checks
        double dx = bx - ax;
        double dy = by - ay;
        double dz = bz - az;
        final double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length == 0) {
            return false;
        }
        final double largest =
                Math.abs(dx) >= Math.abs(dy) && Math.abs(dx) >= Math.abs(dz)
                        ? dx
                        : Math.abs(dy) >= Math.abs(dz) ? dy : dz;
        final boolean forward = largest > 0;
        final double scale = (forward ? 1 : -1) / length;
        dx *= scale;
        dy *= scale;
        dz *= scale;
        final double ta = ax * dx + ay * dy + az * dz;
        final double tb = bx * dx + by * dy + bz * dz;
        out.dx = Math.round(dx / DIRECTION_STEP);
        out.dy = Math.round(dy / DIRECTION_STEP);
        out.dz = Math.round(dz / DIRECTION_STEP);
        out.px = Math.round((ax - ta * dx) / POINT_STEP);
        out.py = Math.round((ay - ta * dy) / POINT_STEP);
        out.pz = Math.round((az - ta * dz) / POINT_STEP);
        out.from = Math.min(ta, tb);
        out.to = Math.max(ta, tb);
        out.forward = forward;
        return true;
    }

    /**
     * File an open edge.
     *
     * @param a Its start, x, y, z.
     * @param b Its end.
     * @param tag Who it belongs to.
     * @param first The vertex at a, or -1.
     * @param last The vertex at b, or -1.
     */
    public void add(double @NonNull [] a, double @NonNull [] b, int tag, int first, int last) {
        add(place(a, b), tag, first, last);
    }

    /**
     * File an open edge from its ends as floats.
     *
     * @param edge The edge, start x, y, z then end x, y, z.
     * @param tag Who it belongs to.
     * @param first The vertex at its start, or -1.
     * @param last The vertex at its end, or -1.
     */
    void add(float @NonNull [] edge, int tag, int first, int last) {
        add(place(edge), tag, first, last);
    }

    /**
     * File an open edge already placed.
     *
     * @param placed Where it lies, from {@link #place}, or null if it has no length.
     * @param tag Who it belongs to.
     * @param first The vertex at its start, or -1.
     * @param last The vertex at its end.
     */
    void add(Placed placed, int tag, int first, int last) {
        if (placed == null) {
            return;
        }
        // The segment's first vertex is the one at its low end
        final int low = placed.forward() ? first : last;
        final int high = placed.forward() ? last : first;
        final Filed filed = lines.computeIfAbsent(placed.line(), k -> new Filed());
        filed.sorted = null;
        filed.segments.add(
                new Segment(placed.from(), placed.to(), placed.forward(), tag, low, high));
    }

    /**
     * Whether open edges running the other way cover an edge from end to end, so the surface meets
     * itself all along it.
     *
     * @param a Its start, x, y, z.
     * @param b Its end.
     * @return True if it is covered.
     */
    public boolean covered(double @NonNull [] a, double @NonNull [] b) {
        return covered(place(a, b));
    }

    /**
     * Whether open edges running the other way cover an edge, as {@link #covered(double[],
     * double[])}, from its ends as floats.
     *
     * @param edge The edge, start x, y, z then end x, y, z.
     * @return True if it is covered.
     */
    boolean covered(float @NonNull [] edge) {
        return covered(place(edge));
    }

    /**
     * Whether open edges running the other way cover a placed edge from end to end.
     *
     * @param placed Where it lies, or null if it has no length.
     * @return True if it is covered.
     */
    private boolean covered(Placed placed) {
        if (placed == null) {
            return true;
        }
        final List<Segment> on = segmentsOn(placed.line());
        if (on == null) {
            return false;
        }
        final List<Segment> others = new ArrayList<>();
        for (Segment segment : on) {
            if (segment.forward() != placed.forward()) {
                others.add(segment);
            }
        }
        others.sort((p, q) -> Double.compare(p.from(), q.from()));
        double reached = placed.from();
        for (Segment segment : others) {
            if (segment.from() > reached + ALONG_SLACK) {
                break;
            }
            reached = Math.max(reached, segment.to());
            if (reached >= placed.to() - ALONG_SLACK) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether edges with other tags cover an edge from end to end, running either way.
     *
     * @param a Its start, x, y, z.
     * @param b Its end.
     * @param tag The tag to look past.
     * @return True if it is covered.
     */
    public boolean coveredByOthers(double @NonNull [] a, double @NonNull [] b, int tag) {
        final Probe placed = PROBES.get();
        if (!place(a, b, placed)) {
            return false;
        }
        final Sorted on = sortedOn(placed);
        if (on == null) {
            return false;
        }
        final double end = placed.to;
        double reached = placed.from;
        for (Segment segment : on.segments()) {
            if (segment.tag() == tag || segment.to() <= reached + ALONG_SLACK) {
                continue;
            }
            if (segment.from() > reached + ALONG_SLACK) {
                break;
            }
            reached = segment.to();
            if (reached >= end - ALONG_SLACK) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether an edge shares a stretch of its line with an edge with another tag: they overlap by
     * more than a point.
     *
     * @param a The edge's start, x, y, z.
     * @param b Its end.
     * @param tag The tag to look past.
     * @return True if another's edge overlaps it.
     */
    public boolean overlapsOther(double @NonNull [] a, double @NonNull [] b, int tag) {
        return overlapsOther(place(a, b), tag);
    }

    /**
     * Whether an edge already placed shares a stretch of its line with an edge with another tag.
     * Only segments starting from the longest one's length before it can reach it, so the search
     * starts there in the line's sorted segments.
     *
     * @param placed Where it lies, from {@link #place}, or null if it has no length.
     * @param tag The tag to look past.
     * @return True if another's edge overlaps it.
     */
    boolean overlapsOther(Placed placed, int tag) {
        if (placed == null) {
            return false;
        }
        final Sorted on = sortedOn(placed.line());
        if (on == null) {
            return false;
        }
        final double end = placed.to() - ALONG_SLACK;
        final double start = placed.from() + ALONG_SLACK;
        // The first segment that could reach past the start
        int low = 0;
        int high = on.from().length;
        final double earliest = start - on.longest();
        while (low < high) {
            final int middle = (low + high) >>> 1;
            if (on.from()[middle] < earliest) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        for (int i = low; i < on.from().length && on.from()[i] < end; ++i) {
            final Segment segment = on.segments()[i];
            if (segment.tag() != tag && segment.to() > start) {
                return true;
            }
        }
        return false;
    }

    /**
     * A line's segments sorted by start, made the first time they are asked for.
     *
     * @param line The line, a {@link Line} or a {@link Probe} on one.
     * @return The segments, or null if the line has none.
     */
    private Sorted sortedOn(@NonNull Object line) {
        final Filed filed = lines.get(line);
        if (filed == null) {
            return null;
        }
        if (filed.sorted != null) {
            return filed.sorted;
        }
        final Segment[] segments = filed.segments.toArray(new Segment[0]);
        Arrays.sort(segments, (p, q) -> Double.compare(p.from(), q.from()));
        final double[] from = new double[segments.length];
        double longest = 0;
        for (int i = 0; i < segments.length; ++i) {
            from[i] = segments[i].from();
            longest = Math.max(longest, segments[i].to() - segments[i].from());
        }
        final Sorted made = new Sorted(from, segments, longest);
        filed.sorted = made;
        return made;
    }

    /**
     * The segments filed on a line.
     *
     * @param line The line.
     * @return Them in the order filed, or null if there are none.
     */
    private List<Segment> segmentsOn(@NonNull Line line) {
        final Filed filed = lines.get(line);
        return filed == null ? null : filed.segments;
    }

    /**
     * The vertices at the ends of filed edges that lie inside an edge, not at its ends, in order
     * from its start.
     *
     * @param a Its start, x, y, z.
     * @param b Its end.
     * @return The vertices, each once.
     */
    public int[] inside(double @NonNull [] a, double @NonNull [] b) {
        final Placed placed = place(a, b);
        if (placed == null) {
            return new int[0];
        }
        final List<Segment> on = segmentsOn(placed.line());
        if (on == null) {
            return new int[0];
        }
        // Each vertex once, at where it was last found, in two small arrays rather than a map of
        // boxed vertices: this runs for every open edge of a weld
        final int[] vertices = new int[2 * on.size()];
        final double[] along = new double[vertices.length];
        int count = 0;
        for (Segment segment : on) {
            if (segment.first() >= 0
                    && segment.from() > placed.from() + ALONG_SLACK
                    && segment.from() < placed.to() - ALONG_SLACK) {
                count = note(vertices, along, count, segment.first(), segment.from());
            }
            if (segment.last() >= 0
                    && segment.to() > placed.from() + ALONG_SLACK
                    && segment.to() < placed.to() - ALONG_SLACK) {
                count = note(vertices, along, count, segment.last(), segment.to());
            }
        }
        // Insertion sort by where along, then by vertex for a fixed order where two meet; there
        // are only a few
        for (int i = 1; i < count; ++i) {
            final int vertex = vertices[i];
            final double at = along[i];
            int j = i - 1;
            while (j >= 0 && (along[j] > at || (along[j] == at && vertices[j] > vertex))) {
                vertices[j + 1] = vertices[j];
                along[j + 1] = along[j];
                --j;
            }
            vertices[j + 1] = vertex;
            along[j + 1] = at;
        }
        final int[] out = new int[count];
        for (int i = 0; i < count; ++i) {
            out[i] = vertices[placed.forward() ? i : count - 1 - i];
        }
        return out;
    }

    /**
     * Note a vertex found inside an edge, or move it to where it was found again.
     *
     * @param vertices The vertices noted so far.
     * @param along Where along the line each was found.
     * @param count How many are noted.
     * @param vertex The vertex.
     * @param at Where along the line it was found.
     * @return How many are noted now.
     */
    private static int note(
            int @NonNull [] vertices, double @NonNull [] along, int count, int vertex, double at) {
        for (int i = 0; i < count; ++i) {
            if (vertices[i] == vertex) {
                along[i] = at;
                return count;
            }
        }
        vertices[count] = vertex;
        along[count] = at;
        return count + 1;
    }

    /**
     * Close a mesh's T-junctions: split every open edge at the open edges' vertices inside it, so
     * that where two parts met along a line without sharing corners they now share every corner on
     * it. Each split triangle becomes a fan from the corner across from the edge. No vertex is
     * added or moved. A vertex let into an edge between two locked vertices is locked too: that
     * edge is a border another part meets, and the vertex must stay on it.
     *
     * @param mesh The mesh.
     * @param from Receives, for each triangle of the result, which triangle of the mesh it came
     *     from.
     * @return The mesh with its T-junctions closed, or the mesh itself if it had none.
     */
    public static LodMesh weld(@NonNull LodMesh mesh, @NonNull IntArrayList from) {
        final int triangles = mesh.getTriangleCount();
        final LongIntMap uses = KeptMaps.take(WELD_USES, triangles * CORNERS);
        for (int t = 0; t < triangles; ++t) {
            for (int c = 0; c < CORNERS; ++c) {
                final long key = edgeKey(mesh.corner(t, c), mesh.corner(t, (c + 1) % CORNERS));
                final int count = uses.get(key);
                uses.put(key, count == LongIntMap.MISSING ? 1 : count + 1);
            }
        }
        final TJunctions index = new TJunctions();
        for (int t = 0; t < triangles; ++t) {
            for (int c = 0; c < CORNERS; ++c) {
                final int v = mesh.corner(t, c);
                final int w = mesh.corner(t, (c + 1) % CORNERS);
                if (uses.get(edgeKey(v, w)) == 1) {
                    index.add(position(mesh, v), position(mesh, w), 0, v, w);
                }
            }
        }
        // Split each triangle along one edge at a time. A piece is its corners, the triangle it
        // came from, then whether each of its edges is still one of the triangle's own, edge k
        // running from corner k: only those split, so each splits once and the work ends however
        // the lines are filed
        final List<int[]> out = new ArrayList<>();
        final IntArrayList outFrom = new IntArrayList();
        final ArrayDeque<int[]> work = new ArrayDeque<>();
        final boolean[] locked = Arrays.copyOf(mesh.locked, mesh.getVertexCount());
        boolean any = false;
        for (int t = 0; t < triangles; ++t) {
            work.add(
                    new int[] {
                        mesh.corner(t, 0), mesh.corner(t, 1), mesh.corner(t, 2), t, 1, 1, 1
                    });
            while (!work.isEmpty()) {
                final int[] piece = work.poll();
                boolean split = false;
                for (int c = 0; c < CORNERS && !split; ++c) {
                    if (piece[OWN + c] == 0) {
                        continue;
                    }
                    final int v = piece[c];
                    final int w = piece[(c + 1) % CORNERS];
                    final int across = piece[(c + 2) % CORNERS];
                    if (uses.get(edgeKey(v, w)) != 1) {
                        continue;
                    }
                    final int[] between =
                            Arrays.stream(index.inside(position(mesh, v), position(mesh, w)))
                                    .filter(m -> m != across)
                                    .toArray();
                    if (between.length == 0) {
                        continue;
                    }
                    split = true;
                    any = true;
                    if (mesh.locked[v] && mesh.locked[w]) {
                        for (int m : between) {
                            locked[m] = true;
                        }
                    }
                    // The first piece keeps the edge from across to v, the last the edge from w to
                    // across; every other edge of the pieces is new
                    final int toV = piece[OWN + (c + 2) % CORNERS];
                    final int fromW = piece[OWN + (c + 1) % CORNERS];
                    int previous = v;
                    for (int k = 0; k <= between.length; ++k) {
                        final int next = k < between.length ? between[k] : w;
                        work.add(
                                new int[] {
                                    previous,
                                    next,
                                    across,
                                    piece[CORNERS],
                                    0,
                                    k == between.length ? fromW : 0,
                                    k == 0 ? toV : 0
                                });
                        previous = next;
                    }
                }
                if (!split) {
                    out.add(piece);
                    outFrom.addInt(piece[CORNERS]);
                }
            }
        }
        from.clear();
        if (!any) {
            for (int t = 0; t < triangles; ++t) {
                from.addInt(t);
            }
            return mesh;
        }
        final int[] corners = new int[out.size() * CORNERS];
        final int[] materials = new int[out.size()];
        final float[] visibility = new float[out.size()];
        for (int i = 0; i < out.size(); ++i) {
            final int[] piece = out.get(i);
            System.arraycopy(piece, 0, corners, i * CORNERS, CORNERS);
            materials[i] = mesh.material(piece[CORNERS]);
            visibility[i] = mesh.visibility(piece[CORNERS]);
            from.addInt(outFrom.getInt(i));
        }
        return new LodMesh(
                mesh.getOrigin(),
                mesh.positions,
                mesh.getVertexCount(),
                corners,
                out.size(),
                materials,
                visibility,
                locked,
                null,
                mesh.getLeafError());
    }

    /**
     * An undirected edge's key.
     *
     * @param v One end.
     * @param w The other.
     * @return The key.
     */
    private static long edgeKey(int v, int w) {
        return LongIntMap.pair(Math.min(v, w), Math.max(v, w));
    }

    /**
     * A mesh vertex's position.
     *
     * @param mesh The mesh.
     * @param v The vertex.
     * @return x, y, z.
     */
    private static double[] position(@NonNull LodMesh mesh, int v) {
        return new double[] {mesh.position(v, 0), mesh.position(v, 1), mesh.position(v, 2)};
    }

    /** Each thread's map for weld. */
    private static final ThreadLocal<LongIntMap> WELD_USES = KeptMaps.perThread();
}
