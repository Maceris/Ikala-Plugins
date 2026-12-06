package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.inventory.Hotbars;

import lombok.NonNull;

/**
 * What clicks on the inventory screen do, and the items on the cursor. Kept apart from drawing so
 * the rules can be tested without graphics. Main thread only.
 */
final class InventoryClicks {

    /** How many a right-click takes from the creative menu. */
    static final long CREATIVE_STACK = 64;

    /** Where items on the cursor came from. */
    enum Source {
        /** The player's inventory, so they are still in it. */
        INVENTORY,
        /** The creative menu, so they aren't anywhere yet. */
        CREATIVE
    }

    /**
     * Items on the cursor.
     *
     * @param item The item.
     * @param count How many.
     * @param source Where they came from.
     */
    record Held(@NonNull String item, long count, @NonNull Source source) {}

    /** The player the clicks act for. */
    private final InventoryScreen.Player player;

    /** The items on the cursor, or null. */
    private Held held;

    /**
     * Clicks for a player.
     *
     * @param player The player.
     */
    InventoryClicks(@NonNull InventoryScreen.Player player) {
        this.player = player;
    }

    /**
     * The items on the cursor.
     *
     * @return The items, or null.
     */
    Held held() {
        return held;
    }

    /** Let go of whatever is on the cursor; inventory items never left, creative ones vanish. */
    void drop() {
        held = null;
    }

    /** Let go of items taken from the creative menu, as when creative mode ends. */
    void dropCreative() {
        if (held != null && held.source() == Source.CREATIVE) {
            held = null;
        }
    }

    /**
     * Click on the inventory's grid.
     *
     * @param item The item clicked, or null for the space around them.
     * @param right Whether it was a right-click.
     */
    void inventory(String item, boolean right) {
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        if (held != null) {
            if (held.source() == Source.CREATIVE) {
                player.creativeItems(held.item(), held.count());
            }
            // Items from the inventory never left it
            held = null;
            return;
        }
        if (item == null) {
            return;
        }
        final long count = inventory.count(item);
        final long taking = right ? Math.max(1, count / 2) : count;
        if (count > 0) {
            held = new Held(item, taking, Source.INVENTORY);
        }
    }

    /**
     * Click on the creative menu's grid.
     *
     * @param item The item clicked, or null for the space around them.
     * @param right Whether it was a right-click.
     */
    void creative(String item, boolean right) {
        if (!player.creative()) {
            return;
        }
        if (held != null && held.source() == Source.INVENTORY) {
            player.creativeItems(held.item(), -held.count());
            held = null;
            return;
        }
        if (item == null) {
            held = null;
            return;
        }
        final long more = right ? CREATIVE_STACK : 1;
        if (held != null && held.item().equals(item)) {
            held = new Held(item, held.count() + more, Source.CREATIVE);
        } else {
            held = new Held(item, more, Source.CREATIVE);
        }
    }

    /**
     * Take an exact amount onto the cursor, from the item menu, replacing whatever was there.
     *
     * @param item The item.
     * @param amount How many; from the inventory, at most what the player holds.
     * @param creative Whether it comes from the creative menu, which needs creative mode.
     */
    void take(@NonNull String item, long amount, boolean creative) {
        if (amount <= 0) {
            return;
        }
        if (creative) {
            if (player.creative()) {
                held = new Held(item, amount, Source.CREATIVE);
            }
            return;
        }
        final ClientInventory inventory = player.inventory();
        if (inventory == null) {
            return;
        }
        final long taking = Math.min(amount, inventory.count(item));
        if (taking > 0) {
            held = new Held(item, taking, Source.INVENTORY);
        }
    }

    /**
     * Click on a hotbar slot.
     *
     * @param slot The slot, numbered across every hotbar.
     * @param right Whether it was a right-click, which empties the slot.
     */
    void hotbar(int slot, boolean right) {
        if (right) {
            player.setHotbarSlot(slot, Hotbars.EMPTY);
            return;
        }
        if (held != null) {
            // A slot holds no items: inventory items stay where they are, creative ones go nowhere
            player.setHotbarSlot(slot, held.item());
            held = null;
        }
    }
}
