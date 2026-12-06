package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.gui.InventorySort.Group;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for keeping the inventory grid from jumping. */
class TestStableOrder {

    /** Arrivals go after the rest and are highlighted; items that run out stay put. */
    @Test
    void testArrivals() {
        final StableOrder order = new StableOrder();
        order.arrange(List.of(new Group("", List.of("a", "c"))));
        order.update(List.of("c", "b"), 1000);
        assertEquals(
                List.of(
                        new Group("", List.of("a", "c")),
                        new Group(StableOrder.ARRIVED, List.of("b"))),
                order.groups());
        assertTrue(order.highlighted("b", 1000 + StableOrder.HIGHLIGHT_MILLIS - 1));
        assertFalse(order.highlighted("b", 1000 + StableOrder.HIGHLIGHT_MILLIS));
        assertFalse(order.highlighted("a", 1000));
        // Arriving twice adds it once
        order.update(List.of("b"), 2000);
        assertEquals(List.of("b"), order.groups().get(1).items());

        order.arrange(List.of(new Group("", List.of("b", "c"))));
        assertEquals(List.of(new Group("", List.of("b", "c"))), order.groups());
        assertFalse(order.highlighted("b", 1000));
    }
}
