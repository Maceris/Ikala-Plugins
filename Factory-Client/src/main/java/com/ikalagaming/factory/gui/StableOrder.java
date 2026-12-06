package com.ikalagaming.factory.gui;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps a grid from jumping while the player looks at it: the order is worked out again only when
 * asked (on opening, on a change of search, sort, grouping or sidebar, and when the mouse leaves
 * the grid). Items that arrive in between go after the rest, under {@link #ARRIVED}, and are
 * highlighted for a while; items that run out stay where they are. See the Inventories design doc,
 * "Sorting".
 */
public final class StableOrder {

    /** The header over items that arrived since the last arranging. */
    public static final String ARRIVED = "New";

    /** How long an arrival is highlighted, in milliseconds. */
    public static final long HIGHLIGHT_MILLIS = 2000;

    /** The groups as last arranged. */
    private List<InventorySort.Group> arranged = List.of();

    /** Every item in {@link #arranged}. */
    private final Set<String> placed = new HashSet<>();

    /** Items that arrived since, in the order they came. */
    private final List<String> arrived = new ArrayList<>();

    /** When each arrival came, in milliseconds. */
    private final Map<String, Long> arrivedAt = new HashMap<>();

    /** The groups to show, made again when the arrivals change. */
    private List<InventorySort.Group> shown = List.of();

    /**
     * Take a fresh order, dropping the arrivals and anything no longer held.
     *
     * @param groups The groups, newly arranged.
     */
    public void arrange(@NonNull List<InventorySort.Group> groups) {
        arranged = List.copyOf(groups);
        placed.clear();
        for (InventorySort.Group group : arranged) {
            placed.addAll(group.items());
        }
        arrived.clear();
        arrivedAt.clear();
        shown = arranged;
    }

    /**
     * Note what is held now: items not yet shown arrive.
     *
     * @param matching Every item that should be in the grid now.
     * @param now The time, in milliseconds.
     */
    public void update(@NonNull List<String> matching, long now) {
        boolean changed = false;
        for (String key : matching) {
            if (!placed.contains(key) && !arrivedAt.containsKey(key)) {
                arrived.add(key);
                arrivedAt.put(key, now);
                changed = true;
            }
        }
        if (changed) {
            final List<InventorySort.Group> groups = new ArrayList<>(arranged);
            groups.add(new InventorySort.Group(ARRIVED, List.copyOf(arrived)));
            shown = List.copyOf(groups);
        }
    }

    /**
     * The groups to draw.
     *
     * @return The arranged groups, then the arrivals.
     */
    public List<InventorySort.Group> groups() {
        return shown;
    }

    /**
     * Whether an item arrived lately enough to be highlighted.
     *
     * @param key The item.
     * @param now The time, in milliseconds.
     * @return True for a while after it arrived.
     */
    public boolean highlighted(@NonNull String key, long now) {
        final Long at = arrivedAt.get(key);
        return at != null && now - at < HIGHLIGHT_MILLIS;
    }
}
