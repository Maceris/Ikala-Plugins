package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.Interval;
import com.ikalagaming.factory.world.gen.noise.CellularNoise;
import com.ikalagaming.factory.world.gen.noise.WaveNoise;
import com.ikalagaming.factory.world.gen.noise.WhiteNoise;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Tests for the cellular, white and wave noise.
 *
 * @author Ches Burks
 */
class TestPatternNoise {

    private static final double EPSILON = 1e-9;

    /** How many random points the property checks try. */
    private static final int SAMPLES = 2000;

    /**
     * Compile one density from text.
     *
     * @param text The density.
     * @return The node.
     */
    private static DensityNode compile(String text) {
        WorldgenCompiler compiler =
                new WorldgenFixtures.Text().add(Kind.DENSITY, "t:d", text).compileAll();
        assertFalse(compiler.hasErrors(), compiler.getDiagnostics().toString());
        return compiler.density("t:d", null).orElseThrow();
    }

    /**
     * Whether a density fails to compile.
     *
     * @param text The density.
     * @return True if the compiler reported errors.
     */
    private static boolean fails(String text) {
        return new WorldgenFixtures.Text().add(Kind.DENSITY, "t:d", text).compileAll().hasErrors();
    }

    /** F1 is never more than F2, the edge is their difference, and all lie in their ranges. */
    @Test
    void testCellularChannels() {
        for (CellularNoise.Metric metric : CellularNoise.Metric.values()) {
            for (boolean flat : new boolean[] {true, false}) {
                CellularNoise noise =
                        new CellularNoise(7, flat, new double[] {40, 20, 30}, metric, 0.8);
                SplittableRandom random = new SplittableRandom(metric.ordinal());
                for (int i = 0; i < SAMPLES; ++i) {
                    double x = random.nextDouble(-1000, 1000);
                    double y = random.nextDouble(-1000, 1000);
                    double z = random.nextDouble(-1000, 1000);
                    double f1 = noise.sample(0, x, y, z);
                    double f2 = noise.sample(1, x, y, z);
                    double edge = noise.sample(2, x, y, z);
                    double cell = noise.sample(3, x, y, z);
                    assertTrue(f1 <= f2, metric + " f1 " + f1 + " above f2 " + f2);
                    assertEquals(f2 - f1, edge, EPSILON);
                    for (int c = 0; c < 4; ++c) {
                        Interval range = noise.range(c);
                        double v = noise.sample(c, x, y, z);
                        assertTrue(
                                v >= range.min() - EPSILON && v <= range.max() + EPSILON,
                                metric + " channel " + c + " gave " + v + " outside " + range);
                    }
                    assertTrue(cell >= -1 && cell < 1);
                }
            }
        }
    }

    /** With no jitter, points sit in the middles of the cells, so distances are known. */
    @Test
    void testCellularGrid() {
        CellularNoise noise =
                new CellularNoise(
                        3, true, new double[] {10, 10, 10}, CellularNoise.Metric.EUCLIDEAN, 0);
        assertEquals(0, noise.sample(0, 5, 0, 5), EPSILON);
        assertEquals(10, noise.sample(1, 5, 0, 5), EPSILON);
        assertEquals(Math.sqrt(2 * 9.0), noise.sample(0, 2, 99, 2), EPSILON);
        // On the wall between two cells, the nearest two points are equally far
        assertEquals(0, noise.sample(2, 10, 0, 5), EPSILON);
        // The cell value is the same everywhere in a cell, and differs between most cells
        assertEquals(noise.sample(3, 1, 0, 1), noise.sample(3, 9, 0, 9), EPSILON);
        Set<Double> values = new HashSet<>();
        for (int i = 0; i < 20; ++i) {
            values.add(noise.sample(3, i * 10 + 5, 0, 5));
        }
        assertTrue(values.size() > 15);
        // 2D noise ignores y
        assertTrue(noise.is2D());
    }

    /** White noise is constant in a cell, and changes between cells. */
    @Test
    void testWhite() {
        WhiteNoise noise = new WhiteNoise(11, false, new double[] {100_000, 6, 100_000});
        assertEquals(noise.sample(0, 0, 0, 0), noise.sample(0, 500, 5.9, 20), EPSILON);
        int different = 0;
        for (int band = 1; band < 50; ++band) {
            double v = noise.sample(0, 0, band * 6.0, 0);
            assertTrue(v >= -1 && v < 1);
            if (v != noise.sample(0, 0, (band - 1) * 6.0, 0)) {
                ++different;
            }
        }
        assertTrue(different > 45);
        assertNotEquals(
                new WhiteNoise(12, false, new double[] {1, 1, 1}).sample(0, 3, 4, 5),
                new WhiteNoise(11, false, new double[] {1, 1, 1}).sample(0, 3, 4, 5));
    }

    /** Hand-worked wave values. */
    @Test
    void testWave() {
        double[] up = {0, 1, 0};
        WaveNoise sine = new WaveNoise(WaveNoise.Shape.SINE, up, 8, 0);
        assertEquals(0, sine.sample(0, 0, 0, 0), EPSILON);
        assertEquals(1, sine.sample(0, 123, 2, -7), EPSILON);
        assertEquals(-1, sine.sample(0, 0, 6, 0), EPSILON);
        WaveNoise triangle = new WaveNoise(WaveNoise.Shape.TRIANGLE, up, 8, 0);
        assertEquals(-1, triangle.sample(0, 0, 0, 0), EPSILON);
        assertEquals(1, triangle.sample(0, 0, 4, 0), EPSILON);
        assertEquals(0, triangle.sample(0, 0, 2, 0), EPSILON);
        WaveNoise saw = new WaveNoise(WaveNoise.Shape.SAW, new double[] {2, 0, 0}, 10, 0.5);
        assertEquals(0, saw.sample(0, 0, 50, 50), EPSILON);
        assertTrue(saw.is2D());
        WaveNoise square = new WaveNoise(WaveNoise.Shape.SQUARE, up, 8, 0);
        assertEquals(1, square.sample(0, 0, 1, 0), EPSILON);
        assertEquals(-1, square.sample(0, 0, 5, 0), EPSILON);
        assertFalse(square.is2D());
    }

    /** The new noise compiles from data, and the density's bounds hold its values. */
    @Test
    void testFromData() {
        String[] texts = {
            "{type:\"noise\", channel:\"f1\", noise:{type:\"cellular\", dimensions:2,"
                    + " wavelength:500.0, metric:\"manhattan\", jitter:0.5}}",
            "{type:\"noise\", channel:\"edge\", noise:{type:\"cellular\","
                    + " wavelength:[D;30.0,10.0,30.0]}}",
            "{type:\"noise\", channel:\"cell\", noise:{type:\"cellular\", dimensions:2}}",
            "{type:\"noise\", noise:{type:\"white\", cell:[D;1000.0,4.0,1000.0]}}",
            "{type:\"noise\", noise:{type:\"wave\", shape:\"triangle\", wavelength:12.0,"
                    + " direction:[D;0.0,1.0,0.2]}}"
        };
        SplittableRandom random = new SplittableRandom(5);
        for (String text : texts) {
            DensityNode node = compile(text);
            Box box = new Box(-300, -100, -300, 300, 100, 300);
            Interval bounds = node.bounds(box);
            for (int i = 0; i < SAMPLES / 4; ++i) {
                double v =
                        node.value(
                                random.nextLong(-300, 300),
                                random.nextLong(-100, 100),
                                random.nextLong(-300, 300),
                                null);
                assertTrue(
                        v >= bounds.min() - EPSILON && v <= bounds.max() + EPSILON,
                        text + " gave " + v + " outside " + bounds);
            }
        }
    }

    /** Bad choices and directions are errors. */
    @Test
    void testErrors() {
        assertTrue(fails("{type:\"noise\", noise:{type:\"cellular\", metric:\"round\"}}"));
        assertTrue(fails("{type:\"noise\", noise:{type:\"cellular\", jitter:2.0}}"));
        assertTrue(fails("{type:\"noise\", noise:{type:\"white\", dimensions:4}}"));
        assertTrue(
                fails(
                        "{type:\"noise\", noise:{type:\"wave\", shape:\"zigzag\","
                                + " direction:[D;0.0,1.0,0.0]}}"));
        assertTrue(fails("{type:\"noise\", noise:{type:\"wave\", direction:[D;0.0,0.0,0.0]}}"));
    }
}
