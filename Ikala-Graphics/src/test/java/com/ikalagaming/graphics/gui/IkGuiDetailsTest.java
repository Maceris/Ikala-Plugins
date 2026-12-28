package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.DrawData;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.data.IkInt;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.data.InputTextState;
import com.ikalagaming.graphics.gui.data.ListClipper;
import com.ikalagaming.graphics.gui.data.TabBar;
import com.ikalagaming.graphics.gui.data.Table;
import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.Direction;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.enums.SliderDataType;
import com.ikalagaming.graphics.gui.enums.StyleVariable;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;
import com.ikalagaming.graphics.gui.flags.DockNodeFlags;
import com.ikalagaming.graphics.gui.flags.HoveredFlags;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.TabBarFlags;
import com.ikalagaming.graphics.gui.flags.TabItemFlags;
import com.ikalagaming.graphics.gui.flags.TableColumnFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.gui.flags.TreeNodeFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.gui.util.RectFloat;

import org.joml.Vector2f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Tests for smaller details of how widgets, windows and the mouse behave and look. Headless. */
class IkGuiDetailsTest extends IkGuiHeadless {
    /** How much precision we expect in float comparisons. */
    private static final float DELTA = 0.001f;

    @BeforeEach
    void setUp() {
        context.io.configInputTrickleEventQueue = false;
    }

    /**
     * A shape in a draw list.
     *
     * @param type What it is.
     * @param points Its points, 4 numbers each. A rectangle has one: its center and its size.
     * @param color The color of its first detail.
     */
    private record Shape(int type, float[] points, int color) {
        private float centerY() {
            return points[1];
        }

        private float height() {
            return points[3];
        }
    }

    /**
     * The shapes added to a draw list that is still being filled.
     *
     * @param list The draw list.
     * @param from Where the commands to read start, in bytes.
     * @return The shapes added after that.
     */
    private static List<Shape> shapesSince(DrawList list, int from) {
        final List<Shape> shapes = new ArrayList<>();
        for (int offset = from;
                offset < list.commandBuffer.position();
                offset += DrawData.SIZE_OF_DRAW_COMMAND) {
            final int point = list.commandBuffer.getInt(offset) * DrawData.SIZE_OF_POINT;
            final int detail =
                    list.commandBuffer.getInt(offset + 4) * DrawData.SIZE_OF_POINT_DETAIL;
            final float[] points = new float[list.commandBuffer.getInt(offset + 8) * 4];
            for (int i = 0; i < points.length; ++i) {
                points[i] = list.pointBuffer.getFloat(point + i * Float.BYTES);
            }
            shapes.add(
                    new Shape(
                            list.commandBuffer.getInt(offset + 16),
                            points,
                            list.pointDetailBuffer.getInt(detail + 2 * Float.BYTES)));
        }
        return shapes;
    }

    /** Begin a window of a fixed size at 100, 100. */
    private static void beginHost(int windowFlags) {
        IkGui.setNextWindowPos(100, 100, Condition.ALWAYS);
        IkGui.setNextWindowSize(400, 300, Condition.ALWAYS);
        IkGui.begin("Host", null, windowFlags);
    }

    private static Runnable host(Runnable body) {
        return () -> {
            beginHost(WindowFlags.NONE);
            body.run();
            IkGui.end();
        };
    }

    private Window find(String name) {
        final Window window = IkGuiInternal.findWindowByName(name);
        assertNotNull(window, "No window named " + name);
        return window;
    }

    // ---------------------------------------------------------------------------------------------
    // Mouse
    // ---------------------------------------------------------------------------------------------

    @Test
    void testRestingHandCountsAsStationary() {
        moveMouse(300, 300);
        frames(2, () -> {});
        for (int i = 1; i <= 10; ++i) {
            moveMouse(300 + (i & 1) * 2, 300);
            frame(() -> {});
        }
        assertTrue(context.io.mouseStationaryTimer >= 10 * FRAME_TIME);

        moveMouse(310, 300);
        frame(() -> {});
        assertEquals(0, context.io.mouseStationaryTimer);
    }

    @Test
    void testRepeatedClickCountsOnceWhileTheClockStandsStill() {
        final int[] clicks = new int[1];
        final Runnable ui =
                () -> {
                    if (IkGui.isMouseClicked(MouseButton.LEFT, true)) {
                        ++clicks[0];
                    }
                };
        frame(ui);
        mouseButton(MouseButton.LEFT, true);
        frame(ui);
        for (int i = 0; i < 5; ++i) {
            // Over 1000 frames a second, several frames share a millisecond
            frame(0, ui);
        }
        assertEquals(1, clicks[0]);

        frames(100, ui);
        assertTrue(clicks[0] > 5, "Holding it still repeats");
    }

    @Test
    void testRepeatedKeyCountsOnceWhileTheClockStandsStill() {
        final int[] amount = new int[1];
        final Runnable ui = () -> amount[0] += IkGui.getKeyPressedAmount(Key.SPACE, 200, 50);
        frame(ui);
        context.io.addKeyEvent(Key.SPACE, true);
        frame(ui);
        for (int i = 0; i < 5; ++i) {
            frame(0, ui);
        }
        assertEquals(1, amount[0]);
    }

    @Test
    void testWindowHoveredForTooltipWaitsForTheMouseToRest() {
        final boolean[] hovered = new boolean[2];
        final Runnable ui =
                host(
                        () -> {
                            hovered[0] = IkGui.isWindowHovered(HoveredFlags.NONE);
                            hovered[1] = IkGui.isWindowHovered(HoveredFlags.FOR_TOOLTIP);
                        });
        frames(2, ui);
        moveMouse(300, 300);
        frame(ui);
        assertTrue(hovered[0]);
        assertFalse(hovered[1]);
        frames(100, ui);
        assertTrue(hovered[1]);
    }

    @Test
    void testScrollbarReachedAtTheEdgeOfTheScreen() {
        final Runnable ui =
                () -> {
                    IkGui.setNextWindowPos(0, 0, Condition.ALWAYS);
                    IkGui.setNextWindowSize(1280, 720, Condition.ALWAYS);
                    IkGui.begin("Full", null, WindowFlags.NO_TITLE_BAR | WindowFlags.NO_RESIZE);
                    IkGui.dummy(10, 3000);
                    IkGui.end();
                };
        frames(3, ui);
        final Window window = find("Full");
        assertTrue(window.scrollbarY);
        assertTrue(context.style.variable.windowBorderSize > 0, "Has a border to click");

        moveMouse(1279, 300);
        frame(ui);
        mouseButton(MouseButton.LEFT, true);
        frame(ui);
        assertEquals(window.getID("#SCROLLY"), context.activeID);
    }

    // ---------------------------------------------------------------------------------------------
    // Navigation
    // ---------------------------------------------------------------------------------------------

    @Test
    void testPickedWindowIsDrawnAboveTheOthers() {
        context.io.configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD;
        final Runnable ui =
                () -> {
                    for (String name : new String[] {"First", "Second", "Third"}) {
                        IkGui.setNextWindowPos(100, 100, Condition.FIRST_USE_EVER);
                        IkGui.setNextWindowSize(300, 200, Condition.FIRST_USE_EVER);
                        IkGui.begin(name);
                        IkGui.button("Button");
                        IkGui.end();
                    }
                };
        frames(3, ui);
        context.io.addKeyEvent(Key.LEFT_CTRL, true);
        context.io.addKeyEvent(Key.MOD_CTRL, true);
        frame(ui);
        context.io.addKeyEvent(Key.TAB, true);
        frame(ui);
        context.io.addKeyEvent(Key.TAB, false);
        frames(30, ui);

        final Window target = context.navWindowingTarget;
        assertNotNull(target);
        assertNotSameWindow(target, find("Third"));
        final List<DrawList> lists = context.mainViewport.drawData.drawLists;
        final int targetIndex = lists.indexOf(target.drawList);
        assertTrue(targetIndex > lists.indexOf(find("Third").drawList));
        assertNotNull(context.navWindowingListWindow);
        assertTrue(lists.indexOf(context.navWindowingListWindow.drawList) > targetIndex);
        assertEquals(1, lists.stream().filter(list -> list == target.drawList).count());
    }

    private static void assertNotSameWindow(Window first, Window second) {
        assertNotEquals(first.name, second.name);
    }

    @Test
    void testMovingToATabScrollsItIntoView() {
        context.io.configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD;
        final TabBar[] bar = new TabBar[1];
        final int[] firstTabID = new int[1];
        final Runnable ui =
                host(
                        () -> {
                            if (IkGui.beginTabBar("Tabs", TabBarFlags.FITTING_POLICY_SCROLL)) {
                                bar[0] = context.currentTabBar;
                                for (int i = 0; i < 12; ++i) {
                                    if (IkGui.beginTabItem("A longer tab name " + i)) {
                                        IkGui.endTabItem();
                                    }
                                    if (i == 0) {
                                        firstTabID[0] = context.lastItemData.id;
                                    }
                                }
                                IkGui.endTabBar();
                            }
                        });
        frames(3, ui);
        IkGuiImplNav.setFocusID(firstTabID[0], find("Host"));
        frame(ui);
        assertEquals(0.0f, bar[0].scrollingTarget, DELTA);
        for (int i = 0; i < 6; ++i) {
            press(Key.ARROW_RIGHT, ui);
        }
        frames(60, ui);
        assertNotEquals(firstTabID[0], context.navID);
        assertTrue(bar[0].scrollingTarget > 100, "Scrolled to " + bar[0].scrollingTarget);
    }

    @Test
    void testMultiLineBoxWithoutScrollbarCanBeEntered() {
        final IkString text = new IkString("Short", 32);
        final Runnable ui = host(() -> IkGui.inputTextMultiline("Box", text));
        frames(3, ui);
        final Window box =
                context.windowDisplayOrder.stream()
                        .filter(window -> window.name.contains("Box"))
                        .findFirst()
                        .orElseThrow();
        assertFalse(box.scrollbarY);
        assertNotEquals(0, box.navLayersActiveMask);
    }

    // ---------------------------------------------------------------------------------------------
    // Windows and scrolling
    // ---------------------------------------------------------------------------------------------

    @Test
    void testScrollHereAfterAListClipperReachesTheEnd() {
        final int rows = 5000;
        final Runnable ui =
                host(
                        () -> {
                            final ListClipper clipper = new ListClipper();
                            clipper.begin(rows);
                            while (clipper.step()) {
                                for (int i = clipper.displayStart; i < clipper.displayEnd; ++i) {
                                    IkGui.text("Row");
                                }
                            }
                            clipper.end();
                            IkGui.setScrollHereY(1.0f);
                        });
        frames(3, ui);
        final Window window = find("Host");
        assertTrue(window.scrollMax.y > 0);
        assertEquals(window.scrollMax.y, window.scrollPosition.y, 1.0f);
    }

    @Test
    void testUnsavedMarkerHasItsOwnColor() {
        final int marker = Color.rgba(12, 34, 56, 255);
        IkGui.pushStyleColor(ColorType.UNSAVED_MARKER, marker);
        final boolean[] found = new boolean[1];
        final Runnable ui =
                () -> {
                    beginHost(WindowFlags.UNSAVED_DOCUMENT);
                    found[0] =
                            shapesSince(context.windowCurrent.drawList, 0).stream()
                                    .anyMatch(shape -> shape.color() == marker);
                    IkGui.end();
                };
        frames(2, ui);
        IkGui.popStyleColor();
        assertTrue(found[0]);
    }

    @Test
    void testPoppingAnUnloadedFontRestoresTheSize() throws IOException {
        final byte[] data;
        try (InputStream stream = getClass().getResourceAsStream("/fonts/NotoSans.ttf")) {
            assertNotNull(stream, "Missing test font");
            data = stream.readAllBytes();
        }
        assertTrue(context.io.fonts.loadFont("First", data));
        assertTrue(context.io.fonts.loadFont("Second", data));
        IkGui.setFont("First", 16);
        final int size = context.fontSize;
        IkGui.pushFont("Second", 40);
        assertEquals(40, context.fontSize);
        context.io.fonts.unloadFont("First");
        IkGui.popFont();
        assertEquals(size, context.fontSize);
    }

    // ---------------------------------------------------------------------------------------------
    // Popups and combos
    // ---------------------------------------------------------------------------------------------

    @Test
    void testClosingAPopupHidesTheFocusOutlineForAFrame() {
        final boolean[] close = new boolean[1];
        final boolean[] hidden = new boolean[1];
        final Runnable ui =
                host(
                        () -> {
                            if (IkGui.button("Open")) {
                                IkGui.openPopup("Popup");
                            }
                            if (IkGui.beginPopup("Popup")) {
                                IkGui.text("Contents");
                                if (close[0]) {
                                    IkGui.closeCurrentPopup();
                                    hidden[0] = context.navFocusedWindow.navHideHighlightOneFrame;
                                }
                                IkGui.endPopup();
                            }
                        });
        frames(2, ui);
        click(115, 135, ui);
        assertEquals(1, context.openPopupStack.size());
        close[0] = true;
        frame(ui);
        assertTrue(hidden[0]);
    }

    @Test
    void testTooltipForKeyboardFocusOnlyAvoidsTheItem() {
        final Runnable ui =
                host(
                        () -> {
                            IkGui.button("Button");
                            IkGui.beginTooltip();
                            IkGui.text("Tooltip");
                            IkGui.endTooltip();
                        });
        moveMouse(120, 140);
        frames(3, ui);
        final Window tooltip =
                context.windowDisplayOrder.stream()
                        .filter(window -> (window.flags & WindowFlags.INTERNAL_TOOLTIP) != 0)
                        .findFirst()
                        .orElseThrow();
        context.navCursorVisible = true;
        context.navHighlightItemUnderNav = true;
        // Navigation that moves the mouse has a cursor to avoid
        context.io.configNavMoveSetMousePosition = true;
        tooltip.autoPosLastDirection = Direction.NONE;
        final Vector2f withCursor =
                IkGuiImplPopups.findBestWindowPosForPopup(tooltip, new Vector2f());
        context.io.configNavMoveSetMousePosition = false;
        tooltip.autoPosLastDirection = Direction.NONE;
        final Vector2f withoutCursor =
                IkGuiImplPopups.findBestWindowPosForPopup(tooltip, new Vector2f());
        assertNotEquals(withCursor, withoutCursor);
    }

    @Test
    void testComboInsideAComboKeepsTheOuterPreview() {
        final RectFloat before = new RectFloat();
        final RectFloat after = new RectFloat();
        final float[] outerButton = new float[2];
        final float[] innerButton = new float[2];
        final boolean[] innerOpen = new boolean[1];
        final Runnable ui =
                host(
                        () -> {
                            final boolean open = IkGui.beginCombo("Outer", "One");
                            before.set(context.comboPreviewData.previewRect);
                            if (open) {
                                IkGui.setNextItemWidth(80);
                                innerOpen[0] = IkGui.beginCombo("Inner", "Two");
                                if (innerOpen[0]) {
                                    IkGui.selectable("Choice");
                                    IkGui.endCombo();
                                }
                                innerButton[0] = IkGui.getItemRectMinX() + 5;
                                innerButton[1] = IkGui.getItemRectMinY() + 5;
                                IkGui.endCombo();
                            }
                            after.set(context.comboPreviewData.previewRect);
                            outerButton[0] = IkGui.getItemRectMinX() + 5;
                            outerButton[1] = IkGui.getItemRectMinY() + 5;
                        });
        frames(2, ui);
        click(outerButton[0], outerButton[1], ui);
        frames(2, ui);
        click(innerButton[0], innerButton[1], ui);
        frames(2, ui);
        assertTrue(innerOpen[0]);
        assertEquals(before.getLeft(), after.getLeft(), DELTA);
        assertEquals(before.getBottom(), after.getBottom(), DELTA);
    }

    // ---------------------------------------------------------------------------------------------
    // Trees and tabs
    // ---------------------------------------------------------------------------------------------

    @Test
    void testRequestInASkippedColumnDoesNotReachTheNextNode() {
        final boolean[] open = new boolean[1];
        frame(
                host(
                        () -> {
                            // As a table does for a column that is out of view
                            context.windowCurrent.skipItems = true;
                            IkGui.setNextItemOpen(true);
                            IkGui.setNextItemStorageID(1234);
                            assertFalse(IkGui.treeNode("Skipped"));
                            context.windowCurrent.skipItems = false;
                            assertEquals(0, context.nextItemData.fieldFlags);
                            open[0] = IkGui.treeNode("Shown");
                            if (open[0]) {
                                IkGui.treePop();
                            }
                        }));
        assertFalse(open[0]);
    }

    @Test
    void testTreeNodeNextToATallItemFitsItsText() {
        final float[] beside = new float[2];
        final float[] lowered = new float[2];
        final float[] top = new float[2];
        frame(
                host(
                        () -> {
                            IkGui.dummy(50, 60);
                            IkGui.sameLine();
                            top[0] = IkGui.getCursorScreenPos().y;
                            IkGui.treeNodeEx("Beside", TreeNodeFlags.LEAF);
                            beside[0] = IkGui.getItemRectMinY();
                            beside[1] = IkGui.getItemRectMaxY();
                            IkGui.treePop();
                            // An item whose text is further down than the padding of the node
                            IkGui.dummy(50, 60);
                            IkGui.sameLine();
                            context.windowCurrent.baseOffsetCurrentLine = 20;
                            top[1] = IkGui.getCursorScreenPos().y;
                            IkGui.treeNodeEx("Lowered", TreeNodeFlags.LEAF);
                            lowered[0] = IkGui.getItemRectMinY();
                            lowered[1] = IkGui.getItemRectMaxY();
                            IkGui.treePop();
                        }));
        final float textHeight = IkGuiImplLayout.getTextLineHeight();
        final float padding = context.style.variable.framePadding.y;
        assertEquals(textHeight, beside[1] - beside[0], DELTA);
        assertEquals(top[0], beside[0], DELTA);
        assertEquals(textHeight + padding * 2, lowered[1] - lowered[0], DELTA);
        assertEquals(top[1] + 20 - padding, lowered[0], DELTA);
    }

    @Test
    void testBarWithOnlyLeadingTabsCanScroll() {
        final TabBar[] bar = new TabBar[1];
        final Runnable ui =
                host(
                        () -> {
                            if (IkGui.beginTabBar("Tabs", TabBarFlags.FITTING_POLICY_SCROLL)) {
                                bar[0] = context.currentTabBar;
                                for (int i = 0; i < 10; ++i) {
                                    if (IkGui.beginTabItem(
                                            "A leading tab " + i, null, TabItemFlags.LEADING)) {
                                        IkGui.endTabItem();
                                    }
                                }
                                IkGui.endTabBar();
                            }
                        });
        frames(3, ui);
        for (var tab : bar[0].tabs) {
            bar[0].nextSelectedTabID = tab.id;
            frame(ui);
            assertEquals(tab.id, bar[0].selectedTabID);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Numbers
    // ---------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
        "BYTE, FF, %02X, -1",
        "BYTE, 7F, %02X, 127",
        "BYTE, 377, %03o, -1",
        "SHORT, 8000, %04X, -32768",
        "SHORT, 177777, %06o, -1",
        "INT, FFFFFFFF, %08X, -1",
        "INT, 37777777777, %011o, -1",
        "LONG, FFFFFFFFFFFFFFFE, %016X, -2",
        "LONG, 1777777777777777777777, %022o, -1",
        "BYTE, 300, %d, 127",
        "INT, 100000000, %08X, 2147483647",
    })
    void testNumbersInOtherBasesAreReadAsShown(
            SliderDataType type, String text, String format, long expected) {
        final Object data =
                switch (type) {
                    case BYTE -> new byte[1];
                    case SHORT -> new short[1];
                    case INT -> new int[1];
                    default -> new long[1];
                };
        IkGuiImplInputText.dataTypeApplyFromText(text, type, data, 0, format, null);
        assertEquals(expected, IkGuiImplSliders.readLong(type, data, 0));
    }

    @Test
    void testNumberFieldsShareTheirTextWithoutMixingItUp() {
        final float[] first = {1.5f};
        final float[] second = {2.5f};
        final float[] at = new float[2];
        final Runnable ui =
                host(
                        () -> {
                            IkGui.inputFloat("First", first);
                            at[0] = IkGui.getItemRectMinX() + 5;
                            at[1] = IkGui.getItemRectMinY() + 5;
                            IkGui.inputFloat("Second", second);
                        });
        frames(2, ui);
        click(at[0], at[1], ui);
        context.io.addInputCharacters("7");
        frames(2, ui);
        press(Key.ENTER, ui);
        frames(2, ui);
        assertEquals(7.0f, first[0], DELTA);
        assertEquals(2.5f, second[0], DELTA);
    }

    @Test
    void testStepButtonsUseEachFieldsOwnStep() {
        final float[] first = {1.0f};
        final int[] second = {10};
        final float[] plus = new float[4];
        final Runnable ui =
                host(
                        () -> {
                            IkGui.inputFloat("First", first, 0.25f, 5.0f);
                            plus[0] = IkGui.getItemRectMaxX();
                            plus[1] = IkGui.getItemRectMinY() + 5;
                            IkGui.inputInt("Second", second, 3, 100);
                            plus[2] = IkGui.getItemRectMaxX();
                            plus[3] = IkGui.getItemRectMinY() + 5;
                        });
        frames(2, ui);
        // Left of the label, which the group includes
        final Vector2f label = new Vector2f();
        final float spacing = context.style.variable.itemInnerSpacing.x;
        IkGui.calcTextSize(label, "First");
        click(plus[0] - label.x - spacing - 5, plus[1], ui);
        assertEquals(1.25f, first[0], DELTA);
        IkGui.calcTextSize(label, "Second");
        click(plus[2] - label.x - spacing - 5, plus[3], ui);
        assertEquals(13, second[0]);
        assertEquals(1.25f, first[0], DELTA);
    }

    // ---------------------------------------------------------------------------------------------
    // Text
    // ---------------------------------------------------------------------------------------------

    @Test
    void testPasswordIsHiddenBothActiveAndNot() {
        final IkString text = new IkString("secret", 32);
        final float[] at = new float[2];
        final Runnable ui =
                host(
                        () -> {
                            IkGui.inputText("Field", text, InputTextFlags.PASSWORD);
                            at[0] = IkGui.getItemRectMinX() + 5;
                            at[1] = IkGui.getItemRectMinY() + 5;
                        });
        frames(2, ui);
        click(at[0], at[1], ui);
        context.io.addInputCharacters("!");
        frames(2, ui);
        assertEquals("*******", context.inputTextState.getDisplayText());
        assertEquals("secret!".length(), text.get().length());
        assertEquals(text.get(), context.inputTextState.getText());
    }

    // ---------------------------------------------------------------------------------------------
    // Looks
    // ---------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"1", "2", "3", "4"})
    void testSeparatorTextLineIsOnWholePixels(float thickness) {
        final float[] line = new float[2];
        final float[] item = new float[2];
        frame(
                host(
                        () -> {
                            IkGui.pushStyleVarFloat(
                                    StyleVariable.SEPARATOR_TEXT_BORDER_SIZE, thickness);
                            final DrawList list = context.windowCurrent.drawList;
                            final int from = list.commandBuffer.position();
                            IkGui.separatorText("##empty");
                            final Shape shape = shapesSince(list, from).getFirst();
                            line[0] = shape.centerY() - shape.height() / 2;
                            line[1] = shape.height();
                            item[0] = IkGui.getItemRectMinY();
                            item[1] = IkGui.getItemRectMaxY();
                            IkGui.popStyleVar();
                        }));
        assertEquals(thickness, line[1], DELTA);
        // Half the thickness, rounded down, goes above the pixel after the middle
        final float middle = (float) Math.floor((item[0] + item[1]) / 2) + 1;
        assertEquals(middle - (float) Math.floor(thickness / 2), line[0], DELTA);
    }

    @Test
    void testAngledHeaderBordersMeetTheColumnBorders() {
        final float[] borders = new float[2];
        final float[] columns = new float[2];
        final Runnable ui =
                host(
                        () -> {
                            if (!IkGui.beginTable("Table", 2, TableFlags.BORDERS)) {
                                return;
                            }
                            IkGui.tableSetupColumn("One", TableColumnFlags.ANGLED_HEADER);
                            IkGui.tableSetupColumn("Two", TableColumnFlags.ANGLED_HEADER);
                            final DrawList list = context.windowCurrent.drawList;
                            IkGui.tableAngledHeadersRow();
                            final Table table = context.currentTable;
                            columns[0] = table.columns[0].maxX + table.borderSize / 2;
                            columns[1] = table.columns[1].maxX + table.borderSize / 2;
                            final int line = DrawList.ElementType.LINE_STRAIGHT.getTypeID();
                            final List<Shape> lines =
                                    shapesSince(list, 0).stream()
                                            .filter(shape -> shape.type() == line)
                                            .toList();
                            // The last two, as the title bar has an arrow made of lines
                            if (lines.size() >= 2) {
                                borders[0] = lines.get(lines.size() - 2).points()[0];
                                borders[1] = lines.getLast().points()[0];
                            }
                            IkGui.endTable();
                        });
        frames(3, ui);
        assertTrue(columns[0] > 0);
        assertEquals(columns[0], borders[0], DELTA);
        assertEquals(columns[1], borders[1], DELTA);
    }

    @Test
    void testKeyboardPreviewShowsCapsLock() {
        final int[] shapes = new int[2];
        final int[] round = new int[1];
        final Runnable ui =
                host(
                        () -> {
                            final DrawList list = context.windowCurrent.drawList;
                            final int from = list.commandBuffer.position();
                            IkGuiImplMetrics.debugRenderKeyboardPreview(list);
                            shapes[round[0]] = shapesSince(list, from).size();
                        });
        frames(2, ui);
        round[0] = 1;
        context.io.addKeyEvent(Key.CAPS_LOCK, true);
        frame(ui);
        assertEquals(shapes[0] + 1, shapes[1]);
    }

    @Test
    void testDropHighlightFadesWithTheWindow() {
        final int target = Color.rgba(10, 20, 30, 200);
        final int[] colors = new int[1];
        frame(
                () -> {
                    IkGui.pushStyleColor(ColorType.DRAG_DROP_TARGET, target);
                    IkGui.pushStyleVarFloat(StyleVariable.ALPHA, 0.5f);
                    final DrawList list = new DrawList("Test");
                    IkGuiImplDragDrop.renderDragDropTargetRectEx(
                            list, new RectFloat(0, 0, 50, 50), 0);
                    colors[0] = shapesSince(list, 0).getLast().color();
                    IkGui.popStyleVar();
                    IkGui.popStyleColor();
                });
        assertEquals(Color.rgba(10, 20, 30, 100), colors[0]);
    }

    // ---------------------------------------------------------------------------------------------
    // Logging
    // ---------------------------------------------------------------------------------------------

    @Test
    void testTextAfterAChildWindowIsLoggedOnItsOwnLine() {
        frame(
                host(
                        () -> {
                            IkGuiInternal.logToBuffer(-1);
                            IkGui.beginChild("Child", 200, 60);
                            // Scrolled out of view, further down than the text after the child
                            IkGui.setCursorPosY(200);
                            IkGui.text("Inside");
                            IkGui.endChild();
                            IkGui.text("After");
                            IkGui.logFinish();
                        }));
        assertEquals("Inside\nAfter\n", context.logBuffer.toString());
    }

    @Test
    void testTitleOfADockedWindowIsLogged() {
        context.io.configFlags |= ConfigFlags.DOCKING_ENABLE;
        final int[] node = new int[1];
        final boolean[] shown = new boolean[1];
        final Runnable ui =
                () -> {
                    if (node[0] == 0) {
                        node[0] = IkGuiInternal.dockBuilderAddNode(0, DockNodeFlags.NONE);
                        IkGuiInternal.dockBuilderSetNodePos(node[0], 100, 100);
                        IkGuiInternal.dockBuilderSetNodeSize(node[0], 300, 200);
                        IkGuiInternal.dockBuilderDockWindow("Docked", node[0]);
                        IkGuiInternal.dockBuilderDockWindow("Other", node[0]);
                        IkGuiInternal.dockBuilderFinish(node[0]);
                    }
                    context.logBuffer.setLength(0);
                    IkGuiInternal.logToBuffer(-1);
                    IkGui.begin("Docked");
                    shown[0] = !context.windowCurrent.skipItems;
                    IkGui.logFinish();
                    IkGui.end();
                    IkGui.begin("Other");
                    IkGui.end();
                };
        frames(3, ui);
        IkGui.setWindowFocus("Docked");
        frames(3, ui);
        assertTrue(find("Docked").dockIsActive);
        assertTrue(shown[0]);
        assertEquals("Docked", context.logBuffer.toString().strip());
    }

    @Test
    void testDisplayTextsOfPasswordsAreShared() {
        assertSame(InputTextState.passwordText("abc"), InputTextState.passwordText("xyz"));
        assertEquals(300, InputTextState.passwordText("a".repeat(300)).length());
    }

    @Test
    void testArrayComboPicksItems() {
        final IkInt chosen = new IkInt(0);
        final String[] items = {"Zero", "One", "Two"};
        final float[] at = new float[2];
        final Runnable ui =
                host(
                        () -> {
                            IkGui.combo("Combo", chosen, items);
                            at[0] = IkGui.getItemRectMinX() + 5;
                            at[1] = IkGui.getItemRectMinY() + 5;
                        });
        frames(2, ui);
        click(at[0], at[1], ui);
        frames(2, ui);
        final Window popup = context.openPopupStack.getLast().window;
        final float rowHeight = IkGuiImplLayout.getTextLineHeightWithSpacing();
        click(popup.position.x + 15, popup.position.y + popup.padding.y + rowHeight * 2 + 3, ui);
        assertEquals(2, chosen.get());
    }
}
