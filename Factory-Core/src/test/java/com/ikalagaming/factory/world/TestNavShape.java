package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.factory.sim.BlockShape;

import org.junit.jupiter.api.Test;

/** Tests for navigation's summary of block shapes. */
class TestNavShape {

    /** Stairs facing north: a slab, and the north half of the top. */
    private static final BlockShape STAIRS = BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8);

    /** Open and full cells: nothing to climb, or a whole block's climb from every side. */
    @Test
    void testOpenAndFull() {
        assertEquals(new NavShape(BlockShape.Kind.OPEN, 16, 0, 0, 0, 0, 0), NavShape.OPEN);
        assertEquals(new NavShape(BlockShape.Kind.FULL, 0, 16, 16, 16, 16, 16), NavShape.FULL);
    }

    /** A slab is half a block's climb from every side. */
    @Test
    void testSlab() {
        final NavShape slab = NavShape.of(BlockShape.of(0, 0, 0, 16, 8, 16));
        assertEquals(new NavShape(BlockShape.Kind.SHAPED, 0, 8, 8, 8, 8, 8), slab);
    }

    /** Stairs climb in half steps from the front, a whole block from the back or sides. */
    @Test
    void testStairs() {
        final NavShape north = NavShape.of(STAIRS);
        assertEquals(8, north.rise(NavShape.SOUTH));
        assertEquals(16, north.rise(NavShape.NORTH));
        assertEquals(16, north.rise(NavShape.EAST));
        assertEquals(16, north.rise(NavShape.WEST));
        // Turned to face east, the front is to the west
        final NavShape east = NavShape.of(STAIRS.turned(1));
        assertEquals(8, east.rise(NavShape.WEST));
        assertEquals(16, east.rise(NavShape.EAST));
    }

    /** A slab hanging from above starts halfway up, and is a whole block's climb. */
    @Test
    void testUpperSlab() {
        final NavShape upper = NavShape.of(BlockShape.of(0, 8, 0, 16, 16, 16));
        assertEquals(8, upper.bottom());
        assertEquals(16, upper.top());
        assertEquals(16, upper.rise(NavShape.NORTH));
    }
}
