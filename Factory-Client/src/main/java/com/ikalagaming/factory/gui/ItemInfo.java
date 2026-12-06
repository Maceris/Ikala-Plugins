package com.ikalagaming.factory.gui;

import lombok.NonNull;

import java.util.Locale;
import java.util.Set;

/**
 * What the inventory screen knows about an item, for searching, sorting and tooltips.
 *
 * @param key The item's full name, like {@code lotomation:oak_planks}.
 * @param name The name to show, like {@code Oak Planks}.
 * @param mod The mod or plugin it comes from, the part of the key before the colon.
 * @param material Its material, or empty for none.
 * @param tags Its tags, its material's tags, and every parent of those, lowercase.
 * @param tooltip The tooltip's lines below the name and count, joined by new lines.
 */
public record ItemInfo(
        @NonNull String key,
        @NonNull String name,
        @NonNull String mod,
        @NonNull String material,
        @NonNull Set<String> tags,
        @NonNull String tooltip) {

    /**
     * An item nothing is known about but its key.
     *
     * @param key The key.
     * @return Its info, named from the key.
     */
    public static ItemInfo bare(@NonNull String key) {
        final int colon = key.indexOf(':');
        final String mod = colon > 0 ? key.substring(0, colon) : "";
        return new ItemInfo(key, ItemSearch.displayName(key), mod, "", Set.of(), key);
    }

    /**
     * The name, lowercase, for searching and sorting.
     *
     * @return The name.
     */
    public String lowerName() {
        return name.toLowerCase(Locale.ROOT);
    }

    /**
     * The key without its mod, like {@code oak_planks}.
     *
     * @return The path.
     */
    public String path() {
        return key.substring(key.indexOf(':') + 1);
    }
}
