package com.ikalagaming.converter.noise;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.HashSet;
import java.util.Set;

/** The shared noise kernel: hashing, 2D tiling noise, 3D noise, fractal sums and simplex. */
class NoiseTest {
    /** The seed most tests use. */
    private static final long SEED = 12345L;

    /** A second seed, to check seeds matter. */
    private static final long OTHER_SEED = 98765L;

    /** How many points the sweeps sample. */
    private static final int POINTS = 256;

    /** A tiny step, for continuity. */
    private static final double TINY = 1e-4;

    /** How far smooth noise may move over a tiny step. */
    private static final float SMOOTH_LIMIT = 0.01f;

    /** Message when a value leaves 0..1. */
    private static final String OUT_OF_RANGE = "noise left 0..1";

    /** Message when a seed changes nothing. */
    private static final String SEED_IGNORED = "a different seed changed nothing";

    /**
     * A point of the sweep, spread irregularly through space and across cell boundaries.
     *
     * @param i Which point.
     * @param axis Which coordinate, 0 to 2.
     * @return The coordinate, in cells.
     */
    private static double coordinate(int i, int axis) {
        return Hash.unit(Hash.mix(i * 3L + axis)) * 20 - 10;
    }

    /** The same bits mix to the same result, and different bits to different results. */
    @Test
    void hashIsDeterministicAndSpreads() {
        final long mixed = Hash.mix(SEED);
        assertEquals(mixed, Hash.mix(SEED), "Mixing the same bits again");
        assertNotEquals(Hash.mix(SEED), Hash.mix(OTHER_SEED));
        final Set<Long> seen = new HashSet<>();
        for (long i = 0; i < 4096; ++i) {
            seen.add(Hash.mix(i));
        }
        assertEquals(4096, seen.size());
    }

    /** Unit fractions of mixed counters lie in [0, 1) with a mean near one half. */
    @Test
    void hashUnitIsUniformEnough() {
        assertEquals(0, Hash.unit(0));
        assertTrue(Hash.unit(-1L) < 1);
        final int count = 4096;
        double sum = 0;
        int low = 0;
        for (long i = 0; i < count; ++i) {
            final float u = Hash.unit(Hash.mix(i));
            assertTrue(u >= 0 && u < 1, OUT_OF_RANGE);
            sum += u;
            if (u < 0.5f) {
                ++low;
            }
        }
        final double mean = sum / count;
        assertTrue(Math.abs(mean - 0.5) < 0.02, "mean " + mean);
        assertTrue(Math.abs(low - count / 2) < count / 20, "below half " + low);
    }

    /** Every kind has a distinct, non-empty texture node title. */
    @Test
    void kindTitlesAreDistinct() {
        final Set<String> titles = new HashSet<>();
        for (Noise.Kind kind : Noise.Kind.values()) {
            assertFalse(kind.title().isBlank());
            titles.add(kind.title());
        }
        assertEquals(Noise.Kind.values().length, titles.size());
    }

    /**
     * 3D noise is the same for the same seed and point, and changes with the seed.
     *
     * @param kind The noise.
     */
    @ParameterizedTest
    @EnumSource(Noise.Kind.class)
    void sample3dIsDeterministicAndSeeded(Noise.Kind kind) {
        boolean differs = false;
        for (int i = 0; i < POINTS; ++i) {
            final double x = coordinate(i, 0);
            final double y = coordinate(i, 1);
            final double z = coordinate(i, 2);
            final float value = Noise.sample(kind, x, y, z, SEED);
            assertEquals(value, Noise.sample(kind, x, y, z, SEED));
            differs |= value != Noise.sample(kind, x, y, z, OTHER_SEED);
        }
        assertTrue(differs, SEED_IGNORED);
    }

    /**
     * 3D noise and its fractal sum stay in 0..1, and actually vary.
     *
     * @param kind The noise.
     */
    @ParameterizedTest
    @EnumSource(Noise.Kind.class)
    void sample3dStaysInRange(Noise.Kind kind) {
        float min = 1;
        float max = 0;
        for (int i = 0; i < POINTS; ++i) {
            final double x = coordinate(i, 0);
            final double y = coordinate(i, 1);
            final double z = coordinate(i, 2);
            final float value = Noise.sample(kind, x, y, z, SEED);
            final float sum = Noise.fractal(kind, x, y, z, 5, 0.5f, SEED);
            assertTrue(value >= 0 && value <= 1, OUT_OF_RANGE);
            assertTrue(sum >= 0 && sum <= 1, OUT_OF_RANGE);
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        assertTrue(max - min > 0.2f, "noise barely varies: " + min + " to " + max);
    }

    /**
     * The smooth kinds move only a little over a tiny step, along every axis.
     *
     * @param kind The noise.
     */
    @ParameterizedTest
    @EnumSource(
            value = Noise.Kind.class,
            names = {"VALUE", "GRADIENT", "SIMPLEX", "RIDGED", "CELLS"})
    void smoothKindsAreContinuous(Noise.Kind kind) {
        for (int i = 0; i < POINTS; ++i) {
            final double x = coordinate(i, 0);
            final double y = coordinate(i, 1);
            final double z = coordinate(i, 2);
            final float here = Noise.sample(kind, x, y, z, SEED);
            assertEquals(here, Noise.sample(kind, x + TINY, y, z, SEED), SMOOTH_LIMIT);
            assertEquals(here, Noise.sample(kind, x, y + TINY, z, SEED), SMOOTH_LIMIT);
            assertEquals(here, Noise.sample(kind, x, y, z + TINY, SEED), SMOOTH_LIMIT);
        }
    }

    /** Smooth kinds stay continuous straddling a lattice plane, where cells change. */
    @Test
    void smoothKindsAreContinuousAcrossCells() {
        for (Noise.Kind kind :
                new Noise.Kind[] {Noise.Kind.VALUE, Noise.Kind.GRADIENT, Noise.Kind.SIMPLEX}) {
            for (int i = -8; i < 8; ++i) {
                final double y = coordinate(i + 100, 1);
                final double z = coordinate(i + 100, 2);
                assertEquals(
                        Noise.sample(kind, i - TINY, y, z, SEED),
                        Noise.sample(kind, i + TINY, y, z, SEED),
                        SMOOTH_LIMIT,
                        kind.name());
            }
        }
    }

    /** White noise is constant inside a cell but jumps across cell boundaries. */
    @Test
    void whiteNoiseIsNotSmooth() {
        float biggestJump = 0;
        for (int i = -16; i < 16; ++i) {
            final float before = Noise.sample(Noise.Kind.WHITE, i - TINY, 0.5, 0.5, SEED);
            final float after = Noise.sample(Noise.Kind.WHITE, i + TINY, 0.5, 0.5, SEED);
            biggestJump = Math.max(biggestJump, Math.abs(after - before));
            assertEquals(after, Noise.sample(Noise.Kind.WHITE, i + 0.9, 0.1, 0.7, SEED));
        }
        assertTrue(biggestJump > 0.3f, "white noise never jumped: " + biggestJump);
    }

    /**
     * More octaves change the result; one octave, or zero persistence, is the first octave alone.
     *
     * @param kind The noise.
     */
    @ParameterizedTest
    @EnumSource(Noise.Kind.class)
    void octavesChangeTheResult(Noise.Kind kind) {
        boolean differs = false;
        for (int i = 0; i < POINTS; ++i) {
            final double x = coordinate(i, 0);
            final double y = coordinate(i, 1);
            final double z = coordinate(i, 2);
            final float one = Noise.fractal(kind, x, y, z, 1, 0.5f, SEED);
            assertEquals(Noise.sample(kind, x, y, z, Hash.mix(SEED)), one);
            assertEquals(one, Noise.fractal(kind, x, y, z, 4, 0, SEED), 1e-6f);
            assertEquals(one, Noise.fractal(kind, x, y, z, 1, 0.5f, SEED));
            differs |= one != Noise.fractal(kind, x, y, z, 4, 0.5f, SEED);
        }
        assertTrue(differs, "octaves changed nothing");
        assertEquals(0, Noise.fractal(kind, 1, 2, 3, 0, 0.5f, SEED));
    }

    /** Cell noise without edges is the 3D sample's cell noise, and reaches near zero. */
    @Test
    void cellsNearestMatchesSample() {
        float min = 1;
        for (int i = 0; i < 4096; ++i) {
            final double x = coordinate(i, 0);
            final double y = coordinate(i, 1);
            final double z = coordinate(i, 2);
            final float nearest = Noise.cells(x, y, z, SEED, false);
            assertEquals(Noise.sample(Noise.Kind.CELLS, x, y, z, SEED), nearest);
            min = Math.min(min, nearest);
        }
        assertTrue(min < 0.2f, "never near a feature point: " + min);
    }

    /** Cell edges are in 0..1, differ from the nearest distance, and fall to zero between cells. */
    @Test
    void cellEdgesFallToZeroBetweenCells() {
        boolean differs = false;
        for (int i = 0; i < POINTS; ++i) {
            final double x = coordinate(i, 0);
            final double y = coordinate(i, 1);
            final double z = coordinate(i, 2);
            final float edge = Noise.cells(x, y, z, SEED, true);
            assertTrue(edge >= 0 && edge <= 1, OUT_OF_RANGE);
            assertEquals(edge, Noise.cells(x, y, z, SEED, true));
            differs |= edge != Noise.cells(x, y, z, SEED, false);
        }
        assertTrue(differs, "edges match nearest everywhere");
        // A dense walk across several cells must cross a boundary between two feature points
        float min = 1;
        for (int step = 0; step < 6000; ++step) {
            final double x = step * 0.001;
            min = Math.min(min, Noise.cells(x, 0.37, 0.61, SEED, true));
        }
        assertTrue(min < 0.01f, "no edge crossed: " + min);
    }

    /**
     * Each 2D kind repeats after a whole tile, in both directions, and is in 0..1.
     *
     * @param kind The noise.
     */
    @ParameterizedTest
    @EnumSource(Noise.Kind.class)
    void sample2dTiles(Noise.Kind kind) {
        final int cellsX = 4;
        final int cellsY = 3;
        boolean differs = false;
        for (int i = 0; i < POINTS; ++i) {
            // Multiples of 1/64, so adding whole tiles is exact in float
            final float u = (i % 16) / 4f + (i / 16) / 64f;
            final float v = (i % 12) / 4f + (i / 12) / 128f;
            final float value = Noise.sample(kind, u, v, cellsX, cellsY, SEED);
            assertTrue(value >= 0 && value <= 1, OUT_OF_RANGE);
            assertEquals(value, Noise.sample(kind, u, v, cellsX, cellsY, SEED));
            assertEquals(value, Noise.sample(kind, u + cellsX, v, cellsX, cellsY, SEED), 1e-4f);
            assertEquals(value, Noise.sample(kind, u, v + cellsY, cellsX, cellsY, SEED), 1e-4f);
            assertEquals(
                    value,
                    Noise.sample(kind, u - 2 * cellsX, v - cellsY, cellsX, cellsY, SEED),
                    1e-4f);
            differs |= value != Noise.sample(kind, u, v, cellsX, cellsY, OTHER_SEED);
        }
        assertTrue(differs, SEED_IGNORED);
    }

    /** 4D simplex noise is deterministic, seeded, about -1..1 and takes both signs. */
    @Test
    void simplexIsDeterministicAndInRange() {
        double min = 0;
        double max = 0;
        boolean differs = false;
        for (int i = 0; i < 4096; ++i) {
            final double x = coordinate(i, 0);
            final double y = coordinate(i, 1);
            final double z = coordinate(i, 2);
            final double w = coordinate(i + 4096, 0);
            final double value = Simplex.noise(x, y, z, w, SEED);
            assertEquals(value, Simplex.noise(x, y, z, w, SEED));
            differs |= value != Simplex.noise(x, y, z, w, OTHER_SEED);
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        assertTrue(differs, SEED_IGNORED);
        assertTrue(min >= -1.25 && max <= 1.25, "simplex out of about -1..1: " + min + ", " + max);
        assertTrue(min < -0.3 && max > 0.3, "simplex barely varies: " + min + ", " + max);
    }

    /** Simplex on the torus is in 0..1 and wraps at the tile. */
    @Test
    void simplexTorusTiles() {
        for (int i = 0; i < POINTS; ++i) {
            final float u = i / 32f;
            final float v = (i % 40) / 8f;
            final float value = Simplex.torus(u, v, 5, 7, SEED);
            assertTrue(value >= 0 && value <= 1, OUT_OF_RANGE);
            assertEquals(value, Simplex.torus(u, v, 5, 7, SEED));
            assertEquals(value, Simplex.torus(u + 5, v + 7, 5, 7, SEED), 1e-4f);
        }
    }
}
