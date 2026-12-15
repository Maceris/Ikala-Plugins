package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The roads between settlements, laid over the ground before the structures layer stamps its
 * structures. See the Roads design doc.
 *
 * <ol>
 *   <li><b>Sites</b> are the placements of the structure sets a kind of road joins, asked of the
 *       structures layer, so a road only runs to a settlement that fits.
 *   <li><b>Links:</b> a {@code neighbors} kind joins every pair of sites with no third site closer
 *       to both than they are to each other, up to its longest; a {@code nearest} kind joins each
 *       site to the nearest site of its other sets. A pair an earlier kind joined isn't joined
 *       again.
 *   <li><b>Routes</b> come from {@link RoadRouter} over heights from a {@link TerrainProbe}, from
 *       the end of one settlement's lanes nearest the other to the same at the other end.
 *   <li><b>The bed</b> is a smooth line through the route, a block apart, with a height smoothed
 *       from the ground along it and held to the lanes' heights at its ends.
 *   <li><b>Laying:</b> each column within the road's half width of the line takes the bed's height:
 *       filled under, cleared above, and surfaced. Past that, the ground is cut or filled to slopes
 *       falling one block for every block out, up to a limit. Each stretch of road is laid out on
 *       its own the first time a chunk it reaches needs it.
 * </ol>
 *
 * <p>Everything is a pure function of the seed and the data, so chunks agree on every road
 * whichever is generated first.
 */
final class Roads {

    /** How big the squares are that the roads near a chunk are worked out for, in blocks. */
    static final int REGION = 512;

    /** How many routes to keep. */
    private static final int ROUTE_CAPACITY = 4096;

    /** How many regions' road lists to keep. */
    private static final int REGION_CAPACITY = 4096;

    /** How many stretches' layouts to keep. */
    private static final int LAYOUT_CAPACITY = 4096;

    /** How many of the bed's points a stretch holds. */
    static final int STRETCH = 64;

    /** How far past a road's half width its earthworks reach, in blocks. */
    static final int SLOPE = 16;

    /** The most a road cuts into the ground above its bed, in blocks. */
    static final int CUT_LIMIT = 24;

    /** The most a road fills under its bed, in blocks. */
    static final int FILL_LIMIT = 12;

    /** How much open air a road keeps above its bed, in blocks. */
    static final int HEADROOM = 4;

    /** The least a corridor reaches out from the straight line between a road's ends, in blocks. */
    static final int MIN_MARGIN = 384;

    /** How much of a road's length its corridor reaches out from the straight line, as a part. */
    static final double MARGIN_PART = 0.25;

    /** How many passes of smoothing the route's points get. */
    private static final int SMOOTH_PASSES = 3;

    /** How far along the bed its height is averaged over each way, in points. */
    private static final int BED_SMOOTH = 12;

    /** How far along the bed it blends to a lane's height at each end, in points. */
    private static final int END_BLEND = 24;

    /** How much room a switchback's turn needs past the road's width, in blocks. */
    private static final double TURN_ROOM = 8;

    /** The farthest a switchback's turn swings out from the straight line up a climb, in blocks. */
    private static final double MAX_SWING = 40;

    /**
     * How much longer than the straight line a steep stretch may need to be before it gets
     * switchbacks, as a part: shorter than that, the bed's grade is made up by cutting and filling.
     */
    private static final double SWITCHBACK_SLACK = 1.15;

    /** How many bed points past water or a high bed a bridge reaches. */
    private static final int BRIDGE_EXTRA = 3;

    /** How far apart along a bridge its piers stand, in bed points. */
    private static final int PIER_SPACING = 10;

    /** How far down a pier reaches at most, in blocks. */
    private static final int PIER_DEPTH = 96;

    /** How many of the bed's points share one footprint box. */
    private static final int FOOTPRINT_POINTS = 8;

    /** How far houses keep the routes out past their walls, in blocks. */
    private static final int HOUSE_CLEAR = 3;

    /**
     * A settlement a road can run to.
     *
     * @param set Its structure set's index in the structures layer.
     * @param cellX Its cell's x.
     * @param cellZ Its cell's z.
     * @param x Its middle's x.
     * @param z Its middle's z.
     * @param ends Where roads can meet it, each {x, y, z}: its lanes' last points, or its middle.
     */
    record Site(int set, long cellX, long cellZ, long x, long z, List<long[]> ends) {

        /**
         * The end nearest a position.
         *
         * @param x The x.
         * @param z The z.
         * @return The end, {x, y, z}.
         */
        long[] endToward(long x, long z) {
            long[] best = ends.getFirst();
            double bestDistance = Double.MAX_VALUE;
            for (long[] end : ends) {
                final double distance = Math.hypot((double) end[0] - x, (double) end[2] - z);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = end;
                }
            }
            return best;
        }
    }

    /**
     * A road between two sites' cells, the lesser first.
     *
     * @param kind The kind's index.
     * @param setA The first site's set.
     * @param ax The first site's cell x.
     * @param az The first site's cell z.
     * @param setB The second site's set.
     * @param bx The second site's cell x.
     * @param bz The second site's cell z.
     */
    record RoadKey(int kind, int setA, long ax, long az, int setB, long bx, long bz) {

        /**
         * The key for a road between two sites, in either order.
         *
         * @param kind The kind's index.
         * @param a One site.
         * @param b The other.
         * @return The key.
         */
        static RoadKey of(int kind, Site a, Site b) {
            if (compare(a, b) <= 0) {
                return new RoadKey(
                        kind, a.set(), a.cellX(), a.cellZ(), b.set(), b.cellX(), b.cellZ());
            }
            return new RoadKey(kind, b.set(), b.cellX(), b.cellZ(), a.set(), a.cellX(), a.cellZ());
        }
    }

    /**
     * A road's bed, or why it has none.
     *
     * @param key Which road.
     * @param xs Each point's x, a block apart along it.
     * @param zs Each point's z.
     * @param beds Each point's bed: the height a walker stands at.
     * @param grounds The ground's height at each point, by the probe.
     * @param bridges Whether each point is on a bridge.
     * @param bounds Every block it can change, or null.
     * @param stretches Each stretch's bounds.
     * @param footprints Where later layers keep away: its bed, in short boxes.
     * @param index The points near each 16 by 16 column of the world, by packed column.
     * @param length How long it is, in blocks.
     * @param straight How far apart its ends are, in blocks.
     * @param steepest Its steepest grade over any 16 blocks.
     * @param deepest How far its bed is from the ground at most, by the probe: the deepest cut or
     *     highest fill.
     * @param outside How many of its bed's points are further from the ground than its earthworks
     *     reach, by the probe.
     * @param visits How many points its search looked at.
     * @param reason Why there is none, or null.
     */
    record Route(
            RoadKey key,
            double[] xs,
            double[] zs,
            int[] beds,
            int[] grounds,
            boolean[] bridges,
            Structures.Footprint bounds,
            List<Structures.Footprint> stretches,
            List<Structures.Footprint> footprints,
            Map<Long, int[]> index,
            double length,
            double straight,
            double steepest,
            int deepest,
            int outside,
            int visits,
            String reason) {

        /**
         * A road that isn't built.
         *
         * @param key Which road.
         * @param straight How far apart its ends are.
         * @param visits How many points its search looked at.
         * @param reason Why.
         * @return The route.
         */
        static Route none(RoadKey key, double straight, int visits, String reason) {
            return new Route(
                    key, null, null, null, null, null, null, List.of(), List.of(), Map.of(), 0,
                    straight, 0, 0, 0, visits, reason);
        }

        /**
         * Whether it is built.
         *
         * @return True if it has a bed.
         */
        boolean built() {
            return xs != null;
        }
    }

    /**
     * One stretch of a road.
     *
     * @param road Which road.
     * @param stretch Which stretch.
     */
    private record StretchKey(RoadKey road, int stretch) {}

    /**
     * The roads near one square of the world.
     *
     * @param kind The kind's index.
     * @param x The square's x, in squares.
     * @param z The square's z, in squares.
     */
    private record RegionKey(int kind, long x, long z) {}

    /**
     * A stretch's blocks in one chunk.
     *
     * @param indices Each block's index in the chunk.
     * @param blocks The blocks, air included.
     */
    private record Part(int[] indices, Block[] blocks) {}

    /** The kinds of road, in order. */
    private final List<RoadKind> kinds;

    /** Each kind's site sets, by index in the structures layer. */
    private final int[][] siteSets;

    /** Each nearest kind's sets it joins to, by index in the structures layer. */
    private final int[][] toSets;

    /** The structures layer, which places the sites. */
    private final Structures structures;

    /** Where the ground is, roughly. */
    private final TerrainProbe probe;

    /** Chunks generated to the block rules stage. */
    private final Function<ChunkPos, Chunk> base;

    /** The blocks fluids fill with, which aren't ground. */
    private final Set<String> fluidBlocks;

    /** Each road's route. */
    private final ComputeCache<RoadKey, Route> routes =
            new ComputeCache<>(ROUTE_CAPACITY, this::route);

    /** The built roads that reach each square. */
    private final ComputeCache<RegionKey, List<RoadKey>> regions =
            new ComputeCache<>(REGION_CAPACITY, this::roadsIn);

    /** Each stretch's blocks, by chunk. */
    private final ComputeCache<StretchKey, Map<ChunkPos, Part>> layouts =
            new ComputeCache<>(LAYOUT_CAPACITY, this::layout);

    /**
     * Set up the layer.
     *
     * @param kinds The kinds of road, in order.
     * @param structures The structures layer, holding every set the kinds name.
     * @param probe Where the ground is, roughly.
     * @param base Finds a chunk generated to the block rules stage.
     * @param fluidBlocks The names of blocks fluids fill with.
     * @throws IllegalArgumentException If a kind names a set the structures layer doesn't have.
     */
    Roads(
            @NonNull List<RoadKind> kinds,
            @NonNull Structures structures,
            @NonNull TerrainProbe probe,
            @NonNull Function<ChunkPos, Chunk> base,
            @NonNull Set<String> fluidBlocks) {
        this.kinds = List.copyOf(kinds);
        this.structures = structures;
        this.probe = probe;
        this.base = base;
        this.fluidBlocks = Set.copyOf(fluidBlocks);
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
     * The kinds of road.
     *
     * @return The kinds, in order.
     */
    List<RoadKind> kinds() {
        return kinds;
    }

    /**
     * The structure sets the sites come from.
     *
     * @return The sets, in order.
     */
    List<StructureSet> structureSets() {
        return structures.sets();
    }

    // Sites and links

    /**
     * The settlement a cell holds, if any.
     *
     * @param set The set's index.
     * @param cellX The cell's x.
     * @param cellZ The cell's z.
     * @return The site, or null.
     */
    Site site(int set, long cellX, long cellZ) {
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
        return new Site(set, cellX, cellZ, x, z, List.copyOf(ends));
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
    private Site end(RoadKey key, boolean second) {
        return second ? site(key.setB(), key.bx(), key.bz()) : site(key.setA(), key.ax(), key.az());
    }

    /**
     * Order sites by set, then cell.
     *
     * @param a One site.
     * @param b Another.
     * @return Less than 0 if {@code a} goes first.
     */
    private static int compare(Site a, Site b) {
        if (a.set() != b.set()) {
            return Integer.compare(a.set(), b.set());
        }
        if (a.cellX() != b.cellX()) {
            return Long.compare(a.cellX(), b.cellX());
        }
        return Long.compare(a.cellZ(), b.cellZ());
    }

    /**
     * Every site of some sets whose cell could hold a middle inside a box.
     *
     * @param sets The sets' indices.
     * @param minX The box's least x.
     * @param minZ The box's least z.
     * @param maxX The box's greatest x.
     * @param maxZ The box's greatest z.
     * @return The sites.
     */
    private List<Site> sitesIn(int[] sets, long minX, long minZ, long maxX, long maxZ) {
        final List<Site> out = new ArrayList<>();
        for (int s : sets) {
            final int spacing = structures.sets().get(s).spacing();
            final int reach = structures.reach(s);
            for (long cz = Math.floorDiv(minZ - reach, spacing);
                    cz <= Math.floorDiv(maxZ, spacing);
                    ++cz) {
                for (long cx = Math.floorDiv(minX - reach, spacing);
                        cx <= Math.floorDiv(maxX, spacing);
                        ++cx) {
                    if (structures.rolled(s, cx, cz) == null) {
                        continue;
                    }
                    final Site site = site(s, cx, cz);
                    if (site != null
                            && site.x() >= minX
                            && site.x() <= maxX
                            && site.z() >= minZ
                            && site.z() <= maxZ) {
                        out.add(site);
                    }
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
    boolean joins(int k, Site a, Site b) {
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
    private boolean neighbors(int k, Site a, Site b) {
        final double distance = distance(a, b);
        if (distance > kinds.get(k).maxLength()) {
            return false;
        }
        final long reach = (long) Math.ceil(distance);
        final long minX = Math.max(a.x(), b.x()) - reach;
        final long maxX = Math.min(a.x(), b.x()) + reach;
        final long minZ = Math.max(a.z(), b.z()) - reach;
        final long maxZ = Math.min(a.z(), b.z()) + reach;
        for (Site c : sitesIn(siteSets[k], minX, minZ, maxX, maxZ)) {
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
    private Site nearest(int k, Site a) {
        final int length = kinds.get(k).maxLength();
        Site best = null;
        double bestDistance = length;
        for (Site c :
                sitesIn(
                        toSets[k],
                        a.x() - length,
                        a.z() - length,
                        a.x() + length,
                        a.z() + length)) {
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
    private static boolean sameSite(Site a, Site b) {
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
    private static double distance(Site a, Site b) {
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

    // Which roads reach where

    /**
     * Work out the built roads of a kind that reach a square.
     *
     * @param key The square.
     * @return The roads.
     */
    private List<RoadKey> roadsIn(RegionKey key) {
        final int k = key.kind();
        final RoadKind kind = kinds.get(k);
        final long minX = key.x() * REGION;
        final long minZ = key.z() * REGION;
        final long maxX = minX + REGION - 1;
        final long maxZ = minZ + REGION - 1;
        final long far = kind.maxLength() + margin(kind.maxLength());
        final Set<RoadKey> candidates = new LinkedHashSet<>();
        if (kind.link() == RoadKind.Link.NEIGHBORS) {
            // Pairs of cells whose roads could reach the square, from where their middles can be,
            // before fitting any of them to the ground
            final List<long[]> cells =
                    cellsIn(siteSets[k], minX - far, minZ - far, maxX + far, maxZ + far);
            final Map<Integer, Site> placed = new HashMap<>();
            for (int i = 0; i < cells.size(); ++i) {
                for (int j = i + 1; j < cells.size(); ++j) {
                    if (!couldReach(cells.get(i), cells.get(j), kind, minX, minZ, maxX, maxZ)) {
                        continue;
                    }
                    final Site a = placed.computeIfAbsent(i, c -> siteOf(cells.get(c)));
                    final Site b = placed.computeIfAbsent(j, c -> siteOf(cells.get(c)));
                    if (a != null
                            && b != null
                            && distance(a, b) <= kind.maxLength()
                            && corridorReaches(a, b, minX, minZ, maxX, maxZ)) {
                        candidates.add(RoadKey.of(k, a, b));
                    }
                }
            }
        } else {
            final List<Site> near =
                    sitesIn(siteSets[k], minX - far, minZ - far, maxX + far, maxZ + far);
            for (Site a : near) {
                final Site b = nearest(k, a);
                if (b != null && corridorReaches(a, b, minX, minZ, maxX, maxZ)) {
                    candidates.add(RoadKey.of(k, a, b));
                }
            }
        }
        final List<RoadKey> out = new ArrayList<>();
        for (RoadKey road : candidates) {
            final Route route = routes.get(road);
            if (route.built()
                    && route.bounds().maxX() >= minX
                    && route.bounds().minX() <= maxX
                    && route.bounds().maxZ() >= minZ
                    && route.bounds().minZ() <= maxZ) {
                out.add(road);
            }
        }
        return List.copyOf(out);
    }

    /**
     * The cells of some sets that try a structure, with a box their middle stays inside, for those
     * whose box reaches an area.
     *
     * @param sets The sets' indices.
     * @param minX The area's least x.
     * @param minZ The area's least z.
     * @param maxX The area's greatest x.
     * @param maxZ The area's greatest z.
     * @return Each cell as {set, cell x, cell z, least x, least z, greatest x, greatest z}.
     */
    private List<long[]> cellsIn(int[] sets, long minX, long minZ, long maxX, long maxZ) {
        final List<long[]> out = new ArrayList<>();
        for (int s : sets) {
            final int spacing = structures.sets().get(s).spacing();
            final int reach = structures.reach(s);
            for (long cz = Math.floorDiv(minZ - reach, spacing);
                    cz <= Math.floorDiv(maxZ, spacing);
                    ++cz) {
                for (long cx = Math.floorDiv(minX - reach, spacing);
                        cx <= Math.floorDiv(maxX, spacing);
                        ++cx) {
                    if (structures.rolled(s, cx, cz) != null) {
                        out.add(
                                new long[] {
                                    s,
                                    cx,
                                    cz,
                                    cx * spacing,
                                    cz * spacing,
                                    cx * spacing + reach,
                                    cz * spacing + reach
                                });
                    }
                }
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
    private Site siteOf(long[] cell) {
        return site((int) cell[0], cell[1], cell[2]);
    }

    /**
     * Whether a road between two cells' middles could reach an area, wherever in their boxes the
     * middles turn out to be.
     *
     * @param a One cell, from {@link #cellsIn}.
     * @param b The other.
     * @param kind The kind of road.
     * @param minX The area's least x.
     * @param minZ The area's least z.
     * @param maxX The area's greatest x.
     * @param maxZ The area's greatest z.
     * @return False if it certainly can't.
     */
    private static boolean couldReach(
            long[] a, long[] b, RoadKind kind, long minX, long minZ, long maxX, long maxZ) {
        final double gapX = Math.max(0, Math.max(a[3] - b[5], b[3] - a[5]));
        final double gapZ = Math.max(0, Math.max(a[4] - b[6], b[4] - a[6]));
        if (Math.hypot(gapX, gapZ) > kind.maxLength()) {
            return false;
        }
        final double spanX = Math.max(a[5], b[5]) - Math.min(a[3], b[3]);
        final double spanZ = Math.max(a[6], b[6]) - Math.min(a[4], b[4]);
        final long margin =
                margin(Math.min(kind.maxLength(), Math.hypot(spanX, spanZ)))
                        + SLOPE
                        + RoadRouter.STEP;
        return Math.max(a[5], b[5]) + margin >= minX
                && Math.min(a[3], b[3]) - margin <= maxX
                && Math.max(a[6], b[6]) + margin >= minZ
                && Math.min(a[4], b[4]) - margin <= maxZ;
    }

    /**
     * Whether the corridor between two sites reaches a box.
     *
     * @param a One site.
     * @param b The other.
     * @param minX The box's least x.
     * @param minZ The box's least z.
     * @param maxX The box's greatest x.
     * @param maxZ The box's greatest z.
     * @return True if it could.
     */
    private static boolean corridorReaches(
            Site a, Site b, long minX, long minZ, long maxX, long maxZ) {
        final long margin = margin(distance(a, b)) + SLOPE + RoadRouter.STEP;
        return Math.max(a.x(), b.x()) + margin >= minX
                && Math.min(a.x(), b.x()) - margin <= maxX
                && Math.max(a.z(), b.z()) + margin >= minZ
                && Math.min(a.z(), b.z()) - margin <= maxZ;
    }

    /**
     * The built roads that could reach a chunk.
     *
     * @param pos The chunk.
     * @return Their routes.
     */
    private List<Route> routesNear(ChunkPos pos) {
        final List<Route> out = new ArrayList<>(0);
        final long rx = Math.floorDiv(pos.blockX(), REGION);
        final long rz = Math.floorDiv(pos.blockZ(), REGION);
        for (int k = 0; k < kinds.size(); ++k) {
            for (RoadKey road : regions.get(new RegionKey(k, rx, rz))) {
                final Route route = routes.get(road);
                if (route.bounds().reaches(pos)) {
                    out.add(route);
                }
            }
        }
        return out;
    }

    /**
     * Stamp every road that reaches a chunk into it. Where two cross, the earlier kind's blocks are
     * laid last, so a road keeps its bed where a path crosses it.
     *
     * @param chunk The chunk, generated to the block rules stage.
     * @param pos Where it is.
     */
    void stamp(@NonNull Chunk chunk, @NonNull ChunkPos pos) {
        final List<Route> near = new ArrayList<>(routesNear(pos));
        near.sort(Comparator.comparingInt((Route route) -> route.key().kind()).reversed());
        for (Route route : near) {
            for (int s = 0; s < route.stretches().size(); ++s) {
                if (route.stretches().get(s).reaches(pos)) {
                    final Part part = layouts.get(new StretchKey(route.key(), s)).get(pos);
                    if (part != null) {
                        write(chunk, part);
                    }
                }
            }
        }
    }

    /**
     * Whether the roads that reach a square are worked out, so stamping its chunks routes nothing.
     *
     * @param rx The square's x, in {@value #REGION} block squares.
     * @param rz The square's z.
     * @return True if a chunk there can be stamped without waiting.
     */
    boolean ready(long rx, long rz) {
        for (int k = 0; k < kinds.size(); ++k) {
            if (!regions.has(new RegionKey(k, rx, rz))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Work out the roads that reach a square: all the routing its chunks would wait for.
     *
     * @param rx The square's x, in {@value #REGION} block squares.
     * @param rz The square's z.
     */
    void prepare(long rx, long rz) {
        for (int k = 0; k < kinds.size(); ++k) {
            regions.get(new RegionKey(k, rx, rz));
        }
    }

    /**
     * The roads' footprints that reach a chunk, which later layers keep out of.
     *
     * @param pos The chunk.
     * @param out Where they go.
     */
    void footprints(@NonNull ChunkPos pos, @NonNull List<Structures.Footprint> out) {
        for (Route route : routesNear(pos)) {
            for (Structures.Footprint footprint : route.footprints()) {
                if (footprint.reaches(pos)) {
                    out.add(footprint);
                }
            }
        }
    }

    /**
     * A road's route, for tests and the command line tools.
     *
     * @param key The road.
     * @return Its route.
     */
    Route routeOf(@NonNull RoadKey key) {
        return routes.get(key);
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
    List<RoadKey> roadsFrom(long minX, long minZ, long maxX, long maxZ) {
        final Set<RoadKey> out = new LinkedHashSet<>();
        for (int k = 0; k < kinds.size(); ++k) {
            final RoadKind kind = kinds.get(k);
            final long far = kind.maxLength();
            final List<Site> inside = sitesIn(siteSets[k], minX, minZ, maxX, maxZ);
            if (kind.link() == RoadKind.Link.NEAREST) {
                for (Site a : inside) {
                    final Site b = nearest(k, a);
                    if (b != null && joins(k, a, b)) {
                        out.add(RoadKey.of(k, a, b));
                    }
                }
                continue;
            }
            final List<Site> around =
                    sitesIn(siteSets[k], minX - far, minZ - far, maxX + far, maxZ + far);
            for (Site a : inside) {
                for (Site b : around) {
                    if (joins(k, a, b)) {
                        out.add(RoadKey.of(k, a, b));
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * Describe a road's ends, for the command line tools.
     *
     * @param key The road.
     * @return Its ends' sets and cells.
     */
    String describe(@NonNull RoadKey key) {
        return String.format(
                "%s from %s cell %d %d to %s cell %d %d",
                kinds.get(key.kind()).id(),
                structures.sets().get(key.setA()).id(),
                key.ax(),
                key.az(),
                structures.sets().get(key.setB()).id(),
                key.bx(),
                key.bz());
    }

    // Routes and beds

    /**
     * Work out a road's route and bed.
     *
     * @param key The road.
     * @return The route.
     */
    private Route route(RoadKey key) {
        final Site a = end(key, false);
        final Site b = end(key, true);
        if (a == null || b == null) {
            return Route.none(key, 0, 0, "an end holds no settlement");
        }
        final double straight = distance(a, b);
        if (!joins(key.kind(), a, b)) {
            return Route.none(key, straight, 0, "the kind doesn't join them");
        }
        final RoadKind kind = kinds.get(key.kind());
        final long[] from = a.endToward(b.x(), b.z());
        final long[] to = b.endToward(a.x(), a.z());
        final long margin = margin(straight);
        final RoadRouter.Area corridor =
                new RoadRouter.Area(
                        Math.min(from[0], to[0]) - margin,
                        Math.min(from[2], to[2]) - margin,
                        Math.max(from[0], to[0]) + margin,
                        Math.max(from[2], to[2]) + margin);
        final RoadRouter.Result found =
                RoadRouter.route(
                        probe,
                        new long[] {from[0], from[2]},
                        new long[] {to[0], to[2]},
                        corridor,
                        houses(a, b),
                        kind.maxGrade(),
                        fords(kind),
                        kind.bridge() == null ? 0 : kind.bridge().maxSpan());
        if (found.points() == null) {
            return Route.none(key, straight, found.visits(), found.reason());
        }
        return bed(key, kind, found.points(), from[1], to[1], straight, found.visits());
    }

    /**
     * Whether a kind of road fords shallow water rather than bridging it.
     *
     * @param kind The kind.
     * @return True if it fords.
     */
    private static boolean fords(RoadKind kind) {
        return kind.width() <= RoadRouter.FORD_WIDTH;
    }

    /**
     * The houses a route keeps out of: its two settlements' pieces. Other settlements in its way
     * aren't looked at, since fitting every one in a corridor kilometers long costs far more than
     * the route; where it crosses one, it isn't laid inside their pieces.
     *
     * @param a One end.
     * @param b The other.
     * @return Each piece's box, widened.
     */
    private List<RoadRouter.Area> houses(Site a, Site b) {
        final List<RoadRouter.Area> out = new ArrayList<>();
        for (Site site : List.of(a, b)) {
            for (Structures.Instance piece :
                    structures.placement(site.set(), site.cellX(), site.cellZ()).pieces()) {
                final Structures.Footprint box = piece.bounds();
                out.add(
                        new RoadRouter.Area(
                                box.minX() - HOUSE_CLEAR,
                                box.minZ() - HOUSE_CLEAR,
                                box.maxX() + HOUSE_CLEAR,
                                box.maxZ() + HOUSE_CLEAR));
            }
        }
        return out;
    }

    /**
     * Turn a route's points into its bed: a smooth line a block apart, and the height along it.
     *
     * @param key The road.
     * @param kind Its kind.
     * @param points The route's points, {x, z}.
     * @param fromY The lane's height at its start.
     * @param toY The lane's height at its end.
     * @param straight How far apart its ends are.
     * @param visits How many points its search looked at.
     * @return The route.
     */
    private Route bed(
            RoadKey key,
            RoadKind kind,
            List<long[]> points,
            long fromY,
            long toY,
            double straight,
            int visits) {
        // Smooth the grid's corners, keeping the ends
        final int count = points.size();
        double[] px = new double[count];
        double[] pz = new double[count];
        for (int i = 0; i < count; ++i) {
            px[i] = points.get(i)[0];
            pz[i] = points.get(i)[1];
        }
        for (int pass = 0; pass < SMOOTH_PASSES; ++pass) {
            final double[] nx = px.clone();
            final double[] nz = pz.clone();
            for (int i = 1; i < count - 1; ++i) {
                nx[i] = (px[i - 1] + 2 * px[i] + px[i + 1]) / 4;
                nz[i] = (pz[i - 1] + 2 * pz[i] + pz[i + 1]) / 4;
            }
            px = nx;
            pz = nz;
        }
        final List<double[]> corners = switchbacks(px, pz, kind);
        final int cornerCount = corners.size();
        px = new double[cornerCount];
        pz = new double[cornerCount];
        for (int i = 0; i < cornerCount; ++i) {
            px[i] = corners.get(i)[0];
            pz[i] = corners.get(i)[1];
        }
        // A spline through them, a block apart
        final List<double[]> line = new ArrayList<>();
        for (int i = 0; i < cornerCount - 1; ++i) {
            final int before = Math.max(0, i - 1);
            final int after = Math.min(cornerCount - 1, i + 2);
            final double length = Math.hypot(px[i + 1] - px[i], pz[i + 1] - pz[i]);
            final int steps = Math.max(1, (int) Math.ceil(length));
            for (int t = 0; t < steps; ++t) {
                final double u = (double) t / steps;
                line.add(
                        new double[] {
                            spline(px[before], px[i], px[i + 1], px[after], u),
                            spline(pz[before], pz[i], pz[i + 1], pz[after], u)
                        });
            }
        }
        line.add(new double[] {px[cornerCount - 1], pz[cornerCount - 1]});
        final int n = line.size();
        final double[] xs = new double[n];
        final double[] zs = new double[n];
        final double[] ground = new double[n];
        final int[] grounds = new int[n];
        final boolean[] wet = new boolean[n];
        final boolean fords = fords(kind);
        for (int i = 0; i < n; ++i) {
            xs[i] = line.get(i)[0];
            zs[i] = line.get(i)[1];
            final TerrainProbe.Column column =
                    probe.column((int) Math.round(xs[i]), (int) Math.round(zs[i]));
            if (column.ground() == TerrainProbe.NONE) {
                ground[i] = Double.NaN;
                grounds[i] = Integer.MIN_VALUE;
                continue;
            }
            // Over water a bridge stands high enough for a boat
            ground[i] = RoadRouter.level(column, fords);
            grounds[i] = column.ground();
            wet[i] = ground[i] != column.ground();
        }
        fillGaps(ground, fromY, toY);
        // Average the ground along it, then blend to the lanes' heights at the ends
        final double[] smooth = new double[n];
        double sum = 0;
        int window = 0;
        for (int i = 0; i < n; ++i) {
            while (window < n && window <= i + BED_SMOOTH) {
                sum += ground[window++];
            }
            final int low = i - BED_SMOOTH - 1;
            if (low >= 0) {
                sum -= ground[low];
            }
            smooth[i] = sum / (window - Math.max(0, low + 1));
        }
        final double[] heights = new double[n];
        for (int i = 0; i < n; ++i) {
            double height = smooth[i];
            if (i < END_BLEND) {
                height = fromY + (height - fromY) * i / END_BLEND;
            }
            if (n - 1 - i < END_BLEND) {
                height = toY + (height - toY) * (n - 1 - i) / END_BLEND;
            }
            heights[i] = height;
        }
        // Held to the greatest grade: the ground held to it from each end, averaged so it cuts and
        // fills about evenly, then held to it from each end again for the lanes' heights
        heights[0] = fromY;
        heights[n - 1] = toY;
        final double grade = kind.maxGrade();
        final double[] forward = heights.clone();
        final double[] back = heights.clone();
        clampForward(forward, xs, zs, grade);
        clampBack(back, xs, zs, grade);
        for (int i = 0; i < n; ++i) {
            heights[i] = (forward[i] + back[i]) / 2;
        }
        heights[0] = fromY;
        clampForward(heights, xs, zs, grade);
        heights[n - 1] = toY;
        clampBack(heights, xs, zs, grade);
        final int[] beds = new int[n];
        for (int i = 0; i < n; ++i) {
            beds[i] = (int) Math.round(heights[i]);
        }
        // Bridges over water and where the bed stands too high to fill under, a little past each
        final boolean[] bridges = new boolean[n];
        if (kind.bridge() != null) {
            for (int i = 0; i < n; ++i) {
                if (wet[i] || beds[i] - ground[i] > FILL_LIMIT) {
                    for (int j = Math.max(0, i - BRIDGE_EXTRA);
                            j <= Math.min(n - 1, i + BRIDGE_EXTRA);
                            ++j) {
                        bridges[j] = true;
                    }
                }
            }
        }
        int deepest = 0;
        int outside = 0;
        for (int i = 0; i < n; ++i) {
            final int off = (int) Math.round(beds[i] - ground[i]);
            if (bridges[i]) {
                continue;
            }
            deepest = Math.max(deepest, Math.abs(off));
            if (off > FILL_LIMIT || -off > CUT_LIMIT) {
                ++outside;
            }
            grounds[i] = (int) Math.round(ground[i]);
        }
        return finish(
                key, kind, xs, zs, beds, grounds, bridges, straight, visits, deepest, outside);
    }

    /**
     * Hold heights along a line to a grade, from its start: each no more than the grade above or
     * below the one before.
     *
     * @param heights The heights, changed in place.
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param grade The greatest grade.
     */
    private static void clampForward(double[] heights, double[] xs, double[] zs, double grade) {
        for (int i = 1; i < heights.length; ++i) {
            final double run = Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
            heights[i] =
                    Math.clamp(
                            heights[i], heights[i - 1] - grade * run, heights[i - 1] + grade * run);
        }
    }

    /**
     * Hold heights along a line to a grade, from its end.
     *
     * @param heights The heights, changed in place.
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param grade The greatest grade.
     */
    private static void clampBack(double[] heights, double[] xs, double[] zs, double grade) {
        for (int i = heights.length - 2; i >= 0; --i) {
            final double run = Math.hypot(xs[i + 1] - xs[i], zs[i + 1] - zs[i]);
            heights[i] =
                    Math.clamp(
                            heights[i], heights[i + 1] - grade * run, heights[i + 1] + grade * run);
        }
    }

    /**
     * Replace each stretch of a route that climbs faster than its kind's greatest grade with
     * switchbacks: legs back and forth across the climb, long enough together to make it at that
     * grade.
     *
     * @param px The route's points' x.
     * @param pz The route's points' z.
     * @param kind The road's kind.
     * @return The route's corners, {x, z}.
     */
    private List<double[]> switchbacks(double[] px, double[] pz, RoadKind kind) {
        final int count = px.length;
        final double[] heights = new double[count];
        for (int i = 0; i < count; ++i) {
            final TerrainProbe.Column column =
                    probe.column((int) Math.round(px[i]), (int) Math.round(pz[i]));
            heights[i] =
                    column.ground() == TerrainProbe.NONE
                            ? (i > 0 ? heights[i - 1] : 0)
                            : column.ground();
        }
        final double grade = kind.maxGrade();
        final double least = kind.width() + TURN_ROOM;
        final List<double[]> out = new ArrayList<>();
        out.add(new double[] {px[0], pz[0]});
        int i = 0;
        while (i < count - 1) {
            // The run of steep steps from here, if any
            int end = i;
            while (end < count - 1
                    && Math.abs(heights[end + 1] - heights[end])
                            > grade * Math.hypot(px[end + 1] - px[end], pz[end + 1] - pz[end])) {
                ++end;
            }
            if (end == i) {
                out.add(new double[] {px[i + 1], pz[i + 1]});
                ++i;
                continue;
            }
            final double dx = px[end] - px[i];
            final double dz = pz[end] - pz[i];
            final double across = Math.hypot(dx, dz);
            final double needed = Math.abs(heights[end] - heights[i]) / grade;
            if (across < 1 || needed <= across * SWITCHBACK_SLACK) {
                for (int j = i + 1; j <= end; ++j) {
                    out.add(new double[] {px[j], pz[j]});
                }
                i = end;
                continue;
            }
            // Legs of equal length, as many as keeps each turn's swing between the least and most
            int legs = Math.max(1, (int) Math.ceil(needed / (2 * MAX_SWING)));
            while (legs > 1 && swing(needed, across, legs) < least) {
                --legs;
            }
            final double swing = Math.min(MAX_SWING, swing(needed, across, legs));
            final double ux = dx / across;
            final double uz = dz / across;
            for (int leg = 0; leg < legs; ++leg) {
                final double along = across * (leg + 0.5) / legs;
                final double side = (leg % 2 == 0 ? swing : -swing);
                out.add(
                        new double[] {
                            px[i] + ux * along - uz * side, pz[i] + uz * along + ux * side
                        });
            }
            out.add(new double[] {px[end], pz[end]});
            i = end;
        }
        return out;
    }

    /**
     * How far each turn of some switchbacks swings out from the straight line up a climb.
     *
     * @param needed How long the climb has to be at the greatest grade.
     * @param across How far the climb goes straight.
     * @param legs How many legs.
     * @return The distance out from the line, in blocks.
     */
    private static double swing(double needed, double across, int legs) {
        final double leg = needed / legs;
        final double ahead = across / legs;
        return Math.sqrt(Math.max(0, leg * leg - ahead * ahead)) / 2;
    }

    /**
     * Fill points with no ground from their neighbors.
     *
     * @param ground The ground at each point, NaN where there is none.
     * @param fromY The height at the start, for a gap there.
     * @param toY The height at the end, for a gap there.
     */
    private static void fillGaps(double[] ground, long fromY, long toY) {
        final int n = ground.length;
        int last = -1;
        for (int i = 0; i < n; ++i) {
            if (Double.isNaN(ground[i])) {
                continue;
            }
            final double before = last < 0 ? fromY : ground[last];
            for (int j = last + 1; j < i; ++j) {
                ground[j] = before + (ground[i] - before) * (j - last) / (i - last);
            }
            last = i;
        }
        final double before = last < 0 ? fromY : ground[last];
        for (int j = last + 1; j < n; ++j) {
            ground[j] = before + (toY - before) * (j - last) / (n - last);
        }
    }

    /**
     * A point on a Catmull-Rom spline.
     *
     * @param p0 The point before the segment.
     * @param p1 The segment's start.
     * @param p2 The segment's end.
     * @param p3 The point after it.
     * @param t How far along the segment, from 0 to 1.
     * @return The value.
     */
    private static double spline(double p0, double p1, double p2, double p3, double t) {
        final double t2 = t * t;
        final double t3 = t2 * t;
        return 0.5
                * (2 * p1
                        + (-p0 + p2) * t
                        + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2
                        + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
    }

    /**
     * Put together a route from its bed: its bounds, stretches, footprints and index.
     *
     * @param key The road.
     * @param kind Its kind.
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param beds Each point's bed height.
     * @param grounds The ground's height at each point.
     * @param bridges Whether each point is on a bridge.
     * @param straight How far apart its ends are.
     * @param visits How many points its search looked at.
     * @param deepest How far its bed is from the ground at most.
     * @param outside How many of its points are further than its earthworks reach.
     * @return The route.
     */
    private Route finish(
            RoadKey key,
            RoadKind kind,
            double[] xs,
            double[] zs,
            int[] beds,
            int[] grounds,
            boolean[] bridges,
            double straight,
            int visits,
            int deepest,
            int outside) {
        final int n = xs.length;
        final double half = kind.width() / 2.0;
        final int reach = (int) Math.ceil(half) + SLOPE;
        final List<Structures.Footprint> stretches = new ArrayList<>();
        for (int start = 0; start < n; start += STRETCH) {
            stretches.add(box(xs, zs, beds, start, Math.min(n, start + STRETCH), reach, true));
        }
        final List<Structures.Footprint> footprints = new ArrayList<>();
        final int edge = (int) Math.ceil(half);
        for (int start = 0; start < n; start += FOOTPRINT_POINTS) {
            footprints.add(
                    box(xs, zs, beds, start, Math.min(n, start + FOOTPRINT_POINTS), edge, false));
        }
        final Structures.Footprint bounds = box(xs, zs, beds, 0, n, reach, true);
        final Map<Long, List<Integer>> cells = new HashMap<>();
        for (int i = 0; i < n; ++i) {
            cells.computeIfAbsent(
                            column(
                                    Math.floorDiv((long) Math.floor(xs[i]), World.CHUNK_SIZE),
                                    Math.floorDiv((long) Math.floor(zs[i]), World.CHUNK_SIZE)),
                            c -> new ArrayList<>())
                    .add(i);
        }
        final Map<Long, int[]> index = new HashMap<>();
        cells.forEach(
                (cell, list) ->
                        index.put(cell, list.stream().mapToInt(Integer::intValue).toArray()));
        double length = 0;
        double steepest = 0;
        final int span = World.CHUNK_SIZE;
        for (int i = 1; i < n; ++i) {
            length += Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        for (int i = span; i < n; ++i) {
            steepest = Math.max(steepest, Math.abs(beds[i] - beds[i - span]) / (double) span);
        }
        return new Route(
                key,
                xs,
                zs,
                beds,
                grounds,
                bridges,
                bounds,
                List.copyOf(stretches),
                List.copyOf(footprints),
                Map.copyOf(index),
                length,
                straight,
                steepest,
                deepest,
                outside,
                visits,
                null);
    }

    /**
     * The box around some of a bed's points.
     *
     * @param xs Each point's x.
     * @param zs Each point's z.
     * @param beds Each point's bed height.
     * @param from The first point.
     * @param until Past the last point.
     * @param reach How far across it reaches past the points.
     * @param works Whether to take in the earthworks above and below, or only the bed.
     * @return The box.
     */
    private static Structures.Footprint box(
            double[] xs, double[] zs, int[] beds, int from, int until, int reach, boolean works) {
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int i = from; i < until; ++i) {
            minX = Math.min(minX, xs[i]);
            maxX = Math.max(maxX, xs[i]);
            minZ = Math.min(minZ, zs[i]);
            maxZ = Math.max(maxZ, zs[i]);
            minY = Math.min(minY, beds[i]);
            maxY = Math.max(maxY, beds[i]);
        }
        return new Structures.Footprint(
                (long) Math.floor(minX) - reach,
                minY - (works ? FILL_LIMIT + SLOPE + 1 : 1),
                (long) Math.floor(minZ) - reach,
                (long) Math.ceil(maxX) + reach,
                maxY + (works ? CUT_LIMIT + SLOPE + HEADROOM : HEADROOM),
                (long) Math.ceil(maxZ) + reach);
    }

    /**
     * Pack a column of chunks.
     *
     * @param cx Its x, in chunks.
     * @param cz Its z, in chunks.
     * @return The key.
     */
    private static long column(long cx, long cz) {
        return (cz << Integer.SIZE) | (cx & 0xffff_ffffL);
    }

    // Laying

    /**
     * Lay out one stretch of a road's blocks, sorted by chunk: every column whose nearest bed point
     * is in the stretch.
     *
     * @param key The stretch.
     * @return Its blocks in each chunk it reaches.
     */
    private Map<ChunkPos, Part> layout(StretchKey key) {
        final Route route = routes.get(key.road());
        final RoadKind kind = kinds.get(key.road().kind());
        final Structures.Footprint area = route.stretches().get(key.stretch());
        final int first = key.stretch() * STRETCH;
        final int last = Math.min(route.xs().length, first + STRETCH) - 1;
        final double half = kind.width() / 2.0;
        final double reach = half + SLOPE;
        final List<Structures.Footprint> houses = structures.pieceBounds(area);
        final Map<ChunkPos, List<Integer>> indices = new HashMap<>();
        final Map<ChunkPos, List<Block>> blocks = new HashMap<>();
        for (long z = area.minZ(); z <= area.maxZ(); ++z) {
            for (long x = area.minX(); x <= area.maxX(); ++x) {
                final int nearest = nearest(route, x, z, reach);
                if (nearest < first || nearest > last) {
                    continue;
                }
                final double distance =
                        Math.hypot(x - route.xs()[nearest], z - route.zs()[nearest]);
                final int bed = route.beds()[nearest];
                if (insideAny(houses, x, bed, z)) {
                    continue;
                }
                if (route.bridges()[nearest]) {
                    if (distance <= half && kind.bridge() != null) {
                        layBridge(
                                indices, blocks, kind.bridge(), x, z, bed, distance, half, nearest);
                    }
                    continue;
                }
                layColumn(indices, blocks, kind, x, z, bed, distance, half);
            }
        }
        final Map<ChunkPos, Part> out = new HashMap<>();
        indices.forEach(
                (pos, list) ->
                        out.put(
                                pos,
                                new Part(
                                        list.stream().mapToInt(Integer::intValue).toArray(),
                                        blocks.get(pos).toArray(new Block[0]))));
        return out;
    }

    /**
     * The bed point nearest a column, within some distance.
     *
     * @param route The road.
     * @param x The column's x.
     * @param z The column's z.
     * @param reach How far to look.
     * @return The point's index, or -1 if none is that near.
     */
    private static int nearest(Route route, long x, long z, double reach) {
        int best = -1;
        double bestDistance = reach * reach;
        final long low = Math.floorDiv(x - (long) Math.ceil(reach) - 1, World.CHUNK_SIZE);
        final long high = Math.floorDiv(x + (long) Math.ceil(reach) + 1, World.CHUNK_SIZE);
        final long lowZ = Math.floorDiv(z - (long) Math.ceil(reach) - 1, World.CHUNK_SIZE);
        final long highZ = Math.floorDiv(z + (long) Math.ceil(reach) + 1, World.CHUNK_SIZE);
        for (long cz = lowZ; cz <= highZ; ++cz) {
            for (long cx = low; cx <= high; ++cx) {
                final int[] points = route.index().get(column(cx, cz));
                if (points == null) {
                    continue;
                }
                for (int i : points) {
                    final double dx = x - route.xs()[i];
                    final double dz = z - route.zs()[i];
                    final double distance = dx * dx + dz * dz;
                    if (distance < bestDistance || (distance == bestDistance && i < best)) {
                        bestDistance = distance;
                        best = i;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Lay one column: the bed and what is under and over it, or the earthworks beside it.
     *
     * @param indices The blocks' indices by chunk.
     * @param blocks The blocks by chunk.
     * @param kind The road's kind.
     * @param x The column's x.
     * @param z The column's z.
     * @param bed The bed's height: where a walker stands.
     * @param distance How far the column is from the road's middle.
     * @param half Half the road's width.
     */
    private void layColumn(
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks,
            RoadKind kind,
            long x,
            long z,
            int bed,
            double distance,
            double half) {
        final long high = (long) bed + CUT_LIMIT + SLOPE + HEADROOM;
        final long low = (long) bed - FILL_LIMIT - SLOPE - 1;
        final long ground = ground(x, z, high, low);
        if (distance <= half) {
            final Block surface =
                    kind.edge() != null && distance > half - 1 ? kind.edge() : kind.surface();
            if (ground == Long.MAX_VALUE || ground > bed) {
                clear(indices, blocks, x, z, bed, Math.min(ground, high + 1) - 1);
            }
            for (long y = bed; y < bed + HEADROOM; ++y) {
                if (solid(x, y, z)) {
                    add(indices, blocks, x, y, z, World.AIR);
                }
            }
            final long bottom =
                    ground == Long.MIN_VALUE
                            ? bed - FILL_LIMIT
                            : Math.max(ground, bed - FILL_LIMIT);
            for (long y = bottom; y < bed - 1; ++y) {
                add(indices, blocks, x, y, z, kind.fill());
            }
            add(indices, blocks, x, bed - 1, z, surface);
            return;
        }
        final int out = (int) Math.ceil(distance - half);
        if (ground == Long.MIN_VALUE) {
            return;
        }
        if (ground == Long.MAX_VALUE || ground > bed + out) {
            // A cutting: cleared down to the slope, topped like the ground was
            final long top = Math.min(ground, high + 1);
            final Block cover = ground == Long.MAX_VALUE ? null : block(x, ground - 1, z);
            clear(indices, blocks, x, z, bed + out, top - 1);
            if (cover != null && solid(x, bed + out - 1L, z)) {
                add(indices, blocks, x, bed + out - 1L, z, cover);
            }
        } else if (ground < bed - out && ground >= bed - out - FILL_LIMIT) {
            // An embankment: filled up to the slope, topped like the ground was
            final Block cover = block(x, ground - 1, z);
            for (long y = ground; y < bed - out - 1; ++y) {
                add(indices, blocks, x, y, z, kind.fill());
            }
            add(indices, blocks, x, bed - out - 1L, z, cover);
        }
    }

    /**
     * Lay one column of a bridge: its deck and railing, the air over it, and its pier if one stands
     * here, down to the ground.
     *
     * @param indices The blocks' indices by chunk.
     * @param blocks The blocks by chunk.
     * @param bridge What the bridge is made of.
     * @param x The column's x.
     * @param z The column's z.
     * @param bed The bed's height: where a walker stands.
     * @param distance How far the column is from the road's middle.
     * @param half Half the road's width.
     * @param point The bed point it belongs to.
     */
    private void layBridge(
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks,
            RoadKind.Bridge bridge,
            long x,
            long z,
            int bed,
            double distance,
            double half,
            int point) {
        clear(indices, blocks, x, z, bed, (long) bed + HEADROOM - 1);
        add(indices, blocks, x, bed - 1L, z, bridge.deck());
        if (bridge.railing() != null && distance > half - 1) {
            add(indices, blocks, x, bed, z, bridge.railing());
        }
        if (point % PIER_SPACING != 0) {
            return;
        }
        for (long y = bed - 2L; y > bed - 2L - PIER_DEPTH && !solid(x, y, z); --y) {
            add(indices, blocks, x, y, z, bridge.pier());
        }
    }

    /**
     * Clear the solid blocks in part of a column.
     *
     * @param indices The blocks' indices by chunk.
     * @param blocks The blocks by chunk.
     * @param x The column's x.
     * @param z The column's z.
     * @param from The lowest position.
     * @param to The highest position.
     */
    private void clear(
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks,
            long x,
            long z,
            long from,
            long to) {
        for (long y = from; y <= to; ++y) {
            if (solid(x, y, z)) {
                add(indices, blocks, x, y, z, World.AIR);
            }
        }
    }

    /**
     * Find the top of the ground in a column: looking down, the first open position with solid
     * ground under it. Water is open.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param from The highest position to look at.
     * @param to The lowest position to look at.
     * @return The open position; {@link Long#MAX_VALUE} if the column is solid from the top, or
     *     {@link Long#MIN_VALUE} if it is open all the way.
     */
    private long ground(long x, long z, long from, long to) {
        for (long y = from; y >= to; --y) {
            if (solid(x, y, z)) {
                return y == from ? Long.MAX_VALUE : y + 1;
            }
        }
        return Long.MIN_VALUE;
    }

    /**
     * Whether a position holds solid ground, as the terrain and block rules make it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if solid: not air or a fluid.
     */
    private boolean solid(long x, long y, long z) {
        final Block here = block(x, y, z);
        return !World.AIR.equals(here) && !fluidBlocks.contains(here.getName());
    }

    /**
     * The block at a position, as the terrain and block rules make it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private Block block(long x, long y, long z) {
        final int mask = World.CHUNK_SIZE - 1;
        return base.apply(ChunkPos.containing(x, y, z))
                .getBlock((int) x & mask, (int) y & mask, (int) z & mask);
    }

    /**
     * Whether a position is inside any of some boxes.
     *
     * @param boxes The boxes.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if inside one.
     */
    private static boolean insideAny(List<Structures.Footprint> boxes, long x, long y, long z) {
        for (int i = 0; i < boxes.size(); ++i) {
            final Structures.Footprint box = boxes.get(i);
            if (x >= box.minX()
                    && x <= box.maxX()
                    && z >= box.minZ()
                    && z <= box.maxZ()
                    && y + HEADROOM >= box.minY()
                    && y - FILL_LIMIT <= box.maxY()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Add a block to a layout.
     *
     * @param indices The blocks' indices by chunk.
     * @param blocks The blocks by chunk.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param block The block.
     */
    private static void add(
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks,
            long x,
            long y,
            long z,
            Block block) {
        final ChunkPos pos = ChunkPos.containing(x, y, z);
        final int mask = World.CHUNK_SIZE - 1;
        indices.computeIfAbsent(pos, p -> new ArrayList<>())
                .add(Chunk.index((int) x & mask, (int) y & mask, (int) z & mask));
        blocks.computeIfAbsent(pos, p -> new ArrayList<>()).add(block);
    }

    /**
     * Write a stretch's part into a chunk.
     *
     * @param chunk The chunk.
     * @param part The part.
     */
    private static void write(Chunk chunk, Part part) {
        final int size = World.CHUNK_SIZE;
        for (int i = 0; i < part.indices().length; ++i) {
            final int index = part.indices()[i];
            chunk.setBlock(
                    index % size, index / (size * size), index / size % size, part.blocks()[i]);
        }
    }
}
