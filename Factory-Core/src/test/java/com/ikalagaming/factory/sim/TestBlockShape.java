package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Tests for block shapes: checking boxes, kinds and turning. */
class TestBlockShape {

    /** The bottom half of a block. */
    static final BlockShape SLAB = BlockShape.of(0, 0, 0, 16, 8, 16);

    /** Stairs facing north: a slab, and the north half of the top. */
    static final BlockShape STAIRS = BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8);

    /** No boxes is empty, a whole-cell box is full, and anything else is shaped. */
    @Test
    void testKinds() {
        assertSame(BlockShape.EMPTY, BlockShape.of());
        assertSame(BlockShape.FULL, BlockShape.of(0, 0, 0, 16, 16, 16));
        assertEquals(BlockShape.Kind.OPEN, BlockShape.EMPTY.kind());
        assertEquals(BlockShape.Kind.FULL, BlockShape.FULL.kind());
        assertEquals(BlockShape.Kind.SHAPED, SLAB.kind());
        assertEquals(2, STAIRS.boxCount());
        assertEquals(8, STAIRS.get(1, BlockShape.MIN_Y));
    }

    /** Boxes must be whole boxes, inside the cell, each high corner past its low one. */
    @Test
    void testBadBoxes() {
        assertThrows(IllegalArgumentException.class, () -> BlockShape.of(0, 0, 0, 16, 8));
        assertThrows(IllegalArgumentException.class, () -> BlockShape.of(0, 0, 0, 17, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> BlockShape.of(-1, 0, 0, 16, 8, 16));
        assertThrows(IllegalArgumentException.class, () -> BlockShape.of(0, 8, 0, 16, 8, 16));
    }

    /** A quarter turn takes north to east; four turns, or full and empty shapes, change nothing. */
    @Test
    void testTurned() {
        final BlockShape east = STAIRS.turned(1);
        // The tall half moves from the north (low z) to the east (high x)
        assertEquals(BlockShape.of(0, 0, 0, 16, 8, 16, 8, 8, 0, 16, 16, 16), east);
        assertEquals(BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 8, 16, 16, 16), STAIRS.turned(2));
        assertEquals(BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 8, 16, 16), STAIRS.turned(3));
        assertEquals(STAIRS, STAIRS.turned(4));
        assertEquals(STAIRS.turned(3), STAIRS.turned(-1));
        assertSame(BlockShape.FULL, BlockShape.FULL.turned(1));
        assertSame(BlockShape.EMPTY, BlockShape.EMPTY.turned(3));
    }
}
