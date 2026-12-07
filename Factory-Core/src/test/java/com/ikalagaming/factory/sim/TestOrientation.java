package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

/** Tests for the 24 turns of a cube. */
class TestOrientation {

    /** There are 24, each a proper turn: no mirror images. */
    @Test
    void testAll() {
        assertEquals(24, Orientation.ALL.size());
        assertSame(Orientation.IDENTITY, Orientation.byIndex(0));
        for (Orientation each : Orientation.ALL) {
            assertEquals(each, Orientation.byIndex(each.index()));
            assertEquals(1, determinant(each), each.toString());
        }
        // Each sends north and up to a different pair of faces
        final Set<Integer> pairs = new HashSet<>();
        for (Orientation each : Orientation.ALL) {
            pairs.add(each.face(Aim.NORTH) * 6 + each.face(Aim.UP));
        }
        assertEquals(24, pairs.size());
    }

    /**
     * The determinant of a turn's matrix.
     *
     * @param turn The turn.
     * @return 1 for a turn, -1 for a mirror image.
     */
    private static int determinant(Orientation turn) {
        return turn.get(0, 0) * (turn.get(1, 1) * turn.get(2, 2) - turn.get(1, 2) * turn.get(2, 1))
                - turn.get(0, 1)
                        * (turn.get(1, 0) * turn.get(2, 2) - turn.get(1, 2) * turn.get(2, 0))
                + turn.get(0, 2)
                        * (turn.get(1, 0) * turn.get(2, 1) - turn.get(1, 1) * turn.get(2, 0));
    }

    /** Quarter turns about up go clockwise seen from above: north to east to south to west. */
    @Test
    void testAboutUp() {
        assertEquals(Aim.NORTH, Orientation.aboutUp(0).face(Aim.NORTH));
        assertEquals(Aim.EAST, Orientation.aboutUp(1).face(Aim.NORTH));
        assertEquals(Aim.SOUTH, Orientation.aboutUp(2).face(Aim.NORTH));
        assertEquals(Aim.WEST, Orientation.aboutUp(3).face(Aim.NORTH));
        assertEquals(Orientation.aboutUp(3), Orientation.aboutUp(-1));
        assertEquals(Aim.UP, Orientation.aboutUp(1).face(Aim.UP));
        assertEquals(Orientation.aboutUp(2), Orientation.aboutUp(1).then(Orientation.aboutUp(1)));
    }

    /** Pointing north at each face; the sides keep up up. */
    @Test
    void testNorthTo() {
        for (int face = 0; face < 6; ++face) {
            assertEquals(face, Orientation.northTo(face).face(Aim.NORTH));
        }
        assertEquals(Aim.UP, Orientation.northTo(Aim.WEST).face(Aim.UP));
        assertEquals(Aim.SOUTH, Orientation.northTo(Aim.UP).face(Aim.UP));
        assertEquals(Aim.NORTH, Orientation.northTo(Aim.DOWN).face(Aim.UP));
    }

    /** Laying up along an axis. */
    @Test
    void testUpAlong() {
        assertEquals(Aim.EAST, Orientation.upAlong(0).face(Aim.UP));
        assertEquals(Aim.UP, Orientation.upAlong(1).face(Aim.UP));
        assertEquals(Aim.SOUTH, Orientation.upAlong(2).face(Aim.UP));
    }

    /** Upside down keeps front and back, and swaps up with down and east with west. */
    @Test
    void testUpsideDown() {
        final Orientation over = Orientation.upsideDown();
        assertEquals(Aim.NORTH, over.face(Aim.NORTH));
        assertEquals(Aim.DOWN, over.face(Aim.UP));
        assertEquals(Aim.WEST, over.face(Aim.EAST));
        assertEquals(Orientation.IDENTITY, over.then(over));
        assertNotEquals(Orientation.IDENTITY, over);
    }

    /** One turn then another is the same as both in order. */
    @Test
    void testThen() {
        final Orientation a = Orientation.aboutUp(1);
        final Orientation b = Orientation.northTo(Aim.UP);
        final Orientation both = a.then(b);
        for (int face = 0; face < 6; ++face) {
            assertEquals(b.face(a.face(face)), both.face(face));
        }
    }
}
