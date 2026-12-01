package com.ikalagaming.factory.sim;

import com.ikalagaming.ecs.ComponentType;

import lombok.NonNull;

import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How a character looks, as the game keeps it: the design it is built from and what it has
 * equipped. Only names are kept, never meshes, so the server can hold, save and send it without
 * loading any graphics; clients build the look from it, and rebuild it when it changes. A simulated
 * component.
 *
 * @param design The design's id, like {@code lotomation:design/miner}.
 * @param equipment Each equipment slot's item id, by slot, like {@code head}; slots left out are
 *     empty. Kept sorted by slot, so it reads the same in every process.
 */
public record Appearance(@NonNull String design, @NonNull Map<String, String> equipment) {

    /** How characters look, on each entity that is drawn as a character. */
    public static final ComponentType<Appearance> COMPONENT =
            ComponentType.simulated("lotomation:appearance", Appearance.class);

    /**
     * Keep a sorted copy of the equipment, which can't be changed.
     *
     * @param design The design's id.
     * @param equipment Each equipment slot's item id, by slot.
     */
    public Appearance {
        equipment = Collections.unmodifiableSortedMap(new TreeMap<>(equipment));
    }

    /**
     * A design with nothing equipped.
     *
     * @param design The design's id.
     * @return The appearance.
     */
    public static Appearance of(@NonNull String design) {
        return new Appearance(design, Map.of());
    }

    /**
     * The same design with an item equipped in a slot, or the slot emptied.
     *
     * @param slot The slot.
     * @param item The item's id, or null to empty the slot.
     * @return The changed appearance.
     */
    public Appearance withEquipped(@NonNull String slot, String item) {
        SortedMap<String, String> changed = new TreeMap<>(equipment);
        if (item == null) {
            changed.remove(slot);
        } else {
            changed.put(slot, item);
        }
        return new Appearance(design, changed);
    }
}
