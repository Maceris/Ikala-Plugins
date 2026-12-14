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
    private static final int STEP = 8;

    /** The most water above the ground that is still counted, in blocks. */
    private static final int MAX_DEPTH = 64;

    /** Bits a column's z is shifted by in its key. */
    private static final int KEY_SHIFT = 32;

    /** The low bits of a key, for its x. */
    private static final long KEY_MASK = 0xffff_ffffL;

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
        return columns.get(((long) z << KEY_SHIFT) | (x & KEY_MASK));
    }

    /**
     * Work out a column's answer.
     *
     * @param key The column, packed.
     * @return The answer.
     */
    private Column probe(Long key) {
        final int x = (int) (key & KEY_MASK);
        final int z = (int) (key >> KEY_SHIFT);
        final EvalCache cache = EvalCache.borrow();
        try {
            final int ground = ground(x, z, cache);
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
     * Find the first open position above solid ground, looking down from the top. The heights
     * looked at lie on a lattice fixed in the world, not counted from the top, so a column's answer
     * doesn't depend on how high the search starts.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param cache The evaluation cache.
     * @return The position, or {@link #NONE}.
     */
    private int ground(int x, int z, EvalCache cache) {
        final int start = Math.ceilDiv(top, STEP) * STEP;
        if (solid(x, start, z, cache)) {
            return NONE;
        }
        int open = start;
        int high = start - 1;
        while (high >= bottom) {
            final int low = Math.max(bottom, Math.floorDiv(high, SLAB) * SLAB);
            if (density.bounds(new Box(x, low, z, x, high, z)).max() <= 0) {
                // Certainly open all the way down; the next position looked at is its bottom
                open = low;
                high = low - 1;
                continue;
            }
            for (int y = Math.floorDiv(high, STEP) * STEP; y >= low; y -= STEP) {
                if (solid(x, y, z, cache)) {
                    // Solid here, open at the last position looked at: find the edge between
                    int solidY = y;
                    while (open - solidY > 1) {
                        final int middle = solidY + (open - solidY) / 2;
                        if (solid(x, middle, z, cache)) {
                            solidY = middle;
                        } else {
                            open = middle;
                        }
                    }
                    return open;
                }
                open = y;
            }
            high = low - 1;
        }
        return NONE;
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
