package com.ikalagaming.factory.sim;

import com.ikalagaming.ecs.ComponentType;

import lombok.NonNull;

import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How a character looks, as the game keeps it: the design it is built from and what it has
 * equipped. Only names and text are kept, never meshes, so the server can hold, save and send it
 * without loading any graphics; clients build the look from it, and rebuild it when it changes. A
 * simulated component.
 *
 * <p>A player's own design, made in the character creator, is carried as its text in {@link #look};
 * the server never reads it. Clients wear it in place of {@link #design}, which stays as the design
 * to fall back on if it can't be worn.
 *
 * @param design The design's id, like {@code lotomation:design/miner}.
 * @param equipment Each equipment slot's item id, by slot, like {@code head}; slots left out are
 *     empty. Kept sorted by slot, so it reads the same in every process.
 * @param look The player's own design as JSON text, or empty for none.
 */
public record Appearance(
        @NonNull String design, @NonNull Map<String, String> equipment, @NonNull String look) {

    /** How characters look, on each entity that is drawn as a character. */
    public static final ComponentType<Appearance> COMPONENT =
            ComponentType.simulated("lotomation:appearance", Appearance.class);

    /** The longest {@link #look} kept, in characters: far more than a design needs. */
    public static final int MAX_LOOK_CHARS = 16 * 1024;

    /**
     * Keep a sorted copy of the equipment, which can't be changed.
     *
     * @param design The design's id.
     * @param equipment Each equipment slot's item id, by slot.
     * @param look The player's own design as text, or empty for none.
     * @throws IllegalArgumentException If the look is longer than {@link #MAX_LOOK_CHARS}.
     */
    public Appearance {
        equipment = Collections.unmodifiableSortedMap(new TreeMap<>(equipment));
        if (look.length() > MAX_LOOK_CHARS) {
            throw new IllegalArgumentException(
                    "A look of " + look.length() + " characters, over " + MAX_LOOK_CHARS);
        }
    }

    /**
     * A design and equipment, with no design of the player's own.
     *
     * @param design The design's id.
     * @param equipment Each equipment slot's item id, by slot.
     */
    public Appearance(@NonNull String design, @NonNull Map<String, String> equipment) {
        this(design, equipment, "");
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
        return new Appearance(design, changed, look);
    }

    /**
     * The same appearance wearing the player's own design, or none.
     *
     * @param text The design as JSON text, or empty for none.
     * @return The changed appearance.
     * @throws IllegalArgumentException If the text is longer than {@link #MAX_LOOK_CHARS}.
     */
    public Appearance withLook(@NonNull String text) {
        return new Appearance(design, equipment, text);
    }
}
