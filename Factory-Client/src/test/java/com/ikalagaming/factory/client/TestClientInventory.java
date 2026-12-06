package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Tests for the client's copy of the inventory. */
class TestClientInventory {

    /** An item. */
    private static final String PLANKS = "test:oak_planks";

    /** Another item. */
    private static final String STONE = "test:stone";

    /** Whole updates replace, partial updates change, zero removes. */
    @Test
    void testUpdates() {
        final ClientInventory inventory = new ClientInventory();
        inventory.apply(InventoryUpdate.of(true, Map.of(PLANKS, 5L, STONE, 2L), List.of()));
        assertEquals(5, inventory.count(PLANKS));
        inventory.apply(InventoryUpdate.of(false, Map.of(STONE, 0L), List.of()));
        assertEquals(Map.of(PLANKS, 5L), inventory.entries());
        inventory.apply(InventoryUpdate.of(true, Map.of(STONE, 1L), List.of()));
        assertEquals(Map.of(STONE, 1L), inventory.entries());
    }

    /** Hotbars come with updates and slots can be set ahead of the server. */
    @Test
    void testHotbars() {
        final ClientInventory inventory = new ClientInventory();
        final List<String> bars =
                new ArrayList<>(Collections.nCopies(Hotbars.TOTAL, Hotbars.EMPTY));
        bars.set(Hotbars.SLOTS + 2, PLANKS);
        inventory.apply(InventoryUpdate.of(true, Map.of(), bars));
        assertEquals(Hotbars.EMPTY, inventory.selectedItem());
        inventory.showBar(1);
        inventory.select(2);
        assertEquals(PLANKS, inventory.selectedItem());

        final long before = inventory.getVersion();
        inventory.setHotbarItem(Hotbars.SLOTS + 2, STONE);
        assertEquals(STONE, inventory.selectedItem());
        assertNotEquals(before, inventory.getVersion());

        inventory.apply(InventoryUpdate.of(false, Map.of(), List.of()));
        assertEquals(STONE, inventory.selectedItem());
    }

    /** Bars and slots wrap around. */
    @Test
    void testWrap() {
        final ClientInventory inventory = new ClientInventory();
        inventory.showBar(-1);
        inventory.select(Hotbars.SLOTS + 3);
        assertEquals(Hotbars.BARS - 1, inventory.getShownBar());
        assertEquals(3, inventory.getSelectedSlot());
    }
}
