package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.*;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.enums.SortDirection;
import com.ikalagaming.graphics.gui.enums.TableBackgroundTarget;
import com.ikalagaming.graphics.gui.flags.TableColumnFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.gui.flags.TableRowFlags;
import com.ikalagaming.graphics.gui.util.Color;

import org.joml.Vector2f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tests for tables and the list clipper. These run headless, without any fonts loaded. */
class IkGuiTableTest extends IkGuiHeadless {

    private static final float DELTA = 0.001f;

    /** The table from the last frame, captured right after beginTable(). */
    private Table table;

    private static void window(float width, float height, Runnable body) {
        window("Tables", 50, 50, width, height, body).run();
    }

    /** A window with a table, which stays available as {@link #table}. */
    private Runnable tableUI(String name, int columns, int flags, Runnable body) {
        return () ->
                window(
                        500,
                        400,
                        () -> {
                            assertTrue(beginTable(name, columns, flags, 0, 0));
                            body.run();
                            IkGui.endTable();
                        });
    }

    /**
     * Begin a table, capturing it so tests can inspect the layout.
     *
     * @return True if the table is visible.
     */
    private boolean beginTable(
            String name, int columns, int flags, float outerWidth, float outerHeight) {
        if (!IkGui.beginTable(name, columns, flags, outerWidth, outerHeight)) {
            return false;
        }
        table = IkGuiInternal.getCurrentTable();
        return true;
    }

    @Test
    void testCellsLayOutInRowsAndColumns() {
        final List<Vector2f> cells = new ArrayList<>();
        final float[] afterTableY = {0};
        final float[] tableBottom = {0};
        Runnable ui =
                () ->
                        window(
                                500,
                                400,
                                () -> {
                                    cells.clear();
                                    if (beginTable("Grid", 3, TableFlags.BORDERS, 0, 0)) {
                                        for (int row = 0; row < 2; ++row) {
                                            IkGui.tableNextRow();
                                            for (int column = 0; column < 3; ++column) {
                                                assertTrue(IkGui.tableSetColumnIndex(column));
                                                cells.add(IkGui.getCursorScreenPos());
                                                IkGui.text("Cell " + row + "," + column);
                                            }
                                        }
                                        assertEquals(3, IkGui.tableGetColumnCount());
                                        assertEquals(1, IkGui.tableGetRowIndex());
                                        assertEquals(2, IkGui.tableGetColumnIndex());
                                        IkGui.endTable();
                                        tableBottom[0] = table.outerRect.getBottom();
                                    }
                                    afterTableY[0] = IkGui.getCursorScreenPos().y;
                                    IkGui.text("After");
                                });
        frames(3, ui);

        assertEquals(6, cells.size());
        // Within a row, columns go left to right on the same line
        assertTrue(cells.get(0).x < cells.get(1).x);
        assertTrue(cells.get(1).x < cells.get(2).x);
        assertEquals(cells.get(0).y, cells.get(2).y, DELTA);
        // Rows go top to bottom, with the same column positions
        assertTrue(cells.get(3).y > cells.get(0).y);
        assertEquals(cells.get(0).x, cells.get(3).x, DELTA);
        // Items after the table go below it
        assertTrue(afterTableY[0] >= tableBottom[0]);
        assertNull(context.currentTable);
    }

    @Test
    void testStretchColumnsShareWidth() {
        Runnable ui =
                tableUI(
                        "Stretch",
                        3,
                        TableFlags.SIZING_STRETCH_SAME,
                        () -> {
                            IkGui.tableNextRow();
                            for (int column = 0; column < 3; ++column) {
                                IkGui.tableNextColumn();
                                IkGui.text("x");
                            }
                        });
        frames(3, ui);
        final float width0 = table.columns[0].widthGiven;
        assertTrue(width0 > 100);
        assertEquals(width0, table.columns[1].widthGiven, 1.0f);
        assertEquals(width0, table.columns[2].widthGiven, 1.0f);
    }

    @Test
    void testFixedColumnWidth() {
        Runnable ui =
                tableUI(
                        "Fixed",
                        2,
                        TableFlags.SIZING_FIXED_FIT,
                        () -> {
                            IkGui.tableSetupColumn("A", TableColumnFlags.WIDTH_FIXED, 100.0f);
                            IkGui.tableSetupColumn("B");
                            IkGui.tableNextRow();
                            IkGui.tableNextColumn();
                            IkGui.text("a");
                            IkGui.tableNextColumn();
                            IkGui.text("b");
                        });
        frames(3, ui);
        assertEquals(100, table.columns[0].widthGiven, DELTA);
        assertEquals("A", table.columns[0].name);
    }

    @Test
    void testRowBackgroundIsDrawnBehindCellContents() {
        final int rowColor = Color.rgba(10, 20, 30, 255);
        final int buttonColor = Color.rgba(40, 50, 60, 255);
        Runnable ui =
                tableUI(
                        "Background",
                        2,
                        TableFlags.NONE,
                        () -> {
                            IkGui.tableNextRow();
                            IkGui.tableNextColumn();
                            IkGui.pushStyleColor(ColorType.BUTTON, buttonColor);
                            IkGui.button("Button");
                            IkGui.popStyleColor();
                            // The row background is set after the contents, but must
                            // be drawn behind them
                            IkGui.tableSetBackgroundColor(
                                    TableBackgroundTarget.ROW_BACKGROUND_1, rowColor);
                            IkGui.tableNextColumn();
                            IkGui.text("Text");
                        });
        frames(3, ui);

        final List<Integer> colors =
                DrawnShape.of(find("Tables").drawList).stream().map(DrawnShape::color).toList();
        final int rowIndex = colors.indexOf(rowColor);
        final int buttonIndex = colors.indexOf(buttonColor);
        assertTrue(rowIndex >= 0, "Row background was not drawn");
        assertTrue(buttonIndex >= 0, "Button was not drawn");
        assertTrue(rowIndex < buttonIndex, "Row background must be drawn first");
    }

    private static void setupSortableColumns() {
        IkGui.tableSetupColumn("Name", TableColumnFlags.WIDTH_FIXED, 100, 10);
        IkGui.tableSetupColumn(
                "Size", TableColumnFlags.WIDTH_FIXED | TableColumnFlags.DEFAULT_SORT, 100, 11);
        IkGui.tableSetupColumn("Type", TableColumnFlags.WIDTH_FIXED, 100, 12);
    }

    /** A sortable table with headers, used by several tests. */
    private Runnable sortableTable(int extraFlags) {
        return tableUI(
                "Sortable",
                3,
                TableFlags.SORTABLE | TableFlags.SIZING_FIXED_FIT | TableFlags.BORDERS | extraFlags,
                () -> {
                    setupSortableColumns();
                    IkGui.tableHeadersRow();
                    for (int row = 0; row < 3; ++row) {
                        IkGui.tableNextRow();
                        for (int column = 0; column < 3; ++column) {
                            IkGui.tableNextColumn();
                            IkGui.text("v" + row + column);
                        }
                    }
                });
    }

    /**
     * The center of a header cell of the current table.
     *
     * @param column The column index.
     * @return The center.
     */
    private Vector2f headerCenter(int column) {
        return new Vector2f(
                (table.columns[column].minX + table.columns[column].maxX) * 0.5f,
                table.workRect.getTop() + 5);
    }

    private void click(Vector2f position, Runnable ui) {
        click(position.x, position.y, ui);
    }

    @Test
    void testSortSpecs() {
        final TableSortSpecs[] specs = {null};
        Runnable ui =
                tableUI(
                        "Sortable",
                        3,
                        TableFlags.SORTABLE | TableFlags.SIZING_FIXED_FIT,
                        () -> {
                            setupSortableColumns();
                            IkGui.tableHeadersRow();
                            specs[0] = IkGui.tableGetSortSpecs();
                        });
        frame(ui);
        assertNotNull(specs[0]);
        assertTrue(specs[0].specsDirty);
        assertEquals(1, specs[0].specsCount);
        assertEquals(1, specs[0].specs[0].columnIndex);
        assertEquals(11, specs[0].specs[0].columnUserID);
        assertEquals(SortDirection.ASCENDING, specs[0].specs[0].sortDirection);
        specs[0].specsDirty = false;
        frames(2, ui);
        assertFalse(specs[0].specsDirty);

        // Clicking the sorted header flips the direction
        click(headerCenter(1), ui);
        assertTrue(specs[0].specsDirty);
        assertEquals(SortDirection.DESCENDING, specs[0].specs[0].sortDirection);

        // Clicking another header sorts on that column instead
        click(headerCenter(0), ui);
        assertEquals(1, specs[0].specsCount);
        assertEquals(0, specs[0].specs[0].columnIndex);
    }

    @Test
    void testUnsortableTableHasNoSortSpecs() {
        final TableSortSpecs[] specs = {new TableSortSpecs()};
        frame(tableUI("Plain", 2, TableFlags.NONE, () -> specs[0] = IkGui.tableGetSortSpecs()));
        assertNull(specs[0]);
    }

    @Test
    void testHideColumn() {
        final boolean[] hide = {false};
        Runnable ui =
                tableUI(
                        "Hideable",
                        3,
                        TableFlags.HIDEABLE,
                        () -> {
                            if (hide[0]) {
                                IkGui.tableSetColumnEnabled(1, false);
                            }
                            IkGui.tableNextRow();
                            for (int column = 0; column < 3; ++column) {
                                IkGui.tableNextColumn();
                                IkGui.text("x");
                            }
                        });
        frames(2, ui);
        assertNotEquals(0, table.columns[1].flags & TableColumnFlags.IS_ENABLED);
        hide[0] = true;
        frames(2, ui);
        assertFalse(table.columns[1].isEnabled);
        assertEquals(2, table.columnsEnabledCount);
        assertEquals(0, table.columns[1].flags & TableColumnFlags.IS_ENABLED);
    }

    @Test
    void testResizeColumnByDraggingBorder() {
        Runnable ui = sortableTable(TableFlags.RESIZABLE);
        frames(3, ui);
        final float startWidth = table.columns[0].widthGiven;
        final float borderX = table.columns[0].maxX;
        final float borderY = table.workRect.getTop() + 30;

        moveMouse(borderX, borderY);
        frames(2, ui);
        mouseDown();
        frames(2, ui);
        moveMouse(borderX + 30, borderY);
        frames(3, ui);
        mouseUp();
        frames(3, ui);

        assertEquals(startWidth + 30, table.columns[0].widthGiven, 1.0f);
    }

    @Test
    void testContextMenuOpensOnRightClick() {
        Runnable ui = sortableTable(TableFlags.RESIZABLE | TableFlags.HIDEABLE);
        frames(3, ui);
        final Vector2f header = headerCenter(1);
        moveMouse(header.x, header.y);
        frames(2, ui);
        mouseButton(MouseButton.RIGHT, true);
        frames(2, ui);
        mouseButton(MouseButton.RIGHT, false);
        frames(3, ui);
        assertTrue(table.isContextPopupOpen);
        assertEquals(1, table.contextPopupColumn);
        assertFalse(context.openPopupStack.isEmpty());
    }

    @Test
    void testSettingsSaveAndLoad() {
        Runnable ui = sortableTable(TableFlags.RESIZABLE | TableFlags.REORDERABLE);
        frames(3, ui);
        String ini = IkGui.saveIniSettingsToMemory();
        final String header = String.format("[Table][0x%08X,3]", table.id);
        assertTrue(ini.contains(header), ini);
        assertTrue(ini.contains("Sort=0v"), ini);

        // Load a different width and order into a fresh context
        final int tableID = table.id;
        recreateContext();
        IkGui.loadIniSettingsFromMemory(
                String.format(
                        "[Table][0x%08X,3]\n"
                                + "Column 0  Width=150 Order=1\n"
                                + "Column 1  Width=100 Order=0 Sort=0^\n"
                                + "Column 2  Width=100 Order=2\n",
                        tableID));
        frames(3, ui);
        assertEquals(150, table.columns[0].widthGiven, DELTA);
        assertEquals(1, table.columns[0].displayOrder);
        assertEquals(0, table.columns[1].displayOrder);
        assertEquals(SortDirection.DESCENDING, table.columns[1].sortDirection);
    }

    @Test
    void testSettingsSaveIgnoresDefaultLocale() {
        final Locale previous = Locale.getDefault();
        // German uses a comma as the decimal separator, which the loader can't parse
        Locale.setDefault(Locale.GERMANY);
        try {
            Runnable ui =
                    tableUI(
                            "Stretch",
                            2,
                            TableFlags.RESIZABLE | TableFlags.SIZING_STRETCH_PROP,
                            () -> {
                                IkGui.tableSetupColumn("A", TableColumnFlags.WIDTH_STRETCH, 1.5f);
                                IkGui.tableSetupColumn("B", TableColumnFlags.WIDTH_STRETCH, 0.5f);
                                IkGui.tableNextRow();
                                IkGui.tableNextColumn();
                                IkGui.text("a");
                                IkGui.tableNextColumn();
                                IkGui.text("b");
                            });
            frames(3, ui);

            // Columns are only saved once they differ from the defaults, so load some weights
            final int tableID = table.id;
            recreateContext();
            IkGui.loadIniSettingsFromMemory(
                    String.format(
                            Locale.ROOT,
                            "[Table][0x%08X,2]\n"
                                    + "Column 0  Weight=1.2500\n"
                                    + "Column 1  Weight=0.7500\n",
                            tableID));
            frames(3, ui);
            final String ini = IkGui.saveIniSettingsToMemory();
            assertTrue(ini.contains("Weight=1.2500"), ini);
            assertTrue(ini.contains("Weight=0.7500"), ini);
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void testScrollingTableWithClipperOnlySubmitsVisibleRows() {
        final int[] submitted = {0};
        final ListClipper clipper = new ListClipper();
        Runnable ui =
                () ->
                        window(
                                500,
                                400,
                                () -> {
                                    submitted[0] = 0;
                                    if (beginTable(
                                            "Scrolling",
                                            2,
                                            TableFlags.SCROLL_Y | TableFlags.ROW_BACKGROUND,
                                            0,
                                            200)) {
                                        IkGui.tableSetupScrollFreeze(0, 1);
                                        IkGui.tableSetupColumn("A");
                                        IkGui.tableSetupColumn("B");
                                        IkGui.tableHeadersRow();
                                        clipper.begin(1000);
                                        while (clipper.step()) {
                                            for (int row = clipper.displayStart;
                                                    row < clipper.displayEnd;
                                                    ++row) {
                                                submitted[0]++;
                                                IkGui.tableNextRow();
                                                IkGui.tableNextColumn();
                                                IkGui.text("Row " + row);
                                                IkGui.tableNextColumn();
                                                IkGui.text("Value");
                                            }
                                        }
                                        IkGui.endTable();
                                    }
                                });
        frames(3, ui);
        assertTrue(submitted[0] > 3, "Visible rows should be submitted");
        assertTrue(submitted[0] < 50, "Only visible rows should be submitted, got " + submitted[0]);
        assertNull(clipper.tempData);
        assertEquals(0, context.clipperTempDataStacked);
        // The inner window is scrollable over all the rows
        assertTrue(table.innerWindow.scrollMax.y > 1000);
    }

    @Test
    void testListClipperInWindow() {
        final List<Integer> displayed = new ArrayList<>();
        final float[] endY = {0};
        final float[] startY = {0};
        final float[] lineHeight = {0};
        Runnable ui =
                () ->
                        window(
                                300,
                                200,
                                () -> {
                                    displayed.clear();
                                    lineHeight[0] = IkGui.getTextLineHeightWithSpacing();
                                    startY[0] = IkGui.getCursorScreenPos().y;
                                    final ListClipper clipper = new ListClipper();
                                    clipper.begin(10_000);
                                    while (clipper.step()) {
                                        for (int i = clipper.displayStart;
                                                i < clipper.displayEnd;
                                                ++i) {
                                            displayed.add(i);
                                            IkGui.text("Line " + i);
                                        }
                                    }
                                    endY[0] = IkGui.getCursorScreenPos().y;
                                });
        frames(3, ui);
        assertTrue(displayed.contains(0));
        assertTrue(displayed.size() < 50, "Got " + displayed.size());
        assertFalse(displayed.contains(9999));
        // The cursor is advanced past all the items
        assertEquals(startY[0] + 10_000 * lineHeight[0], endY[0], 1.0f);
    }

    @Test
    void testListClipperIncludesRequestedItems() {
        final List<Integer> displayed = new ArrayList<>();
        Runnable ui =
                () ->
                        window(
                                300,
                                200,
                                () -> {
                                    displayed.clear();
                                    final ListClipper clipper = new ListClipper();
                                    clipper.begin(10_000);
                                    clipper.includeItemByIndex(5000);
                                    while (clipper.step()) {
                                        for (int i = clipper.displayStart;
                                                i < clipper.displayEnd;
                                                ++i) {
                                            displayed.add(i);
                                            IkGui.text("Line " + i);
                                        }
                                    }
                                });
        frames(3, ui);
        assertTrue(displayed.contains(5000));
        assertTrue(displayed.size() < 60, "Got " + displayed.size());
    }

    @Test
    void testAngledHeaders() {
        Runnable ui =
                tableUI(
                        "Angled",
                        3,
                        TableFlags.SIZING_FIXED_FIT | TableFlags.BORDERS,
                        () -> {
                            IkGui.tableSetupColumn("Name");
                            IkGui.tableSetupColumn("Angled One", TableColumnFlags.ANGLED_HEADER);
                            IkGui.tableSetupColumn("Angled Two", TableColumnFlags.ANGLED_HEADER);
                            IkGui.tableAngledHeadersRow();
                            IkGui.tableHeadersRow();
                            IkGui.tableNextRow();
                            IkGui.tableNextColumn();
                            IkGui.text("Row");
                        });
        frames(3, ui);
        assertTrue(table.angledHeadersHeight > 0);
        assertEquals(2, table.angledHeadersCount);
        assertNull(context.currentTable);
    }

    @Test
    void testNestedTables() {
        final Table[] outer = {null};
        final Table[] inner = {null};
        final Table[] afterInner = {null};
        Runnable ui =
                () ->
                        window(
                                500,
                                400,
                                () -> {
                                    if (IkGui.beginTable("Outer", 2, TableFlags.BORDERS)) {
                                        outer[0] = IkGuiInternal.getCurrentTable();
                                        IkGui.tableNextRow();
                                        IkGui.tableNextColumn();
                                        if (IkGui.beginTable("Inner", 2, TableFlags.BORDERS)) {
                                            inner[0] = IkGuiInternal.getCurrentTable();
                                            IkGui.tableNextRow();
                                            IkGui.tableNextColumn();
                                            IkGui.text("Inner");
                                            IkGui.endTable();
                                        }
                                        afterInner[0] = IkGuiInternal.getCurrentTable();
                                        IkGui.tableNextColumn();
                                        IkGui.text("Outer");
                                        IkGui.endTable();
                                    }
                                });
        frames(3, ui);
        assertNotNull(inner[0]);
        assertNotSame(outer[0], inner[0]);
        assertSame(outer[0], afterInner[0], "The outer table is current again");
        assertNull(context.currentTable);
        assertEquals(0, context.tablesTempDataStacked);
    }

    @Test
    void testMissingEndTableIsRecovered() {
        expectErrors("Missing endTable()");
        final boolean[] begun = {false};
        Runnable ui =
                () -> {
                    IkGui.begin("Broken");
                    if (IkGui.beginTable("Unclosed", 2, TableFlags.SCROLL_Y, 0, 100)) {
                        begun[0] = true;
                        IkGui.tableNextRow();
                        IkGui.tableNextColumn();
                        IkGui.text("x");
                        // Missing endTable()
                    }
                    IkGui.end();
                };
        frames(3, ui);
        assertTrue(begun[0]);
        assertNull(context.currentTable);
        assertEquals(0, context.tablesTempDataStacked);
    }

    @Test
    void testHeaderRowFlags() {
        final int[] rowFlags = {-1};
        frames(
                2,
                tableUI(
                        "Headers",
                        2,
                        TableFlags.NONE,
                        () -> {
                            IkGui.tableSetupColumn("First");
                            IkGui.tableSetupColumn("Second");
                            IkGui.tableHeadersRow();
                            rowFlags[0] = table.rowFlags;
                            assertEquals("Second", IkGui.tableGetColumnName(1));
                        }));
        assertEquals(TableRowFlags.HEADERS, rowFlags[0]);
        assertTrue(table.isUsingHeaders);
    }

    /**
     * How the letters in the window are rotated.
     *
     * @return The cosine and sine of the angle of each letter.
     */
    private static List<Vector2f> textRotations() {
        return DrawnShape.of(find("Tables").drawList).stream()
                .filter(shape -> shape.type() == DrawList.ElementType.TEXT)
                .map(shape -> new Vector2f(shape.points()[2], shape.points()[3]))
                .toList();
    }

    @Test
    void testAngledHeaderTextIsRotated() throws IOException {
        loadTestFont();
        Runnable ui =
                tableUI(
                        "Angled",
                        2,
                        TableFlags.SIZING_FIXED_FIT | TableFlags.BORDERS,
                        () -> {
                            IkGui.tableSetupColumn("Name");
                            IkGui.tableSetupColumn("Angled", TableColumnFlags.ANGLED_HEADER);
                            IkGui.tableAngledHeadersRow();
                            IkGui.tableHeadersRow();
                            IkGui.tableNextRow();
                            IkGui.tableNextColumn();
                            IkGui.text("Row");
                        });
        frames(3, ui);

        final List<Vector2f> rotations = textRotations();
        final float angle =
                (float) Math.toRadians(context.style.variable.tableAngledHeadersAngle)
                        - (float) (Math.PI * 0.5);
        int rotated = 0;
        int upright = 0;
        for (Vector2f rotation : rotations) {
            if (Math.abs(rotation.x - 1) < DELTA && Math.abs(rotation.y) < DELTA) {
                upright++;
            } else {
                assertEquals(Math.cos(angle), rotation.x, DELTA);
                assertEquals(Math.sin(angle), rotation.y, DELTA);
                rotated++;
            }
        }
        // "Angled" is drawn rotated, the other text is upright
        assertEquals("Angled".length(), rotated);
        assertTrue(upright > 0);
    }

    @Test
    void testTableTextWithFont() throws IOException {
        loadTestFont();
        final float[] textWidth = {0};
        Runnable ui =
                tableUI(
                        "Text",
                        2,
                        TableFlags.SIZING_FIXED_FIT,
                        () -> {
                            IkGui.tableNextRow();
                            IkGui.tableNextColumn();
                            IkGui.text("Some text");
                            textWidth[0] = IkGui.getItemRectSize().x;
                            IkGui.tableNextColumn();
                            IkGui.text("x");
                        });
        frames(4, ui);
        // Fixed fit columns size to their contents
        assertTrue(textWidth[0] > 0);
        assertEquals(textWidth[0], table.columns[0].widthGiven, 1.0f);
        assertFalse(textRotations().isEmpty());
    }
}
