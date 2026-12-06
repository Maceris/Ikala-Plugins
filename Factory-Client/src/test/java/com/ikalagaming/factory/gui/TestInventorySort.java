package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.factory.gui.InventorySort.Group;
import com.ikalagaming.factory.gui.InventorySort.Grouping;
import com.ikalagaming.factory.gui.InventorySort.Order;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** Tests for sorting and grouping the inventory screen's grids. */
class TestInventorySort {

    /** Iron, from another mod, and two items named alike. */
    private static final ItemInfo IRON =
            new ItemInfo("zed:iron", "Iron", "zed", "iron", java.util.Set.of("ore"), "");

    /** Same name as {@link #PLANKS_B}, earlier key. */
    private static final ItemInfo PLANKS_A =
            new ItemInfo("a:planks", "Planks", "a", "oak", java.util.Set.of("solid"), "");

    /** Same name as {@link #PLANKS_A}, later key. */
    private static final ItemInfo PLANKS_B =
            new ItemInfo("b:planks", "Planks", "b", "", java.util.Set.of(), "");

    /** The catalog. */
    private static final ItemCatalog CATALOG = new ItemCatalog(List.of(IRON, PLANKS_A, PLANKS_B));

    /** Counts. */
    private static final Map<String, Long> COUNTS =
            Map.of(IRON.key(), 5L, PLANKS_A.key(), 5L, PLANKS_B.key(), 100L);

    /** The items, in no order. */
    private static final List<String> ITEMS = List.of(PLANKS_B.key(), IRON.key(), PLANKS_A.key());

    /**
     * Sort without grouping.
     *
     * @param order The order.
     * @param descending The direction.
     * @return The keys in order.
     */
    private static List<String> sorted(Order order, boolean descending) {
        final List<Group> groups =
                InventorySort.arrange(
                        ITEMS,
                        order,
                        descending,
                        Grouping.NONE,
                        CATALOG,
                        COUNTS::get,
                        InventoryCategories.BUILT_IN);
        assertEquals(1, groups.size());
        assertEquals("", groups.getFirst().header());
        return groups.getFirst().items();
    }

    /** Each order, each way; ties always go by name then key, ascending. */
    @Test
    void testOrders() {
        assertEquals(List.of("zed:iron", "a:planks", "b:planks"), sorted(Order.NAME, false));
        assertEquals(List.of("a:planks", "b:planks", "zed:iron"), sorted(Order.NAME, true));
        assertEquals(List.of("zed:iron", "a:planks", "b:planks"), sorted(Order.COUNT, false));
        assertEquals(List.of("b:planks", "zed:iron", "a:planks"), sorted(Order.COUNT, true));
        assertEquals(List.of("a:planks", "b:planks", "zed:iron"), sorted(Order.MOD, false));
        assertEquals(List.of("b:planks", "zed:iron", "a:planks"), sorted(Order.MATERIAL, false));
    }

    /** Groups by category in category order, Other last; by material, none last. */
    @Test
    void testGroups() {
        final List<Group> categories =
                InventorySort.arrange(
                        ITEMS,
                        Order.NAME,
                        false,
                        Grouping.CATEGORY,
                        CATALOG,
                        COUNTS::get,
                        InventoryCategories.BUILT_IN);
        assertEquals(
                List.of(
                        new Group("Ores", List.of("zed:iron")),
                        new Group("Blocks", List.of("a:planks")),
                        new Group(InventorySort.OTHER, List.of("b:planks"))),
                categories);
        final List<Group> materials =
                InventorySort.arrange(
                        ITEMS,
                        Order.NAME,
                        false,
                        Grouping.MATERIAL,
                        CATALOG,
                        COUNTS::get,
                        InventoryCategories.BUILT_IN);
        assertEquals(
                List.of("iron", "oak", InventorySort.NO_MATERIAL),
                materials.stream().map(Group::header).toList());
    }
}
