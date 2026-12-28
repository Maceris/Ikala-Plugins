package com.ikalagaming.factory.world.gen;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which settlements the kinds of road join: the sites, and the pairs of them each kind links. See
 * {@link Roads}.
 */
final class RoadLinks {

    /** The least a corridor reaches out from the straight line between a road's ends, in blocks. */
    static final int MIN_MARGIN = 384;

    /** How much of a road's length its corridor reaches out from the straight line, as a part. */
    static final double MARGIN_PART = 0.25;

    /** The kinds of road, in order. */
    private final List<RoadKind> kinds;

    /** Each kind's site sets, by index in the structures layer. */
    private final int[][] siteSets;

    /** Each nearest kind's sets it joins to, by index in the structures layer. */
    private final int[][] toSets;

    /** The structures layer, which places the sites. */
    private final Structures structures;

    /**
     * Find each kind's sets.
     *
     * @param kinds The kinds of road, in order.
     * @param structures The structures layer, holding every set the kinds name.
     * @throws IllegalArgumentException If a kind names a set the structures layer doesn't have.
     */
    RoadLinks(@NonNull List<RoadKind> kinds, @NonNull Structures structures) {
        this.kinds = kinds;
        this.structures = structures;
        siteSets = new int[kinds.size()][];
        toSets = new int[kinds.size()][];
        for (int k = 0; k < kinds.size(); ++k) {
            siteSets[k] = indices(kinds.get(k).sites());
            toSets[k] = indices(kinds.get(k).to());
        }
    }

    /**
     * The structures layer's indices of some sets.
     *
     * @param ids The sets' IDs.
     * @return Their indices.
     */
    private int[] indices(List<String> ids) {
        final int[] out = new int[ids.size()];
        for (int i = 0; i < ids.size(); ++i) {
            out[i] = -1;
            for (int s = 0; s < structures.sets().size(); ++s) {
                if (structures.sets().get(s).id().equals(ids.get(i))) {
                    out[i] = s;
                }
            }
            if (out[i] < 0) {
                throw new IllegalArgumentException("No structure set " + ids.get(i));
            }
        }
        return out;
    }

    /**
     * The settlement a cell holds, if any.
     *
     * @param set The set's index.
     * @param cellX The cell's x.
     * @param cellZ The cell's z.
     * @return The site, or null.
     */
    Roads.Site site(int set, long cellX, long cellZ) {
        if (structures.rolled(set, cellX, cellZ) == null) {
            return null;
        }
        final Structures.Placement placement = structures.placement(set, cellX, cellZ);
        final Structures.Instance middle = placement.instance();
        if (middle == null) {
            return null;
        }
        final long x = middle.x() + middle.sizeX() / 2;
        final long z = middle.z() + middle.sizeZ() / 2;
        // Roads meet the ends of its widest lanes, its main streets, not side lanes or door paths
        int widest = 0;
        for (Structures.Lane lane : placement.lanes()) {
            if (street(lane)) {
                widest = Math.max(widest, lane.width());
            }
        }
        final List<long[]> ends = new ArrayList<>();
        for (Structures.Lane lane : placement.lanes()) {
            if (!street(lane) || lane.width() < widest) {
                continue;
            }
            final int last = lane.xs().length - 1;
            ends.add(new long[] {lane.xs()[last], lane.ys()[last], lane.zs()[last]});
        }
        if (ends.isEmpty()) {
            ends.add(new long[] {x, middle.y(), z});
        }
        return new Roads.Site(set, cellX, cellZ, x, z, List.copyOf(ends));
    }

    /**
     * Whether a lane is a street a road can meet: walked out over the ground, not a square or a
     * path from a door.
     *
     * @param lane The lane.
     * @return True if a street.
     */
    private static boolean street(Structures.Lane lane) {
        return !lane.round() && lane.from() < 0 && lane.xs().length >= 2;
    }

    /**
     * The site a road key's first or second end names.
     *
     * @param key The road.
     * @param second Whether to give the second.
     * @return The site, or null if its cell holds none.
     */
    Roads.Site end(Roads.RoadKey key, boolean second) {
        return second ? site(key.setB(), key.bx(), key.bz()) : site(key.setA(), key.ax(), key.az());
    }

    /**
     * Order sites by set, then cell.
     *
     * @param a One site.
     * @param b Another.
     * @return Less than 0 if {@code a} goes first.
     */
    static int compare(Roads.Site a, Roads.Site b) {
        if (a.set() != b.set()) {
            return Integer.compare(a.set(), b.set());
        }
        if (a.cellX() != b.cellX()) {
            return Long.compare(a.cellX(), b.cellX());
        }
        return Long.compare(a.cellZ(), b.cellZ());
    }

    /**
     * Every site of some sets whose cell could hold a middle inside an area.
     *
     * @param sets The sets' indices.
     * @param area The area.
     * @return The sites.
     */
    private List<Roads.Site> sitesIn(int[] sets, Footprint area) {
        final List<Roads.Site> out = new ArrayList<>();
        for (int s : sets) {
            for (Structures.CellKey cell : structures.triedCells(s, area)) {
                final Roads.Site site = site(s, cell.x(), cell.z());
                if (site != null && area.contains(site.x(), site.z())) {
                    out.add(site);
                }
            }
        }
        return out;
    }

    /**
     * Whether a kind joins two sites.
     *
     * @param k The kind's index.
     * @param a One site.
     * @param b The other.
     * @return True if it does.
     */
    boolean joins(int k, Roads.Site a, Roads.Site b) {
        if (compare(a, b) == 0) {
            return false;
        }
        final RoadKind kind = kinds.get(k);
        if (kind.link() == RoadKind.Link.NEIGHBORS) {
            if (!contains(siteSets[k], a.set()) || !contains(siteSets[k], b.set())) {
                return false;
            }
            if (!neighbors(k, a, b)) {
                return false;
            }
        } else {
            final boolean ab = contains(siteSets[k], a.set()) && sameSite(nearest(k, a), b);
            final boolean ba = contains(siteSets[k], b.set()) && sameSite(nearest(k, b), a);
            if (!ab && !ba) {
                return false;
            }
        }
        for (int j = 0; j < k; ++j) {
            if (joins(j, a, b)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether two sites of a neighbors kind are neighbors: close enough, with no third site closer
     * to both.
     *
     * @param k The kind's index.
     * @param a One site.
     * @param b The other.
     * @return True if they are.
     */
    private boolean neighbors(int k, Roads.Site a, Roads.Site b) {
        final double distance = distance(a, b);
        if (distance > kinds.get(k).maxLength()) {
            return false;
        }
        final long reach = (long) Math.ceil(distance);
        final Footprint between =
                Footprint.area(
                        Math.max(a.x(), b.x()) - reach,
                        Math.max(a.z(), b.z()) - reach,
                        Math.min(a.x(), b.x()) + reach,
                        Math.min(a.z(), b.z()) + reach);
        for (Roads.Site c : sitesIn(siteSets[k], between)) {
            if (sameSite(c, a) || sameSite(c, b)) {
                continue;
            }
            if (Math.max(distance(a, c), distance(b, c)) < distance) {
                return false;
            }
        }
        return true;
    }

    /**
     * The site of a nearest kind's other sets nearest a site, within its longest.
     *
     * @param k The kind's index.
     * @param a The site.
     * @return The nearest, or null if none is near enough.
     */
    private Roads.Site nearest(int k, Roads.Site a) {
        final int length = kinds.get(k).maxLength();
        Roads.Site best = null;
        double bestDistance = length;
        for (Roads.Site c : sitesIn(toSets[k], a.around(length))) {
            if (sameSite(c, a)) {
                continue;
            }
            final double distance = distance(a, c);
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = c;
            }
        }
        return best;
    }

    /**
     * Whether two sites are the same.
     *
     * @param a One site, or null.
     * @param b The other.
     * @return True if the same.
     */
    private static boolean sameSite(Roads.Site a, Roads.Site b) {
        return a != null && compare(a, b) == 0;
    }

    /**
     * Whether a list holds a number.
     *
     * @param list The list.
     * @param value The number.
     * @return True if it does.
     */
    private static boolean contains(int[] list, int value) {
        for (int item : list) {
            if (item == value) {
                return true;
            }
        }
        return false;
    }

    /**
     * How far apart two sites' middles are.
     *
     * @param a One site.
     * @param b The other.
     * @return The distance, in blocks.
     */
    static double distance(Roads.Site a, Roads.Site b) {
        return Math.hypot((double) a.x() - b.x(), (double) a.z() - b.z());
    }

    /**
     * How far a road's corridor reaches out from the straight line between its ends.
     *
     * @param length How far apart its ends are.
     * @return The distance, in blocks.
     */
    static long margin(double length) {
        return Math.max(MIN_MARGIN, (long) Math.ceil(length * MARGIN_PART));
    }

    /**
     * The roads of a kind that could reach a square, before routing any of them.
     *
     * @param key The square.
     * @return The roads.
     */
    Set<Roads.RoadKey> candidates(Roads.RegionKey key) {
        final int k = key.kind();
        final RoadKind kind = kinds.get(k);
        final Footprint area = key.area();
        final long far = kind.maxLength() + margin(kind.maxLength());
        final Set<Roads.RoadKey> candidates = new LinkedHashSet<>();
        if (kind.link() == RoadKind.Link.NEIGHBORS) {
            // Pairs of cells whose roads could reach the square, from where their middles can be,
            // before fitting any of them to the ground
            final List<long[]> cells = cellsIn(siteSets[k], area.widened(far));
            final Map<Integer, Roads.Site> placed = new HashMap<>();
            for (int i = 0; i < cells.size(); ++i) {
                for (int j = i + 1; j < cells.size(); ++j) {
                    if (!couldReach(cells.get(i), cells.get(j), kind, area)) {
                        continue;
                    }
                    final Roads.Site a = placed.computeIfAbsent(i, c -> siteOf(cells.get(c)));
                    final Roads.Site b = placed.computeIfAbsent(j, c -> siteOf(cells.get(c)));
                    if (a != null
                            && b != null
                            && distance(a, b) <= kind.maxLength()
                            && corridorReaches(a, b, area)) {
                        candidates.add(Roads.RoadKey.of(k, a, b));
                    }
                }
            }
        } else {
            final List<Roads.Site> near = sitesIn(siteSets[k], area.widened(far));
            for (Roads.Site a : near) {
                final Roads.Site b = nearest(k, a);
                if (b != null && corridorReaches(a, b, area)) {
                    candidates.add(Roads.RoadKey.of(k, a, b));
                }
            }
        }
        return candidates;
    }

    /**
     * The cells whose sites {@link #candidates} looks at first for a square: the cells of each pair
     * whose road could reach it, or every cell a road could start from.
     *
     * @param key The square.
     * @param out Where they go, as set index, cell x and cell z.
     */
    void siteCells(Roads.RegionKey key, Set<List<Long>> out) {
        final int k = key.kind();
        final RoadKind kind = kinds.get(k);
        final Footprint area = key.area();
        final long far = kind.maxLength() + margin(kind.maxLength());
        final List<long[]> cells = cellsIn(siteSets[k], area.widened(far));
        if (kind.link() != RoadKind.Link.NEIGHBORS) {
            cells.forEach(cell -> out.add(List.of(cell[0], cell[1], cell[2])));
            return;
        }
        for (int i = 0; i < cells.size(); ++i) {
            for (int j = i + 1; j < cells.size(); ++j) {
                if (couldReach(cells.get(i), cells.get(j), kind, area)) {
                    out.add(List.of(cells.get(i)[0], cells.get(i)[1], cells.get(i)[2]));
                    out.add(List.of(cells.get(j)[0], cells.get(j)[1], cells.get(j)[2]));
                }
            }
        }
    }

    /**
     * The cells {@link #nearest} looks at from each site a road of a square could start from, once
     * those sites are placed. Roads that join neighbors look at none.
     *
     * @param key The square.
     * @param out Where they go, as set index, cell x and cell z.
     */
    void nearestCells(Roads.RegionKey key, Set<List<Long>> out) {
        final int k = key.kind();
        final RoadKind kind = kinds.get(k);
        if (kind.link() == RoadKind.Link.NEIGHBORS) {
            return;
        }
        final long far = kind.maxLength() + margin(kind.maxLength());
        for (Roads.Site a : sitesIn(siteSets[k], key.area().widened(far))) {
            for (long[] cell : cellsIn(toSets[k], a.around(kind.maxLength()))) {
                out.add(List.of(cell[0], cell[1], cell[2]));
            }
        }
    }

    /**
     * The cells of some sets that try a structure, with a box their middle stays inside, for those
     * whose box reaches an area.
     *
     * @param sets The sets' indices.
     * @param area The area.
     * @return Each cell as {set, cell x, cell z, least x, least z, greatest x, greatest z}.
     */
    private List<long[]> cellsIn(int[] sets, Footprint area) {
        final List<long[]> out = new ArrayList<>();
        for (int s : sets) {
            final int spacing = structures.sets().get(s).spacing();
            final int reach = structures.reach(s);
            for (Structures.CellKey cell : structures.triedCells(s, area)) {
                final long x = cell.x() * spacing;
                final long z = cell.z() * spacing;
                out.add(new long[] {s, cell.x(), cell.z(), x, z, x + reach, z + reach});
            }
        }
        return out;
    }

    /**
     * The site a cell from {@link #cellsIn} holds.
     *
     * @param cell The cell.
     * @return The site, or null if it holds none.
     */
    private Roads.Site siteOf(long[] cell) {
        return site((int) cell[0], cell[1], cell[2]);
    }

    /**
     * Whether a road between two cells' middles could reach an area, wherever in their boxes the
     * middles turn out to be.
     *
     * @param a One cell, from {@link #cellsIn}.
     * @param b The other.
     * @param kind The kind of road.
     * @param area The area.
     * @return False if it certainly can't.
     */
    private static boolean couldReach(long[] a, long[] b, RoadKind kind, Footprint area) {
        final double gapX = Math.max(0, Math.max(a[3] - b[5], b[3] - a[5]));
        final double gapZ = Math.max(0, Math.max(a[4] - b[6], b[4] - a[6]));
        if (Math.hypot(gapX, gapZ) > kind.maxLength()) {
            return false;
        }
        final double spanX = Math.max(a[5], b[5]) - Math.min(a[3], b[3]);
        final double spanZ = Math.max(a[6], b[6]) - Math.min(a[4], b[4]);
        final long margin =
                margin(Math.min(kind.maxLength(), Math.hypot(spanX, spanZ)))
                        + Roads.SLOPE
                        + RoadRouter.STEP;
        return Math.max(a[5], b[5]) + margin >= area.minX()
                && Math.min(a[3], b[3]) - margin <= area.maxX()
                && Math.max(a[6], b[6]) + margin >= area.minZ()
                && Math.min(a[4], b[4]) - margin <= area.maxZ();
    }

    /**
     * Whether the corridor between two sites reaches an area.
     *
     * @param a One site.
     * @param b The other.
     * @param area The area.
     * @return True if it could.
     */
    private static boolean corridorReaches(Roads.Site a, Roads.Site b, Footprint area) {
        final long margin = margin(distance(a, b)) + Roads.SLOPE + RoadRouter.STEP;
        return Math.max(a.x(), b.x()) + margin >= area.minX()
                && Math.min(a.x(), b.x()) - margin <= area.maxX()
                && Math.max(a.z(), b.z()) + margin >= area.minZ()
                && Math.min(a.z(), b.z()) - margin <= area.maxZ();
    }

    /**
     * Every road of every kind with an end in a box, for the command line tools: the ends' sites
     * and whether each is joined.
     *
     * @param minX The box's least x.
     * @param minZ The box's least z.
     * @param maxX The box's greatest x.
     * @param maxZ The box's greatest z.
     * @return The roads, by kind.
     */
    List<Roads.RoadKey> roadsFrom(long minX, long minZ, long maxX, long maxZ) {
        final Set<Roads.RoadKey> out = new LinkedHashSet<>();
        for (int k = 0; k < kinds.size(); ++k) {
            final RoadKind kind = kinds.get(k);
            final long far = kind.maxLength();
            final Footprint area = Footprint.area(minX, minZ, maxX, maxZ);
            final List<Roads.Site> inside = sitesIn(siteSets[k], area);
            if (kind.link() == RoadKind.Link.NEAREST) {
                for (Roads.Site a : inside) {
                    final Roads.Site b = nearest(k, a);
                    if (b != null && joins(k, a, b)) {
                        out.add(Roads.RoadKey.of(k, a, b));
                    }
                }
                continue;
            }
            final List<Roads.Site> around = sitesIn(siteSets[k], area.widened(far));
            for (Roads.Site a : inside) {
                for (Roads.Site b : around) {
                    if (joins(k, a, b)) {
                        out.add(Roads.RoadKey.of(k, a, b));
                    }
                }
            }
        }
        return List.copyOf(out);
    }
}
