package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.EvalCache;
import com.ikalagaming.factory.world.gen.density.Interpolated;
import com.ikalagaming.factory.world.gen.density.Interval;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ForkJoinPool;

/**
 * Finds the nearest biome or structure to a place, for {@code /locate}. Both searches are pure
 * functions of the seed, so they agree with the chunks the world generates, without generating more
 * than they must.
 *
 * <ul>
 *   <li><b>Biomes</b> come from the parameters alone, so the search only samples noise. It looks at
 *       columns {@value #BIOME_STEP} blocks apart, ring by ring out from the place, at the place's
 *       height and {@value #BIOME_LAYERS} layers {@value #BIOME_LAYER} blocks apart above and below
 *       it, since biomes such as caverns depend on height. Parameters that don't change with height
 *       are worked out once a column, and one of them that no wanted biome accepts rules the whole
 *       column out. Each sample stops at the first parameter that no wanted biome accepts, and the
 *       parameters expected to rule the most places out for their cost are tried first, so most
 *       places cost one or two noise lookups.
 *   <li><b>Structures</b> are rolled from each cell's hash, which is cheap. Only cells that would
 *       try a wanted structure, or a group that could hold one, are fitted to the ground, which
 *       generates chunks; at most {@code maxFits} of them per search. A ring's cells are fitted in
 *       parallel, after the earlier sets' cells they give way to, which gives the same answer as
 *       one at a time.
 * </ul>
 *
 * <p>Distances are across, ignoring height. A search finishes the rings that could still hold
 * something nearer than its best find before it stops.
 */
public final class Locator {

    /** Blocks between the columns a biome search looks at. */
    public static final int BIOME_STEP = 32;

    /** Blocks between the heights a biome search looks at in each column. */
    public static final int BIOME_LAYER = 32;

    /** How many heights a biome search looks at above, and below, the place's. */
    public static final int BIOME_LAYERS = 3;

    /** How far a biome search looks unless told, in blocks. */
    public static final int DEFAULT_BIOME_RADIUS = 6400;

    /** How far a structure search looks unless told, in blocks. */
    public static final int DEFAULT_STRUCTURE_RADIUS = 16_384;

    /** How many cells a structure search fits to the ground unless told. */
    public static final int DEFAULT_MAX_FITS = 256;

    /** Where in a biome cell its parameters are sampled: the middle. */
    private static final int CELL_CENTER = Chunk.BIOME_CELL_SIZE / 2;

    /**
     * What a search found.
     *
     * @param id The biome or structure found.
     * @param x Its x: a biome cell's middle, or a structure's middle.
     * @param y Its y: a biome cell's middle, or the ground a structure stands on.
     * @param z Its z.
     * @param distance How far it is across from where the search started, in blocks.
     */
    public record Found(@NonNull String id, long x, long y, long z, double distance) {}

    /**
     * How a search went.
     *
     * @param found The nearest match, or empty.
     * @param looked How many places it sampled, or cells it fitted to the ground.
     * @param cutShort Whether it stopped at its fit limit before looking everywhere in its radius.
     */
    public record Result(@NonNull Optional<Found> found, int looked, boolean cutShort) {}

    /** The world's generator. */
    private final WorldGenerator generator;

    /**
     * A locator for a world.
     *
     * @param generator The world's generator.
     */
    public Locator(@NonNull WorldGenerator generator) {
        this.generator = generator;
    }

    /**
     * Every biome the world type can choose, the fallback included, by ID.
     *
     * @return The biomes.
     */
    private Map<String, Biome> biomes() {
        final WorldType type = generator.getWorldType();
        final Map<String, Biome> out = new LinkedHashMap<>();
        for (Biome biome : type.biomes()) {
            out.put(biome.id(), biome);
        }
        out.put(type.fallbackBiome().id(), type.fallbackBiome());
        return out;
    }

    /**
     * Every structure the world type's sets can place, groups' and villages' pieces included, by
     * ID.
     *
     * @return The structures.
     */
    private Map<String, Structure> structures() {
        final Map<String, Structure> out = new LinkedHashMap<>();
        for (StructureSet set : generator.getWorldType().structureSets()) {
            for (Structure structure : set.structures()) {
                out.put(structure.id(), structure);
                for (Structure member : structure.members()) {
                    out.put(member.id(), member);
                }
            }
        }
        return out;
    }

    /**
     * The biomes a query means: an ID, an ID without its namespace when only one biome has that
     * name, or {@code #tag} for every biome with that tag, its namespace also left out when only
     * one tag has that name.
     *
     * @param query What was asked for.
     * @return The biome IDs, sorted; empty if none match.
     */
    public Set<String> biomeIds(@NonNull String query) {
        final Map<String, Set<String>> tags = new LinkedHashMap<>();
        biomes().forEach((id, biome) -> tags.put(id, biome.tags()));
        return resolve(query, tags);
    }

    /**
     * The structures a query means: an ID, an ID without its namespace when only one structure has
     * that name, or {@code #tag} for every structure with that tag, its namespace also left out
     * when only one tag has that name.
     *
     * @param query What was asked for.
     * @return The structure IDs, sorted; empty if none match.
     */
    public Set<String> structureIds(@NonNull String query) {
        final Map<String, Set<String>> tags = new LinkedHashMap<>();
        structures().forEach((id, structure) -> tags.put(id, structure.tags()));
        return resolve(query, tags);
    }

    /**
     * The IDs a query means.
     *
     * @param query An ID, a name without its namespace, or a tag.
     * @param tags Each known ID's tags.
     * @return The IDs, sorted; empty if none match.
     */
    private static Set<String> resolve(String query, Map<String, Set<String>> tags) {
        final Set<String> out = new TreeSet<>();
        if (query.startsWith(WorldgenCompiler.TAG_PREFIX)) {
            final String tag = fullTag(query.substring(WorldgenCompiler.TAG_PREFIX.length()), tags);
            tags.forEach(
                    (id, theirs) -> {
                        if (theirs.contains(tag)) {
                            out.add(id);
                        }
                    });
            return out;
        }
        if (tags.containsKey(query)) {
            out.add(query);
            return out;
        }
        if (query.indexOf(':') < 0) {
            final String suffix = ":" + query;
            final List<String> named = new ArrayList<>();
            for (String id : tags.keySet()) {
                if (id.endsWith(suffix)) {
                    named.add(id);
                }
            }
            if (named.size() == 1) {
                out.add(named.getFirst());
            }
        }
        return out;
    }

    /**
     * A tag as written, or the one tag with that name when its namespace is left out.
     *
     * @param tag The tag, with or without its namespace.
     * @param tags Each known ID's tags.
     * @return The tag with its namespace, or as written when no single tag has that name.
     */
    private static String fullTag(String tag, Map<String, Set<String>> tags) {
        if (tag.indexOf(':') >= 0) {
            return tag;
        }
        final String suffix = ":" + tag;
        final TreeSet<String> named = new TreeSet<>();
        for (Set<String> theirs : tags.values()) {
            for (String each : theirs) {
                if (each.equals(tag) || each.endsWith(suffix)) {
                    named.add(each);
                }
            }
        }
        return named.size() == 1 ? named.first() : tag;
    }

    /**
     * Find the nearest place in one of some biomes.
     *
     * @param ids The biomes wanted.
     * @param x Where to start: x.
     * @param y Where to start: y, the middle of the heights looked at.
     * @param z Where to start: z.
     * @param radius How far across to look, in blocks.
     * @return What it found.
     */
    public Result biome(@NonNull Set<String> ids, long x, long y, long z, int radius) {
        final WorldType type = generator.getWorldType();
        final List<Parameter> parameters = type.parameters();
        final List<Biome> all = type.biomes();
        // Every biome that could win is wanted, unless the fallback is: then nothing prunes
        final boolean prune = !ids.contains(type.fallbackBiome().id());
        final List<ParameterRange[]> wanted = new ArrayList<>();
        for (int b = 0; b < all.size(); ++b) {
            if (ids.contains(all.get(b).id())) {
                wanted.add(type.climates().get(b));
            }
        }
        final long startX = Math.floorDiv(x, Chunk.BIOME_CELL_SIZE) * Chunk.BIOME_CELL_SIZE;
        final long startZ = Math.floorDiv(z, Chunk.BIOME_CELL_SIZE) * Chunk.BIOME_CELL_SIZE;
        final long startY = Math.floorDiv(y, Chunk.BIOME_CELL_SIZE) * Chunk.BIOME_CELL_SIZE;
        final Sampler sampler = new Sampler(parameters, wanted, prune);
        final int rings = radius / BIOME_STEP;
        Found best = null;
        int looked = 0;
        for (int ring = 0; ring <= rings; ++ring) {
            if (best != null && (double) ring * BIOME_STEP > best.distance()) {
                break;
            }
            // One cache a ring, so columns near each other share lattice points
            final EvalCache cache = EvalCache.borrow();
            try {
                final int side = Math.max(1, ring * 2);
                for (int i = 0; i < side * 4 && (ring > 0 || i == 0); ++i) {
                    final long[] offset = ringOffset(ring, side, i);
                    final long cx = startX + offset[0] * BIOME_STEP;
                    final long cz = startZ + offset[1] * BIOME_STEP;
                    final double distance =
                            Math.hypot(
                                    cx + CELL_CENTER - (double) x, cz + CELL_CENTER - (double) z);
                    if (best != null && distance >= best.distance()) {
                        continue;
                    }
                    // What doesn't change with height rules the whole column out at once
                    if (!sampler.column(cx, startY, cz, cache)) {
                        ++looked;
                        continue;
                    }
                    for (int layer = 0; layer <= BIOME_LAYERS * 2; ++layer) {
                        // 0, +1, -1, +2, -2...: nearest heights first
                        final int step = (layer + 1) / 2 * (layer % 2 == 1 ? 1 : -1);
                        final long cy = startY + (long) step * BIOME_LAYER;
                        if (!type.inside(cx, cy, cz)) {
                            continue;
                        }
                        ++looked;
                        final Biome biome = sampler.sample(cx, cy, cz, cache);
                        if (biome != null && ids.contains(biome.id())) {
                            best =
                                    new Found(
                                            biome.id(),
                                            cx + CELL_CENTER,
                                            cy + CELL_CENTER,
                                            cz + CELL_CENTER,
                                            distance);
                            break;
                        }
                    }
                }
            } finally {
                EvalCache.giveBack(cache);
            }
        }
        return new Result(Optional.ofNullable(best), looked, false);
    }

    /**
     * Works out biomes for one search, cheaply. The parameters that don't change with height are
     * worked out once a column, and the rest once a height. Within each, the ones expected to rule
     * the most places out for their cost come first, so a place that holds no wanted biome usually
     * costs only a cheap lookup or two. The order never changes what is found, only how fast: every
     * value is worked out before a biome is chosen.
     */
    private final class Sampler {

        /** What a noise lookup is guessed to cost, next to an arithmetic node's 1. */
        private static final double NOISE_COST = 8;

        /** The most a parameter is guessed to pass, so none rank as costing nothing. */
        private static final double MAX_PASS = 0.99;

        /** The world type's parameters. */
        private final List<Parameter> parameters;

        /** The wanted biomes' ranges. */
        private final List<ParameterRange[]> wanted;

        /** Whether to stop early when no wanted biome's ranges hold a value. */
        private final boolean prune;

        /** The parameters that don't change with height, in the order to work them out. */
        private final int[] flat;

        /** The parameters that do, in the order to work them out. */
        private final int[] tall;

        /** Which wanted biomes still hold every value so far. */
        private final boolean[] alive;

        /** Which wanted biomes hold every value of the current column. */
        private final boolean[] columnAlive;

        /** The parameter values. */
        private final double[] values;

        /**
         * A sampler for one search.
         *
         * @param parameters The world type's parameters.
         * @param wanted The wanted biomes' ranges.
         * @param prune Whether to stop early when no wanted biome's ranges hold a value.
         */
        Sampler(List<Parameter> parameters, List<ParameterRange[]> wanted, boolean prune) {
            this.parameters = parameters;
            this.wanted = wanted;
            this.prune = prune;
            final int count = parameters.size();
            alive = new boolean[wanted.size()];
            columnAlive = new boolean[wanted.size()];
            values = new double[count];
            final double[] rank = new double[count];
            final Map<DensityNode, Double> costs = new IdentityHashMap<>();
            int flatCount = 0;
            for (int p = 0; p < count; ++p) {
                final double pass = prune ? passes(p) : 1;
                rank[p] =
                        pass >= 1
                                ? Double.POSITIVE_INFINITY
                                : cost(parameters.get(p).density(), costs)
                                        / (1 - Math.min(pass, MAX_PASS));
                if (isFlat(p)) {
                    ++flatCount;
                }
            }
            final Integer[] order = new Integer[count];
            for (int p = 0; p < count; ++p) {
                order[p] = p;
            }
            Arrays.sort(order, Comparator.comparingDouble(p -> rank[p]));
            flat = new int[flatCount];
            tall = new int[count - flatCount];
            int f = 0;
            int t = 0;
            for (int p : order) {
                if (isFlat(p)) {
                    flat[f++] = p;
                } else {
                    tall[t++] = p;
                }
            }
        }

        /**
         * Whether a parameter doesn't change with height.
         *
         * @param p The parameter's index.
         * @return True if it doesn't.
         */
        private boolean isFlat(int p) {
            return (parameters.get(p).density().axes() & DensityNode.Y) == 0;
        }

        /**
         * A guess at the share of places a parameter lets some wanted biome through: how much of
         * its display range the wanted biomes' ranges cover.
         *
         * @param p The parameter's index.
         * @return The share, 1 if any wanted biome takes every value.
         */
        private double passes(int p) {
            final Interval display = parameters.get(p).displayRange();
            final double width = display.max() - display.min();
            if (width <= 0) {
                return 1;
            }
            double covered = 0;
            for (ParameterRange[] ranges : wanted) {
                final ParameterRange range = ranges[p];
                if (range == null) {
                    return 1;
                }
                covered +=
                        Math.max(
                                0,
                                Math.min(range.max(), display.max())
                                        - Math.max(range.min(), display.min()));
            }
            return Math.min(1, covered / width);
        }

        /**
         * A guess at what a density costs to work out: a node for each node, a little more for
         * noise, and a lattice's child once for each corner and blur sample it reads.
         *
         * @param node The density.
         * @param costs Guesses already made, for nodes shared by several parents.
         * @return The guess.
         */
        private static double cost(DensityNode node, Map<DensityNode, Double> costs) {
            final Double known = costs.get(node);
            if (known != null) {
                return known;
            }
            double total =
                    node.children().isEmpty() && "noise".equals(node.type()) ? NOISE_COST : 1;
            for (DensityNode child : node.children()) {
                total += cost(child, costs) * reads(node, child);
            }
            costs.put(node, total);
            return total;
        }

        /**
         * How many times a node reads a child for each value it gives.
         *
         * @param node The node.
         * @param child The child.
         * @return The count.
         */
        private static int reads(DensityNode node, DensityNode child) {
            if (!(node instanceof Interpolated)) {
                return 1;
            }
            final int axes = Integer.bitCount(child.axes());
            final int corners = 1 << axes;
            return "blur".equals(node.type()) ? corners * (1 + 2 * axes) : corners;
        }

        /**
         * Work out a column's parameters that don't change with height.
         *
         * @param x The column's cells' least x.
         * @param y Any cell's least y.
         * @param z Their least z.
         * @param cache The ring's cache.
         * @return False if no wanted biome can win anywhere in the column.
         */
        boolean column(long x, long y, long z, EvalCache cache) {
            Arrays.fill(columnAlive, true);
            for (int p : flat) {
                values[p] = value(p, x, y, z, cache);
                if (prune && !stillAlive(wanted, columnAlive, p, values[p])) {
                    return false;
                }
            }
            return true;
        }

        /**
         * The biome of a cell in the column {@link #column} last worked out, or null once no wanted
         * biome can win there.
         *
         * @param x The cell's least x.
         * @param y The cell's least y.
         * @param z The cell's least z.
         * @param cache The ring's cache.
         * @return The biome, or null if none wanted can win.
         */
        Biome sample(long x, long y, long z, EvalCache cache) {
            System.arraycopy(columnAlive, 0, alive, 0, alive.length);
            for (int p : tall) {
                values[p] = value(p, x, y, z, cache);
                if (prune && !stillAlive(wanted, alive, p, values[p])) {
                    return null;
                }
            }
            final long cellX = Math.floorDiv(x, Chunk.BIOME_CELL_SIZE);
            final long cellY = Math.floorDiv(y, Chunk.BIOME_CELL_SIZE);
            final long cellZ = Math.floorDiv(z, Chunk.BIOME_CELL_SIZE);
            return generator.getBiomes().choose(values, cellX, cellY, cellZ);
        }

        /**
         * A parameter's value at a cell's middle.
         *
         * @param p The parameter's index.
         * @param x The cell's least x.
         * @param y The cell's least y.
         * @param z The cell's least z.
         * @param cache The ring's cache.
         * @return The value.
         */
        private double value(int p, long x, long y, long z, EvalCache cache) {
            return parameters
                    .get(p)
                    .density()
                    .value(x + CELL_CENTER, y + CELL_CENTER, z + CELL_CENTER, cache);
        }
    }

    /**
     * Drop the wanted biomes whose range for a parameter doesn't hold its value.
     *
     * @param wanted The wanted biomes' ranges.
     * @param alive Which still hold every value so far; updated.
     * @param p The parameter's index.
     * @param value Its value.
     * @return True if any still does.
     */
    private static boolean stillAlive(
            List<ParameterRange[]> wanted, boolean[] alive, int p, double value) {
        boolean any = false;
        for (int b = 0; b < alive.length; ++b) {
            if (alive[b]) {
                final ParameterRange range = wanted.get(b)[p];
                alive[b] = range == null || range.contains(value);
                any |= alive[b];
            }
        }
        return any;
    }

    /**
     * One point on a square ring, in a fixed order: along each side in turn.
     *
     * @param ring How many steps out the ring is; 0 is the middle.
     * @param side The ring's side length in steps, twice the ring.
     * @param i Which point, from 0 up to four sides.
     * @return Its offset in steps, x then z.
     */
    private static long[] ringOffset(int ring, int side, int i) {
        if (ring == 0) {
            return new long[] {0, 0};
        }
        final int along = i % side;
        return switch (i / side) {
            case 0 -> new long[] {-ring + along, -ring};
            case 1 -> new long[] {ring, -ring + along};
            case 2 -> new long[] {ring - along, ring};
            default -> new long[] {-ring, ring - along};
        };
    }

    /**
     * Find the nearest of some structures, standing alone or as a group's piece.
     *
     * @param ids The structures wanted.
     * @param x Where to start: x.
     * @param z Where to start: z.
     * @param radius How far across to look, in blocks.
     * @param maxFits The most cells to fit to the ground, which is what costs.
     * @return What it found.
     */
    public Result structure(@NonNull Set<String> ids, long x, long z, int radius, int maxFits) {
        final Structures layer = generator.getStructures();
        if (layer == null || ids.isEmpty()) {
            return new Result(Optional.empty(), 0, false);
        }
        // Threads of its own, which end with the search: the shared pool's live on, and would hold
        // on to what generating leaves with each thread
        try (ForkJoinPool pool = new ForkJoinPool()) {
            return pool.submit(() -> nearest(layer, ids, x, z, radius, maxFits)).join();
        }
    }

    /**
     * Find the nearest of some structures, fitting cells on the pool it runs in.
     *
     * @param layer The structure layer.
     * @param ids The structures wanted.
     * @param x Where to start: x.
     * @param z Where to start: z.
     * @param radius How far across to look, in blocks.
     * @param maxFits The most cells to fit to the ground.
     * @return What it found.
     */
    private static Result nearest(
            Structures layer, Set<String> ids, long x, long z, int radius, int maxFits) {
        Found best = null;
        int fits = 0;
        boolean cutShort = false;
        final List<StructureSet> sets = layer.sets();
        for (int s = 0; s < sets.size() && !cutShort; ++s) {
            final StructureSet set = sets.get(s);
            if (!holdsAny(set, ids)) {
                continue;
            }
            final int spacing = set.spacing();
            final long homeX = Math.floorDiv(x, spacing);
            final long homeZ = Math.floorDiv(z, spacing);
            // What a cell holds starts inside it and reaches at most this far past it
            final int overhang = layer.reach(s) - spacing;
            final int rings = radius / spacing + 1;
            for (int ring = 0; ring <= rings && !cutShort; ++ring) {
                if (best != null && (double) (ring - 1) * spacing - overhang > best.distance()) {
                    break;
                }
                // The ring's cells that would try a wanted structure, up to the fit limit
                final List<long[]> cells = new ArrayList<>();
                final int side = Math.max(1, ring * 2);
                for (int i = 0; i < side * 4 && (ring > 0 || i == 0); ++i) {
                    final long[] offset = ringOffset(ring, side, i);
                    final long cx = homeX + offset[0];
                    final long cz = homeZ + offset[1];
                    final Structure tried = layer.rolled(s, cx, cz);
                    if (tried == null || !couldHold(tried, ids)) {
                        continue;
                    }
                    if (fits >= maxFits) {
                        cutShort = true;
                        break;
                    }
                    ++fits;
                    cells.add(new long[] {cx, cz});
                }
                // Fitting is what costs, and each cell's fit is a pure function of the seed, so
                // the ring's cells are fitted at once; taken in order, the result is the same
                final int setIndex = s;
                warmEarlier(layer, setIndex, cells);
                final List<Found> found =
                        cells.parallelStream()
                                .map(
                                        c ->
                                                nearestIn(
                                                        layer.placement(setIndex, c[0], c[1]),
                                                        ids,
                                                        x,
                                                        z))
                                .toList();
                for (Found each : found) {
                    if (each != null && (best == null || each.distance() < best.distance())) {
                        best = each;
                    }
                }
            }
        }
        return new Result(Optional.ofNullable(best), fits, cutShort);
    }

    /**
     * Fit, in parallel, the cells of earlier sets that fitting some cells will look at, since a
     * later set's structure gives way to an earlier set's, and fitting those one at a time is most
     * of what a search costs. Earliest set first, so each set's cells find the ones they look at
     * already fitted. Fits are cached and pure, so this changes only how fast the search goes.
     *
     * @param layer The structure layer.
     * @param set The later set's index.
     * @param cells The later set's cells about to be fitted, x then z.
     */
    private static void warmEarlier(Structures layer, int set, List<long[]> cells) {
        if (set == 0 || cells.isEmpty()) {
            return;
        }
        // Where the structures that will look at earlier sets can be: each cell's from its corner
        Footprint area = null;
        for (long[] cell : cells) {
            area = around(layer, new Structures.CellKey(set, cell[0], cell[1]), area);
        }
        // Each earlier set's cells that those can reach, latest set first, widening as it goes
        final List<List<Structures.CellKey>> warm = new ArrayList<>();
        for (int e = set - 1; e >= 0; --e) {
            final List<Structures.CellKey> theirs = layer.triedCells(e, area);
            for (Structures.CellKey cell : theirs) {
                area = around(layer, cell, area);
            }
            warm.addFirst(theirs);
        }
        for (List<Structures.CellKey> theirs : warm) {
            theirs.parallelStream().forEach(c -> layer.placement(c.set(), c.x(), c.z()));
        }
    }

    /**
     * An area grown to take in all that what a cell holds can reach.
     *
     * @param layer The structure layer.
     * @param cell The cell.
     * @param area The area so far, or null for none.
     * @return The area.
     */
    private static Footprint around(Structures layer, Structures.CellKey cell, Footprint area) {
        final long x = cell.x() * layer.sets().get(cell.set()).spacing();
        final long z = cell.z() * layer.sets().get(cell.set()).spacing();
        final int reach = layer.reach(cell.set());
        final Footprint box = Footprint.area(x, z, x + reach, z + reach);
        return area == null ? box : area.union(box);
    }

    /**
     * Whether a set can place any of some structures, alone or in a group.
     *
     * @param set The set.
     * @param ids The structures wanted.
     * @return True if it can.
     */
    private static boolean holdsAny(StructureSet set, Set<String> ids) {
        for (Structure structure : set.structures()) {
            if (couldHold(structure, ids)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a structure is wanted, or is a group or village that could hold one that is.
     *
     * @param structure The structure.
     * @param ids The structures wanted.
     * @return True if it could be.
     */
    private static boolean couldHold(Structure structure, Set<String> ids) {
        if (ids.contains(structure.id())) {
            return true;
        }
        for (Structure member : structure.members()) {
            if (ids.contains(member.id())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The nearest wanted thing a cell holds: the structure itself, or a group's or village's piece.
     *
     * @param placement What the cell holds.
     * @param ids The structures wanted.
     * @param x Where the search started: x.
     * @param z Where the search started: z.
     * @return The nearest, or null if it holds none.
     */
    private static Found nearestIn(
            Structures.Placement placement, Set<String> ids, long x, long z) {
        if (placement.structure() == null) {
            return null;
        }
        if (ids.contains(placement.structure().id())) {
            final Footprint bounds = placement.bounds();
            final Structures.Instance first = placement.instance();
            final long midX = (bounds.minX() + bounds.maxX()) / 2;
            final long midZ = (bounds.minZ() + bounds.maxZ()) / 2;
            return new Found(
                    placement.structure().id(),
                    midX,
                    first.y() + first.structure().ground(),
                    midZ,
                    Math.hypot(midX - (double) x, midZ - (double) z));
        }
        Found best = null;
        for (Structures.Instance piece : placement.pieces()) {
            if (!ids.contains(piece.structure().id())) {
                continue;
            }
            final long midX = piece.x() + piece.sizeX() / 2;
            final long midZ = piece.z() + piece.sizeZ() / 2;
            final double distance = Math.hypot(midX - (double) x, midZ - (double) z);
            if (best == null || distance < best.distance()) {
                best =
                        new Found(
                                piece.structure().id(),
                                midX,
                                piece.y() + piece.structure().ground(),
                                midZ,
                                distance);
            }
        }
        return best;
    }
}
