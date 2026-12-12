package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /** Any of the 24 turns keeps boxes on the grid, about the cell's middle. */
    @Test
    void testTurnedAnyWay() {
        // A slab laid against the north face, turned to point north at up, lies on the bottom
        final BlockShape north = BlockShape.of(0, 0, 0, 16, 16, 2);
        assertEquals(
                BlockShape.of(0, 14, 0, 16, 16, 16), north.turned(Orientation.northTo(Aim.UP)));
        assertEquals(
                BlockShape.of(0, 0, 0, 16, 2, 16), north.turned(Orientation.northTo(Aim.DOWN)));
        assertEquals(north.turned(1), north.turned(Orientation.aboutUp(1)));
        // Upside down, a bottom slab is a top one
        assertEquals(BlockShape.of(0, 8, 0, 16, 16, 16), SLAB.turned(Orientation.upsideDown()));
        for (Orientation each : Orientation.ALL) {
            final BlockShape turned = STAIRS.turned(each);
            assertEquals(2, turned.boxCount());
            for (int box = 0; box < turned.boxCount(); ++box) {
                for (int part = 0; part < BlockShape.BOX_SIZE; ++part) {
                    final int value = turned.get(box, part);
                    assertTrue(value >= 0 && value <= BlockShape.CELL, each.toString());
                }
            }
        }
    }

    /** Solid faces are those the boxes cover entirely, together or alone. */
    @Test
    void testSolidFaces() {
        assertEquals(0b111111, BlockShape.FULL.solidFaces());
        assertEquals(0, BlockShape.EMPTY.solidFaces());
        assertEquals(1 << Aim.DOWN, SLAB.solidFaces());
        // Stairs: the bottom and the back, the north face, which the two boxes cover together
        assertEquals((1 << Aim.DOWN) | (1 << Aim.NORTH), STAIRS.solidFaces());
        assertEquals((1 << Aim.DOWN) | (1 << Aim.EAST), STAIRS.turned(1).solidFaces());
        // Two halves side by side cover the top together
        final BlockShape halves = BlockShape.of(0, 0, 0, 8, 16, 16, 8, 8, 0, 16, 16, 16);
        assertEquals((1 << Aim.UP) | (1 << Aim.WEST), halves.solidFaces());
        // A ladder's board covers only the face it lies on
        assertEquals(1 << Aim.NORTH, BlockShape.of(0, 0, 0, 16, 16, 1).solidFaces());
    }
}
