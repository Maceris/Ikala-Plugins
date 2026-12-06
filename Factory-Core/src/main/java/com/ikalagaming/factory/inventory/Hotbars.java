package com.ikalagaming.factory.inventory;

import lombok.NonNull;

import java.util.Arrays;
import java.util.List;

/**
 * A player's hotbars: {@value #BARS} bars of {@value #SLOTS} slots. A slot refers to an item by
 * name and holds none: it shows the player's count of that item and uses it from their inventory,
 * and keeps its item when the count runs out. See the Inventories design doc, "Hotbars".
 *
 * <p>Slots are numbered from 0 across every bar, bar by bar, so slot {@code bar * SLOTS + i} is the
 * {@code i}th of bar {@code bar}. Not thread safe.
 */
public final class Hotbars {

    /** How many hotbars a player has. */
    public static final int BARS = 10;

    /** How many slots a hotbar has. */
    public static final int SLOTS = 10;

    /** How many slots there are in all. */
    public static final int TOTAL = BARS * SLOTS;

    /** What an empty slot holds. */
    public static final String EMPTY = "";

    /** Each slot's item, or {@link #EMPTY}. */
    private final String[] items = new String[TOTAL];

    /** Hotbars with every slot empty. */
    public Hotbars() {
        Arrays.fill(items, EMPTY);
    }

    /**
     * The item a slot refers to.
     *
     * @param slot The slot, 0 to {@link #TOTAL} - 1.
     * @return The item's full name, or {@link #EMPTY}.
     * @throws IndexOutOfBoundsException If there is no such slot.
     */
    public String get(int slot) {
        return items[slot];
    }

    /**
     * Point a slot at an item, or empty it.
     *
     * @param slot The slot, 0 to {@link #TOTAL} - 1.
     * @param item The item's full name, or {@link #EMPTY}.
     * @return True if the slot changed.
     * @throws IndexOutOfBoundsException If there is no such slot.
     */
    public boolean set(int slot, @NonNull String item) {
        if (items[slot].equals(item)) {
            return false;
        }
        items[slot] = item;
        return true;
    }

    /**
     * Whether a slot number is one of the slots.
     *
     * @param slot The slot.
     * @return True if 0 to {@link #TOTAL} - 1.
     */
    public static boolean isSlot(int slot) {
        return slot >= 0 && slot < TOTAL;
    }

    /**
     * Every slot's item, in slot order.
     *
     * @return The items, {@link #EMPTY} for empty slots; an unchangeable copy.
     */
    public List<String> all() {
        return List.of(items);
    }

    /**
     * Set every slot at once, as when loading or mirroring.
     *
     * @param all The items in slot order; missing slots are emptied, extra ones ignored, and null
     *     entries are empty.
     */
    public void setAll(@NonNull List<String> all) {
        for (int slot = 0; slot < TOTAL; ++slot) {
            final String item = slot < all.size() ? all.get(slot) : null;
            items[slot] = item == null ? EMPTY : item;
        }
    }
}
