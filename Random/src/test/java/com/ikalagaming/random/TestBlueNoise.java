package com.ikalagaming.random;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

/**
 * Tests for {@link BlueNoise}: every rank once, fixed by the seed, spread out, and nothing
 * allocated while generating or looking up.
 *
 * @author Ches Burks
 */
class TestBlueNoise {

    /** The tile size the tests use. */
    private static final int SIZE = 32;

    /** Every cell gets its own rank, none missing. */
    @Test
    void testEveryRankOnce() {
        BlueNoise noise = new BlueNoise(SIZE);
        noise.generate(7);
        boolean[] seen = new boolean[SIZE * SIZE];
        for (int y = 0; y < SIZE; ++y) {
            for (int x = 0; x < SIZE; ++x) {
                int rank = noise.rank(x, y);
                Assertions.assertFalse(seen[rank], "rank " + rank + " twice");
                seen[rank] = true;
            }
        }
        Assertions.assertEquals(noise.rank(3, 5), noise.rank(3 + SIZE, 5 - SIZE));
    }

    /** The same seed gives the same tile, and another seed another tile. */
    @Test
    void testSeeded() {
        BlueNoise first = new BlueNoise(SIZE);
        BlueNoise second = new BlueNoise(SIZE);
        first.generate(11);
        second.generate(11);
        int[] a = new int[SIZE * SIZE];
        int[] b = new int[SIZE * SIZE];
        first.copyRanks(a);
        second.copyRanks(b);
        Assertions.assertArrayEquals(a, b);
        second.generate(12);
        second.copyRanks(b);
        Assertions.assertFalse(java.util.Arrays.equals(a, b));
    }

    /**
     * The lowest ranks are spread out: at every share of the cells tried, no two of them sit closer
     * than half the spacing an even grid of that many would have. White noise puts some side by
     * side at every share.
     */
    @Test
    void testSpreadOut() {
        BlueNoise noise = new BlueNoise(SIZE);
        noise.generate(3);
        for (int share : new int[] {64, 16, 8, 4}) {
            int taken = SIZE * SIZE / share;
            double spacing = Math.sqrt(share);
            double closest = closestPair(noise, taken);
            Assertions.assertTrue(
                    closest >= spacing / 2,
                    "1/" + share + " of the cells: closest pair " + closest + " of " + spacing);
        }
    }

    /** Frames shift every cell by the same amount, and frame 0 is the plain threshold. */
    @Test
    void testFrames() {
        BlueNoise noise = new BlueNoise(SIZE);
        noise.generate(5);
        Assertions.assertEquals(noise.value(4, 9), noise.value(4, 9, 0), 1e-6);
        float step = noise.value(4, 9, 1) - noise.value(4, 9);
        float other = noise.value(20, 1, 1) - noise.value(20, 1);
        Assertions.assertEquals(fract(step), fract(other), 1e-5);
        for (int frame = 0; frame < 100; ++frame) {
            float value = noise.value(4, 9, frame);
            Assertions.assertTrue(value >= 0 && value < 1);
        }
    }

    /** Once made, generating again and looking up allocate nothing. */
    @Test
    void testNoAllocation() {
        BlueNoise noise = new BlueNoise(SIZE);
        noise.generate(1);
        float sum = sumValues(noise);
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        noise.generate(2);
        sum += sumValues(noise);
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        Assertions.assertEquals(0, allocated, "bytes allocated");
        Assertions.assertTrue(sum > 0);
    }

    /**
     * Every cell's threshold in a few frames, added up.
     *
     * @param noise The tile.
     * @return The sum.
     */
    private static float sumValues(BlueNoise noise) {
        float sum = 0;
        for (int frame = 0; frame < 4; ++frame) {
            for (int y = 0; y < SIZE; ++y) {
                for (int x = 0; x < SIZE; ++x) {
                    sum += noise.value(x, y, frame);
                }
            }
        }
        return sum;
    }

    /**
     * The shortest distance around the wrap between two of the lowest ranked cells.
     *
     * @param noise The tile.
     * @param taken How many of the lowest ranks.
     * @return The distance, in cells.
     */
    private static double closestPair(BlueNoise noise, int taken) {
        int[] xs = new int[taken];
        int[] ys = new int[taken];
        int found = 0;
        for (int y = 0; y < SIZE; ++y) {
            for (int x = 0; x < SIZE; ++x) {
                if (noise.rank(x, y) < taken) {
                    xs[found] = x;
                    ys[found] = y;
                    ++found;
                }
            }
        }
        double closest = Double.MAX_VALUE;
        for (int i = 0; i < taken; ++i) {
            for (int j = i + 1; j < taken; ++j) {
                int dx = Math.abs(xs[i] - xs[j]);
                int dy = Math.abs(ys[i] - ys[j]);
                dx = Math.min(dx, SIZE - dx);
                dy = Math.min(dy, SIZE - dy);
                closest = Math.min(closest, Math.sqrt(dx * dx + dy * dy));
            }
        }
        return closest;
    }

    /**
     * The fractional part, wrapped into 0 to 1.
     *
     * @param value The value.
     * @return Its fractional part.
     */
    private static float fract(float value) {
        return value - (float) Math.floor(value);
    }
}
