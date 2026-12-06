package com.ikalagaming.factory.inventory;

import lombok.NonNull;

import java.util.*;

/**
 * A merged inventory: one count per item, with no slots and no size limit, as the player's
 * inventory and storage blocks are. See the Inventories design doc, "Merged Inventories".
 *
 * <p>Items are their full names, like {@code lotomation:stone}. An item no loaded plugin defines is
 * kept as it is, so nothing is lost while its plugin is missing. Counts are capped at {@link
 * #MAX_COUNT}: adding past it adds only what fits.
 *
 * <p>The inventory remembers which items changed since {@link #takeChanged()} was last called, so
 * an owner can send only those. Not thread safe: its owner's thread only.
 */
public final class MergedInventory {

    /** The most of one item an inventory holds, 2^61. */
    public static final long MAX_COUNT = 1L << 61;

    /** The count of each item held, never zero. */
    private final Map<String, Long> counts = new HashMap<>();

    /** Items whose count changed since the last {@link #takeChanged()}. */
    private final Set<String> changed = new HashSet<>();

    /**
     * How many of an item are held.
     *
     * @param item The item's full name.
     * @return The count, 0 if none.
     */
    public long count(@NonNull String item) {
        return counts.getOrDefault(item, 0L);
    }

    /**
     * Add some of an item, as much as fits under {@link #MAX_COUNT}.
     *
     * @param item The item's full name.
     * @param amount How many to add.
     * @return How many were added, from 0 to the amount.
     * @throws IllegalArgumentException If the amount is negative.
     */
    public long add(@NonNull String item, long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Can't add a negative amount: " + amount);
        }
        final long had = count(item);
        final long added = Math.min(amount, MAX_COUNT - had);
        if (added > 0) {
            counts.put(item, had + added);
            changed.add(item);
        }
        return added;
    }

    /**
     * Take some of an item, as much as is held.
     *
     * @param item The item's full name.
     * @param amount How many to take.
     * @return How many were taken, from 0 to the amount.
     * @throws IllegalArgumentException If the amount is negative.
     */
    public long take(@NonNull String item, long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Can't take a negative amount: " + amount);
        }
        final long had = count(item);
        final long taken = Math.min(amount, had);
        if (taken > 0) {
            set(item, had - taken);
        }
        return taken;
    }

    /**
     * Set how many of an item are held, as when loading or mirroring another inventory.
     *
     * @param item The item's full name.
     * @param count The count, 0 to remove the item; more than {@link #MAX_COUNT} is capped.
     * @throws IllegalArgumentException If the count is negative.
     */
    public void set(@NonNull String item, long count) {
        if (count < 0) {
            throw new IllegalArgumentException("A count can't be negative: " + count);
        }
        final long capped = Math.min(count, MAX_COUNT);
        final Long before = capped == 0 ? counts.remove(item) : counts.put(item, capped);
        if (before == null ? capped != 0 : before != capped) {
            changed.add(item);
        }
    }

    /** Remove every item. */
    public void clear() {
        changed.addAll(counts.keySet());
        counts.clear();
    }

    /**
     * How many different items are held.
     *
     * @return The number of items.
     */
    public int size() {
        return counts.size();
    }

    /**
     * Every item held and its count, sorted by name so the same inventory always lists the same.
     *
     * @return A copy.
     */
    public SortedMap<String, Long> entries() {
        return new TreeMap<>(counts);
    }

    /**
     * The items whose counts changed since the last call, and forget them.
     *
     * @return The items, sorted by name.
     */
    public SortedSet<String> takeChanged() {
        final SortedSet<String> items = new TreeSet<>(changed);
        changed.clear();
        return items;
    }
}
