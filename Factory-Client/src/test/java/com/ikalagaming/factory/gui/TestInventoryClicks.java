package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.gui.InventoryClicks.Held;
import com.ikalagaming.factory.gui.InventoryClicks.Source;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;

import lombok.NonNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Tests for what clicks on the inventory screen do. */
class TestInventoryClicks {

    /** An item. */
    private static final String PLANKS = "test:oak_planks";

    /** A player that records what it was asked to send. */
    private static final class FakePlayer implements InventoryScreen.Player {
        /** The inventory. */
        final ClientInventory inventory = new ClientInventory();

        /** Whether in creative. */
        boolean creative = true;

        /** What was sent, in order. */
        final List<String> sent = new ArrayList<>();

        @Override
        public ClientInventory inventory() {
            return inventory;
        }

        @Override
        public boolean creative() {
            return creative;
        }

        @Override
        public void setHotbarSlot(int slot, @NonNull String item) {
            sent.add("slot " + slot + " " + item);
        }

        @Override
        public void creativeItems(@NonNull String item, long count) {
            sent.add("creative " + item + " " + count);
        }
    }

    /**
     * A player holding some planks.
     *
     * @param count How many planks.
     * @return The player.
     */
    private static FakePlayer holding(long count) {
        final FakePlayer player = new FakePlayer();
        player.inventory.apply(InventoryUpdate.of(true, Map.of(PLANKS, count), List.of()));
        return player;
    }

    /** Inventory items are taken whole or half, and putting them back sends nothing. */
    @Test
    void testInventory() {
        final FakePlayer player = holding(7);
        final InventoryClicks clicks = new InventoryClicks(player);
        clicks.inventory(PLANKS, true);
        assertEquals(new Held(PLANKS, 3, Source.INVENTORY), clicks.held());
        clicks.inventory(null, false);
        assertNull(clicks.held());
        clicks.inventory(PLANKS, false);
        assertEquals(new Held(PLANKS, 7, Source.INVENTORY), clicks.held());
        clicks.inventory("test:missing", false);
        assertNull(clicks.held());
        assertEquals(List.of(), player.sent);
    }

    /** Creative items stack up on the cursor and go into the inventory when put there. */
    @Test
    void testCreativeIntoInventory() {
        final FakePlayer player = holding(1);
        final InventoryClicks clicks = new InventoryClicks(player);
        clicks.creative(PLANKS, false);
        clicks.creative(PLANKS, true);
        assertEquals(
                new Held(PLANKS, 1 + InventoryClicks.CREATIVE_STACK, Source.CREATIVE),
                clicks.held());
        clicks.inventory(null, false);
        assertEquals(List.of("creative " + PLANKS + " 65"), player.sent);
        assertNull(clicks.held());
    }

    /** Inventory items put onto the creative grid are destroyed; outside creative, nothing. */
    @Test
    void testDestroy() {
        final FakePlayer player = holding(4);
        final InventoryClicks clicks = new InventoryClicks(player);
        player.creative = false;
        clicks.inventory(PLANKS, false);
        clicks.creative(null, false);
        assertEquals(List.of(), player.sent);
        player.creative = true;
        clicks.creative(null, false);
        assertEquals(List.of("creative " + PLANKS + " -4"), player.sent);
    }

    /** Hotbar slots take the held item without its count; right-click empties them. */
    @Test
    void testHotbar() {
        final FakePlayer player = holding(2);
        final InventoryClicks clicks = new InventoryClicks(player);
        clicks.hotbar(3, false);
        clicks.inventory(PLANKS, false);
        clicks.hotbar(3, false);
        clicks.hotbar(4, true);
        assertNull(clicks.held());
        assertEquals(List.of("slot 3 " + PLANKS, "slot 4 " + Hotbars.EMPTY), player.sent);
    }

    /** Exact amounts: capped at what is held, creative only in creative mode. */
    @Test
    void testTake() {
        final FakePlayer player = holding(10);
        final InventoryClicks clicks = new InventoryClicks(player);
        clicks.take(PLANKS, 25, false);
        assertEquals(new Held(PLANKS, 10, Source.INVENTORY), clicks.held());
        clicks.take(PLANKS, 1000, true);
        assertEquals(new Held(PLANKS, 1000, Source.CREATIVE), clicks.held());
        clicks.drop();
        player.creative = false;
        clicks.take(PLANKS, 5, true);
        assertNull(clicks.held());
        clicks.take("test:missing", 5, false);
        assertNull(clicks.held());
    }

    /** Ending creative drops creative items but keeps inventory ones. */
    @Test
    void testDropCreative() {
        final FakePlayer player = holding(2);
        final InventoryClicks clicks = new InventoryClicks(player);
        clicks.inventory(PLANKS, false);
        clicks.dropCreative();
        assertEquals(PLANKS, clicks.held().item());
        clicks.drop();
        clicks.creative(PLANKS, false);
        clicks.dropCreative();
        assertNull(clicks.held());
    }
}
