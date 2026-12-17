package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.EvalCache;

import lombok.NonNull;

/**
 * Finds the top of the ground in a column from the terrain functions alone, without generating
 * chunks: much cheaper than a chunk, and close to it, since chunks blend the same function over a
 * coarse lattice. For searches over kilometers, such as a road's route.
 */
final class TerrainProbe {

    /** A column with no ground in the heights looked at. */
    static final int NONE = Integer.MIN_VALUE;

    /** How many columns' answers to keep. */
    private static final int CAPACITY = 1 << 18;

    /** How tall a stretch of column the density's bounds are asked about at once, in blocks. */
    private static final int SLAB = 32;

    /**
     * How far apart the positions looked at inside a slab are, in blocks: the terrain's own lattice
     * is this far apart up and down, so thinner ground is rare.
     */
    static final int STEP = 8;

    /**
     * How tall a stretch of column is first asked about, in blocks; open halves of it are skipped
     * down to {@link #SLAB}.
     */
    private static final int SPAN = 1024;

    /** The most water above the ground that is still counted, in blocks. */
    private static final int MAX_DEPTH = 64;

    /**
     * How far above the ground found beside a column its own ground is first looked for: if the
     * density's bounds show everything higher is open, nothing higher is looked at.
     */
    private static final int HINT_MARGIN = 64;

    /** How far away the columns looked at for a hint are: the steps of the routes' grids. */
    private static final int[] HINT_STEPS = {RoadRouter.FINE_STEP, RoadRouter.STEP};

    /** The four ways to a column's neighbors. */
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * The top of the ground in a column.
     *
     * @param ground The first open position above solid ground, or {@link #NONE}.
     * @param depth How deep water stands over the ground there, 0 for none; with no ground, above 0
     *     if water fills the column all the way down.
     */
    record Column(int ground, int depth) {

        /**
         * Whether water covers the ground.
         *
         * @return True if under water.
         */
        boolean wet() {
            return depth > 0;
        }
    }

    /** The terrain: solid where above zero. */
    private final DensityNode density;

    /** How open space fills. */
    private final Fluids fluids;

    /** The highest position looked at. */
    private final int top;

    /** The lowest position looked at. */
    private final int bottom;

    /** Each column's answer. */
    private final ComputeCache<Long, Column> columns = new ComputeCache<>(CAPACITY, this::probe);

    /**
     * Set up a probe.
     *
     * @param density The terrain.
     * @param fluids How open space fills.
     * @param top The highest position to look at.
     * @param bottom The lowest position to look at.
     */
    TerrainProbe(@NonNull DensityNode density, @NonNull Fluids fluids, int top, int bottom) {
        this.density = density;
        this.fluids = fluids;
        this.top = top;
        this.bottom = bottom;
    }

    /**
     * The top of the ground in a column.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @return The answer.
     */
    Column column(int x, int z) {
        return columns.get(RoadRouter.key(x, z));
    }

    /**
     * Work out a column's answer.
     *
     * @param key The column, packed.
     * @return The answer.
     */
    private Column probe(Long key) {
        final int x = (int) RoadRouter.unpackX(key);
        final int z = (int) RoadRouter.unpackZ(key);
        final EvalCache cache = EvalCache.borrow();
        try {
            final int ground = ground(x, z, hint(x, z), cache);
            if (ground == NONE) {
                // Open all the way down past the heights looked at, and water there: the deep sea.
                // Ground above the top isn't.
                final boolean open = !solid(x, Math.ceilDiv(top, STEP) * STEP, z, cache);
                return new Column(
                        NONE, open && fluids.fluidAt(x, bottom, z, cache) != null ? MAX_DEPTH : 0);
            }
            int depth = 0;
            while (depth < MAX_DEPTH && fluids.fluidAt(x, ground + depth, z, cache) != null) {
                ++depth;
            }
            return new Column(ground, depth);
        } finally {
            EvalCache.giveBack(cache);
        }
    }

    /**
     * The highest ground found so far in the columns beside one, one step of a route's grid away,
     * as a hint where to look: or {@link #NONE} if none is found yet.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @return The hint.
     */
    private int hint(int x, int z) {
        int best = NONE;
        for (int step : HINT_STEPS) {
            for (int[] side : SIDES) {
                final Column column =
                        columns.peek(RoadRouter.key(x + side[0] * step, z + side[1] * step));
                if (column != null) {
                    best = Math.max(best, column.ground());
                }
            }
        }
        return best;
    }

    /**
     * Find the first open position above solid ground, looking down from the top. The heights
     * looked at lie on a lattice fixed in the world, not counted from the top, so a column's answer
     * doesn't depend on how high the search starts. Stretches the density's bounds show are open
     * are skipped, the tallest first, so the open sky above high ground costs a few questions.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param hint Ground nearby, or {@link #NONE}: only where to look first, never the answer.
     * @param cache The evaluation cache.
     * @return The position, or {@link #NONE}.
     */
    private int ground(int x, int z, int hint, EvalCache cache) {
        final int start = Math.ceilDiv(top, STEP) * STEP;
        int high = start - 1;
        final int above = hint == NONE ? NONE : hint + HINT_MARGIN;
        if (above != NONE && above >= bottom && above < high) {
            if (density.bounds(new Box(x, above + 1, z, x, start, z)).max() <= 0) {
                // Open all the way up from a little over the ground nearby: look below that only
                high = above;
            }
        }
        if (high == start - 1 && solid(x, start, z, cache)) {
            return NONE;
        }
        while (high >= bottom) {
            final int low = Math.max(bottom, Math.floorDiv(high, SPAN) * SPAN);
            final int solidY = firstSolid(x, z, low, high, cache);
            if (solidY != NONE) {
                // Solid here, open at the position looked at just above: find the edge between
                return edge(x, z, solidY, solidY + STEP, cache);
            }
            high = low - 1;
        }
        return NONE;
    }

    /**
     * The highest lattice position that is solid in a stretch of a column, skipping halves the
     * density's bounds show are open.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param low The stretch's lowest position.
     * @param high Its highest position.
     * @param cache The evaluation cache.
     * @return The position, or {@link #NONE} if every lattice position in it is open.
     */
    private int firstSolid(int x, int z, int low, int high, EvalCache cache) {
        if (density.bounds(new Box(x, low, z, x, high, z)).max() <= 0) {
            return NONE;
        }
        // Split on a lattice boundary, the upper half first
        final int middle = Math.floorDiv(low + (high - low + 1) / 2, SLAB) * SLAB;
        if (high - low < SLAB || middle <= low) {
            for (int y = Math.floorDiv(high, STEP) * STEP; y >= low; y -= STEP) {
                if (solid(x, y, z, cache)) {
                    return y;
                }
            }
            return NONE;
        }
        final int upper = firstSolid(x, z, middle, high, cache);
        return upper != NONE ? upper : firstSolid(x, z, low, middle - 1, cache);
    }

    /**
     * The first open position above a solid one, between two positions.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param solidY A solid position.
     * @param openY An open position above it.
     * @param cache The evaluation cache.
     * @return The position.
     */
    private int edge(int x, int z, int solidY, int openY, EvalCache cache) {
        int solidAt = solidY;
        int open = openY;
        while (open - solidAt > 1) {
            final int middle = solidAt + (open - solidAt) / 2;
            if (solid(x, middle, z, cache)) {
                solidAt = middle;
            } else {
                open = middle;
            }
        }
        return open;
    }

    /**
     * Whether the terrain is solid at a position.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @param cache The evaluation cache.
     * @return True if solid.
     */
    private boolean solid(int x, int y, int z, EvalCache cache) {
        return density.value(x, y, z, cache) > 0;
    }
}
