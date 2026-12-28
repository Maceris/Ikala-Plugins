package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
 *
 * <p>This class keeps what has been worked out and finds what reaches a chunk. {@link RoadLinks}
 * has the sites and links, {@link RoadBeds} the routes and beds, {@link RoadStops} the places for
 * stops and {@link RoadLayer} the blocks.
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

    /** How far houses keep the routes out past their walls, in blocks. */
    static final int HOUSE_CLEAR = 3;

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

        /**
         * The area around it.
         *
         * @param distance How far each way, in blocks.
         * @return The area.
         */
        Footprint around(long distance) {
            return Footprint.area(x, z, x, z).widened(distance);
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
            if (RoadLinks.compare(a, b) <= 0) {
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
     * @param steepest Its steepest grade over any {@link RoadBeds#GRADE_SPAN} blocks along it.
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
            Footprint bounds,
            List<Footprint> stretches,
            List<Footprint> footprints,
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
    record StretchKey(RoadKey road, int stretch) {}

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
    record RegionKey(int kind, long x, long z) {

        /**
         * The square itself.
         *
         * @return The area.
         */
        Footprint area() {
            return Footprint.area(
                    x * REGION, z * REGION, (x + 1) * REGION - 1, (z + 1) * REGION - 1);
        }
    }

    /** The kinds of road, in order. */
    private final List<RoadKind> kinds;

    /** The structures layer, which places the sites. */
    private final Structures structures;

    /** Which settlements are joined. */
    private final RoadLinks links;

    /** Works out the roads' routes and beds. */
    private final RoadBeds beds;

    /** Finds places for the stops along the roads. */
    private final RoadStops stopPlanner;

    /** Turns beds into blocks. */
    private final RoadLayer layer;

    /** Each road's route. */
    private final ComputeCache<RoadKey, Route> routes;

    /** The built roads that reach each square. */
    private final ComputeCache<RegionKey, List<RoadKey>> regions;

    /** Each stretch's blocks, by chunk. */
    private final ComputeCache<StretchKey, Map<ChunkPos, ChunkParts.Part>> layouts;

    /** Each built road's stops. */
    private final ComputeCache<RoadKey, List<Structures.Placement>> stops;

    /** The areas each road's stops can stand in, before working out where they do. */
    private final ComputeCache<RoadKey, List<Footprint>> stopWindows;

    /** Each stop's pieces' and lanes' blocks, by chunk. */
    private final ComputeCache<StopKey, Map<ChunkPos, ChunkParts.Part>> stopLayouts;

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
        links = new RoadLinks(this.kinds, structures);
        beds = new RoadBeds(this.kinds, links, structures, probe);
        stopPlanner = new RoadStops(this, structures, probe);
        layer = new RoadLayer(this, structures, base, fluidBlocks);
        routes = new ComputeCache<>(ROUTE_CAPACITY, beds::route);
        regions = new ComputeCache<>(REGION_CAPACITY, this::roadsIn);
        layouts = new ComputeCache<>(LAYOUT_CAPACITY, layer::layout);
        stops = new ComputeCache<>(ROUTE_CAPACITY, stopPlanner::stopsOn);
        stopWindows = new ComputeCache<>(ROUTE_CAPACITY, stopPlanner::stopWindowsOf);
        stopLayouts = new ComputeCache<>(LAYOUT_CAPACITY, this::layoutStop);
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
     * Which settlements are joined.
     *
     * @return The links.
     */
    RoadLinks links() {
        return links;
    }

    /**
     * The structure sets the sites come from.
     *
     * @return The sets, in order.
     */
    List<StructureSet> structureSets() {
        return structures.sets();
    }

    // Which roads reach where

    /**
     * Work out the built roads of a kind that reach a square, or whose stops could: a stop's
     * buildings stand further from the road than its own earthworks go.
     *
     * @param key The square.
     * @return The roads.
     */
    private List<RoadKey> roadsIn(RegionKey key) {
        final Footprint area = key.area();
        final List<RoadKey> out = new ArrayList<>();
        for (RoadKey road : links.candidates(key)) {
            final Route route = routeOf(road);
            if (route.built() && (route.bounds().overlaps(area) || stopsMayReach(road, area))) {
                out.add(road);
            }
        }
        return List.copyOf(out);
    }

    /**
     * The built roads that could reach a chunk, themselves or with a stop.
     *
     * @param pos The chunk.
     * @return Their routes.
     */
    private List<Route> routesNear(ChunkPos pos) {
        final List<Route> out = new ArrayList<>(0);
        final long rx = Math.floorDiv(pos.blockX(), REGION);
        final long rz = Math.floorDiv(pos.blockZ(), REGION);
        for (int k = 0; k < kinds.size(); ++k) {
            for (RoadKey road : reaching(new RegionKey(k, rx, rz))) {
                final Route route = routeOf(road);
                if (route.bounds().reaches(pos) || stopsMayReach(road, pos)) {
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
                    final ChunkParts.Part part =
                            layouts.get(new StretchKey(route.key(), s)).get(pos);
                    if (part != null) {
                        part.stamp(chunk);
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
                    final ChunkParts.Part part =
                            stopLayouts
                                    .get(new StopKey(route.key(), s, pieces ? p : -(p + 1)))
                                    .get(pos);
                    if (part != null) {
                        part.stamp(chunk);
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
    private Map<ChunkPos, ChunkParts.Part> layoutStop(StopKey key) {
        return structures.layer().layout(stops.get(key.road()).get(key.stop()), key.part());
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
                                for (Footprint window : stopWindows.get(road)) {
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
                            todo.forEach(square -> links.siteCells(square, cells));
                            return cells;
                        },
                        executor)
                .thenCompose(cells -> each(cells, this::placeCell, executor))
                .thenCompose(
                        placed -> {
                            final Set<List<Long>> cells = new LinkedHashSet<>();
                            todo.forEach(square -> links.nearestCells(square, cells));
                            return each(cells, this::placeCell, executor);
                        })
                .thenCompose(
                        placed -> {
                            final Set<RoadKey> roads = new LinkedHashSet<>();
                            todo.forEach(square -> roads.addAll(links.candidates(square)));
                            return each(roads, this::routeOf, executor);
                        })
                .thenRun(() -> todo.forEach(this::reaching));
    }

    /**
     * Place a cell's structure, as {@link RoadLinks#site} would.
     *
     * @param cell The set index, cell x and cell z.
     */
    private void placeCell(List<Long> cell) {
        links.site(cell.get(0).intValue(), cell.get(1), cell.get(2));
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
    private void squaresUnder(Footprint area, Set<RegionKey> out) {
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
        final List<RoadKey> out = new ArrayList<>();
        for (int k = 0; k < kinds.size(); ++k) {
            if (kinds.get(k).stops() == null) {
                continue;
            }
            final RegionKey square = new RegionKey(k, rx, rz);
            for (RoadKey road : reaching(square)) {
                if (stopsMayReach(road, square.area())) {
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
     * @param area The area.
     * @return True if one could.
     */
    private boolean stopsMayReach(RoadKey road, Footprint area) {
        if (kinds.get(road.kind()).stops() == null) {
            return false;
        }
        for (Footprint window : stopWindows.get(road)) {
            if (window.overlaps(area)) {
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
                Footprint.area(
                        pos.blockX(),
                        pos.blockZ(),
                        pos.blockX() + World.CHUNK_SIZE - 1L,
                        pos.blockZ() + World.CHUNK_SIZE - 1L));
    }

    /**
     * The roads' footprints that reach a chunk, which later layers keep out of.
     *
     * @param pos The chunk.
     * @param out Where they go.
     */
    void footprints(@NonNull ChunkPos pos, @NonNull List<Footprint> out) {
        for (Route route : routesNear(pos)) {
            for (Footprint footprint : route.footprints()) {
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
     * A road's route, worked out if it isn't yet.
     *
     * @param key The road.
     * @return Its route.
     */
    Route routeOf(@NonNull RoadKey key) {
        return routes.get(key);
    }

    /**
     * The built roads that reach a square, worked out if they aren't yet.
     *
     * @param square The square, for one kind of road.
     * @return The roads.
     */
    List<RoadKey> reaching(@NonNull RegionKey square) {
        return regions.get(square);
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

    /**
     * Pack a column of chunks.
     *
     * @param cx Its x, in chunks.
     * @param cz Its z, in chunks.
     * @return The key.
     */
    static long column(long cx, long cz) {
        return RoadRouter.key(cx, cz);
    }
}
