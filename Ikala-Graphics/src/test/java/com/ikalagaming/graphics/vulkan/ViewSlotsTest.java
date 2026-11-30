package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Views keep their slots for per-view state, like sky lighting, while drawn now and then. */
class ViewSlotsTest {
    @Test
    void viewsDrawnInTurnKeepTheirSlots() {
        final ViewSlots<Integer> slots = new ViewSlots<Integer>(4);
        final int world = slots.select(0);
        assertTrue(slots.taken(), "The first time, it has none");
        final int preview = slots.select(3);
        assertTrue(slots.taken());
        assertNotEquals(world, preview);
        // Switching back and forth makes nothing again
        for (int i = 0; i < 10; ++i) {
            assertEquals(world, slots.select(0));
            assertFalse(slots.taken());
            assertEquals(preview, slots.select(3));
            assertFalse(slots.taken());
        }
    }

    @Test
    void aFifthViewTakesTheSlotUsedLongestAgo() {
        final ViewSlots<Integer> slots = new ViewSlots<Integer>(4);
        final int first = slots.select(10);
        slots.select(11);
        slots.select(12);
        slots.select(13);
        // 10 is used again, so 11 is now the oldest
        slots.select(10);
        final int eleven = slots.select(11);
        slots.select(12);
        slots.select(13);
        slots.select(10);
        final int fifth = slots.select(14);
        assertTrue(slots.taken());
        assertEquals(eleven, fifth, "Took 11's slot");
        assertEquals(first, slots.select(10));
        assertFalse(slots.taken(), "10 kept its own");
        slots.select(11);
        assertTrue(slots.taken(), "11 has to make its state again");
    }
}
