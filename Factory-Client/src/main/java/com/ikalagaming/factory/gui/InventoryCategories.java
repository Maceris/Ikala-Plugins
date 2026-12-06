package com.ikalagaming.factory.gui;

import lombok.NonNull;

import java.util.List;

/**
 * The sidebar's built-in categories: saved searches over tags. See the Inventories design doc,
 * "Sidebar".
 */
public final class InventoryCategories {

    /**
     * A category.
     *
     * @param name The name shown.
     * @param text Its search as typed.
     * @param search Its search.
     */
    public record Category(@NonNull String name, @NonNull String text, @NonNull ItemSearch search) {
        /**
         * A category from its search text.
         *
         * @param name The name.
         * @param text The search.
         * @return The category.
         */
        public static Category of(@NonNull String name, @NonNull String text) {
            return new Category(name, text, ItemSearch.parse(text));
        }
    }

    /** The categories, in the order they are listed and grouped by. */
    public static final List<Category> BUILT_IN =
            List.of(
                    Category.of("Machines", "#machine"),
                    Category.of("Containers", "#container"),
                    Category.of("Ores", "#ore"),
                    Category.of("Food", "#food|#beverage"),
                    Category.of("Liquids", "#liquid"),
                    Category.of("Blocks", "#block|#solid"));

    /** Not made. */
    private InventoryCategories() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
