package com.ikalagaming.rpg.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

/** Tests outlines and turning. */
class ShapeTest {

    private static Shape shape(int... numbers) {
        return new Shape(
                IntStream.range(0, numbers.length / 2)
                        .mapToObj(i -> new Point(numbers[2 * i], numbers[2 * i + 1]))
                        .toList());
    }

    /** Edges and corners count as inside, whichever way around the outline goes. */
    @Test
    void outlinesContainTheirEdges() {
        // An L, with a dent at the top right
        final Shape forward = shape(0, 0, 10, 0, 10, 10, 20, 10, 20, 20, 0, 20);
        final Shape backward = new Shape(forward.corners().reversed());
        for (Shape shape : List.of(forward, backward)) {
            for (int x = -2; x <= 22; ++x) {
                for (int y = -2; y <= 22; ++y) {
                    final boolean expected =
                            x >= 0 && y >= 0 && y <= 20 && x <= (y >= 10 ? 20 : 10);
                    assertEquals(expected, shape.contains(new Point(x, y)), x + ", " + y);
                }
            }
        }
    }

    /** Slanted edges are exact, even for big maps. */
    @Test
    void slantedEdgesAreExact() {
        final int far = 100_000_000;
        final Shape shape = shape(-far, -far, far, far, -far, far);
        assertTrue(shape.contains(new Point(1, 1)));
        assertTrue(shape.contains(new Point(1, 2)));
        assertFalse(shape.contains(new Point(2, 1)));
    }

    /** Corners that don't turn aren't corners. */
    @Test
    void straightCornersAreDropped() {
        assertEquals(4, shape(0, 0, 5, 0, 10, 0, 10, 10, 0, 10, 0, 5).corners().size());
    }

    /** Outlines that cross or touch themselves aren't proper. */
    @Test
    void crossingOutlinesAreNotProper() {
        assertTrue(shape(0, 0, 10, 0, 10, 10).isProper());
        assertFalse(shape(0, 0, 10, 10, 10, 0, 0, 10).isProper());
        assertFalse(shape(0, 0, 10, 0, 20, 0).isProper());
        assertFalse(shape(0, 0, 10, 0, 10, 10, 5, 0, 0, 10).isProper());
    }

    /** Turning is clockwise from above, where y goes down. */
    @Test
    void turningIsClockwise() {
        assertEquals(new Point(0, 1000), new Point(1000, 0).turned(90_000));
        assertEquals(new Point(-1000, 0), new Point(1000, 0).turned(-180_000));
        assertEquals(new Point(707, 707), new Point(1000, 0).turned(45_000));
        assertEquals(new Point(3, 4), new Point(3, 4).turned(360_000));
    }
}
