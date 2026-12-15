package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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

    /**
     * How much longer switchbacks are than their climb needs at the greatest grade, so the bed can
     * follow the ground rather than climb at the greatest grade all the way, and its turns, which
     * cut corners, don't leave it short.
     */
    private static final double LEG_SLACK = 1.1;

    /** How far each way from a switchback's turn the ground is probed for the slope, in blocks. */
    private static final int SLOPE_PROBE = 8;

    /**
     * How much the ground must rise across twice {@link #SLOPE_PROBE} for a turn to follow the
     * slope rather than swing straight out from the route, in blocks.
     */
    private static final double FLAT_RISE = 2;

    /**
     * How far along a road its steepest grade is measured over, in blocks: long enough that
     * rounding the bed to whole blocks hardly shows.
     */
    static final int GRADE_SPAN = 64;

    /**
     * How many samples per block of a stretch of the road's spline are taken to space its points.
     */
    private static final int SPLINE_MEASURE = 4;

    /**
     * How closely the level way across a slope must line up with the way straight out from the
     * route for a switchback's turn to follow it, as the cosine of the angle between them.
     */
    private static final double LEVEL_ACROSS = 0.5;

    /**
     * The most points between two runs of a tunnel that are tunnel too, so a dip in a ridge doesn't
     * open a skylight.
     */
    static final int TUNNEL_JOIN = 16;

    /** The fewest points a tunnel runs; shorter runs stay cuttings. */
    static final int TUNNEL_MIN = 8;

    /** How high above the bed a tunnel's lights hang. */
    static final int LIGHT_HEIGHT = 2;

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
     * @param tunnels Whether each point is in a tunnel.
     * @param bounds Every block it can change, or null.
     * @param stretches Each stretch's bounds.
     * @param footprints Where later layers keep away: its bed, in short boxes.
     * @param index The points near each 16 by 16 column of the world, by packed column.
     * @param length How long it is, in blocks.
     * @param straight How far apart its ends are, in blocks.
     * @param steepest Its steepest grade over any {@link #GRADE_SPAN} blocks along it.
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
            boolean[] tunnels,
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
                    key, null, null, null, null, null, null, null, List.of(), List.of(), Map.of(),
                    0, straight, 0, 0, 0, visits, reason);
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
        // Smooth the grid's corners, keeping the ends and the tunnels' ends
        final int count = points.size();
        double[] px = new double[count];
        double[] pz = new double[count];
        final boolean[] kept = new boolean[count];
        for (int i = 0; i < count; ++i) {
            px[i] = points.get(i)[0];
            pz[i] = points.get(i)[1];
            if (through(points.get(i))) {
                kept[i] = true;
                kept[i - 1] = true;
            }
        }
        for (int pass = 0; pass < SMOOTH_PASSES; ++pass) {
            final double[] nx = px.clone();
            final double[] nz = pz.clone();
            for (int i = 1; i < count - 1; ++i) {
                if (kept[i]) {
                    continue;
                }
                nx[i] = (px[i - 1] + 2 * px[i] + px[i + 1]) / 4;
                nz[i] = (pz[i - 1] + 2 * pz[i] + pz[i + 1]) / 4;
            }
            px = nx;
            pz = nz;
        }
        // Switchbacks whose legs would run under the ground are left out: the road goes straight
        // through instead
        final Set<Integer> unfolded = new HashSet<>();
        Shape shape = shape(kind, px, pz, fromY, toY, unfolded);
        while (!unfolded.containsAll(shape.buried())) {
            unfolded.addAll(shape.buried());
            shape = shape(kind, px, pz, fromY, toY, unfolded);
        }
        final int n = shape.xs().length;
        final double[] xs = shape.xs();
        final double[] zs = shape.zs();
        final int[] beds = shape.beds();
        final double[] ground = shape.ground();
        final int[] grounds = shape.grounds();
        final boolean[] bridges = shape.bridges();
        final boolean[] tunnels = shape.tunnels();
        int deepest = 0;
        int outside = 0;
        for (int i = 0; i < n; ++i) {
            final int off = (int) Math.round(beds[i] - ground[i]);
            if (bridges[i] || tunnels[i]) {
                continue;
            }
            deepest = Math.max(deepest, Math.abs(off));
            if (off > FILL_LIMIT || -off > CUT_LIMIT) {
                ++outside;
            }
            grounds[i] = (int) Math.round(ground[i]);
        }
        return finish(
                key, kind, xs, zs, beds, grounds, bridges, tunnels, straight, visits, deepest,
                outside);
    }

    /**
     * The folded run a corner belongs to.
     *
     * @param corner The corner, {x, z} or {x, z, run}.
     * @return The run's first point, or -1.
     */
    private static int fold(double[] corner) {
        return corner.length > 2 ? (int) corner[2] : -1;
    }

    /**
     * Whether the search reached a point of a route through a tunnel from the point before it.
     *
     * @param point The point, {x, z, through}.
     * @return True if a tunnel leads to it.
     */
    private static boolean through(long[] point) {
        return point.length > 2 && point[2] == RoadRouter.THROUGH;
    }

    /**
     * Which points of a bed are in a tunnel: those deeper under the ground than a cutting goes,
     * with short gaps between them closed and short runs of them left as cuttings.
     *
     * @param beds Each point's bed.
     * @param ground The ground at each point.
     * @param bridges Whether each point is on a bridge.
     * @return Whether each point is in a tunnel.
     */
    static boolean[] tunnels(int[] beds, double[] ground, boolean[] bridges) {
        final int n = beds.length;
        final boolean[] out = new boolean[n];
        for (int i = 0; i < n; ++i) {
            out[i] = !bridges[i] && ground[i] - beds[i] > CUT_LIMIT;
        }
        // Close short gaps between runs, where nothing is bridged
        int last = -1;
        for (int i = 0; i < n; ++i) {
            if (!out[i]) {
                continue;
            }
            if (last >= 0 && i - last - 1 < TUNNEL_JOIN) {
                boolean dry = true;
                for (int j = last + 1; j < i; ++j) {
                    dry &= !bridges[j];
                }
                for (int j = last + 1; dry && j < i; ++j) {
                    out[j] = true;
                }
            }
            last = i;
        }
        // Leave short runs as cuttings
        int start = -1;
        for (int i = 0; i <= n; ++i) {
            final boolean in = i < n && out[i];
            if (in && start < 0) {
                start = i;
            } else if (!in && start >= 0) {
                if (i - start < TUNNEL_MIN) {
                    for (int j = start; j < i; ++j) {
                        out[j] = false;
                    }
                }
                start = -1;
            }
        }
        return out;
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
     * A road's bed along its corners.
     *
     * @param xs Each point's x, a block apart along it.
     * @param zs Each point's z.
     * @param beds Each point's bed.
     * @param ground The height the road crosses each point at by the probe, ground or water.
     * @param grounds The ground's height at each point, by the probe.
     * @param bridges Whether each point is on a bridge.
     * @param tunnels Whether each point is in a tunnel.
     * @param buried The folded runs, by their first point, with a leg or turn in a tunnel.
     */
    private record Shape(
            double[] xs,
            double[] zs,
            int[] beds,
            double[] ground,
            int[] grounds,
            boolean[] bridges,
            boolean[] tunnels,
            Set<Integer> buried) {}

    /**
     * Lay a road's bed along its smoothed points: switchbacks where it climbs too fast, a spline
     * through the corners a block apart, the ground under it averaged and held to its grade, and
     * its bridges and tunnels.
     *
     * @param kind The road's kind.
     * @param px The smoothed points' x.
     * @param pz The smoothed points' z.
     * @param fromY The start's height.
     * @param toY The goal's height.
     * @param unfolded The steep runs, by their first point, to go straight up rather than fold.
     * @return The bed.
     */
    private Shape shape(
            RoadKind kind, double[] px, double[] pz, long fromY, long toY, Set<Integer> unfolded) {
        final List<double[]> corners = switchbacks(px, pz, kind, unfolded);
        final int cornerCount = corners.size();
        final double[] cx = new double[cornerCount];
        final double[] cz = new double[cornerCount];
        for (int i = 0; i < cornerCount; ++i) {
            cx[i] = corners.get(i)[0];
            cz[i] = corners.get(i)[1];
        }
        // A spline through them, a block apart
        final List<double[]> line = new ArrayList<>();
        final List<Integer> segments = new ArrayList<>();
        for (int i = 0; i < cornerCount - 1; ++i) {
            final int before = Math.max(0, i - 1);
            final int after = Math.min(cornerCount - 1, i + 2);
            // Points a block or less apart along the curve itself, which bulges past the straight
            // line at tight turns and doesn't move evenly with its parameter
            final double chord = Math.hypot(cx[i + 1] - cx[i], cz[i + 1] - cz[i]);
            final int samples = Math.max(1, (int) Math.ceil(chord) * SPLINE_MEASURE);
            final double[] sx = new double[samples + 1];
            final double[] sz = new double[samples + 1];
            final double[] at = new double[samples + 1];
            for (int t = 0; t <= samples; ++t) {
                final double u = (double) t / samples;
                sx[t] = spline(cx[before], cx[i], cx[i + 1], cx[after], u);
                sz[t] = spline(cz[before], cz[i], cz[i + 1], cz[after], u);
                if (t > 0) {
                    at[t] = at[t - 1] + Math.hypot(sx[t] - sx[t - 1], sz[t] - sz[t - 1]);
                }
            }
            final int steps = Math.max(1, (int) Math.ceil(at[samples]));
            int sample = 1;
            for (int t = 0; t < steps; ++t) {
                final double target = at[samples] * t / steps;
                while (sample < samples && at[sample] < target) {
                    ++sample;
                }
                final double piece = at[sample] - at[sample - 1];
                final double f =
                        piece > 0 ? Math.clamp((target - at[sample - 1]) / piece, 0, 1) : 0;
                line.add(
                        new double[] {
                            sx[sample - 1] + (sx[sample] - sx[sample - 1]) * f,
                            sz[sample - 1] + (sz[sample] - sz[sample - 1]) * f
                        });
                segments.add(i);
            }
        }
        line.add(new double[] {cx[cornerCount - 1], cz[cornerCount - 1]});
        segments.add(cornerCount - 1);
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
        final boolean[] tunnels = tunnels(beds, ground, bridges);
        // The folded runs with a leg or turn in a tunnel
        final Set<Integer> buried = new HashSet<>();
        for (int i = 0; i < n; ++i) {
            final int segment = segments.get(i);
            if (!tunnels[i] || segment + 1 >= cornerCount) {
                continue;
            }
            final int run = fold(corners.get(segment));
            if (run >= 0 && run == fold(corners.get(segment + 1))) {
                buried.add(run);
            }
        }
        return new Shape(xs, zs, beds, ground, grounds, bridges, tunnels, buried);
    }

    /**
     * Replace each stretch of a route that climbs faster than its kind's greatest grade with
     * switchbacks: legs back and forth across the climb, long enough together to make it at that
     * grade.
     *
     * @param px The route's points' x.
     * @param pz The route's points' z.
     * @param kind The road's kind.
     * @param unfolded The steep runs, by their first point, to leave straight.
     * @return The route's corners, {x, z, run}: run is the first point of the folded run a turn or
     *     the end of its last leg belongs to, or -1.
     */
    private List<double[]> switchbacks(
            double[] px, double[] pz, RoadKind kind, Set<Integer> unfolded) {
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
            if (across < 1 || needed <= across * SWITCHBACK_SLACK || unfolded.contains(i)) {
                for (int j = i + 1; j <= end; ++j) {
                    out.add(new double[] {px[j], pz[j]});
                }
                i = end;
                continue;
            }
            // Legs of equal length, as many as keeps each turn's swing between the least and most
            final double length = needed * LEG_SLACK;
            int legs = Math.max(1, (int) Math.ceil(length / (2 * MAX_SWING)));
            while (legs > 1 && swing(length, across, legs) < least) {
                --legs;
            }
            final int first = out.size();
            addLegs(out, px, pz, heights, i, end, legs, length / legs);
            out.add(new double[] {px[end], pz[end]});
            for (int j = first; j < out.size(); ++j) {
                out.set(j, new double[] {out.get(j)[0], out.get(j)[1], i});
            }
            i = end;
        }
        return out;
    }

    /**
     * Lay the turns of some switchbacks along a steep stretch of a route. Each leg climbs an equal
     * share of the stretch's height, so legs crowd together where the ground is steepest, and each
     * turn swings out from the route along the slope there, level with where it leaves the route,
     * far enough that its leg is as long as its climb needs. Where the ground is about flat, turns
     * swing out across the way the route goes.
     *
     * @param out Where the turns go, as {x, z}.
     * @param px The route's points' x.
     * @param pz The route's points' z.
     * @param heights The ground at each of the route's points.
     * @param from The point the stretch starts at.
     * @param to The point the stretch ends at.
     * @param legs How many legs.
     * @param leg How long each leg is.
     */
    private void addLegs(
            List<double[]> out,
            double[] px,
            double[] pz,
            double[] heights,
            int from,
            int to,
            int legs,
            double leg) {
        // How far along the route, and how much it has climbed or fallen, at each point
        final int count = to - from + 1;
        final double[] distance = new double[count];
        final double[] climb = new double[count];
        for (int j = 1; j < count; ++j) {
            final int at = from + j;
            distance[j] = distance[j - 1] + Math.hypot(px[at] - px[at - 1], pz[at] - pz[at - 1]);
            climb[j] = climb[j - 1] + Math.abs(heights[at] - heights[at - 1]);
        }
        final double total = climb[count - 1];
        for (int k = 0; k < legs; ++k) {
            final double start = along(distance, climb, total * k / legs);
            final double finish = along(distance, climb, total * (k + 1) / legs);
            final double middle = along(distance, climb, total * (k + 0.5) / legs);
            final double ahead = finish - start;
            final double swing =
                    Math.min(MAX_SWING, Math.sqrt(Math.max(0, leg * leg - ahead * ahead)) / 2);
            final double side = k % 2 == 0 ? swing : -swing;
            // The point that far along, and the way the route goes there
            int j = 1;
            while (j < count - 1 && distance[j] < middle) {
                ++j;
            }
            final double piece = distance[j] - distance[j - 1];
            final double t = piece > 0 ? Math.clamp((middle - distance[j - 1]) / piece, 0, 1) : 0;
            final double x0 = px[from + j - 1];
            final double z0 = pz[from + j - 1];
            final double ux = piece > 0 ? (px[from + j] - x0) / piece : 0;
            final double uz = piece > 0 ? (pz[from + j] - z0) / piece : 0;
            final double mx = x0 + ux * piece * t;
            final double mz = z0 + uz * piece * t;
            final double[] level = level(mx, mz, -uz, ux);
            out.add(new double[] {mx + level[0] * side, mz + level[1] * side});
        }
    }

    /**
     * The level way across a slope at a point: across the way the ground falls, turned to lie on
     * the same side as a given way, or that way where the ground is about flat or has none, or
     * where the level way is far from it.
     *
     * @param x The point's x.
     * @param z The point's z.
     * @param sideX The given way's x, a unit vector with sideZ.
     * @param sideZ The given way's z.
     * @return The level way, {x, z}, a unit vector.
     */
    private double[] level(double x, double z, double sideX, double sideZ) {
        final int cx = (int) Math.round(x);
        final int cz = (int) Math.round(z);
        final int east = probe.column(cx + SLOPE_PROBE, cz).ground();
        final int west = probe.column(cx - SLOPE_PROBE, cz).ground();
        final int south = probe.column(cx, cz + SLOPE_PROBE).ground();
        final int north = probe.column(cx, cz - SLOPE_PROBE).ground();
        if (east == TerrainProbe.NONE
                || west == TerrainProbe.NONE
                || south == TerrainProbe.NONE
                || north == TerrainProbe.NONE) {
            return new double[] {sideX, sideZ};
        }
        final double gx = east - west;
        final double gz = south - north;
        final double length = Math.hypot(gx, gz);
        if (length < FLAT_RISE) {
            return new double[] {sideX, sideZ};
        }
        double lx = -gz / length;
        double lz = gx / length;
        final double facing = lx * sideX + lz * sideZ;
        if (Math.abs(facing) < LEVEL_ACROSS) {
            // The route already runs along the slope here, so swinging along it would fold the
            // road back on itself
            return new double[] {sideX, sideZ};
        }
        if (facing < 0) {
            lx = -lx;
            lz = -lz;
        }
        return new double[] {lx, lz};
    }

    /**
     * How far along a route it has climbed some height.
     *
     * @param distance How far along each point is.
     * @param climb How much it has climbed or fallen by each point, never less than the one before.
     * @param height How much climbing to look for.
     * @return The distance along the route.
     */
    private static double along(double[] distance, double[] climb, double height) {
        int j = 1;
        while (j < climb.length - 1 && climb[j] < height) {
            ++j;
        }
        final double rise = climb[j] - climb[j - 1];
        final double t = rise > 0 ? Math.clamp((height - climb[j - 1]) / rise, 0, 1) : 0;
        return distance[j - 1] + (distance[j] - distance[j - 1]) * t;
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
            boolean[] tunnels,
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
        final int span = GRADE_SPAN;
        for (int i = 1; i < n; ++i) {
            length += Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        // Over each stretch at least that long along the road
        final double[] along = new double[n];
        for (int i = 1; i < n; ++i) {
            along[i] = along[i - 1] + Math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1]);
        }
        int back = 0;
        for (int i = 1; i < n; ++i) {
            while (back + 1 < i && along[i] - along[back + 1] >= span) {
                ++back;
            }
            if (along[i] - along[back] >= span) {
                steepest =
                        Math.max(
                                steepest,
                                Math.abs(beds[i] - beds[back]) / (along[i] - along[back]));
            }
        }
        return new Route(
                key,
                xs,
                zs,
                beds,
                grounds,
                bridges,
                tunnels,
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
                if (route.tunnels()[nearest]) {
                    layTunnel(indices, blocks, kind, route, x, z, nearest, distance, half);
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
     * Lay one column of a tunnel: the bore over the road's surface with its ceiling, or the wall
     * beside it, lined if the kind has a lining. Beyond the wall the rock is left alone.
     *
     * @param indices The blocks' indices by chunk.
     * @param blocks The blocks by chunk.
     * @param kind The road's kind.
     * @param route The road.
     * @param x The column's x.
     * @param z The column's z.
     * @param point The bed point the column belongs to.
     * @param distance How far the column is from the road's middle.
     * @param half Half the road's width.
     */
    private void layTunnel(
            Map<ChunkPos, List<Integer>> indices,
            Map<ChunkPos, List<Block>> blocks,
            RoadKind kind,
            Route route,
            long x,
            long z,
            int point,
            double distance,
            double half) {
        final int bed = route.beds()[point];
        final Block lining = kind.tunnel() == null ? null : kind.tunnel().lining();
        if (distance > half) {
            if (lining != null && distance <= half + 1) {
                for (long y = bed - 1L; y <= (long) bed + HEADROOM; ++y) {
                    add(indices, blocks, x, y, z, lining);
                }
            }
            return;
        }
        final Light light = lightIn(kind, route, x, z, point);
        for (long y = bed; y < bed + HEADROOM; ++y) {
            if (light != null && y == light.y()) {
                add(indices, blocks, x, y, z, light.block());
            } else if (solid(x, y, z)) {
                add(indices, blocks, x, y, z, World.AIR);
            }
        }
        if (lining != null) {
            add(indices, blocks, x, (long) bed + HEADROOM, z, lining);
        }
        final Block surface =
                kind.edge() != null && distance > half - 1 ? kind.edge() : kind.surface();
        add(indices, blocks, x, bed - 1L, z, surface);
        // Over a cave, the floor stands on fill
        for (long y = bed - 2L; y >= bed - 1L - FILL_LIMIT && !solid(x, y, z); --y) {
            add(indices, blocks, x, y, z, kind.fill());
        }
    }

    /**
     * A light hung on a tunnel's wall.
     *
     * @param y Its height.
     * @param block The light, facing the wall.
     */
    private record Light(long y, Block block) {}

    /**
     * The light that hangs in a column of a tunnel's bore, if one does: every so far along the
     * road, on alternate walls, in the bore column beside the wall.
     *
     * @param kind The road's kind.
     * @param route The road.
     * @param x The column's x.
     * @param z The column's z.
     * @param point The bed point the column belongs to.
     * @return The light, or null.
     */
    private Light lightIn(RoadKind kind, Route route, long x, long z, int point) {
        if (kind.tunnel() == null || kind.tunnel().light() == null) {
            return null;
        }
        final int spacing = kind.tunnel().lightSpacing();
        final int reach = (int) Math.ceil(kind.width() / 2.0) + 2;
        final int first = Math.floorDiv(point - reach, spacing) * spacing;
        for (int j = Math.max(spacing, first); j <= point + reach; j += spacing) {
            if (j >= route.xs().length - 1 || !route.tunnels()[j]) {
                continue;
            }
            final long[] cell = lightCell(kind, route, j);
            if (cell != null && cell[0] == x && cell[1] == z) {
                return new Light(
                        (long) route.beds()[j] + LIGHT_HEIGHT,
                        Template.turnBlock(kind.tunnel().light(), (int) cell[2]));
            }
        }
        return null;
    }

    /**
     * Where a tunnel's light for a bed point hangs: from the road's middle, straight toward the
     * wall on its side, the last column of the bore before the wall, if the wall there holds it.
     *
     * @param kind The road's kind.
     * @param route The road.
     * @param point The bed point.
     * @return The column's x and z and the quarter turns from north to face the wall, or null.
     */
    private long[] lightCell(RoadKind kind, Route route, int point) {
        final double half = kind.width() / 2.0;
        final double dx = route.xs()[point + 1] - route.xs()[point - 1];
        final double dz = route.zs()[point + 1] - route.zs()[point - 1];
        // Alternate walls: the left of the way the road runs, then the right
        final double side = (point / kind.tunnel().lightSpacing()) % 2 == 0 ? 1 : -1;
        final double nx = dz * side;
        final double nz = -dx * side;
        final int turns;
        final int stepX;
        final int stepZ;
        if (Math.abs(nx) >= Math.abs(nz)) {
            stepX = nx > 0 ? 1 : -1;
            stepZ = 0;
            turns = nx > 0 ? 1 : 3;
        } else {
            stepX = 0;
            stepZ = nz > 0 ? 1 : -1;
            turns = nz > 0 ? 2 : 0;
        }
        long x = Math.round(route.xs()[point]);
        long z = Math.round(route.zs()[point]);
        final double reach = half + SLOPE;
        for (int k = 0; k <= half + 1; ++k) {
            final long nextX = x + stepX;
            final long nextZ = z + stepZ;
            final int next = nearest(route, nextX, nextZ, reach);
            if (next < 0 || !route.tunnels()[next]) {
                return null;
            }
            final double out = Math.hypot(nextX - route.xs()[next], nextZ - route.zs()[next]);
            if (out > half) {
                final long y = (long) route.beds()[point] + LIGHT_HEIGHT;
                final boolean held =
                        kind.tunnel().lining() != null ? out <= half + 1 : solid(nextX, y, nextZ);
                return held ? new long[] {x, z, turns} : null;
            }
            x = nextX;
            z = nextZ;
        }
        return null;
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
