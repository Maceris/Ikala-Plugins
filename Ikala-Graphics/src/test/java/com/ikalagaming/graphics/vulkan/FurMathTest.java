package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.Random;

/** Tests for {@link FurMath}. */
class FurMathTest {

    private static final double DEPTH = 0.01;

    private static final double UV_PER_METER = 1;

    private static final double DENSITY = 2000;

    private static final double THICKNESS = 0.6;

    private static final double JITTER = 0.5;

    private static final int SAMPLES = 100_000;

    /** The share of rays in a direction that meet a strand, at random places over many cells. */
    private static double coverage(Vector3d ray, double lean) {
        final Random random = new Random(7);
        int hits = 0;
        for (int i = 0; i < SAMPLES; ++i) {
            final double u = random.nextDouble();
            final double v = random.nextDouble();
            if (FurMath.hitHeight(
                            u,
                            v,
                            ray,
                            DEPTH,
                            UV_PER_METER,
                            DENSITY,
                            THICKNESS,
                            lean,
                            JITTER)
                    >= 0) {
                ++hits;
            }
        }
        return hits / (double) SAMPLES;
    }

    /** The hashes are the same each time, and spread evenly over 0 to 1. */
    @Test
    void testStrandsEven() {
        assertArrayEquals(FurMath.strand(3, -5), FurMath.strand(3, -5));
        final int cells = 100;
        final double[] sums = new double[4];
        for (int u = 0; u < cells; ++u) {
            for (int v = 0; v < cells; ++v) {
                final double[] strand = FurMath.strand(u, v);
                for (int k = 0; k < 4; ++k) {
                    assertTrue(strand[k] >= 0 && strand[k] < 1);
                    sums[k] += strand[k];
                }
            }
        }
        for (int k = 0; k < 4; ++k) {
            assertEquals(0.5, sums[k] / (cells * cells), 0.01, "value " + k);
        }
    }

    /**
     * A ray straight down meets a strand where its deepest step is inside it, so the share it meets
     * is each strand's area at that step's height, averaged over the strands' lengths.
     */
    @Test
    void testStraightDownCoverage() {
        final double lowest = 1 - (FurMath.STEPS - 1 + JITTER) / FurMath.STEPS;
        final int lengths = 1000;
        double expected = 0;
        for (int i = 0; i < lengths; ++i) {
            final double length = FurMath.SHORTEST + (1 - FurMath.SHORTEST) * (i + 0.5) / lengths;
            final double radius = 0.5 * THICKNESS * (1 - lowest / length);
            expected += Math.PI * radius * radius / lengths;
        }
        assertEquals(expected, coverage(new Vector3d(0, 0, -1), 0), 0.01);
    }

    /**
     * Seen at a slant, a ray passes more strands, so fur looks thicker toward its silhouette. Past a
     * slant the steps are as far apart as they go, so grazing rays meet no more than slanted ones.
     */
    @Test
    void testSlantedRaysMeetMore() {
        final double down = coverage(new Vector3d(0, 0, -1), 0);
        final double slant = coverage(new Vector3d(0.8, 0, -0.6).normalize(), 0);
        final double grazing = coverage(new Vector3d(0.97, 0, -0.25).normalize(), 0);
        assertTrue(slant > down, "slant " + slant + " down " + down);
        assertTrue(grazing > down, "grazing " + grazing + " down " + down);
    }

    /**
     * Hits lie inside the layer, and strands leaning across a ray from straight above are met more
     * often than upright ones, as a slanted ray meets upright strands.
     */
    @Test
    void testLeaningStrands() {
        final Vector3d down = new Vector3d(0, 0, -1);
        final Random random = new Random(11);
        for (int i = 0; i < 1000; ++i) {
            final double h =
                    FurMath.hitHeight(
                            random.nextDouble(),
                            random.nextDouble(),
                            down,
                            DEPTH,
                            UV_PER_METER,
                            DENSITY,
                            THICKNESS,
                            0.4,
                            random.nextDouble());
            assertTrue(h == -1 || h > 0 && h <= 1, "height " + h);
        }
        final double upright = coverage(down, 0);
        final double leaning = coverage(down, 0.4);
        assertTrue(leaning > upright, "leaning " + leaning + " upright " + upright);
    }
}
