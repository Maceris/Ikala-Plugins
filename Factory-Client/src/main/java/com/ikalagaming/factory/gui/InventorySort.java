package com.ikalagaming.factory.gui;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * How the inventory screen orders its grids: by name, count, mod or material, either way, ties
 * broken by name then key so the same items always come in the same order, and grouped by category,
 * mod or material under headers. See the Inventories design doc, "Sorting".
 */
public final class InventorySort {

    /** The header for items no category matches. */
    public static final String OTHER = "Other";

    /** The header for items made of no material. */
    public static final String NO_MATERIAL = "No material";

    /** What the grid is sorted by. */
    public enum Order {
        /** The name shown. */
        NAME,
        /** How many the player holds. */
        COUNT,
        /** The mod the item comes from. */
        MOD,
        /** The item's material. */
        MATERIAL
    }

    /** What the grid is grouped by. */
    public enum Grouping {
        /** One group, without a header. */
        NONE,
        /** The first sidebar category the item is in. */
        CATEGORY,
        /** The mod the item comes from. */
        MOD,
        /** The item's material. */
        MATERIAL
    }

    /**
     * Some items under a header.
     *
     * @param header The header, or empty for none.
     * @param items The items' keys, in order.
     */
    public record Group(@NonNull String header, @NonNull List<String> items) {}

    /** Not made. */
    private InventorySort() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * The order for some items.
     *
     * @param order What to sort by.
     * @param descending Whether that goes from most to least; ties always go by name, then key.
     * @param catalog What is known about the items.
     * @param counts How many of each the player holds.
     * @return The comparator for keys.
     */
    public static Comparator<String> comparator(
            @NonNull Order order,
            boolean descending,
            @NonNull ItemCatalog catalog,
            @NonNull ToLongFunction<String> counts) {
        final Comparator<String> primary =
                switch (order) {
                    case NAME -> Comparator.comparing(key -> catalog.info(key).lowerName());
                    case COUNT -> Comparator.comparingLong(counts);
                    case MOD -> Comparator.comparing(key -> catalog.info(key).mod());
                    case MATERIAL -> Comparator.comparing(key -> catalog.info(key).material());
                };
        final Comparator<String> ties =
                Comparator.<String, String>comparing(key -> catalog.info(key).lowerName())
                        .thenComparing(Comparator.naturalOrder());
        return (descending ? primary.reversed() : primary).thenComparing(ties);
    }

    /**
     * Sort and group some items.
     *
     * @param items The items' keys.
     * @param order What to sort by.
     * @param descending Whether the order goes from most to least.
     * @param grouping What to group by.
     * @param catalog What is known about the items.
     * @param counts How many of each the player holds.
     * @param categories The sidebar's categories, in order, for grouping by category.
     * @return The groups: in category order for categories, otherwise by header, with {@link
     *     #OTHER} and {@link #NO_MATERIAL} last.
     */
    public static List<Group> arrange(
            @NonNull List<String> items,
            @NonNull Order order,
            boolean descending,
            @NonNull Grouping grouping,
            @NonNull ItemCatalog catalog,
            @NonNull ToLongFunction<String> counts,
            @NonNull List<InventoryCategories.Category> categories) {
        final List<String> sorted = new ArrayList<>(items);
        sorted.sort(comparator(order, descending, catalog, counts));
        if (grouping == Grouping.NONE) {
            return List.of(new Group("", List.copyOf(sorted)));
        }
        final Map<String, List<String>> byHeader = new LinkedHashMap<>();
        if (grouping == Grouping.CATEGORY) {
            for (InventoryCategories.Category category : categories) {
                byHeader.put(category.name(), new ArrayList<>());
            }
        }
        for (String key : sorted) {
            byHeader.computeIfAbsent(
                            header(key, grouping, catalog, counts, categories),
                            h -> new ArrayList<>())
                    .add(key);
        }
        final List<String> headers = new ArrayList<>(byHeader.keySet());
        if (grouping != Grouping.CATEGORY) {
            headers.sort(String.CASE_INSENSITIVE_ORDER);
        }
        // The catch-alls go last
        for (String last : List.of(OTHER, NO_MATERIAL)) {
            if (headers.remove(last)) {
                headers.add(last);
            }
        }
        final List<Group> groups = new ArrayList<>();
        for (String header : headers) {
            final List<String> members = byHeader.get(header);
            if (!members.isEmpty()) {
                groups.add(new Group(header, List.copyOf(members)));
            }
        }
        return groups;
    }

    /**
     * The group an item goes under.
     *
     * @param key The item.
     * @param grouping What to group by, not {@link Grouping#NONE}.
     * @param catalog What is known about it.
     * @param counts How many the player holds, for categories that test counts.
     * @param categories The categories, in order.
     * @return The header.
     */
    private static String header(
            @NonNull String key,
            @NonNull Grouping grouping,
            @NonNull ItemCatalog catalog,
            @NonNull ToLongFunction<String> counts,
            @NonNull List<InventoryCategories.Category> categories) {
        final ItemInfo info = catalog.info(key);
        return switch (grouping) {
            case MOD -> info.mod();
            case MATERIAL -> info.material().isEmpty() ? NO_MATERIAL : info.material();
            default -> {
                for (InventoryCategories.Category category : categories) {
                    if (category.search().matches(info, counts.applyAsLong(key))) {
                        yield category.name();
                    }
                }
                yield OTHER;
            }
        };
    }
}
