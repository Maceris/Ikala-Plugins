package com.ikalagaming.converter.texgraph;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.noise.Noise;
import com.ikalagaming.graphics.Srgb;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Set;

/**
 * The nodes and settings added for authoring blocks: Voronoi cells, broken-up rows of bricks,
 * planks and tiles, Set Alpha, and the albedo a graph's base color is checked against.
 */
class AuthoringNodesTest {
    private static final int SIZE = 16;

    private static final float EPSILON = 1e-5f;

    private final TextureLibrary library = TextureLibraries.standard();

    private final Evaluator.Settings settings = new Evaluator.Settings(SIZE, SIZE, 11, null);

    /** A node to run, with its parameters and scalar inputs as formulas. */
    private final class Run {
        private final Graph graph = library.newGraph();

        private final String node;

        Run(String type) {
            node = graph.add(type, 400, 0).getId();
        }

        Run set(String param, String value) {
            graph.setParam(node, param, value);
            return this;
        }

        Run in(String pin, String formula) {
            final String expression = graph.add(Expression.TYPE, 0, 0).getId();
            graph.setParam(expression, Expression.FORMULA, formula);
            graph.link(expression, "result", node, pin);
            return this;
        }

        Plane out(String pin) {
            final Evaluator evaluator = new Evaluator(library);
            final Plane plane = evaluator.output(graph, settings, node, pin);
            assertNotNull(plane, () -> "No output: " + evaluator.getErrors());
            return plane;
        }
    }

    /**
     * How many pixels of a plane are at least a half.
     *
     * @param plane The plane.
     * @return The count.
     */
    private static int count(Plane plane) {
        int count = 0;
        for (int y = 0; y < SIZE; ++y) {
            for (int x = 0; x < SIZE; ++x) {
                count += plane.get(x, y, 0) >= 0.5f ? 1 : 0;
            }
        }
        return count;
    }

    /** F1 is below F2, edge is their difference, and each cell has one random value. */
    @Test
    void voronoiGivesDistancesAndCells() {
        final Run run = new Run(PatternNodes.VORONOI).set("size", "4");
        final Plane f1 = run.out(PatternNodes.F1);
        final Plane f2 = run.out(PatternNodes.F2);
        final Plane edge = run.out(PatternNodes.EDGE);
        final Plane id = run.out(PatternNodes.ID);
        final Set<Float> cells = new HashSet<>();
        for (int y = 0; y < SIZE; ++y) {
            for (int x = 0; x < SIZE; ++x) {
                assertTrue(f1.get(x, y, 0) <= f2.get(x, y, 0));
                if (f2.get(x, y, 0) < 1) {
                    // Each output is clamped to 1 on its own
                    assertEquals(f2.get(x, y, 0) - f1.get(x, y, 0), edge.get(x, y, 0), EPSILON);
                }
                cells.add(id.get(x, y, 0));
            }
        }
        // 4 x 4 cells, each its own value; a cell squeezed by its neighbors may get no pixel
        assertTrue(cells.size() >= 12 && cells.size() <= 16, cells.size() + " cells");
        assertEquals(SIZE * SIZE, count(run.out(PatternNodes.MASK_OUT)), "No gap unless set");
    }

    /** A gap leaves borders out of the mask, and the height rises from them. */
    @Test
    void voronoiGapsAndBevels() {
        final Run run = new Run(PatternNodes.VORONOI).set("size", "8").set("gap", "1");
        final Plane mask = run.out(PatternNodes.MASK_OUT);
        final Plane height = run.out(PatternNodes.HEIGHT_OUT);
        final int stone = count(mask);
        assertTrue(stone > SIZE * SIZE / 2 && stone < SIZE * SIZE, "Some gap: " + stone);
        for (int y = 0; y < SIZE; ++y) {
            for (int x = 0; x < SIZE; ++x) {
                if (mask.get(x, y, 0) == 0) {
                    assertEquals(0, height.get(x, y, 0));
                }
            }
        }
    }

    /** The cells tile: a point a whole tile along lands in the same cell, as far away. */
    @Test
    void voronoiTiles() {
        final float[] here = new float[4];
        final float[] there = new float[4];
        for (float u = 0.1f; u < 4; u += 0.37f) {
            Noise.voronoi(u, 1.3f, 4, 4, 77, 1, here);
            Noise.voronoi(u + 4, 1.3f - 4, 4, 4, 77, 1, there);
            assertArrayEquals(here, there, 1e-4f);
        }
        // With no jitter, points sit in their cells' middles: a square grid
        Noise.voronoi(0.5f, 0.5f, 4, 4, 77, 0, here);
        assertEquals(0, here[Noise.F1], 1e-6f);
        assertEquals(0.5f, here[Noise.BORDER], 1e-6f);
    }

    /** Off, the irregular settings change nothing; random lengths cut each row anew. */
    @Test
    void bricksWithRandomLengths() {
        final Plane regular = new Run("pattern/bricks").out(PatternNodes.ID);
        final Plane zeros =
                new Run("pattern/bricks")
                        .set(PatternNodes.MIN_LENGTH, "0")
                        .set(PatternNodes.MAX_LENGTH, "0")
                        .set(PatternNodes.DOUBLE, "0")
                        .set(PatternNodes.JITTER, "0")
                        .out(PatternNodes.ID);
        assertArrayEquals(regular.values(), zeros.values());
        final Run random =
                new Run("pattern/bricks")
                        .set(PatternNodes.MIN_LENGTH, "3")
                        .set(PatternNodes.MAX_LENGTH, "6")
                        .set("gap", "1");
        final Plane mask = random.out(PatternNodes.MASK_OUT);
        // Along each row, every brick, a run of mask pixels, is 2 to 5 long (its length less the
        // gap), or up to 7 for a row's last, which takes in a leftover shorter than 3
        for (int y = 0; y < SIZE; y += 4) {
            int run = 0;
            for (int x = 0; x < 2 * SIZE; ++x) {
                if (mask.get(x % SIZE, y, 0) > 0) {
                    ++run;
                } else {
                    if (run > 0 && x > SIZE) {
                        assertTrue(run >= 2 && run <= 7, "row " + y + " has a brick of " + run);
                    }
                    run = 0;
                }
            }
        }
    }

    /** Double rows join two rows into one, and jitter only shrinks pieces. */
    @Test
    void bricksWithDoubleRowsAndJitter() {
        // Rows 4 high with a gap of 1: the gap row is y = 3
        final Plane regular = new Run("pattern/bricks").out(PatternNodes.MASK_OUT);
        final Plane doubled =
                new Run("pattern/bricks").set(PatternNodes.DOUBLE, "1").out(PatternNodes.MASK_OUT);
        float gapRow = 0;
        float joined = 0;
        for (int x = 0; x < SIZE; ++x) {
            gapRow += regular.get(x, 3, 0);
            joined += doubled.get(x, 3, 0);
        }
        assertEquals(0, gapRow);
        assertTrue(joined > 0, "The first two rows are one");
        final Plane jittered =
                new Run("pattern/tiles").set(PatternNodes.JITTER, "2").out(PatternNodes.MASK_OUT);
        final Plane tiles = new Run("pattern/tiles").out(PatternNodes.MASK_OUT);
        assertTrue(count(jittered) < count(tiles));
        assertTrue(count(jittered) > 0);
        for (int y = 0; y < SIZE; ++y) {
            for (int x = 0; x < SIZE; ++x) {
                assertTrue(jittered.get(x, y, 0) <= tiles.get(x, y, 0), "Only shrinks");
            }
        }
    }

    /** Set Alpha replaces alpha by the setting, or by the linked value cut at a threshold. */
    @Test
    void setAlpha() {
        final Plane half = new Run(CoreNodes.SET_ALPHA).set("alpha", "0.5").out("color");
        assertEquals(0.5f, half.get(3, 3, 3), EPSILON);
        final Plane cut =
                new Run(CoreNodes.SET_ALPHA).in("alpha", "x").set("threshold", "0.5").out("color");
        assertEquals(0, cut.get(7, 0, 3));
        assertEquals(1, cut.get(8, 0, 3));
        final Plane kept = new Run(CoreNodes.SET_ALPHA).in("alpha", "x").out("color");
        assertEquals(8.5f / SIZE, kept.get(8, 0, 3), EPSILON);
    }

    /** The average is in linear light, leaves out see-through pixels, and is checked. */
    @Test
    void albedoAverageAndCheck() {
        final BufferedImage image = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xFF7F7F7F);
        image.setRGB(1, 0, 0x00FFFFFF);
        final Albedo.Average average = Albedo.of(image);
        assertNotNull(average);
        assertEquals(Srgb.decodeByte(0x7F), average.rgb()[0], EPSILON);
        assertEquals(0.5f, average.coverage(), EPSILON);
        final float gray = Srgb.decodeByte(0x7F);
        assertNull(Albedo.check(average, new float[] {gray, gray * 1.1f, gray}, null));
        final String off = Albedo.check(average, new float[] {gray * 2, gray, gray}, 0.1f);
        assertNotNull(off);
        assertTrue(off.contains("r low by 50%"), off);
    }

    /** A graph's albedo and tolerance are saved and read back, and left out when unset. */
    @Test
    void albedoIsSaved() {
        final TextureGraph graph = new TextureGraph(library);
        assertFalse(graph.write().contains(TextureGraph.ALBEDO));
        graph.setAlbedo(new float[] {0.17f, 0.16f, 0.14f});
        graph.setAlbedoTolerance(0.1f);
        final String text = graph.write();
        assertTrue(text.contains("albedo: [0.170, 0.160, 0.140]"), text);
        final TextureGraph read = new TextureGraph(library);
        assertTrue(read.read(text).isEmpty());
        assertArrayEquals(new float[] {0.17f, 0.16f, 0.14f}, read.getAlbedo(), EPSILON);
        assertEquals(0.1f, read.getAlbedoTolerance(), EPSILON);
    }
}
