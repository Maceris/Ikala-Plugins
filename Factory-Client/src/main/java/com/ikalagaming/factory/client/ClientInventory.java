package com.ikalagaming.factory.client;

import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.inventory.MergedInventory;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;

/**
 * The client's copy of the player's inventory and hotbars, as the server last sent them, and which
 * hotbar is shown and which slot of it is selected, which only the client knows. Main thread only.
 */
public final class ClientInventory {

    /** The counts, as the server sent them. */
    private final MergedInventory counts = new MergedInventory();

    /** The hotbars, as the server sent them. */
    private final Hotbars hotbars = new Hotbars();

    /** How many items the recently acquired list keeps. */
    public static final int RECENT = 10;

    /** Items whose count went up lately, newest first. */
    private final List<String> recent = new ArrayList<>();

    /**
     * Which hotbar is shown, from 0.
     *
     * @return The hotbar.
     */
    @Getter private int shownBar;

    /**
     * Which slot of the shown hotbar is selected, from 0.
     *
     * @return The slot.
     */
    @Getter private int selectedSlot;

    /**
     * Goes up by one on every change, so views know when to rebuild.
     *
     * @return The version.
     */
    @Getter private long version;

    /**
     * Apply an update from the server.
     *
     * @param update The update.
     */
    public void apply(@NonNull InventoryUpdate update) {
        if (update.isWhole()) {
            counts.clear();
        }
        final List<String> items = update.getItems();
        final List<Long> amounts = update.getCounts();
        if (items != null && amounts != null) {
            for (int i = 0; i < Math.min(items.size(), amounts.size()); ++i) {
                final Long count = amounts.get(i);
                if (items.get(i) != null && count != null && count >= 0) {
                    final String item = items.get(i);
                    // A whole update is a join or a resync, not a pickup
                    if (!update.isWhole() && count > counts.count(item)) {
                        acquired(item);
                    }
                    counts.set(item, count);
                }
            }
        }
        if (update.getHotbars() != null && !update.getHotbars().isEmpty()) {
            hotbars.setAll(update.getHotbars());
        }
        counts.takeChanged();
        ++version;
    }

    /**
     * Note an item whose count went up.
     *
     * @param item The item.
     */
    private void acquired(@NonNull String item) {
        recent.remove(item);
        recent.addFirst(item);
        if (recent.size() > RECENT) {
            recent.removeLast();
        }
    }

    /**
     * The items whose count went up lately, newest first, up to {@link #RECENT}.
     *
     * @return A copy.
     */
    public List<String> recent() {
        return List.copyOf(recent);
    }

    /**
     * How many of an item the player holds.
     *
     * @param item The item's full name.
     * @return The count.
     */
    public long count(@NonNull String item) {
        return counts.count(item);
    }

    /**
     * Every item held and its count, sorted by name.
     *
     * @return A copy.
     */
    public SortedMap<String, Long> entries() {
        return counts.entries();
    }

    /**
     * The item a hotbar slot refers to.
     *
     * @param slot The slot, numbered across every hotbar.
     * @return The item's full name, or {@link Hotbars#EMPTY}.
     */
    public String hotbarItem(int slot) {
        return hotbars.get(slot);
    }

    /**
     * The item a slot of the shown hotbar refers to.
     *
     * @param index The slot within the shown hotbar, from 0.
     * @return The item's full name, or {@link Hotbars#EMPTY}.
     */
    public String shownItem(int index) {
        return hotbars.get(shownBar * Hotbars.SLOTS + index);
    }

    /**
     * The item the selected slot refers to.
     *
     * @return The item's full name, or {@link Hotbars#EMPTY}.
     */
    public String selectedItem() {
        return shownItem(selectedSlot);
    }

    /**
     * Point a hotbar slot at an item here, ahead of the server's answer, so the hotbar doesn't wait
     * for it. The server's next update for the hotbars replaces it.
     *
     * @param slot The slot, numbered across every hotbar.
     * @param item The item, or {@link Hotbars#EMPTY}.
     */
    public void setHotbarItem(int slot, @NonNull String item) {
        if (Hotbars.isSlot(slot) && hotbars.set(slot, item)) {
            ++version;
        }
    }

    /**
     * Show a hotbar.
     *
     * @param bar The hotbar, from 0; wraps around.
     */
    public void showBar(int bar) {
        final int wrapped = Math.floorMod(bar, Hotbars.BARS);
        if (wrapped != shownBar) {
            shownBar = wrapped;
            ++version;
        }
    }

    /**
     * Select a slot of the shown hotbar.
     *
     * @param slot The slot, from 0; wraps around.
     */
    public void select(int slot) {
        final int wrapped = Math.floorMod(slot, Hotbars.SLOTS);
        if (wrapped != selectedSlot) {
            selectedSlot = wrapped;
            ++version;
        }
    }
}
