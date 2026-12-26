package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.EvalCache;
import com.ikalagaming.factory.world.gen.density.Interval;
import com.ikalagaming.factory.world.gen.density.Styles;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Generates chunks for one world type and seed. A chunk is a pure function of the seed, its
 * position and the data, with a bounded neighborhood worked out from the same functions, so the
 * result never depends on which chunks were generated before or which thread runs it. Safe to call
 * from several threads at once.
 *
 * <p>Terrain is sampled on the world type's coarse lattice and interpolated between samples. The
 * lattice is aligned to world coordinates, so neighboring chunks agree. Before sampling, the
 * terrain's bounds over the chunk say whether it is certainly solid or certainly air, which skips
 * the sampling entirely for most of a world.
 *
 * <p>The block rules need to know how far each block is from open space above and below, up to
 * {@value BlockRules#EXPOSURE_CAP} blocks, and whether it touches fluid, so the terrain is worked
 * out that far past the chunk's edges rather than read from neighboring chunks.
 */
public final class WorldGenerator {

    /** How far past the chunk the terrain is worked out vertically, for air distances. */
    private static final int MARGIN_Y = BlockRules.EXPOSURE_CAP;

    /** How far past the chunk the terrain is worked out horizontally, for touching fluid. */
    private static final int MARGIN_XZ = 1;

    /** The size of the region worked out along x and z. */
    private static final int REGION_XZ = World.CHUNK_SIZE + 2 * MARGIN_XZ;

    /** The size of the region worked out along y. */
    private static final int REGION_Y = World.CHUNK_SIZE + 2 * MARGIN_Y;

    /** Where in a biome cell its parameters are sampled: the middle. */
    private static final double CELL_CENTER = Chunk.BIOME_CELL_SIZE / 2.0;

    /** Bits dropped to turn a hash into a fraction with a double's precision. */
    private static final int UNIT_SHIFT = 11;

    /** One over 2^53. */
    private static final double UNIT_SCALE = 0x1.0p-53;

    /** Mixed into a feature's roll to pick its block, so the pick doesn't follow the chance. */
    private static final long PICK_SALT = 0x5DEE_CE66_D1CE_4E5BL;

    /** Counters for instrumentation. */
    public static final class Stats {
        /** Chunks generated. */
        public final AtomicLong chunks = new AtomicLong();

        /** Chunks whose terrain was certainly air, so nothing was sampled. */
        public final AtomicLong skippedAir = new AtomicLong();

        /** Chunks whose terrain was certainly solid, so nothing was sampled. */
        public final AtomicLong skippedSolid = new AtomicLong();

        /** Chunks entirely outside the world border. */
        public final AtomicLong outsideBorder = new AtomicLong();

        /** Terrain lattice samples taken. */
        public final AtomicLong latticeSamples = new AtomicLong();
    }

    /** The world type. */
    private final WorldType worldType;

    /** Chooses biomes. */
    private final BiomeSelector biomes;

    /** Counters for instrumentation. */
    private final Stats stats = new Stats();

    /** The world type's biomes by ID, including the fallback. */
    private final java.util.Map<String, Biome> biomesById = new java.util.HashMap<>();

    /** How far above the highest settlement the road probe looks for the ground, in blocks. */
    private static final int PROBE_ABOVE = 16;

    /** How far below the lowest settlement the road probe looks for the ground, in blocks. */
    private static final int PROBE_BELOW = 128;

    /** How many chunks the cache the large layer and roads look at keeps. */
    private static final int BASE_CAPACITY = 8192;

    /** Chunks generated to the block rules stage, which the large layer and roads look at. */
    private final ComputeCache<ChunkPos, Chunk> baseChunks =
            new ComputeCache<>(BASE_CAPACITY, pos -> generate(pos, Stage.BLOCK_RULES));

    /** How many coarse terrain samples {@link #shapeAt} keeps. */
    private static final int LATTICE_CAPACITY = 1 << 18;

    /**
     * Coarse terrain samples on the world's lattice, as chunks take them, for {@link #shapeAt}:
     * structures only need where the ground and water are at the positions they look at, which is
     * far cheaper than whole chunks.
     */
    private final ComputeCache<LatticePoint, Double> latticeSamples =
            new ComputeCache<>(LATTICE_CAPACITY, this::latticeSample);

    /**
     * Each thread's evaluation cache for the column {@link #shapeAt} last looked at: structures
     * look down a column a block at a time, and what doesn't depend on y is then worked out once.
     */
    private final ThreadLocal<ShapeColumn> shapeColumns = ThreadLocal.withInitial(ShapeColumn::new);

    /** The column a thread's {@link #shapeAt} last looked at, and its cache. */
    private static final class ShapeColumn {
        /** The column's x. */
        private long x;

        /** The column's z. */
        private long z;

        /** Its cache, or null before the first look. */
        private EvalCache cache;
    }

    /** The overlays applied at each block after interpolating, or empty if there are none. */
    private final List<Styles.Style> fineOverlays;

    /**
     * A point of the world's terrain lattice.
     *
     * @param x Its index along x.
     * @param y Its index along y.
     * @param z Its index along z.
     */
    private record LatticePoint(long x, long y, long z) {}

    /** The structures layer, or null if the world type places no structures. */
    private final Structures structures;

    /** The large layer, or null if the world type places nothing large. */
    private final LargeFeatures large;

    /**
     * The large layer for chunks generated without their roads, with its own trees, since which
     * survive depends on the roads; or null if there are no roads or nothing large.
     */
    private final LargeFeatures largeWithoutRoads;

    /**
     * How far around a chunk road footprints can change what is generated in it, in blocks: a tree
     * growing into it keeps out of footprints around its own trunk, and whether it stands at all
     * hangs on its rivals, cells around it over every thinning pass, keeping out of theirs. Routing
     * every road square this reaches before laying a chunk's roads means no generation thread waits
     * on routing.
     */
    private final int roadReach;

    /** The road squares being worked out in the background, by packed square. */
    private final java.util.Map<Long, java.util.concurrent.CompletableFuture<Void>> roadWork =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** The orders road squares are worked out in, by the executor they are worked out on. */
    private final java.util.Map<java.util.concurrent.Executor, OrderedExecutor> roadOrders =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** How many road squares were asked for, which orders their work: the first asked first. */
    private final AtomicLong roadsAsked = new AtomicLong();

    /** The small layer's placed features, in order. */
    private final List<PlacedFeature> small;

    /**
     * Set up generation.
     *
     * @param worldType The world type, compiled with the world seed.
     * @param seed The world seed.
     */
    public WorldGenerator(@NonNull WorldType worldType, long seed) {
        this.worldType = worldType;
        this.biomes = new BiomeSelector(worldType, seed);
        biomesById.put(worldType.fallbackBiome().id(), worldType.fallbackBiome());
        for (Biome biome : worldType.biomes()) {
            biomesById.put(biome.id(), biome);
        }
        final List<PlacedFeature> largeFeatures = new ArrayList<>();
        final List<PlacedFeature> smallFeatures = new ArrayList<>();
        for (PlacedFeature placed : worldType.features()) {
            (placed.layer() == PlacedFeature.Layer.LARGE ? largeFeatures : smallFeatures)
                    .add(placed);
        }
        small = List.copyOf(smallFeatures);
        fineOverlays =
                worldType.density() instanceof Styles styles
                        ? styles.fineIn(worldType.border())
                        : List.of();
        structures =
                worldType.structureSets().isEmpty()
                        ? null
                        : new Structures(
                                worldType.structureSets(),
                                baseChunks::get,
                                this::shapeAt,
                                this::biomeId,
                                fluidBlocks(),
                                worldType.roads(),
                                probe(worldType),
                                worldType.styles());
        large =
                largeFeatures.isEmpty()
                        ? null
                        : new LargeFeatures(
                                largeFeatures, baseChunks::get, fluidBlocks(), structures);
        largeWithoutRoads =
                largeFeatures.isEmpty() || structures == null || structures.roads() == null
                        ? null
                        : new LargeFeatures(
                                largeFeatures, baseChunks::get, fluidBlocks(), structures, false);
        int widest = 0;
        for (PlacedFeature placed : largeFeatures) {
            if (placed.feature() instanceof Feature.Tree tree) {
                final PlacedFeature.Cells cells = placed.cells();
                final int across = Math.max(cells.size()[0], cells.size()[2]);
                // Each pass looks a cell past the spacing; the anchored cells a cell further
                final double rivals = LargeFeatures.PASSES * (cells.spacingMax() + across) + across;
                widest =
                        (int)
                                Math.max(
                                        widest,
                                        2L * tree.species().maxRadius() + (long) Math.ceil(rivals));
            }
        }
        roadReach = widest;
    }

    /**
     * A probe for the ground over the heights a world type's settlements stand at.
     *
     * @param worldType The world type.
     * @return The probe.
     */
    private static TerrainProbe probe(WorldType worldType) {
        int top = Integer.MIN_VALUE;
        int bottom = Integer.MAX_VALUE;
        for (StructureSet set : worldType.structureSets()) {
            top = Math.max(top, set.maxY());
            bottom = Math.min(bottom, set.minY());
        }
        return new TerrainProbe(
                worldType.density(), worldType.fluids(), top + PROBE_ABOVE, bottom - PROBE_BELOW);
    }

    /**
     * Describe the roads with an end in an area: their ends, and their lengths and steepest grades
     * or why they aren't built. For the command line tools.
     *
     * @param minX The area's least x.
     * @param minZ The area's least z.
     * @param maxX The area's greatest x.
     * @param maxZ The area's greatest z.
     * @param every How far apart along each road to list its bed, in blocks.
     * @return One line per road, then its bridges and the stretches its earthworks don't reach,
     *     then one line per bed point.
     */
    public List<String> describeRoads(long minX, long minZ, long maxX, long maxZ, int every) {
        final List<String> out = new ArrayList<>();
        if (structures == null || structures.roads() == null) {
            return out;
        }
        final Roads roads = structures.roads();
        for (Roads.RoadKey key : roads.roadsFrom(minX, minZ, maxX, maxZ)) {
            final long start = System.nanoTime();
            final Roads.Route route = roads.routeOf(key);
            final long millis = (System.nanoTime() - start) / 1_000_000;
            if (!route.built()) {
                out.add(
                        String.format(
                                "%s: none: %s (%.0f straight, %d points looked at, %d ms)",
                                roads.describe(key),
                                route.reason(),
                                route.straight(),
                                route.visits(),
                                millis));
                continue;
            }
            final int last = route.xs().length - 1;
            out.add(
                    String.format(
                            "%s: %.0f long, %.0f straight, steepest %.3f, earthworks up to %d"
                                    + " (%d points past them), from %d %d %d to %d %d %d (%d"
                                    + " points looked at, %d ms)",
                            roads.describe(key),
                            route.length(),
                            route.straight(),
                            route.steepest(),
                            route.deepest(),
                            route.outside(),
                            Math.round(route.xs()[0]),
                            route.beds()[0],
                            Math.round(route.zs()[0]),
                            Math.round(route.xs()[last]),
                            route.beds()[last],
                            Math.round(route.zs()[last]),
                            route.visits(),
                            millis));
            // Each bridge and tunnel, and each run of points further from the ground than the
            // earthworks reach
            int run = -1;
            int runKind = 0;
            for (int i = 0; i <= last + 1; ++i) {
                int here = 0;
                if (i <= last) {
                    final int off = route.beds()[i] - route.grounds()[i];
                    if (route.bridges()[i]) {
                        here = 2;
                    } else if (route.tunnels()[i]) {
                        here = 3;
                    } else if (off > Roads.FILL_LIMIT || -off > Roads.CUT_LIMIT) {
                        here = 1;
                    }
                }
                if (run >= 0 && here != runKind) {
                    int most = 0;
                    for (int j = run; j < i; ++j) {
                        final int off = route.beds()[j] - route.grounds()[j];
                        most = Math.abs(off) > Math.abs(most) ? off : most;
                    }
                    final String what;
                    if (runKind == 2) {
                        what = "bridge, deck up to " + most + " over the ground,";
                    } else if (runKind == 3) {
                        what = "tunnel, up to " + -most + " under the ground,";
                    } else {
                        what = (most > 0 ? "fill" : "cut") + " up to " + Math.abs(most);
                    }
                    out.add(
                            String.format(
                                    "  %s for %d blocks from %d %d %d",
                                    what,
                                    i - run,
                                    Math.round(route.xs()[run]),
                                    route.beds()[run],
                                    Math.round(route.zs()[run])));
                    run = -1;
                }
                if (here != 0 && run < 0) {
                    run = i;
                    runKind = here;
                }
            }
            for (Structures.Placement stop : roads.stopsOf(key)) {
                final Structures.Instance piece = stop.instance();
                out.add(
                        String.format(
                                "  stop, %s at %d %d %d",
                                stop.structure().id(),
                                piece.x() + piece.sizeX() / 2,
                                piece.y(),
                                piece.z() + piece.sizeZ() / 2));
            }
            for (int i = every; i < last; i += every) {
                out.add(
                        String.format(
                                "  at %d %d %d, ground %d%s",
                                Math.round(route.xs()[i]),
                                route.beds()[i],
                                Math.round(route.zs()[i]),
                                route.grounds()[i],
                                route.bridges()[i]
                                        ? ", bridge"
                                        : route.tunnels()[i] ? ", tunnel" : ""));
            }
        }
        return out;
    }

    /**
     * The names of the blocks the world type's fluids fill with.
     *
     * @return The names.
     */
    private Set<String> fluidBlocks() {
        if (worldType.fluids() instanceof Fluids.Level level) {
            return Set.of(level.fluid().getName());
        }
        return Set.of();
    }

    /**
     * The large layer, for tests and debug views.
     *
     * @return The layer, or null if the world type places nothing large.
     */
    LargeFeatures getLarge() {
        return large;
    }

    /**
     * Describe what each structure set's cells hold over an area: the structure placed there, or
     * why there is none. For the command line tools.
     *
     * @param minX The area's least x.
     * @param minZ The area's least z.
     * @param maxX The area's greatest x.
     * @param maxZ The area's greatest z.
     * @return One line per cell whose corner is in the area, then one per anchor of what it holds.
     */
    public List<String> describeStructures(long minX, long minZ, long maxX, long maxZ) {
        final List<String> out = new ArrayList<>();
        if (structures == null) {
            return out;
        }
        for (int s = 0; s < structures.sets().size(); ++s) {
            final StructureSet set = structures.sets().get(s);
            final int spacing = set.spacing();
            for (long cz = Math.floorDiv(minZ, spacing); cz <= Math.floorDiv(maxZ, spacing); ++cz) {
                for (long cx = Math.floorDiv(minX, spacing);
                        cx <= Math.floorDiv(maxX, spacing);
                        ++cx) {
                    final Structures.Placement placement = structures.placement(s, cx, cz);
                    final String prefix = String.format("%s cell %d %d: ", set.id(), cx, cz);
                    final int at = out.size();
                    if (placement.structure() == null) {
                        out.add(prefix + "none: " + placement.reason());
                    } else if (!placement.structure().members().isEmpty()) {
                        out.add(
                                String.format(
                                        "%s%s, %d pieces, %d households%s",
                                        prefix,
                                        placement.structure().id(),
                                        placement.pieces().size(),
                                        Structures.households(placement),
                                        style(placement)));
                        for (Structures.Instance instance : placement.pieces()) {
                            describe(out, "  ", instance);
                        }
                        for (Structures.Lane lane : placement.lanes()) {
                            for (int i = 1; i < lane.decks().length; ++i) {
                                if (lane.decks()[i] && !lane.decks()[i - 1]) {
                                    out.add(
                                            String.format(
                                                    "  bridge at %d %d %d",
                                                    lane.xs()[i], lane.ys()[i], lane.zs()[i]));
                                }
                            }
                        }
                    } else {
                        describe(out, prefix, placement.instance());
                        if (!style(placement).isEmpty()) {
                            out.set(at, out.get(at) + style(placement));
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * Name the style a placement is built in, for the command line tools.
     *
     * @param placement The placement, which holds a structure.
     * @return What goes after its line; empty when it is in none.
     */
    private String style(Structures.Placement placement) {
        final String style = structures.styleOf(placement.structure());
        return style == null ? "" : ", in style " + style;
    }

    /**
     * Describe a structure fitted to the ground and its anchors, for the command line tools.
     *
     * @param out Where the lines go.
     * @param prefix What goes before its line.
     * @param instance The structure.
     */
    private void describe(List<String> out, String prefix, Structures.Instance instance) {
        out.add(
                String.format(
                        "%s%s at %d %d %d, %d by %d by %d, turned %d",
                        prefix,
                        instance.structure().id(),
                        instance.x(),
                        instance.y(),
                        instance.z(),
                        instance.sizeX(),
                        instance.sizeY(),
                        instance.sizeZ(),
                        instance.turns()));
        for (Template.Anchor anchor : structures.shape(instance).anchors()) {
            out.add(
                    String.format(
                            "  %s at %d %d %d",
                            anchor.name(),
                            instance.x() + anchor.x(),
                            instance.y() + anchor.y(),
                            instance.z() + anchor.z()));
        }
    }

    /**
     * The structures layer, for tests and debug views.
     *
     * @return The layer, or null if the world type places no structures.
     */
    Structures getStructures() {
        return structures;
    }

    /**
     * The world type.
     *
     * @return The world type.
     */
    public WorldType getWorldType() {
        return worldType;
    }

    /**
     * Chooses biomes, for debug views.
     *
     * @return The selector.
     */
    public BiomeSelector getBiomes() {
        return biomes;
    }

    /**
     * Counters for instrumentation.
     *
     * @return The counters.
     */
    public Stats getStats() {
        return stats;
    }

    /**
     * Generate a chunk completely.
     *
     * @param pos The chunk.
     * @return The chunk.
     */
    public Chunk generate(@NonNull ChunkPos pos) {
        return generate(pos, Stage.FEATURES);
    }

    /**
     * Generate a chunk up to a stage.
     *
     * @param pos The chunk.
     * @param until The last stage to run.
     * @return The chunk.
     * @throws IllegalArgumentException If the stage isn't built yet.
     */
    public Chunk generate(@NonNull ChunkPos pos, @NonNull Stage until) {
        if (!until.isBuilt()) {
            throw new IllegalArgumentException("Stage " + until + " is not built yet");
        }
        stats.chunks.incrementAndGet();
        final EvalCache cache = EvalCache.borrow();
        try {
            return generate(pos, until, cache);
        } finally {
            EvalCache.giveBack(cache);
        }
    }

    /**
     * The block at a position as the terrain and fluids alone make it, the same as a chunk
     * generated there would have before its block rules: air, a fluid's block, or the default block
     * where solid. For fitting structures, which look at a few columns, so it works out only the
     * position rather than a whole chunk.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private Block shapeAt(long x, long y, long z) {
        if (!worldType.inside(x, y, z)) {
            return World.AIR;
        }
        final ShapeColumn column = shapeColumns.get();
        if (column.cache == null || column.x != x || column.z != z) {
            // A new column: values cached for the last one would only fill the cache, so give
            // it back cleared and take one again, which is the same one with its grown tables
            if (column.cache != null) {
                EvalCache.giveBack(column.cache);
            }
            column.cache = EvalCache.borrow();
            column.x = x;
            column.z = z;
        }
        final EvalCache cache = column.cache;
        double value = interpolate(x, y, z);
        if (!fineOverlays.isEmpty()) {
            // An overlay whose weight is zero here changes nothing, so the world's whole list
            // gives what a chunk's own does
            value =
                    ((Styles) worldType.density())
                            .applyOverlays(value, fineOverlays, x, y, z, cache);
        }
        if (value > 0) {
            return worldType.defaultBlock();
        }
        final Block fluid = worldType.fluids().fluidAt(x, y, z, cache);
        return fluid == null ? World.AIR : fluid;
    }

    /**
     * The coarse terrain interpolated at a block, bit for bit as {@link Lattice#interpolate} gives
     * it in a chunk: the lattice is fixed in the world, and the corners and weights go in the same
     * order.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The density.
     */
    private double interpolate(long x, long y, long z) {
        final int[] cell = worldType.interpolation();
        final long bx = Math.floorDiv(x, cell[0]);
        final long by = Math.floorDiv(y, cell[1]);
        final long bz = Math.floorDiv(z, cell[2]);
        final double tx = (double) Math.floorMod(x, cell[0]) / cell[0];
        final double ty = (double) Math.floorMod(y, cell[1]) / cell[1];
        final double tz = (double) Math.floorMod(z, cell[2]) / cell[2];
        double result = 0;
        for (int corner = 0; corner < 1 << DensityNode.AXIS_COUNT; ++corner) {
            final boolean farX = (corner & 1) != 0;
            final boolean farY = (corner & 2) != 0;
            final boolean farZ = (corner & 4) != 0;
            double weight = 1;
            weight *= farX ? tx : 1 - tx;
            weight *= farY ? ty : 1 - ty;
            weight *= farZ ? tz : 1 - tz;
            if (weight != 0) {
                result +=
                        weight
                                * latticeSamples.get(
                                        new LatticePoint(
                                                bx + (farX ? 1 : 0),
                                                by + (farY ? 1 : 0),
                                                bz + (farZ ? 1 : 0)));
            }
        }
        return result;
    }

    /**
     * Work out a coarse terrain sample, as a chunk's lattice does.
     *
     * @param point The lattice point.
     * @return The density there, before overlays.
     */
    private double latticeSample(@NonNull LatticePoint point) {
        final int[] cell = worldType.interpolation();
        final DensityNode density =
                worldType.density() instanceof Styles styles
                        ? styles.coarse()
                        : worldType.density();
        final EvalCache cache = EvalCache.borrow();
        try {
            return density.value(
                    (double) (point.x() * cell[0]),
                    (double) (point.y() * cell[1]),
                    (double) (point.z() * cell[2]),
                    cache);
        } finally {
            EvalCache.giveBack(cache);
        }
    }

    /**
     * The biome at a position, as generating its chunk chooses it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The biome's ID.
     */
    private String biomeId(long x, long y, long z) {
        final EvalCache cache = EvalCache.borrow();
        try {
            return biomeAt(x, y, z, cache).id();
        } finally {
            EvalCache.giveBack(cache);
        }
    }

    /**
     * Generate a chunk up to a stage, with a cache.
     *
     * @param pos The chunk.
     * @param until The last stage to run.
     * @param cache The chunk's cache, empty.
     * @return The chunk.
     */
    private Chunk generate(@NonNull ChunkPos pos, @NonNull Stage until, @NonNull EvalCache cache) {
        return generate(pos, until, cache, true);
    }

    /**
     * Whether a chunk can be generated with its roads without waiting for any to be routed. Routing
     * a long road can take many seconds, so a server can generate a chunk without its roads first
     * ({@link #generateWithoutRoads}) and the roads once {@link #prepareRoads} has them.
     *
     * @param pos The chunk.
     * @return True if its roads are worked out, or the world has none.
     */
    public boolean roadsReady(@NonNull ChunkPos pos) {
        final Roads roads = structures == null ? null : structures.roads();
        if (roads == null) {
            return true;
        }
        final long[] squares = roadSquares(pos);
        for (long rz = squares[1]; rz <= squares[3]; ++rz) {
            for (long rx = squares[0]; rx <= squares[2]; ++rx) {
                if (!roads.ready(rx, rz)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Work out the roads a chunk needs, on an executor, each road square once however many chunks
     * ask for it.
     *
     * @param pos The chunk.
     * @param executor Where to route.
     * @return Completes once {@link #roadsReady} would say so, unless the roads were dropped from
     *     the cache again since.
     */
    public java.util.concurrent.CompletableFuture<Void> prepareRoads(
            @NonNull ChunkPos pos, @NonNull java.util.concurrent.Executor executor) {
        final Roads roads = structures == null ? null : structures.roads();
        if (roads == null) {
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
        final long[] squares = roadSquares(pos);
        // A square asked for earlier, nearer the players, goes first even once others are waiting
        final OrderedExecutor ordered = roadOrders.computeIfAbsent(executor, OrderedExecutor::new);
        final List<java.util.concurrent.CompletableFuture<Void>> work = new ArrayList<>();
        for (long rz = squares[1]; rz <= squares[3]; ++rz) {
            for (long rx = squares[0]; rx <= squares[2]; ++rx) {
                final long x = rx;
                final long z = rz;
                work.add(
                        roadWork.compute(
                                (z << Integer.SIZE) ^ (x & 0xffff_ffffL),
                                (key, old) -> {
                                    if (old != null && !old.isDone()) {
                                        return old;
                                    }
                                    final java.util.concurrent.Executor mine =
                                            ordered.at(roadsAsked.getAndIncrement());
                                    return java.util.concurrent.CompletableFuture.supplyAsync(
                                                    () -> roads.prepare(x, z, mine), mine)
                                            .thenCompose(Function.identity());
                                }));
            }
        }
        return java.util.concurrent.CompletableFuture.allOf(
                work.toArray(new java.util.concurrent.CompletableFuture<?>[0]));
    }

    /**
     * The road squares whose roads can change a chunk.
     *
     * @param pos The chunk.
     * @return The least x and z and the greatest x and z of the squares.
     */
    private long[] roadSquares(@NonNull ChunkPos pos) {
        return new long[] {
            Math.floorDiv(pos.blockX() - roadReach, Roads.REGION),
            Math.floorDiv(pos.blockZ() - roadReach, Roads.REGION),
            Math.floorDiv(pos.blockX() + World.CHUNK_SIZE - 1 + roadReach, Roads.REGION),
            Math.floorDiv(pos.blockZ() + World.CHUNK_SIZE - 1 + roadReach, Roads.REGION)
        };
    }

    /**
     * Generate a chunk fully except for its roads, which never waits for routing: what is there
     * before the roads come, and the same as {@link #generate(ChunkPos)} where no road reaches. A
     * road's footprint is left out too, so trees may stand where it will go.
     *
     * @param pos The chunk.
     * @return The chunk.
     */
    public Chunk generateWithoutRoads(@NonNull ChunkPos pos) {
        stats.chunks.incrementAndGet();
        final EvalCache cache = EvalCache.borrow();
        try {
            return generate(pos, Stage.FEATURES, cache, false);
        } finally {
            EvalCache.giveBack(cache);
        }
    }

    /**
     * Generate a chunk up to a stage, with a cache, with or without its roads.
     *
     * @param pos The chunk.
     * @param until The last stage to run.
     * @param cache The chunk's cache, empty.
     * @param withRoads Whether the roads go in, and are kept out of by later layers.
     * @return The chunk.
     */
    private Chunk generate(
            @NonNull ChunkPos pos,
            @NonNull Stage until,
            @NonNull EvalCache cache,
            boolean withRoads) {
        Chunk chunk = new Chunk(World.AIR, worldType.fallbackBiome().id());
        if (until.includes(Stage.BIOMES)) {
            chooseBiomes(chunk, pos, cache);
        }
        if (!until.includes(Stage.TERRAIN)) {
            return chunk;
        }
        final boolean[] solid = terrain(pos, cache);
        final Block[] fluid =
                until.includes(Stage.FLUIDS) ? fluids(pos, solid, cache) : new Block[0];
        fill(chunk, pos, solid, fluid, until.includes(Stage.BLOCK_RULES), cache);
        if (until.includes(Stage.STRUCTURES) && structures != null) {
            structures.stamp(chunk, pos, withRoads);
        }
        if (until.includes(Stage.FEATURES)) {
            final List<Structures.Footprint> footprints =
                    structures == null ? List.of() : structures.footprints(pos, withRoads);
            final LargeFeatures trees =
                    withRoads || largeWithoutRoads == null ? large : largeWithoutRoads;
            if (trees != null) {
                trees.stamp(chunk, pos, footprints);
            }
            if (!small.isEmpty()) {
                placeFeatures(chunk, pos, solid, fluid, footprints, cache);
            }
        }
        return chunk;
    }

    /**
     * Choose the biome of each cell.
     *
     * @param chunk The chunk.
     * @param pos Where it is.
     * @param cache The chunk's cache.
     */
    private void chooseBiomes(@NonNull Chunk chunk, @NonNull ChunkPos pos, EvalCache cache) {
        for (int cy = 0; cy < Chunk.BIOME_CELLS; ++cy) {
            for (int cz = 0; cz < Chunk.BIOME_CELLS; ++cz) {
                for (int cx = 0; cx < Chunk.BIOME_CELLS; ++cx) {
                    final long x = pos.blockX() + (long) cx * Chunk.BIOME_CELL_SIZE;
                    final long y = pos.blockY() + (long) cy * Chunk.BIOME_CELL_SIZE;
                    final long z = pos.blockZ() + (long) cz * Chunk.BIOME_CELL_SIZE;
                    chunk.setBiomeCell(cx, cy, cz, biomeAt(x, y, z, cache).id());
                }
            }
        }
    }

    /**
     * The biome of the cell a position is in, as generating its chunk chooses it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param cache The chunk's cache.
     * @return The biome.
     */
    private Biome biomeAt(long x, long y, long z, EvalCache cache) {
        final long cellX = Math.floorDiv(x, Chunk.BIOME_CELL_SIZE);
        final long cellY = Math.floorDiv(y, Chunk.BIOME_CELL_SIZE);
        final long cellZ = Math.floorDiv(z, Chunk.BIOME_CELL_SIZE);
        final double[] values =
                biomes.parameters(
                        cellX * Chunk.BIOME_CELL_SIZE + CELL_CENTER,
                        cellY * Chunk.BIOME_CELL_SIZE + CELL_CENTER,
                        cellZ * Chunk.BIOME_CELL_SIZE + CELL_CENTER,
                        cache);
        return biomes.choose(values, cellX, cellY, cellZ);
    }

    /**
     * Place the small features, after the large ones: every open position with solid ground under
     * it that is still air rolls once for each placed feature that goes in its biome, in order, and
     * takes the first that lands and passes its conditions. Everything is worked out from the
     * terrain and block rules, so the chunk below never needs to exist. Nothing goes inside a
     * structure's footprint, whose ground the structure may have changed.
     *
     * @param chunk The chunk, its blocks chosen.
     * @param pos Where it is.
     * @param solid The solid flags.
     * @param fluid The fluid at each position, or empty.
     * @param footprints The structure footprints that reach the chunk.
     * @param cache The chunk's cache.
     */
    private void placeFeatures(
            @NonNull Chunk chunk,
            @NonNull ChunkPos pos,
            boolean @NonNull [] solid,
            Block @NonNull [] fluid,
            @NonNull List<Structures.Footprint> footprints,
            EvalCache cache) {
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    final int rx = x + MARGIN_XZ;
                    final int ry = y + MARGIN_Y;
                    final int rz = z + MARGIN_XZ;
                    final int index = regionIndex(rx, ry, rz);
                    if (solid[index]
                            || (fluid.length > 0 && fluid[index] != null)
                            || !solid[regionIndex(rx, ry - 1, rz)]
                            || inFootprint(
                                    footprints,
                                    pos.blockX() + x,
                                    pos.blockY() + y,
                                    pos.blockZ() + z)) {
                        continue;
                    }
                    placeOn(chunk, pos, x, y, z, solid, fluid, cache);
                }
            }
        }
    }

    /**
     * Whether a position is inside any of some structure footprints.
     *
     * @param footprints The footprints.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if inside one.
     */
    static boolean inFootprint(List<Structures.Footprint> footprints, long x, long y, long z) {
        for (int i = 0; i < footprints.size(); ++i) {
            if (footprints.get(i).contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Roll the features for one floor position, and place the first that lands.
     *
     * @param chunk The chunk.
     * @param pos Where it is.
     * @param x The position's x within the chunk.
     * @param y The position's y within the chunk.
     * @param z The position's z within the chunk.
     * @param solid The solid flags.
     * @param fluid The fluid at each position, or empty.
     * @param cache The chunk's cache.
     */
    private void placeOn(
            @NonNull Chunk chunk,
            @NonNull ChunkPos pos,
            int x,
            int y,
            int z,
            boolean @NonNull [] solid,
            Block @NonNull [] fluid,
            EvalCache cache) {
        if (!World.AIR.equals(chunk.getBlock(x, y, z))) {
            // A large feature is already here
            return;
        }
        final String biome = chunk.getBiome(x, y, z);
        final long wx = pos.blockX() + x;
        final long wy = pos.blockY() + y;
        final long wz = pos.blockZ() + z;
        final long position = WorldgenHash.combine(wx, WorldgenHash.combine(wy, wz));
        BlockRules.Context context = null;
        for (PlacedFeature placed : small) {
            if (!placed.biomes().contains(biome)) {
                continue;
            }
            final long roll = WorldgenHash.combine(placed.salt(), position);
            if (unit(roll) >= placed.chance()) {
                continue;
            }
            if (context == null) {
                // Exposure describes solid positions, so an open one has none
                context =
                        new BlockRules.Context(
                                wx,
                                wy,
                                wz,
                                0,
                                0,
                                biome,
                                touchesFluid(fluid, x + MARGIN_XZ, y + MARGIN_Y, z + MARGIN_XZ),
                                y > 0
                                        ? chunk.getBlock(x, y - 1, z)
                                        : ruleBlock(pos, x, y - 1, z, solid, fluid, cache),
                                cache);
            }
            if (!placed.passes(context)) {
                continue;
            }
            if (placed.feature() instanceof Feature.SingleBlock single) {
                chunk.setBlock(x, y, z, single.pick(unit(WorldgenHash.mix64(roll ^ PICK_SALT))));
                return;
            }
        }
    }

    /**
     * The block a solid position gets from the terrain and block rules, as its own chunk chooses
     * it. For positions just below the chunk, whose biome isn't in this chunk.
     *
     * @param pos The chunk.
     * @param x The position's x within the chunk.
     * @param y The position's y within the chunk, which may be -1.
     * @param z The position's z within the chunk.
     * @param solid The solid flags.
     * @param fluid The fluid at each position, or empty.
     * @param cache The chunk's cache.
     * @return The block.
     */
    private Block ruleBlock(
            @NonNull ChunkPos pos,
            int x,
            int y,
            int z,
            boolean @NonNull [] solid,
            Block @NonNull [] fluid,
            EvalCache cache) {
        final Biome biome = biomeAt(pos.blockX() + x, pos.blockY() + y, pos.blockZ() + z, cache);
        final BlockRules.Match match = match(biome.id(), pos, x, y, z, solid, fluid, cache);
        return match == null ? worldType.defaultBlock() : match.block();
    }

    /**
     * A roll as a number from 0 up to 1.
     *
     * @param hash The roll.
     * @return Its top 53 bits as a fraction.
     */
    private static double unit(long hash) {
        return (hash >>> UNIT_SHIFT) * UNIT_SCALE;
    }

    /**
     * The index of a position in the region worked out around a chunk.
     *
     * @param rx The x offset from the region's start.
     * @param ry The y offset from the region's start.
     * @param rz The z offset from the region's start.
     * @return The index.
     */
    private static int regionIndex(int rx, int ry, int rz) {
        return rx + REGION_XZ * (rz + REGION_XZ * ry);
    }

    /**
     * Which positions are solid, over the chunk and its margins.
     *
     * @param pos The chunk.
     * @param cache The chunk's cache.
     * @return Solid flags, indexed by {@link #regionIndex}.
     */
    private boolean[] terrain(@NonNull ChunkPos pos, EvalCache cache) {
        final long startX = pos.blockX() - MARGIN_XZ;
        final long startY = pos.blockY() - MARGIN_Y;
        final long startZ = pos.blockZ() - MARGIN_XZ;
        boolean[] solid = new boolean[REGION_XZ * REGION_Y * REGION_XZ];
        final Box region =
                new Box(
                        startX,
                        startY,
                        startZ,
                        startX + REGION_XZ - 1,
                        startY + REGION_Y - 1,
                        startZ + REGION_XZ - 1);
        final Box border = worldType.border();
        if (region.maxX() < border.minX()
                || region.minX() > border.maxX()
                || region.maxY() < border.minY()
                || region.minY() > border.maxY()
                || region.maxZ() < border.minZ()
                || region.minZ() > border.maxZ()) {
            stats.outsideBorder.incrementAndGet();
            return solid;
        }

        final int[] cell = worldType.interpolation();
        // Interpolated values blend lattice samples up to a cell outside the region
        final Interval range = worldType.density().bounds(region.expand(cell[0], cell[1], cell[2]));
        final boolean wholeInside =
                worldType.inside((long) region.minX(), (long) region.minY(), (long) region.minZ())
                        && worldType.inside(
                                (long) region.maxX(), (long) region.maxY(), (long) region.maxZ());
        if (range.max() <= 0) {
            stats.skippedAir.incrementAndGet();
            return solid;
        }
        if (range.min() > 0 && wholeInside) {
            stats.skippedSolid.incrementAndGet();
            java.util.Arrays.fill(solid, true);
            return solid;
        }

        final Lattice lattice = new Lattice(region, cell);
        // Overlays with their own grid are applied at each block after interpolating the rest,
        // so thin shapes stay sharp; only those that can reach this region cost anything
        final Styles styles = worldType.density() instanceof Styles s ? s : null;
        final List<Styles.Style> fine = styles != null ? styles.fineIn(region) : List.of();
        final DensityNode density = styles != null ? styles.coarse() : worldType.density();
        double[] samples = new double[lattice.count()];
        for (int ly = 0; ly < lattice.sizes[1]; ++ly) {
            for (int lz = 0; lz < lattice.sizes[2]; ++lz) {
                for (int lx = 0; lx < lattice.sizes[0]; ++lx) {
                    samples[lattice.index(lx, ly, lz)] =
                            density.value(
                                    lattice.coordinate(0, lx),
                                    lattice.coordinate(1, ly),
                                    lattice.coordinate(2, lz),
                                    cache);
                }
            }
        }
        stats.latticeSamples.addAndGet(samples.length);

        for (int ry = 0; ry < REGION_Y; ++ry) {
            for (int rz = 0; rz < REGION_XZ; ++rz) {
                for (int rx = 0; rx < REGION_XZ; ++rx) {
                    final long x = startX + rx;
                    final long y = startY + ry;
                    final long z = startZ + rz;
                    if (!worldType.inside(x, y, z)) {
                        continue;
                    }
                    double value = lattice.interpolate(samples, x, y, z);
                    if (!fine.isEmpty()) {
                        value = styles.applyOverlays(value, fine, x, y, z, cache);
                    }
                    solid[regionIndex(rx, ry, rz)] = value > 0;
                }
            }
        }
        return solid;
    }

    /**
     * The coarse lattice terrain is sampled on, covering a region, aligned to world coordinates.
     */
    private static final class Lattice {
        /** The first lattice coordinate along each axis. */
        private final long[] starts = new long[DensityNode.AXIS_COUNT];

        /** The cell size along each axis. */
        private final int[] cells;

        /** How many lattice points along each axis. */
        private final int[] sizes = new int[DensityNode.AXIS_COUNT];

        /**
         * Cover a region.
         *
         * @param region The region.
         * @param cells The cell size along each axis.
         */
        Lattice(@NonNull Box region, int @NonNull [] cells) {
            this.cells = cells;
            final double[] mins = {region.minX(), region.minY(), region.minZ()};
            final double[] maxes = {region.maxX(), region.maxY(), region.maxZ()};
            for (int axis = 0; axis < DensityNode.AXIS_COUNT; ++axis) {
                starts[axis] = Math.floorDiv((long) mins[axis], cells[axis]) * cells[axis];
                final long end = -Math.floorDiv(-(long) maxes[axis], cells[axis]) * cells[axis];
                sizes[axis] = (int) ((end - starts[axis]) / cells[axis]) + 1;
            }
        }

        /**
         * How many points there are.
         *
         * @return The count.
         */
        int count() {
            return sizes[0] * sizes[1] * sizes[2];
        }

        /**
         * A point's index in the sample array.
         *
         * @param lx The point along x.
         * @param ly The point along y.
         * @param lz The point along z.
         * @return The index.
         */
        int index(int lx, int ly, int lz) {
            return lx + sizes[0] * (lz + sizes[2] * ly);
        }

        /**
         * A point's world coordinate.
         *
         * @param axis The axis index.
         * @param point The point along it.
         * @return The coordinate.
         */
        double coordinate(int axis, int point) {
            return starts[axis] + (long) point * cells[axis];
        }

        /**
         * The interpolated terrain at a block.
         *
         * @param samples The lattice samples.
         * @param x The block's x.
         * @param y The block's y.
         * @param z The block's z.
         * @return The density.
         */
        double interpolate(double @NonNull [] samples, long x, long y, long z) {
            // Scalars rather than per-axis arrays: this runs for every block generated
            final long ox = x - starts[0];
            final long oy = y - starts[1];
            final long oz = z - starts[2];
            int bx = (int) (ox / cells[0]);
            int by = (int) (oy / cells[1]);
            int bz = (int) (oz / cells[2]);
            double tx = (double) (ox % cells[0]) / cells[0];
            double ty = (double) (oy % cells[1]) / cells[1];
            double tz = (double) (oz % cells[2]) / cells[2];
            if (bx >= sizes[0] - 1) {
                bx = sizes[0] - 2;
                tx = 1;
            }
            if (by >= sizes[1] - 1) {
                by = sizes[1] - 2;
                ty = 1;
            }
            if (bz >= sizes[2] - 1) {
                bz = sizes[2] - 2;
                tz = 1;
            }
            // Corners in the same order, and weights multiplied in the same order, as ever, so
            // the result is bit for bit the same
            double result = 0;
            for (int corner = 0; corner < 1 << DensityNode.AXIS_COUNT; ++corner) {
                final boolean farX = (corner & 1) != 0;
                final boolean farY = (corner & 2) != 0;
                final boolean farZ = (corner & 4) != 0;
                double weight = 1;
                weight *= farX ? tx : 1 - tx;
                weight *= farY ? ty : 1 - ty;
                weight *= farZ ? tz : 1 - tz;
                if (weight != 0) {
                    result +=
                            weight
                                    * samples[
                                            index(
                                                    bx + (farX ? 1 : 0),
                                                    by + (farY ? 1 : 0),
                                                    bz + (farZ ? 1 : 0))];
                }
            }
            return result;
        }
    }

    /**
     * Which open positions hold fluid: the chunk and one block around it.
     *
     * @param pos The chunk.
     * @param solid The solid flags.
     * @param cache The chunk's cache.
     * @return The fluid at each region position, null for none, indexed by {@link #regionIndex};
     *     only filled around the chunk.
     */
    private Block[] fluids(@NonNull ChunkPos pos, boolean @NonNull [] solid, EvalCache cache) {
        Block[] fluid = new Block[solid.length];
        final long startX = pos.blockX() - MARGIN_XZ;
        final long startY = pos.blockY() - MARGIN_Y;
        final long startZ = pos.blockZ() - MARGIN_XZ;
        final Fluids fluids = worldType.fluids();
        final Interval level =
                fluids.levelBounds(
                        new Box(
                                startX,
                                pos.blockY() - 1,
                                startZ,
                                startX + REGION_XZ - 1,
                                pos.blockY() + World.CHUNK_SIZE,
                                startZ + REGION_XZ - 1));
        // Fluid fills below the level, so a chunk certainly above it has none
        if (level == null || level.max() <= pos.blockY() - 1) {
            return fluid;
        }
        for (int ry = MARGIN_Y - 1; ry <= MARGIN_Y + World.CHUNK_SIZE; ++ry) {
            for (int rz = 0; rz < REGION_XZ; ++rz) {
                for (int rx = 0; rx < REGION_XZ; ++rx) {
                    final int index = regionIndex(rx, ry, rz);
                    final long x = startX + rx;
                    final long y = startY + ry;
                    final long z = startZ + rz;
                    if (!solid[index] && worldType.inside(x, y, z)) {
                        fluid[index] = fluids.fluidAt(x, y, z, cache);
                    }
                }
            }
        }
        return fluid;
    }

    /**
     * Write the chunk's blocks.
     *
     * @param chunk The chunk.
     * @param pos Where it is.
     * @param solid The solid flags.
     * @param fluid The fluid at each position, or empty if fluids aren't generated.
     * @param rules Whether to choose solid blocks by block rules.
     * @param cache The chunk's cache.
     */
    private void fill(
            @NonNull Chunk chunk,
            @NonNull ChunkPos pos,
            boolean @NonNull [] solid,
            Block @NonNull [] fluid,
            boolean rules,
            EvalCache cache) {
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    final int rx = x + MARGIN_XZ;
                    final int ry = y + MARGIN_Y;
                    final int rz = z + MARGIN_XZ;
                    final int index = regionIndex(rx, ry, rz);
                    if (!solid[index]) {
                        if (fluid.length > 0 && fluid[index] != null) {
                            chunk.setBlock(x, y, z, fluid[index]);
                        }
                        continue;
                    }
                    Block block = worldType.defaultBlock();
                    if (rules) {
                        final BlockRules.Match match =
                                match(chunk.getBiome(x, y, z), pos, x, y, z, solid, fluid, cache);
                        if (match != null) {
                            block = match.block();
                        }
                    }
                    chunk.setBlock(x, y, z, block);
                }
            }
        }
    }

    /**
     * The block rule that chooses a solid block, if any.
     *
     * @param biomeId The position's biome.
     * @param pos The chunk.
     * @param x The block's x within the chunk.
     * @param y The block's y within the chunk.
     * @param z The block's z within the chunk.
     * @param solid The solid flags.
     * @param fluid The fluid at each position, or empty.
     * @param cache The chunk's cache.
     * @return The match, or null if the biome has no rules or none match.
     */
    private BlockRules.Match match(
            @NonNull String biomeId,
            @NonNull ChunkPos pos,
            int x,
            int y,
            int z,
            boolean @NonNull [] solid,
            Block @NonNull [] fluid,
            EvalCache cache) {
        final Biome biome = biomesById.get(biomeId);
        if (biome == null || biome.blockRules() == null) {
            return null;
        }
        final int rx = x + MARGIN_XZ;
        final int ry = y + MARGIN_Y;
        final int rz = z + MARGIN_XZ;
        final BlockRules.Context context =
                new BlockRules.Context(
                        pos.blockX() + x,
                        pos.blockY() + y,
                        pos.blockZ() + z,
                        distanceToOpen(solid, rx, ry, rz, 1),
                        distanceToOpen(solid, rx, ry, rz, -1),
                        biomeId,
                        touchesFluid(fluid, rx, ry, rz),
                        null,
                        cache);
        return biome.blockRules().explain(context);
    }

    /**
     * Why a block is what it is: the block rule that chose it, the same way generation does.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The rule's match, or null if the position is open, or solid with the default block.
     */
    public BlockRules.Match explain(long x, long y, long z) {
        final ChunkPos pos = ChunkPos.containing(x, y, z);
        final EvalCache cache = new EvalCache();
        Chunk chunk = new Chunk(World.AIR, worldType.fallbackBiome().id());
        chooseBiomes(chunk, pos, cache);
        final boolean[] solid = terrain(pos, cache);
        final int lx = (int) (x - pos.blockX());
        final int ly = (int) (y - pos.blockY());
        final int lz = (int) (z - pos.blockZ());
        if (!solid[regionIndex(lx + MARGIN_XZ, ly + MARGIN_Y, lz + MARGIN_XZ)]) {
            return null;
        }
        return match(
                chunk.getBiome(lx, ly, lz),
                pos,
                lx,
                ly,
                lz,
                solid,
                fluids(pos, solid, cache),
                cache);
    }

    /**
     * How many blocks up or down to the first open position, capped.
     *
     * @param solid The solid flags.
     * @param rx The block's x in the region.
     * @param ry The block's y in the region.
     * @param rz The block's z in the region.
     * @param step 1 to look up, -1 to look down.
     * @return The distance, from 1 for open right next to it to {@value BlockRules#EXPOSURE_CAP}.
     */
    private static int distanceToOpen(boolean[] solid, int rx, int ry, int rz, int step) {
        for (int distance = 1; distance < BlockRules.EXPOSURE_CAP; ++distance) {
            if (!solid[regionIndex(rx, ry + step * distance, rz)]) {
                return distance;
            }
        }
        return BlockRules.EXPOSURE_CAP;
    }

    /**
     * Whether any face of a block touches fluid.
     *
     * @param fluid The fluid at each position, or empty.
     * @param rx The block's x in the region.
     * @param ry The block's y in the region.
     * @param rz The block's z in the region.
     * @return True if a neighbor is fluid.
     */
    private static boolean touchesFluid(Block[] fluid, int rx, int ry, int rz) {
        if (fluid.length == 0) {
            return false;
        }
        return fluid[regionIndex(rx + 1, ry, rz)] != null
                || fluid[regionIndex(rx - 1, ry, rz)] != null
                || fluid[regionIndex(rx, ry + 1, rz)] != null
                || fluid[regionIndex(rx, ry - 1, rz)] != null
                || fluid[regionIndex(rx, ry, rz + 1)] != null
                || fluid[regionIndex(rx, ry, rz - 1)] != null;
    }
}
