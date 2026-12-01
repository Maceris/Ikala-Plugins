package com.ikalagaming.graphics.lod;

import com.ikalagaming.util.IntArrayList;
import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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
    record Line(long dx, long dy, long dz, long px, long py, long pz) {}

    /**
     * A line's hash, for the table of lines.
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
     * Where an edge lies, worked out into a reused object: simplifiers ask whether edges are
     * covered for every collapse they consider, and a {@link Placed} and {@link Line} for each were
     * a large share of what building level of detail allocated. One per thread, since cells are
     * built on many at once.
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

        /**
         * The line as a key to keep.
         *
         * @return The line.
         */
        Line line() {
            return new Line(dx, dy, dz, px, py, pz);
        }

        /**
         * Copy an edge already placed into this.
         *
         * @param placed Where it lies.
         * @return This.
         */
        Probe set(@NonNull Placed placed) {
            final Line line = placed.line();
            dx = line.dx();
            dy = line.dy();
            dz = line.dz();
            px = line.px();
            py = line.py();
            pz = line.pz();
            from = placed.from();
            to = placed.to();
            forward = placed.forward();
            return this;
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
     * Where an edge lies.
     *
     * @param line Its line.
     * @param from Where it starts along the line.
     * @param to Where it ends, past the start.
     * @param forward Whether it runs along the line's direction.
     */
    record Placed(Line line, double from, double to, boolean forward) {}

    /** Segments and lines room is first made for. */
    private static final int FIRST_ROOM = 16;

    /** Longs in a line's key: its direction and nearest point. */
    private static final int KEY_LONGS = 6;

    /** Below this many, a run of segments is sorted by insertion. */
    private static final int INSERTION_SORT = 16;

    /*
     * The segments, each an index into parallel arrays, rather than an object each: a level's index
     * holds every edge of the level and lives while its groups build, so young collections copied
     * its many small objects again and again. In the order filed.
     */

    /** How many segments are filed. */
    private int segments;

    /** Where each segment starts along its line. */
    private double[] from;

    /** Where each ends, past the start. */
    private double[] to;

    /** Whether each runs along its line's direction. */
    private boolean[] forward;

    /** Who each belongs to. */
    private int[] tag;

    /** The vertex at each one's low end, or -1. */
    private int[] first;

    /** The vertex at each one's high end, or -1. */
    private int[] last;

    /** Which line each lies on. */
    private int[] lineOf;

    /** How many lines there are. */
    private int lines;

    /** Each line's key, {@link #KEY_LONGS} longs each, as in {@link Line}. */
    private long[] keys;

    /** Open addressing table of lines by hash, each a line plus one, 0 where empty. */
    private int[] table;

    /** An empty index. */
    public TJunctions() {
        this(FIRST_ROOM);
    }

    /**
     * An empty index with room for some edges, so a large one isn't grown, and copied, as it is
     * filed.
     *
     * @param expected About how many edges will be filed.
     */
    public TJunctions(int expected) {
        final int room = Math.max(FIRST_ROOM, expected);
        from = new double[room];
        to = new double[room];
        forward = new boolean[room];
        tag = new int[room];
        first = new int[room];
        last = new int[room];
        lineOf = new int[room];
        // Lines grow as found: edges share them, and room for one an edge is many times too large,
        // which the garbage collector copies whole
        keys = new long[FIRST_ROOM * KEY_LONGS];
        table = new int[FIRST_ROOM * 2];
    }

    /*
     * Made when first asked about since the last segment was filed: each line's segments, in the
     * order filed and sorted by start, for finding overlaps without walking every segment on a long
     * line.
     */

    /** Whether the arrays below are made for every segment filed. */
    private boolean ready;

    /** Where each line's segments start in {@link #filed} and {@link #byStart}, and one past. */
    private int[] lineStart;

    /** The segments grouped by line, in the order filed. */
    private int[] filed;

    /** The segments grouped by line, each line's sorted by start. */
    private int[] byStart;

    /** Each line's longest segment's length. */
    private double[] longest;

    /**
     * Where an edge between two points lies.
     *
     * @param a One end, x, y, z.
     * @param b The other.
     * @return Where it lies, or null if it has no length.
     */
    static Placed place(double @NonNull [] a, double @NonNull [] b) {
        final Probe probe = PLACE_PROBES.get();
        if (!place(a, b, probe)) {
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
        if (!place(edge, probe)) {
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
     * Where an edge lies, from its ends as floats, into a probe.
     *
     * @param edge The edge, start x, y, z then end x, y, z.
     * @param out Receives the line and where the edge lies on it.
     * @return False if it has no length, and nothing was written.
     */
    private static boolean place(float @NonNull [] edge, @NonNull Probe out) {
        return place(edge[0], edge[1], edge[2], edge[3], edge[4], edge[5], out);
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
        final Probe probe = PROBES.get();
        if (place(a, b, probe)) {
            add(probe, tag, first, last);
        }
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
        final Probe probe = PROBES.get();
        if (place(edge, probe)) {
            add(probe, tag, first, last);
        }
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
        if (placed != null) {
            add(PROBES.get().set(placed), tag, first, last);
        }
    }

    /**
     * File an open edge placed into a probe.
     *
     * @param placed Where it lies.
     * @param tag Who it belongs to.
     * @param first The vertex at its start, or -1.
     * @param last The vertex at its end.
     */
    private void add(@NonNull Probe placed, int tag, int first, int last) {
        if (segments == from.length) {
            final int room = segments * 2;
            from = Arrays.copyOf(from, room);
            to = Arrays.copyOf(to, room);
            forward = Arrays.copyOf(forward, room);
            this.tag = Arrays.copyOf(this.tag, room);
            this.first = Arrays.copyOf(this.first, room);
            this.last = Arrays.copyOf(this.last, room);
            lineOf = Arrays.copyOf(lineOf, room);
        }
        final int s = segments++;
        from[s] = placed.from;
        to[s] = placed.to;
        forward[s] = placed.forward;
        this.tag[s] = tag;
        // The segment's first vertex is the one at its low end
        this.first[s] = placed.forward ? first : last;
        this.last[s] = placed.forward ? last : first;
        lineOf[s] = lineFor(placed);
        ready = false;
    }

    /**
     * The line an edge lies on, filed if it is new.
     *
     * @param placed Where the edge lies.
     * @return The line.
     */
    private int lineFor(@NonNull Probe placed) {
        final int found = find(placed);
        if (found >= 0) {
            return found;
        }
        if (lines == keys.length / KEY_LONGS) {
            keys = Arrays.copyOf(keys, keys.length * 2);
        }
        final int line = lines++;
        final int at = line * KEY_LONGS;
        keys[at] = placed.dx;
        keys[at + 1] = placed.dy;
        keys[at + 2] = placed.dz;
        keys[at + 3] = placed.px;
        keys[at + 4] = placed.py;
        keys[at + 5] = placed.pz;
        if (lines * 2 > table.length) {
            table = new int[table.length * 2];
            for (int l = 0; l < lines; ++l) {
                enter(l);
            }
        } else {
            enter(line);
        }
        return line;
    }

    /**
     * Put a line in the table.
     *
     * @param line The line, its key already kept.
     */
    private void enter(int line) {
        final int at = line * KEY_LONGS;
        final int mask = table.length - 1;
        int slot =
                hash(keys[at], keys[at + 1], keys[at + 2], keys[at + 3], keys[at + 4], keys[at + 5])
                        & mask;
        while (table[slot] != 0) {
            slot = (slot + 1) & mask;
        }
        table[slot] = line + 1;
    }

    /**
     * The line an edge lies on.
     *
     * @param placed Where the edge lies.
     * @return The line, or -1 if none is filed.
     */
    private int find(@NonNull Probe placed) {
        final int mask = table.length - 1;
        int slot = hash(placed.dx, placed.dy, placed.dz, placed.px, placed.py, placed.pz) & mask;
        while (true) {
            final int line = table[slot] - 1;
            if (line < 0) {
                return -1;
            }
            final int at = line * KEY_LONGS;
            if (keys[at] == placed.dx
                    && keys[at + 1] == placed.dy
                    && keys[at + 2] == placed.dz
                    && keys[at + 3] == placed.px
                    && keys[at + 4] == placed.py
                    && keys[at + 5] == placed.pz) {
                return line;
            }
            slot = (slot + 1) & mask;
        }
    }

    /**
     * Group the segments by line and sort each line's by start, if a segment was filed since this
     * was last done. Asking anything does this, so an index filed on one thread and read from many
     * must be made ready first.
     *
     * @return This.
     */
    TJunctions ready() {
        if (ready) {
            return this;
        }
        final int[] start = new int[lines + 1];
        for (int s = 0; s < segments; ++s) {
            ++start[lineOf[s] + 1];
        }
        for (int l = 0; l < lines; ++l) {
            start[l + 1] += start[l];
        }
        final int[] next = Arrays.copyOf(start, lines);
        final int[] grouped = new int[segments];
        for (int s = 0; s < segments; ++s) {
            grouped[next[lineOf[s]]++] = s;
        }
        final int[] sorted = grouped.clone();
        final int[] spare = new int[segments];
        final double[] longestOn = new double[lines];
        for (int l = 0; l < lines; ++l) {
            sortByStart(sorted, spare, start[l], start[l + 1]);
            double most = 0;
            for (int k = start[l]; k < start[l + 1]; ++k) {
                final int s = sorted[k];
                most = Math.max(most, to[s] - from[s]);
            }
            longestOn[l] = most;
        }
        lineStart = start;
        filed = grouped;
        byStart = sorted;
        longest = longestOn;
        ready = true;
        return this;
    }

    /**
     * Sort a run of segments by where they start, keeping the order of those starting at the same
     * place.
     *
     * @param order The segments.
     * @param spare Room as long as the order.
     * @param low The run's first.
     * @param high One past its last.
     */
    private void sortByStart(int @NonNull [] order, int @NonNull [] spare, int low, int high) {
        if (high - low < INSERTION_SORT) {
            for (int i = low + 1; i < high; ++i) {
                final int s = order[i];
                int j = i - 1;
                while (j >= low && Double.compare(from[order[j]], from[s]) > 0) {
                    order[j + 1] = order[j];
                    --j;
                }
                order[j + 1] = s;
            }
            return;
        }
        final int middle = (low + high) >>> 1;
        sortByStart(order, spare, low, middle);
        sortByStart(order, spare, middle, high);
        System.arraycopy(order, low, spare, low, high - low);
        int i = low;
        int j = middle;
        for (int k = low; k < high; ++k) {
            if (j >= high || (i < middle && Double.compare(from[spare[i]], from[spare[j]]) <= 0)) {
                order[k] = spare[i++];
            } else {
                order[k] = spare[j++];
            }
        }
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
        final Probe probe = PROBES.get();
        return !place(a, b, probe) || covered(probe);
    }

    /**
     * Whether open edges running the other way cover an edge, as {@link #covered(double[],
     * double[])}, from its ends as floats.
     *
     * @param edge The edge, start x, y, z then end x, y, z.
     * @return True if it is covered.
     */
    boolean covered(float @NonNull [] edge) {
        final Probe probe = PROBES.get();
        return !place(edge, probe) || covered(probe);
    }

    /**
     * Whether open edges running the other way cover a placed edge from end to end.
     *
     * @param placed Where it lies.
     * @return True if it is covered.
     */
    private boolean covered(@NonNull Probe placed) {
        ready();
        final int line = find(placed);
        if (line < 0) {
            return false;
        }
        double reached = placed.from;
        for (int k = lineStart[line]; k < lineStart[line + 1]; ++k) {
            final int s = byStart[k];
            if (forward[s] == placed.forward) {
                continue;
            }
            if (from[s] > reached + ALONG_SLACK) {
                break;
            }
            reached = Math.max(reached, to[s]);
            if (reached >= placed.to - ALONG_SLACK) {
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
        ready();
        final int line = find(placed);
        if (line < 0) {
            return false;
        }
        final double end = placed.to;
        double reached = placed.from;
        for (int k = lineStart[line]; k < lineStart[line + 1]; ++k) {
            final int s = byStart[k];
            if (this.tag[s] == tag || to[s] <= reached + ALONG_SLACK) {
                continue;
            }
            if (from[s] > reached + ALONG_SLACK) {
                break;
            }
            reached = to[s];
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
        final Probe probe = PROBES.get();
        return place(a, b, probe) && overlapsOther(probe, tag);
    }

    /**
     * Whether an edge already placed shares a stretch of its line with an edge with another tag.
     *
     * @param placed Where it lies, from {@link #place}, or null if it has no length.
     * @param tag The tag to look past.
     * @return True if another's edge overlaps it.
     */
    boolean overlapsOther(Placed placed, int tag) {
        return placed != null && overlapsOther(PROBES.get().set(placed), tag);
    }

    /**
     * Whether an edge placed into a probe shares a stretch of its line with an edge with another
     * tag. Only segments starting from the longest one's length before it can reach it, so the
     * search starts there in the line's sorted segments.
     *
     * @param placed Where it lies.
     * @param tag The tag to look past.
     * @return True if another's edge overlaps it.
     */
    private boolean overlapsOther(@NonNull Probe placed, int tag) {
        ready();
        final int line = find(placed);
        if (line < 0) {
            return false;
        }
        final double end = placed.to - ALONG_SLACK;
        final double start = placed.from + ALONG_SLACK;
        // The first segment that could reach past the start
        int low = lineStart[line];
        int high = lineStart[line + 1];
        final double earliest = start - longest[line];
        while (low < high) {
            final int middle = (low + high) >>> 1;
            if (from[byStart[middle]] < earliest) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        for (int k = low; k < lineStart[line + 1] && from[byStart[k]] < end; ++k) {
            final int s = byStart[k];
            if (this.tag[s] != tag && to[s] > start) {
                return true;
            }
        }
        return false;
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
        final Probe placed = PROBES.get();
        if (!place(a, b, placed)) {
            return new int[0];
        }
        ready();
        final int line = find(placed);
        if (line < 0) {
            return new int[0];
        }
        // Each vertex once, at where it was last found, in two small arrays rather than a map of
        // boxed vertices: this runs for every open edge of a weld
        final int[] vertices = new int[2 * (lineStart[line + 1] - lineStart[line])];
        final double[] along = new double[vertices.length];
        int count = 0;
        for (int k = lineStart[line]; k < lineStart[line + 1]; ++k) {
            final int s = filed[k];
            if (first[s] >= 0
                    && from[s] > placed.from + ALONG_SLACK
                    && from[s] < placed.to - ALONG_SLACK) {
                count = note(vertices, along, count, first[s], from[s]);
            }
            if (last[s] >= 0
                    && to[s] > placed.from + ALONG_SLACK
                    && to[s] < placed.to - ALONG_SLACK) {
                count = note(vertices, along, count, last[s], to[s]);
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
            out[i] = vertices[placed.forward ? i : count - 1 - i];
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
