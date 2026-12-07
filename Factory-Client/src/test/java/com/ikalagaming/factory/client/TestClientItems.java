package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.sim.Fixed;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for {@link ClientItems}. */
class TestClientItems {

    /**
     * Items are drawn two frames behind the newest update, between the positions sent, and an item
     * picked up flies for a few frames before it goes; one that just went is gone at once.
     */
    @Test
    void testDrawing() {
        final ClientItems items = new ClientItems();
        final ItemUpdates first = new ItemUpdates(10);
        first.update(5, "t:dirt", 3, 0, 0, 0);
        first.update(6, "t:stone", 1, 0, 0, 0);
        items.onUpdates(first, 10);
        final ItemUpdates second = new ItemUpdates(11);
        second.update(5, "", 3, Fixed.ONE, 0, 0);
        items.onUpdates(second, 11);

        // The lead is 0, so 12.5 draws frame 10.5
        List<ClientItems.Drawn> drawn = items.drawn(12.5);
        assertEquals(2, drawn.size());
        assertEquals(0.5, drawn.getFirst().x(), 1e-9);
        assertEquals("t:dirt", drawn.getFirst().item());
        assertEquals(3, drawn.getFirst().count());

        final ItemUpdates gone = new ItemUpdates(12);
        gone.remove(5, 42);
        gone.remove(6, ItemUpdates.NOBODY);
        items.onUpdates(gone, 12);
        drawn = items.drawn(14 + ClientItems.FLY_FRAMES / 2);
        assertEquals(1, drawn.size());
        assertEquals(42, drawn.getFirst().collector());
        assertEquals(0.5, drawn.getFirst().flying(), 1e-9);
        assertTrue(items.drawn(14 + ClientItems.FLY_FRAMES).isEmpty());
        assertEquals(0, items.size());
    }

    /** Nothing is drawn before an item appears, and the drawn time never goes back. */
    @Test
    void testAppearing() {
        final ClientItems items = new ClientItems();
        final ItemUpdates later = new ItemUpdates(20);
        later.update(1, "t:dirt", 1, 0, 0, 0);
        items.onUpdates(later, 20);
        assertTrue(items.drawn(21).isEmpty());
        assertEquals(1, items.drawn(22).size());
        assertEquals(1, items.drawn(21).size(), "Doesn't go back to before it appeared");
    }
}
