package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.factory.gui.InventorySort.Group;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests for laying a grid out in rows, and which rows are in view when scrolled. */
class TestGridRows {

    /**
     * Some numbered items.
     *
     * @param count How many.
     * @return Their keys.
     */
    private static List<String> items(int count) {
        final List<String> keys = new ArrayList<>();
        for (int i = 0; i < count; ++i) {
            keys.add("test:item_" + i);
        }
        return keys;
    }

    /** Headers, partial rows, and empty rows filling the view. */
    @Test
    void testLayout() {
        final GridRows rows =
                new GridRows(
                        List.of(new Group("A", items(5)), new Group("B", items(2))), 4, 10, 6, 60);
        // A header, two rows, B header, one row: 6 + 20 + 6 + 10 = 42; one empty row reaches 52
        assertEquals(6, rows.rows().size());
        assertEquals("A", rows.rows().getFirst().header());
        assertEquals(new GridRows.Row(6, 10, null, 0, 0, 4), rows.rows().get(1));
        assertEquals(new GridRows.Row(16, 10, null, 0, 4, 5), rows.rows().get(2));
        assertEquals(new GridRows.Row(32, 10, null, 1, 0, 2), rows.rows().get(4));
        assertNull(rows.rows().get(5).header());
        assertEquals(rows.rows().get(5).first(), rows.rows().get(5).end());
        assertEquals(52, rows.height());
    }

    /** Scrolling a long grid draws only the rows in view. */
    @Test
    void testScrolling() {
        final GridRows rows = new GridRows(List.of(new Group("", items(1000))), 10, 40, 20, 0);
        assertEquals(100, rows.rows().size());
        assertEquals(4000, rows.height());
        assertEquals(0, rows.firstInView(0));
        assertEquals(5, rows.endInView(0, 200));
        // Scrolled to 1010: row 25 (1000-1040) is partly in view, through row 30 (1200-1240)
        assertEquals(25, rows.firstInView(1010));
        assertEquals(31, rows.endInView(1010, 200));
        assertEquals(100, rows.endInView(3900, 500));
        assertEquals(100, rows.firstInView(5000));
    }

    /** An empty grid still fills its view with empty slots. */
    @Test
    void testEmpty() {
        final GridRows rows = new GridRows(List.of(), 3, 10, 6, 35);
        assertEquals(3, rows.rows().size());
        assertEquals(30, rows.height());
    }
}
