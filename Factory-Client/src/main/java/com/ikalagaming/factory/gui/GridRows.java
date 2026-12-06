package com.ikalagaming.factory.gui;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Where a grid's groups go: a header row for each group with a header, then rows of slots, so the
 * grid can reserve its whole height for scrolling and draw only the rows in view. Positions are
 * from the top of the grid's content, in pixels.
 */
public final class GridRows {

    /**
     * One row.
     *
     * @param top Its top.
     * @param height Its height.
     * @param header The header's text, or null for a row of slots.
     * @param group Which group it belongs to.
     * @param first The first item of the row, as an index into its group.
     * @param end One past the last item of the row.
     */
    public record Row(float top, float height, String header, int group, int first, int end) {}

    /** The rows, top to bottom. */
    private final List<Row> rows = new ArrayList<>();

    /** The height of every row together. */
    private final float height;

    /**
     * Lay out groups.
     *
     * @param groups The groups.
     * @param columns Slots per row, 1 or more.
     * @param step A slot's size plus the gap between slots.
     * @param headerHeight A header row's height.
     * @param fillTo Add empty rows of slots until the rows reach this height.
     */
    public GridRows(
            @NonNull List<InventorySort.Group> groups,
            int columns,
            float step,
            float headerHeight,
            float fillTo) {
        final int perRow = Math.max(1, columns);
        float y = 0;
        int lastGroup = -1;
        for (int g = 0; g < groups.size(); ++g) {
            final InventorySort.Group group = groups.get(g);
            if (!group.header().isEmpty()) {
                rows.add(new Row(y, headerHeight, group.header(), g, 0, 0));
                y += headerHeight;
            }
            for (int first = 0; first < group.items().size(); first += perRow) {
                rows.add(
                        new Row(
                                y,
                                step,
                                null,
                                g,
                                first,
                                Math.min(first + perRow, group.items().size())));
                y += step;
            }
            lastGroup = g;
        }
        // Empty slots fill the rest of the view, so the grid reads as one even when nearly empty
        while (y + step <= fillTo) {
            rows.add(new Row(y, step, null, lastGroup, 0, 0));
            y += step;
        }
        height = y;
    }

    /**
     * Every row.
     *
     * @return The rows, top to bottom.
     */
    public List<Row> rows() {
        return rows;
    }

    /**
     * The height of every row together, for the scroll range.
     *
     * @return The height.
     */
    public float height() {
        return height;
    }

    /**
     * The first row in view.
     *
     * @param scroll How far the grid is scrolled down.
     * @return The index of the first row whose bottom is below the top of the view.
     */
    public int firstInView(float scroll) {
        int low = 0;
        int high = rows.size();
        while (low < high) {
            final int middle = (low + high) >>> 1;
            final Row row = rows.get(middle);
            if (row.top() + row.height() <= scroll) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    /**
     * One past the last row in view.
     *
     * @param scroll How far the grid is scrolled down.
     * @param viewHeight The view's height.
     * @return The index of the first row whose top is at or past the bottom of the view.
     */
    public int endInView(float scroll, float viewHeight) {
        final float bottom = scroll + viewHeight;
        int low = 0;
        int high = rows.size();
        while (low < high) {
            final int middle = (low + high) >>> 1;
            if (rows.get(middle).top() < bottom) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }
}
