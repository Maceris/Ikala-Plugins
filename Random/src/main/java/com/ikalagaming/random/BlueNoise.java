package com.ikalagaming.random;

import java.util.Arrays;

/**
 * A square tile of blue noise that wraps at its edges: every cell gets a distinct rank, and the
 * cells with the lowest ranks, however many are taken, are spread evenly with no clumps and no
 * gaps. Thresholds from it dither, sample and scatter without the low-frequency blotches of white
 * noise.
 *
 * <p>Built by void-and-cluster (Ulichney 1993): each cell's energy is a Gaussian sum over the cells
 * already chosen, measured around the wrap, and the next rank always goes to the emptiest place.
 * The buffers are made once, so {@link #generate(long)} and every lookup allocate nothing.
 * Generating costs about size^4 steps: a 64 tile takes milliseconds, a 128 tile a few hundred.
 *
 * <p>{@link #value(int, int, int)} shifts every cell by the golden ratio each frame, so a single
 * frame is blue noise across the tile and each cell's values over frames are evenly spread too.
 *
 * <p>The ranks depend only on the size and the seed, on every machine. Not thread safe while
 * generating; the lookups are safe from any thread once it is done.
 *
 * @author Ches Burks
 */
public final class BlueNoise {
    /** The Gaussian's width, in cells, as Ulichney suggests. */
    private static final double SIGMA = 1.5;

    /** The share of cells the starting pattern holds. */
    private static final double START_SHARE = 0.1;

    /** The fractional part of the golden ratio, the most evenly spreading step over frames. */
    private static final double GOLDEN = 0.618_033_988_749_894_9;

    /** The SplitMix64 increment, for drawing the starting pattern without making a generator. */
    private static final long GOLDEN_GAMMA = 0x9E3779B97F4A7C15L;

    /** How many moves, per cell, the starting pattern may make while spreading out. */
    private static final int MAX_MOVES_PER_CELL = 4;

    /** The smallest tile that has room for the method. */
    private static final int MIN_SIZE = 4;

    /** How many cells a side. */
    private final int size;

    /** How many cells in all. */
    private final int count;

    /** The Gaussian at each wrapped offset, by {@code dy * size + dx}. */
    private final double[] kernel;

    /** Each cell's energy from the chosen cells. */
    private final double[] energy;

    /** Which cells are chosen, while generating. */
    private final boolean[] chosen;

    /** The starting pattern, kept while its cells are ranked downward. */
    private final boolean[] start;

    /** Each cell's rank, from 0 to {@code count - 1}. */
    private final int[] ranks;

    /**
     * Make a tile, ready for {@link #generate(long)}.
     *
     * @param size How many cells a side, at least 4.
     * @throws IllegalArgumentException If the size is too small.
     */
    public BlueNoise(int size) {
        if (size < MIN_SIZE) {
            throw new IllegalArgumentException("Blue noise needs at least " + MIN_SIZE + " cells");
        }
        this.size = size;
        count = size * size;
        kernel = new double[count];
        energy = new double[count];
        chosen = new boolean[count];
        start = new boolean[count];
        ranks = new int[count];
        for (int dy = 0; dy < size; ++dy) {
            for (int dx = 0; dx < size; ++dx) {
                // The shortest way around the wrap
                final int wx = Math.min(dx, size - dx);
                final int wy = Math.min(dy, size - dy);
                kernel[dy * size + dx] = Math.exp(-(wx * wx + wy * wy) / (2 * SIGMA * SIGMA));
            }
        }
    }

    /**
     * Rank every cell afresh.
     *
     * @param seed Decides where the starting pattern's cells fall, and with them every rank.
     */
    public void generate(long seed) {
        Arrays.fill(chosen, false);
        Arrays.fill(energy, 0);
        // A random starting pattern, then moved apart until no cell would move
        final int startCount = Math.max(1, (int) (count * START_SHARE));
        long state = seed;
        int placed = 0;
        while (placed < startCount) {
            state += GOLDEN_GAMMA;
            final int cell = (int) Long.remainderUnsigned(mix(state), count);
            if (!chosen[cell]) {
                set(cell, true);
                ++placed;
            }
        }
        for (int move = 0; move < count * MAX_MOVES_PER_CELL; ++move) {
            final int cluster = tightestCluster();
            set(cluster, false);
            final int voidCell = largestVoid();
            if (voidCell == cluster) {
                set(cluster, true);
                break;
            }
            set(voidCell, true);
        }
        System.arraycopy(chosen, 0, start, 0, count);
        // The starting cells, ranked from the top down by taking the tightest cluster away
        for (int rank = startCount - 1; rank >= 0; --rank) {
            final int cluster = tightestCluster();
            set(cluster, false);
            ranks[cluster] = rank;
        }
        // Back to the starting pattern, then the rest ranked upward into the largest void. Past
        // half full, the largest void among the empty cells is also the tightest cluster of them,
        // since a cell's empty-cell energy is the kernel's total less its chosen-cell energy.
        Arrays.fill(energy, 0);
        for (int cell = 0; cell < count; ++cell) {
            chosen[cell] = false;
            if (start[cell]) {
                set(cell, true);
            }
        }
        for (int rank = startCount; rank < count; ++rank) {
            final int voidCell = largestVoid();
            set(voidCell, true);
            ranks[voidCell] = rank;
        }
    }

    /**
     * The SplitMix64 output function, which scrambles a state into a value.
     *
     * @param value The value to scramble.
     * @return The scrambled value.
     */
    private static long mix(long value) {
        long z = value;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Choose or unchoose a cell, and move every cell's energy with it.
     *
     * @param cell The cell.
     * @param on Whether it is chosen now.
     */
    private void set(int cell, boolean on) {
        chosen[cell] = on;
        final double sign = on ? 1 : -1;
        final int cx = cell % size;
        final int cy = cell / size;
        for (int y = 0; y < size; ++y) {
            int dy = y - cy;
            if (dy < 0) {
                dy += size;
            }
            final int row = y * size;
            final int kernelRow = dy * size;
            for (int x = 0; x < size; ++x) {
                int dx = x - cx;
                if (dx < 0) {
                    dx += size;
                }
                energy[row + x] += sign * kernel[kernelRow + dx];
            }
        }
    }

    /**
     * The chosen cell with the most energy, the first one on a tie.
     *
     * @return The cell.
     */
    private int tightestCluster() {
        int best = -1;
        double most = Double.NEGATIVE_INFINITY;
        for (int cell = 0; cell < count; ++cell) {
            if (chosen[cell] && energy[cell] > most) {
                most = energy[cell];
                best = cell;
            }
        }
        return best;
    }

    /**
     * The empty cell with the least energy, the first one on a tie.
     *
     * @return The cell.
     */
    private int largestVoid() {
        int best = -1;
        double least = Double.POSITIVE_INFINITY;
        for (int cell = 0; cell < count; ++cell) {
            if (!chosen[cell] && energy[cell] < least) {
                least = energy[cell];
                best = cell;
            }
        }
        return best;
    }

    /**
     * How many cells a side.
     *
     * @return The size.
     */
    public int size() {
        return size;
    }

    /**
     * A cell's rank, wrapping coordinates outside the tile.
     *
     * @param x The column.
     * @param y The row.
     * @return The rank, from 0 to size^2 - 1.
     */
    public int rank(int x, int y) {
        return ranks[Math.floorMod(y, size) * size + Math.floorMod(x, size)];
    }

    /**
     * A cell's threshold, wrapping coordinates outside the tile.
     *
     * @param x The column.
     * @param y The row.
     * @return The threshold, between 0 and 1, in the middle of its rank's step.
     */
    public float value(int x, int y) {
        return (float) ((rank(x, y) + 0.5) / count);
    }

    /**
     * A cell's threshold in a frame: shifted by the golden ratio each frame, so each frame is blue
     * noise and each cell's values over frames are evenly spread.
     *
     * @param x The column.
     * @param y The row.
     * @param frame The frame.
     * @return The threshold, between 0 and 1.
     */
    public float value(int x, int y, int frame) {
        final double shifted = (rank(x, y) + 0.5) / count + GOLDEN * Integer.toUnsignedLong(frame);
        return (float) (shifted - Math.floor(shifted));
    }

    /**
     * Copy the ranks out, row by row.
     *
     * @param out Where to put them, at least size^2 long.
     */
    public void copyRanks(int[] out) {
        System.arraycopy(ranks, 0, out, 0, count);
    }
}
