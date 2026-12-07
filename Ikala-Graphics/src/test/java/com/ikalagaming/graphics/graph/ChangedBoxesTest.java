package com.ikalagaming.graphics.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Tests for {@link ChangedBoxes}. */
class ChangedBoxesTest {

    /** A box is kept for as many frames as asked, counting the one it changed in. */
    @Test
    void keptForItsFrames() {
        final ChangedBoxes changes = new ChangedBoxes(4, 2);
        changes.add(new double[] {0, 0, 0}, new double[] {1, 2, 3});
        assertEquals(1, changes.count());
        assertEquals(3, changes.get(0, 5));
        changes.age();
        assertEquals(1, changes.count());
        changes.age();
        assertEquals(0, changes.count());
    }

    /** Dropping old boxes keeps the newer ones in place. */
    @Test
    void olderDropFirst() {
        final ChangedBoxes changes = new ChangedBoxes(4, 2);
        changes.add(new double[] {0, 0, 0}, new double[] {1, 1, 1});
        changes.age();
        changes.add(new double[] {5, 5, 5}, new double[] {6, 6, 6});
        changes.age();
        assertEquals(1, changes.count());
        assertEquals(5, changes.get(0, 0));
        assertEquals(6, changes.get(0, 3));
    }

    /** Past its room, a new box joins the kept box it grows least, and that box stays longer. */
    @Test
    void fullJoinsTheNearest() {
        final ChangedBoxes changes = new ChangedBoxes(2, 2);
        changes.add(new double[] {0, 0, 0}, new double[] {1, 1, 1});
        changes.add(new double[] {10, 0, 0}, new double[] {11, 1, 1});
        changes.age();
        changes.add(new double[] {12, 0, 0}, new double[] {13, 1, 1});
        assertEquals(2, changes.count());
        assertEquals(10, changes.get(1, 0));
        assertEquals(13, changes.get(1, 3));
        changes.age();
        assertEquals(1, changes.count());
        assertEquals(10, changes.get(0, 0));
    }

    /** Asking past the kept boxes fails. */
    @Test
    void outOfRange() {
        final ChangedBoxes changes = new ChangedBoxes(2, 1);
        assertThrows(IndexOutOfBoundsException.class, () -> changes.get(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ChangedBoxes(0, 1));
    }
}
