package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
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

    /** How many points either way a stop's direction across the road is taken over. */
    static final int STOP_AIM = 8;

    /** How far apart along the road the spots a stop tries are, in points. */
    private static final int STOP_SHIFT = 32;

    /** How many spots a stop tries each way along the road from where it falls. */
    private static final int STOP_SHIFTS = 16;

    /** How many spots a stop at a crossing, bridge or pass tries each way from it. */
    private static final int STOP_NEAR_SHIFTS = 2;

    /** The places a stop looks for near where it falls, in order, before standing anywhere. */
    private static final List<RoadKind.Place> SPECIAL_PLACES =
            List.of(RoadKind.Place.CROSSING, RoadKind.Place.BRIDGE, RoadKind.Place.PASS);

    /** How far along the road either way a stop looks for a crossing, bridge or pass, at least. */
    private static final int STOP_LOOK = 512;

    /** How far apart along the road the points a stop looks at for a place are. */
    private static final int PLACE_STEP = 4;

    /** How near another road's bed comes to a point where roads cross, in blocks. */
    private static final double CROSS_REACH = 8;

    /** How far above both ends of the stretch looked at a pass's top is at least, in blocks. */
    private static final int PASS_RISE = 48;

    /** A pass's top keeps this fraction of the stretch looked at from each of its ends. */
    private static final int PASS_EDGE = 4;

    /**
     * How far above or below a road's bed a stop beside it may stand, by the probe, before it is
     * fitted; steeper spots are passed over.
     */
    private static final int STOP_RISE = 12;

    /** How wide the path from a stop's door to the road is. */
    private static final int STOP_PATH_WIDTH = 2;

    /** Salt for where along the road each stop falls. */
    private static final long SALT_STOP_ALONG = 0x5370_0001L;

    /** Salt for the stops at a road's ends, added to the end's number. */
    private static final long SALT_STOP_END = 0x5370_3001L;

    /** How far along a road from each end what stands there is, in points. */
    private static final int STOP_END_AT = 24;

    /** Salt for what each stop is. */
    private static final long SALT_STOP_KIND = 0x5370_1001L;

    /** Salt for which side of the road each stop tries first. */
    private static final long SALT_STOP_SIDE = 0x5370_2001L;

    /** Mixes each stop's number into its seed, and each roll's salt into the road's hash. */
    private static final long SALT_STOP_SEED = 0x9E37_79B9_7F4A_7C15L;

    /** Half, for a coin toss. */
    private static final double HALF = 0.5;

    /** Drops a hash to the 53 bits a double holds. */
    private static final int UNIT_SHIFT = 11;

    /** Scales 53 bits to 0 up to 1. */
    private static final double UNIT_SCALE = 0x1.0p-53;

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

    /** How wide the tiles are that a route's obstacles are found in, in blocks. */
    private static final int OBSTACLE_TILE = 64;

    /** How many swings a switchback's turn tries, shorter each time, before keeping the first. */
    private static final int SWING_TRIES = 4;

    /** How many times a road is routed at most, keeping further off the pieces it ran into. */
    private static final int KEEPOUT_TRIES = 4;

    /** How much further off a piece a road ran into is kept on each try, in blocks. */
    private static final int KEEPOUT_WIDEN = 8;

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
     * One piece or lane of a road's stop, laid out on its own.
     *
     * @param road The road.
     * @param stop Which of its stops.
     * @param part The piece's index, or a lane's index plus one, negated.
     */
    private record StopKey(RoadKey road, int stop, int part) {}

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

    /** Each built road's stops. */
    private final ComputeCache<RoadKey, List<Structures.Placement>> stops =
            new ComputeCache<>(ROUTE_CAPACITY, this::stopsOn);

    /** The areas each road's stops can stand in, before working out where they do. */
    private final ComputeCache<RoadKey, List<Structures.Footprint>> stopWindows =
            new ComputeCache<>(ROUTE_CAPACITY, this::stopWindowsOf);

    /** Each stop's pieces' and lanes' blocks, by chunk. */
    private final ComputeCache<StopKey, Map<ChunkPos, Structures.Part>> stopLayouts =
            new ComputeCache<>(LAYOUT_CAPACITY, this::layoutStop);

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
        final long minX = key.x() * REGION;
        final long minZ = key.z() * REGION;
        final long maxX = minX + REGION - 1;
        final long maxZ = minZ + REGION - 1;
        final List<RoadKey> out = new ArrayList<>();
        for (RoadKey road : candidates(key)) {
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
     * The roads of a kind that could reach a square, before routing any of them.
     *
     * @param key The square.
     * @return The roads.
     */
    private Set<RoadKey> candidates(RegionKey key) {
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
        return candidates;
    }

    /**
     * The cells whose sites {@link #candidates} looks at first for a square: the cells of each pair
     * whose road could reach it, or every cell a road could start from.
     *
     * @param key The square.
     * @param out Where they go, as set index, cell x and cell z.
     */
    private void siteCells(RegionKey key, Set<List<Long>> out) {
        final int k = key.kind();
        final RoadKind kind = kinds.get(k);
        final long minX = key.x() * REGION;
        final long minZ = key.z() * REGION;
        final long maxX = minX + REGION - 1;
        final long maxZ = minZ + REGION - 1;
        final long far = kind.maxLength() + margin(kind.maxLength());
        final List<long[]> cells =
                cellsIn(siteSets[k], minX - far, minZ - far, maxX + far, maxZ + far);
        if (kind.link() != RoadKind.Link.NEIGHBORS) {
            cells.forEach(cell -> out.add(List.of(cell[0], cell[1], cell[2])));
            return;
        }
        for (int i = 0; i < cells.size(); ++i) {
            for (int j = i + 1; j < cells.size(); ++j) {
                if (couldReach(cells.get(i), cells.get(j), kind, minX, minZ, maxX, maxZ)) {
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
    private void nearestCells(RegionKey key, Set<List<Long>> out) {
        final int k = key.kind();
        final RoadKind kind = kinds.get(k);
        if (kind.link() == RoadKind.Link.NEIGHBORS) {
            return;
        }
        final long minX = key.x() * REGION;
        final long minZ = key.z() * REGION;
        final long far = kind.maxLength() + margin(kind.maxLength());
        final int length = kind.maxLength();
        for (Site a :
                sitesIn(
                        siteSets[k],
                        minX - far,
                        minZ - far,
                        minX + REGION - 1 + far,
                        minZ + REGION - 1 + far)) {
            for (long[] cell :
                    cellsIn(
                            toSets[k],
                            a.x() - length,
                            a.z() - length,
                            a.x() + length,
                            a.z() + length)) {
                out.add(List.of(cell[0], cell[1], cell[2]));
            }
        }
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
        // Stops' paths, then the roads over their ends, then the stops' buildings
        stampStops(chunk, pos, near, false);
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
        stampStops(chunk, pos, near, true);
    }

    /**
     * Stamp the parts of some roads' stops that reach a chunk.
     *
     * @param chunk The chunk.
     * @param pos Where it is.
     * @param near The roads near it.
     * @param pieces Whether to stamp the stops' pieces, or else their lanes.
     */
    private void stampStops(Chunk chunk, ChunkPos pos, List<Route> near, boolean pieces) {
        for (Route route : near) {
            if (!stopsMayReach(route.key(), pos)) {
                continue;
            }
            final List<Structures.Placement> each = stops.get(route.key());
            for (int s = 0; s < each.size(); ++s) {
                final Structures.Placement stop = each.get(s);
                if (!stop.bounds().reaches(pos)) {
                    continue;
                }
                final int count = pieces ? stop.pieces().size() : stop.lanes().size();
                for (int p = 0; p < count; ++p) {
                    final boolean reaches =
                            pieces
                                    ? stop.pieces().get(p).bounds().reaches(pos)
                                    : stop.lanes().get(p).bounds().reaches(pos);
                    if (!reaches) {
                        continue;
                    }
                    final Structures.Part part =
                            stopLayouts
                                    .get(new StopKey(route.key(), s, pieces ? p : -(p + 1)))
                                    .get(pos);
                    if (part != null) {
                        Structures.write(chunk, part);
                    }
                }
            }
        }
    }

    /**
     * Lay out one piece's or lane's blocks of a road's stop.
     *
     * @param key The piece or lane.
     * @return Its blocks in each chunk it reaches.
     */
    private Map<ChunkPos, Structures.Part> layoutStop(StopKey key) {
        return structures.layout(stops.get(key.road()).get(key.stop()), key.part());
    }

    /**
     * A road's stops, for tests and the command line tools.
     *
     * @param key The road.
     * @return Its stops, in order along it; empty if it has none or isn't built.
     */
    List<Structures.Placement> stopsOf(@NonNull RoadKey key) {
        return kinds.get(key.kind()).stops() == null ? List.of() : stops.get(key);
    }

    // Stops along the roads

    /**
     * Work out a road's stops: spread along it by distance from its own hash, each standing beside
     * it on one side or the other, facing it, with a path to its edge. A stop that doesn't fit
     * where it falls tries a little way along and across the road, and is left out if nothing fits;
     * the others stay where they are.
     *
     * @param key The road.
     * @return Its stops, in order along it.
     */
    private List<Structures.Placement> stopsOn(RoadKey key) {
        final RoadKind kind = kinds.get(key.kind());
        final RoadKind.Stops wanted = kind.stops();
        final StopPlan plan = stopPlan(key);
        if (plan == null) {
            return List.of();
        }
        final Route route = routes.get(key);
        final long hash = hash(kind, key);
        final int points = route.xs().length;
        final int look = plan.look();
        final List<Structures.Placement> out = new ArrayList<>();
        addEnd(out, key, plan, 0);
        for (int i = 1; i <= plan.ats().length; ++i) {
            final int at = plan.ats()[i - 1];
            // Only the roads near where it falls, so a long road's stops don't route every road
            // along it
            final List<Route> others =
                    wanted.has(RoadKind.Place.CROSSING)
                            ? othersNear(
                                    key,
                                    route,
                                    Math.max(0, at - look),
                                    Math.min(points - 1, at + look))
                            : null;
            final double roll = unit(hash, SALT_STOP_KIND + i);
            final int side = unit(hash, SALT_STOP_SIDE + i) < HALF ? -1 : 1;
            final long seed = WorldgenHash.mix64(hash ^ (i * SALT_STOP_SEED));
            // A crossing, a bridge or a pass near where it falls first, if anything stands there
            Structures.Placement stop = null;
            for (RoadKind.Place place : SPECIAL_PLACES) {
                if (!wanted.has(place)) {
                    continue;
                }
                final int there = placeNear(route, others, place, at, look);
                if (there >= 0) {
                    stop =
                            fitStop(
                                    route,
                                    kind,
                                    wanted.pick(roll, place),
                                    there,
                                    side,
                                    seed,
                                    STOP_NEAR_SHIFTS);
                }
                if (stop != null) {
                    break;
                }
            }
            final Structure anywhere = wanted.pick(roll, RoadKind.Place.ANYWHERE);
            if (stop == null && anywhere != null) {
                stop = fitStop(route, kind, anywhere, at, side, seed, STOP_SHIFTS);
            }
            if (stop != null) {
                out.add(stop);
            }
        }
        addEnd(out, key, plan, 1);
        return List.copyOf(out);
    }

    /**
     * Fit what stands beside one end of a road, if anything does and it fits.
     *
     * @param out The road's stops, which it is added to.
     * @param key The road.
     * @param plan Where its stops fall.
     * @param end Which end: 0 for its first, 1 for its last.
     */
    private void addEnd(List<Structures.Placement> out, RoadKey key, StopPlan plan, int end) {
        if (plan.ends().length == 0) {
            return;
        }
        final RoadKind kind = kinds.get(key.kind());
        final long salt = SALT_STOP_END + end;
        final long hash = hash(kind, key);
        final double roll = unit(hash, salt);
        final Structures.Placement stop =
                fitStop(
                        routes.get(key),
                        kind,
                        kind.stops().pick(roll, RoadKind.Place.END),
                        plan.ends()[end],
                        roll < HALF ? -1 : 1,
                        WorldgenHash.mix64(hash ^ (salt * SALT_STOP_SEED)),
                        STOP_NEAR_SHIFTS);
        if (stop != null) {
            out.add(stop);
        }
    }

    /**
     * Where a road's stops fall, before any is fitted, from the road and its own hash alone: spread
     * along it by distance, as many as keep every gap within the most spacing, counting the
     * settlements at its ends as stops.
     *
     * @param ats The point each stop falls at, in order along the road.
     * @param look How far either way from there each looks for a kind of place, in points.
     * @param ends The points of what stands at its two ends; empty for nothing.
     */
    private record StopPlan(int[] ats, int look, int[] ends) {}

    /**
     * Work out where a road's stops fall.
     *
     * @param key The road.
     * @return Where they fall, or null if it has none or isn't built.
     */
    private StopPlan stopPlan(RoadKey key) {
        final RoadKind kind = kinds.get(key.kind());
        final RoadKind.Stops wanted = kind.stops();
        if (wanted == null) {
            return null;
        }
        final Route route = routes.get(key);
        if (!route.built()) {
            return null;
        }
        final long hash = hash(kind, key);
        final int points = route.xs().length;
        final int[] ends =
                wanted.has(RoadKind.Place.END) && points > 4 * STOP_END_AT
                        ? new int[] {STOP_END_AT, points - 1 - STOP_END_AT}
                        : new int[0];
        final int count =
                wanted.spread() ? (int) Math.ceil(route.length() / wanted.maxSpacing()) - 1 : 0;
        if (count < 1 || route.length() / (count + 1) < wanted.minSpacing()) {
            return ends.length == 0 ? null : new StopPlan(new int[0], 0, ends);
        }
        final double gap = route.length() / (count + 1);
        final double sway = (gap - wanted.minSpacing()) / 2;
        final int[] ats = new int[count];
        for (int i = 1; i <= count; ++i) {
            final double along = gap * i + (unit(hash, SALT_STOP_ALONG + i) * 2 - 1) * sway;
            ats[i - 1] = (int) Math.clamp(Math.round(along), STOP_AIM, points - 1L - STOP_AIM);
        }
        return new StopPlan(ats, (int) Math.max(sway, STOP_LOOK), ends);
    }

    /**
     * Work out the areas a road's stops can stand in: around the stretch of road each can be fitted
     * beside, from where it looks for a kind of place to as far as it shifts from there, out as far
     * as a stop and its clearing reach from the road.
     *
     * @param key The road.
     * @return The areas, one for each stop; empty if it has none.
     */
    private List<Structures.Footprint> stopWindowsOf(RoadKey key) {
        final StopPlan plan = stopPlan(key);
        if (plan == null) {
            return List.of();
        }
        final RoadKind kind = kinds.get(key.kind());
        final Route route = routes.get(key);
        int widest = 0;
        for (Structure structure : kind.stops().structures()) {
            widest =
                    Math.max(
                            widest,
                            structure.clearance()
                                    + 2 * Math.max(structure.largestX(), structure.largestZ()));
        }
        final long out = (kind.width() + 1) / 2 + HOUSE_CLEAR + widest + 2L;
        final int points = route.xs().length;
        final List<Structures.Footprint> windows = new ArrayList<>();
        final int spread = plan.ats().length;
        for (int n = 0; n < spread + plan.ends().length; ++n) {
            final int at = n < spread ? plan.ats()[n] : plan.ends()[n - spread];
            final int reach =
                    n < spread
                            ? plan.look() + STOP_SHIFTS * STOP_SHIFT
                            : STOP_NEAR_SHIFTS * STOP_SHIFT;
            double minX = Double.MAX_VALUE;
            double minZ = Double.MAX_VALUE;
            double maxX = -Double.MAX_VALUE;
            double maxZ = -Double.MAX_VALUE;
            for (int i = Math.max(0, at - reach); i <= Math.min(points - 1, at + reach); ++i) {
                minX = Math.min(minX, route.xs()[i]);
                minZ = Math.min(minZ, route.zs()[i]);
                maxX = Math.max(maxX, route.xs()[i]);
                maxZ = Math.max(maxZ, route.zs()[i]);
            }
            windows.add(
                    new Structures.Footprint(
                            (long) Math.floor(minX) - out,
                            route.bounds().minY(),
                            (long) Math.floor(minZ) - out,
                            (long) Math.ceil(maxX) + out,
                            route.bounds().maxY(),
                            (long) Math.ceil(maxZ) + out));
        }
        return List.copyOf(windows);
    }

    /**
     * The other built roads whose squares a stretch of a road's squares share: those it could cross
     * there.
     *
     * @param key The road.
     * @param route Its route.
     * @param lo The stretch's first point.
     * @param hi Its last point.
     * @return Their routes.
     */
    private List<Route> othersNear(RoadKey key, Route route, int lo, int hi) {
        final Set<RegionKey> squares = new LinkedHashSet<>();
        for (int i = lo; i <= hi; i = i == hi ? hi + 1 : Math.min(hi, i + REGION / 4)) {
            for (int k = 0; k < kinds.size(); ++k) {
                squares.add(
                        new RegionKey(
                                k,
                                Math.floorDiv(Math.round(route.xs()[i]), REGION),
                                Math.floorDiv(Math.round(route.zs()[i]), REGION)));
            }
        }
        final Set<RoadKey> seen = new LinkedHashSet<>();
        for (RegionKey square : squares) {
            seen.addAll(regions.get(square));
        }
        seen.remove(key);
        final List<Route> out = new ArrayList<>();
        for (RoadKey road : seen) {
            out.add(routes.get(road));
        }
        return out;
    }

    /**
     * The point nearest where a stop falls, within a reach along the road either way, at a kind of
     * place: where another road comes within a few blocks, a little way off a bridge's end, or the
     * top of a climb, a point higher than any within the reach and well above both its ends.
     *
     * @param route The road.
     * @param others The other roads near it, for crossings.
     * @param place The kind of place.
     * @param at Where the stop falls.
     * @param look How far either way to look, in points.
     * @return The point's index, or -1 if there is none.
     */
    private static int placeNear(
            Route route, List<Route> others, RoadKind.Place place, int at, int look) {
        final int points = route.xs().length;
        final int lo = Math.max(STOP_AIM, at - look);
        final int hi = Math.min(points - 1 - STOP_AIM, at + look);
        if (place == RoadKind.Place.PASS) {
            int top = lo;
            for (int j = lo; j <= hi; ++j) {
                if (route.beds()[j] > route.beds()[top]) {
                    top = j;
                }
            }
            final int edge = (hi - lo) / PASS_EDGE;
            final boolean inside = top - lo >= edge && hi - top >= edge;
            final int rise = route.beds()[top] - Math.max(route.beds()[lo], route.beds()[hi]);
            return inside && rise >= PASS_RISE ? top : -1;
        }
        for (int d = 0; d <= look; d += PLACE_STEP) {
            for (int j : new int[] {at - d, at + d}) {
                if (j < lo || j > hi) {
                    continue;
                }
                if (place == RoadKind.Place.CROSSING) {
                    for (Route other : others) {
                        if (nearest(
                                        other,
                                        Math.round(route.xs()[j]),
                                        Math.round(route.zs()[j]),
                                        CROSS_REACH)
                                >= 0) {
                            return j;
                        }
                    }
                } else if (route.bridges()[j]) {
                    // Off the end of the bridge nearer where the stop falls
                    final int way = j <= at ? 1 : -1;
                    int end = j;
                    while (end + way >= 0 && end + way < points && route.bridges()[end + way]) {
                        end += way;
                    }
                    final int off = end + way * (STOP_AIM + 2);
                    return off >= STOP_AIM && off < points - STOP_AIM ? off : -1;
                }
            }
        }
        return -1;
    }

    /**
     * Fit one stop beside a road near a point along it: on the side given first, then the other, at
     * the point and then further along and back in turn, up to {@value #STOP_SHIFTS} spots each way
     * {@value #STOP_SHIFT} blocks apart, passing over spots the probe finds far above or below the
     * road or under water.
     *
     * @param route The road.
     * @param kind Its kind.
     * @param structure What stands there.
     * @param at The point's index.
     * @param side Which side it tries first: 1 for the right going along the road, -1 for the left.
     * @param seed Its own seed.
     * @param shifts How many spots it tries each way along the road.
     * @return The stop, or null if it fits nowhere near.
     */
    private Structures.Placement fitStop(
            Route route,
            RoadKind kind,
            Structure structure,
            int at,
            int side,
            long seed,
            int shifts) {
        final int points = route.xs().length;
        final int half = (kind.width() + 1) / 2;
        final int across = Math.max(structure.largestX(), structure.largestZ());
        final double off = half + HOUSE_CLEAR + structure.clearance() + across / 2.0 + 1;
        for (int n = 0; n <= 2 * shifts; ++n) {
            // Where it falls, then further along and back in turn
            final int i = at + (n + 1) / 2 * STOP_SHIFT * (n % 2 == 0 ? -1 : 1);
            if (i < STOP_AIM || i >= points - STOP_AIM || nearBridgeOrTunnel(route, i)) {
                continue;
            }
            // Across the road: its direction over a few points either way, turned a quarter
            final double dx = route.xs()[i + STOP_AIM] - route.xs()[i - STOP_AIM];
            final double dz = route.zs()[i + STOP_AIM] - route.zs()[i - STOP_AIM];
            final double length = Math.hypot(dx, dz);
            if (length == 0) {
                continue;
            }
            for (int s : new int[] {side, -side}) {
                final double nx = -dz / length * s;
                final double nz = dx / length * s;
                final long midX = Math.round(route.xs()[i] + nx * off);
                final long midZ = Math.round(route.zs()[i] + nz * off);
                final long[] edge = {
                    Math.round(route.xs()[i] + nx * (half + 1)),
                    route.beds()[i],
                    Math.round(route.zs()[i] + nz * (half + 1))
                };
                final TerrainProbe.Column ground = probe.column((int) midX, (int) midZ);
                if (ground.ground() == TerrainProbe.NONE
                        || ground.wet()
                        || Math.abs(ground.ground() - route.beds()[i]) > STOP_RISE) {
                    continue;
                }
                final int turns = Structures.facing(edge[0] - midX, edge[2] - midZ);
                final Structures.Placement stop =
                        structures.placeStop(
                                structure,
                                turns,
                                midX,
                                midZ,
                                edge,
                                STOP_PATH_WIDTH,
                                kind.surface(),
                                seed);
                if (stop.structure() != null && clearOfAll(stop)) {
                    return stop;
                }
            }
        }
        return null;
    }

    /**
     * Whether a point of a road is on or near a bridge or in or near a tunnel, where nothing stands
     * beside it.
     *
     * @param route The road.
     * @param i The point's index.
     * @return True if a bridge or tunnel is within {@link #STOP_AIM} points.
     */
    private static boolean nearBridgeOrTunnel(Route route, int i) {
        for (int j = i - STOP_AIM; j <= i + STOP_AIM; ++j) {
            if (route.bridges()[j] || route.tunnels()[j]) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a stop's building keeps out of every road's bed near it and every structure's pieces.
     *
     * @param stop The stop.
     * @return True if it is clear.
     */
    private boolean clearOfAll(Structures.Placement stop) {
        final Structures.Footprint mine = stop.pieces().getFirst().footprint();
        for (Structures.Footprint piece : structures.pieceBounds(mine)) {
            if (overlap(mine, piece)) {
                return false;
            }
        }
        final long rx0 = Math.floorDiv(mine.minX(), REGION);
        final long rz0 = Math.floorDiv(mine.minZ(), REGION);
        final long rx1 = Math.floorDiv(mine.maxX(), REGION);
        final long rz1 = Math.floorDiv(mine.maxZ(), REGION);
        for (int k = 0; k < kinds.size(); ++k) {
            for (long rx = rx0; rx <= rx1; ++rx) {
                for (long rz = rz0; rz <= rz1; ++rz) {
                    for (RoadKey road : regions.get(new RegionKey(k, rx, rz))) {
                        for (Structures.Footprint bed : routes.get(road).footprints()) {
                            if (overlap(mine, bed)) {
                                return false;
                            }
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * Whether two boxes overlap across, whatever their heights.
     *
     * @param a One.
     * @param b The other.
     * @return True if they share a column.
     */
    private static boolean overlap(Structures.Footprint a, Structures.Footprint b) {
        return a.maxX() >= b.minX()
                && a.minX() <= b.maxX()
                && a.maxZ() >= b.minZ()
                && a.minZ() <= b.maxZ();
    }

    /**
     * A road's own hash, from its kind's salt and its ends.
     *
     * @param kind Its kind.
     * @param key The road.
     * @return The hash.
     */
    private static long hash(RoadKind kind, RoadKey key) {
        long hash = kind.salt();
        for (long part :
                new long[] {key.setA(), key.ax(), key.az(), key.setB(), key.bx(), key.bz()}) {
            hash = WorldgenHash.mix64(hash ^ part);
        }
        return hash;
    }

    /**
     * One of a road's rolls, as a number from 0 up to 1.
     *
     * @param hash The road's hash.
     * @param salt Which roll.
     * @return The roll.
     */
    private static double unit(long hash, long salt) {
        return (WorldgenHash.mix64(hash ^ (salt * SALT_STOP_SEED)) >>> UNIT_SHIFT) * UNIT_SCALE;
    }

    /**
     * Whether the roads that reach a square are worked out, with the stops of those whose stops
     * could stand in it, so stamping its chunks routes nothing.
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
        for (RoadKey road : stopRoads(rx, rz)) {
            if (!stops.has(road)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Work out the roads that reach a square, and the stops of those whose stops could stand in it:
     * all the routing its chunks would wait for. The work is spread over an executor: the sites
     * first, then every road at once, then the stops, each after the roads near them.
     *
     * @param rx The square's x, in {@value #REGION} block squares.
     * @param rz The square's z.
     * @param executor Where to work.
     * @return Completes once {@link #ready} would say so, unless something was dropped from the
     *     caches again since.
     */
    CompletableFuture<Void> prepare(long rx, long rz, @NonNull Executor executor) {
        final List<RegionKey> squares = new ArrayList<>();
        for (int k = 0; k < kinds.size(); ++k) {
            squares.add(new RegionKey(k, rx, rz));
        }
        return warm(squares, executor)
                .thenCompose(
                        done -> {
                            final List<RoadKey> roads = stopRoads(rx, rz);
                            final Set<RegionKey> near = new LinkedHashSet<>();
                            for (RoadKey road : roads) {
                                for (Structures.Footprint window : stopWindows.get(road)) {
                                    squaresUnder(window, near);
                                }
                            }
                            return warm(List.copyOf(near), executor)
                                    .thenCompose(routed -> each(roads, stops::get, executor));
                        });
    }

    /**
     * Route the roads of some squares, spread over an executor: the sites the roads join first,
     * then the roads, each on its own.
     *
     * @param squares The squares.
     * @param executor Where to work.
     * @return Completes once every square's roads are known.
     */
    private CompletableFuture<Void> warm(List<RegionKey> squares, Executor executor) {
        final List<RegionKey> todo =
                squares.stream().filter(square -> !regions.has(square)).toList();
        if (todo.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.supplyAsync(
                        () -> {
                            final Set<List<Long>> cells = new LinkedHashSet<>();
                            todo.forEach(square -> siteCells(square, cells));
                            return cells;
                        },
                        executor)
                .thenCompose(cells -> each(cells, this::placeCell, executor))
                .thenCompose(
                        placed -> {
                            final Set<List<Long>> cells = new LinkedHashSet<>();
                            todo.forEach(square -> nearestCells(square, cells));
                            return each(cells, this::placeCell, executor);
                        })
                .thenCompose(
                        placed -> {
                            final Set<RoadKey> roads = new LinkedHashSet<>();
                            todo.forEach(square -> roads.addAll(candidates(square)));
                            return each(roads, routes::get, executor);
                        })
                .thenRun(() -> todo.forEach(regions::get));
    }

    /**
     * Place a cell's structure, as {@link #site} would.
     *
     * @param cell The set index, cell x and cell z.
     */
    private void placeCell(List<Long> cell) {
        site(cell.get(0).intValue(), cell.get(1), cell.get(2));
    }

    /**
     * Do something to each of some things, each on its own on an executor.
     *
     * @param <T> The type of thing.
     * @param items The things.
     * @param action What to do.
     * @param executor Where to do it.
     * @return Completes once all are done.
     */
    private static <T> CompletableFuture<Void> each(
            Collection<T> items, Consumer<T> action, Executor executor) {
        return CompletableFuture.allOf(
                items.stream()
                        .map(
                                item ->
                                        CompletableFuture.runAsync(
                                                () -> action.accept(item), executor))
                        .toArray(CompletableFuture<?>[]::new));
    }

    /**
     * Add the squares, of every kind, that an area reaches.
     *
     * @param area The area.
     * @param out Where they go.
     */
    private void squaresUnder(Structures.Footprint area, Set<RegionKey> out) {
        for (long rz = Math.floorDiv(area.minZ(), REGION);
                rz <= Math.floorDiv(area.maxZ(), REGION);
                ++rz) {
            for (long rx = Math.floorDiv(area.minX(), REGION);
                    rx <= Math.floorDiv(area.maxX(), REGION);
                    ++rx) {
                for (int k = 0; k < kinds.size(); ++k) {
                    out.add(new RegionKey(k, rx, rz));
                }
            }
        }
    }

    /**
     * The roads reaching a square whose stops could stand in it. Its roads must be worked out.
     *
     * @param rx The square's x, in {@value #REGION} block squares.
     * @param rz The square's z.
     * @return The roads.
     */
    private List<RoadKey> stopRoads(long rx, long rz) {
        final long minX = rx * REGION;
        final long minZ = rz * REGION;
        final List<RoadKey> out = new ArrayList<>();
        for (int k = 0; k < kinds.size(); ++k) {
            if (kinds.get(k).stops() == null) {
                continue;
            }
            for (RoadKey road : regions.get(new RegionKey(k, rx, rz))) {
                if (stopsMayReach(road, minX, minZ, minX + REGION - 1, minZ + REGION - 1)) {
                    out.add(road);
                }
            }
        }
        return out;
    }

    /**
     * Whether any of a road's stops could stand in an area, without working out where they do.
     *
     * @param road The road.
     * @param minX The area's least x.
     * @param minZ Its least z.
     * @param maxX Its greatest x.
     * @param maxZ Its greatest z.
     * @return True if one could.
     */
    private boolean stopsMayReach(RoadKey road, long minX, long minZ, long maxX, long maxZ) {
        if (kinds.get(road.kind()).stops() == null) {
            return false;
        }
        for (Structures.Footprint window : stopWindows.get(road)) {
            if (window.maxX() >= minX
                    && window.minX() <= maxX
                    && window.maxZ() >= minZ
                    && window.minZ() <= maxZ) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether any of a road's stops could reach a chunk.
     *
     * @param road The road.
     * @param pos The chunk.
     * @return True if one could.
     */
    private boolean stopsMayReach(RoadKey road, ChunkPos pos) {
        return stopsMayReach(
                road,
                pos.blockX(),
                pos.blockZ(),
                pos.blockX() + World.CHUNK_SIZE - 1L,
                pos.blockZ() + World.CHUNK_SIZE - 1L);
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
            if (!stopsMayReach(route.key(), pos)) {
                continue;
            }
            for (Structures.Placement stop : stopsOf(route.key())) {
                if (stop.footprint().reaches(pos)) {
                    out.add(stop.footprint());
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
        // Where the bed, smoothed and swung into switchbacks, still runs into a piece, that piece
        // is kept further off and the road routed again
        final Keepout keepout = new Keepout(kind);
        int visits = 0;
        for (int attempt = 1; ; ++attempt) {
            final RoadRouter.Result found =
                    RoadRouter.route(
                            probe,
                            new long[] {from[0], from[2]},
                            new long[] {to[0], to[2]},
                            corridor,
                            keepout,
                            kind.maxGrade(),
                            fords(kind),
                            kind.bridge() == null ? 0 : kind.bridge().maxSpan());
            visits += found.visits();
            if (found.points() == null) {
                return Route.none(key, straight, visits, found.reason());
            }
            final Route route =
                    bed(key, kind, found.points(), from[1], to[1], straight, visits, keepout);
            if (attempt == KEEPOUT_TRIES || keepout.avoid(route, attempt * KEEPOUT_WIDEN) == 0) {
                return route;
            }
        }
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
     * What a route keeps out of: the pieces of every structure, its own two settlements' houses
     * among them, each widened by {@link #HOUSE_CLEAR} and half the road's width; and the pieces an
     * earlier try ran into, widened further. Pieces are found lazily, a tile at a time, so only the
     * cells near where the search looks are fitted. Used by one routing thread.
     */
    private final class Keepout implements RoadRouter.Obstacles {

        /** How far every piece is widened, in blocks. */
        private final int clear;

        /** Half the road's width. */
        private final double half;

        /** The pieces that reach each tile and its margin, by packed tile column. */
        private final Map<Long, List<Structures.Footprint>> tiles = new HashMap<>();

        /** The pieces an earlier try ran into, widened further. */
        private final List<RoadRouter.Area> avoided = new ArrayList<>();

        /** The pieces already in {@link #avoided}. */
        private final Set<Structures.Footprint> known = new HashSet<>();

        /**
         * Keep a kind of road out of the structures.
         *
         * @param kind The road's kind.
         */
        Keepout(RoadKind kind) {
            half = kind.width() / 2.0;
            clear = HOUSE_CLEAR + (int) Math.ceil(half);
        }

        @Override
        public boolean crosses(long x0, long z0, long x1, long z1) {
            if (RoadRouter.crossesAny(avoided, x0, z0, x1, z1)) {
                return true;
            }
            final long lowX = Math.floorDiv(Math.min(x0, x1), OBSTACLE_TILE);
            final long highX = Math.floorDiv(Math.max(x0, x1), OBSTACLE_TILE);
            final long lowZ = Math.floorDiv(Math.min(z0, z1), OBSTACLE_TILE);
            final long highZ = Math.floorDiv(Math.max(z0, z1), OBSTACLE_TILE);
            for (long tz = lowZ; tz <= highZ; ++tz) {
                for (long tx = lowX; tx <= highX; ++tx) {
                    for (Structures.Footprint piece : tile(tx, tz)) {
                        final RoadRouter.Area box =
                                new RoadRouter.Area(
                                        piece.minX() - clear,
                                        piece.minZ() - clear,
                                        piece.maxX() + clear,
                                        piece.maxZ() + clear);
                        if (RoadRouter.crossesAny(List.of(box), x0, z0, x1, z1)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * The pieces that reach a tile, or come within the widening of it.
         *
         * @param tx The tile's x, in tiles.
         * @param tz The tile's z, in tiles.
         * @return The pieces.
         */
        private List<Structures.Footprint> tile(long tx, long tz) {
            return tiles.computeIfAbsent(
                    column(tx, tz),
                    t -> {
                        final long x = tx * OBSTACLE_TILE;
                        final long z = tz * OBSTACLE_TILE;
                        return structures.pieceBounds(
                                new Structures.Footprint(
                                        x - clear,
                                        0,
                                        z - clear,
                                        x + OBSTACLE_TILE - 1 + clear,
                                        0,
                                        z + OBSTACLE_TILE - 1 + clear));
                    });
        }

        /**
         * Find the pieces a bed runs into away from its ends, and keep later tries further off
         * them.
         *
         * @param route The road.
         * @param widen How far past the usual widening to keep off them, in blocks.
         * @return How many pieces were newly found.
         */
        int avoid(Route route, int widen) {
            final int n = route.xs().length;
            final double[] xs = route.xs();
            final double[] zs = route.zs();
            int found = 0;
            for (int i = 0; i < n; ++i) {
                if (Math.hypot(xs[i] - xs[0], zs[i] - zs[0]) <= RoadRouter.END_CLEAR
                        || Math.hypot(xs[i] - xs[n - 1], zs[i] - zs[n - 1])
                                <= RoadRouter.END_CLEAR) {
                    continue;
                }
                final long x = Math.round(xs[i]);
                final long z = Math.round(zs[i]);
                for (Structures.Footprint piece :
                        tile(Math.floorDiv(x, OBSTACLE_TILE), Math.floorDiv(z, OBSTACLE_TILE))) {
                    final double dx =
                            Math.max(0, Math.max(piece.minX() - xs[i], xs[i] - piece.maxX()));
                    final double dz =
                            Math.max(0, Math.max(piece.minZ() - zs[i], zs[i] - piece.maxZ()));
                    if (Math.hypot(dx, dz) <= half && known.add(piece)) {
                        final int far = clear + widen;
                        avoided.add(
                                new RoadRouter.Area(
                                        piece.minX() - far,
                                        piece.minZ() - far,
                                        piece.maxX() + far,
                                        piece.maxZ() + far));
                        ++found;
                    }
                }
            }
            return found;
        }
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
     * @param blocked What its switchbacks' turns keep out of.
     * @return The route.
     */
    private Route bed(
            RoadKey key,
            RoadKind kind,
            List<long[]> points,
            long fromY,
            long toY,
            double straight,
            int visits,
            RoadRouter.Obstacles blocked) {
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
        Shape shape = shape(kind, px, pz, fromY, toY, unfolded, blocked);
        while (!unfolded.containsAll(shape.buried())) {
            unfolded.addAll(shape.buried());
            shape = shape(kind, px, pz, fromY, toY, unfolded, blocked);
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
     * @param blocked What the switchbacks' turns keep out of.
     * @return The bed.
     */
    private Shape shape(
            RoadKind kind,
            double[] px,
            double[] pz,
            long fromY,
            long toY,
            Set<Integer> unfolded,
            RoadRouter.Obstacles blocked) {
        final List<double[]> corners = switchbacks(px, pz, kind, unfolded, blocked);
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
     * @param blocked What the turns keep out of.
     * @return The route's corners, {x, z, run}: run is the first point of the folded run a turn or
     *     the end of its last leg belongs to, or -1.
     */
    private List<double[]> switchbacks(
            double[] px,
            double[] pz,
            RoadKind kind,
            Set<Integer> unfolded,
            RoadRouter.Obstacles blocked) {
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
            addLegs(out, px, pz, heights, new int[] {i, end}, legs, length / legs, blocked);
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
     * swing out across the way the route goes. A turn whose leg would run into something blocked
     * swings out less, and as far as it would where nothing short of it is clear.
     *
     * @param out Where the turns go, as {x, z}.
     * @param px The route's points' x.
     * @param pz The route's points' z.
     * @param heights The ground at each of the route's points.
     * @param stretch The points the stretch starts and ends at.
     * @param legs How many legs.
     * @param leg How long each leg is.
     * @param blocked What the legs keep out of.
     */
    private void addLegs(
            List<double[]> out,
            double[] px,
            double[] pz,
            double[] heights,
            int[] stretch,
            int legs,
            double leg,
            RoadRouter.Obstacles blocked) {
        final int from = stretch[0];
        final int to = stretch[1];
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
            final double[] last = out.get(out.size() - 1);
            double[] turn = {mx + level[0] * side, mz + level[1] * side};
            for (int f = 1; f < SWING_TRIES; ++f) {
                if (!blocked.crosses(
                        Math.round(last[0]),
                        Math.round(last[1]),
                        Math.round(turn[0]),
                        Math.round(turn[1]))) {
                    break;
                }
                final double shorter = side * (SWING_TRIES - f) / SWING_TRIES;
                turn = new double[] {mx + level[0] * shorter, mz + level[1] * shorter};
            }
            if (blocked.crosses(
                    Math.round(last[0]),
                    Math.round(last[1]),
                    Math.round(turn[0]),
                    Math.round(turn[1]))) {
                turn = new double[] {mx + level[0] * side, mz + level[1] * side};
            }
            out.add(turn);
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
        return RoadRouter.key(cx, cz);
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
