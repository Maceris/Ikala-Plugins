package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.Allocations;
import com.ikalagaming.graphics.gui.callback.GuiInputTextCallback;
import com.ikalagaming.graphics.gui.data.GuiInputTextCallbackData;
import com.ikalagaming.graphics.gui.data.IkBoolean;
import com.ikalagaming.graphics.gui.data.IkInt;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.Direction;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.ColorEditFlags;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;
import com.ikalagaming.graphics.gui.flags.DockNodeFlags;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.MultiSelectFlags;
import com.ikalagaming.graphics.gui.flags.TabItemFlags;
import com.ikalagaming.graphics.gui.flags.TableColumnFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.gui.flags.TreeNodeFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * How much IkGui allocates per frame for each widget family, once warmed up, held to a budget so
 * allocations don't creep back. Each family draws a steady scene with fixed labels, so only IkGui
 * allocates, with the mouse resting over it so hover paths run. Every family allocates nothing,
 * save where the scene's own text changes each frame.
 *
 * @see Allocations
 */
@Tag("slow")
class IkGuiAllocationTest extends IkGuiHeadless {
    /**
     * The widget families, with their budgets in bytes per frame: zero for every one that shows the
     * same thing each frame, so a change that makes a family allocate fails.
     */
    enum Family {
        EMPTY_WINDOW(0),
        BUTTONS(0),
        CHECKBOXES_AND_RADIOS(0),
        SELECTABLES(0),
        TREES(0),
        TABLES(0),
        FROZEN_TABLE(0),
        MULTI_SELECT(0),
        SLIDERS_AND_DRAGS(0),
        INPUT_TEXT(0),
        COLOR_EDIT(0),
        COLOR_PICKER(0),
        COMBO_AND_LIST(0),
        MENU_BAR(0),
        POPUP_AND_TOOLTIP(0),
        TAB_BAR(0),
        CHILD_SCROLLING(0),
        DOCKING(0),
        PLOTS_AND_PROGRESS(0),
        NUMBER_FIELDS(0),
        COLOR_PICKER_3(0),
        COLOR_PICKER_ORIGINAL(0),
        TEXT_LINKS(0),
        CLOSABLE_TABS(0),
        CLOSABLE_HEADERS(0),
        OPEN_MENUS(0),
        ARRAY_COMBO(0),
        OPEN_ARRAY_COMBO(0),
        PASSWORD(0),
        ACTIVE_TEXT(0),
        HELD_KEY(0),
        FLOATING_DOCK_NODES(0),
        DOCK_PREVIEW(0),
        DIMMED_BY_MODAL(0),
        WINDOW_LIST(0),
        ANGLED_HEADERS(0),
        /** The edited text, as a new string, and how to undo the edit. */
        TYPING(160),
        MOVING_CURSOR(0),
        /** The new color's hex text, and those of its numbers not shown lately. */
        DRAGGED_COLOR(320),
        DRAGGED_COLOR_FIELD(0);

        /** The most it may allocate per frame, in bytes. */
        final long budget;

        Family(long budget) {
            this.budget = budget;
        }
    }

    private final float[] value = {0.5f};
    private final float[] color = {0.2f, 0.4f, 0.6f, 1};
    private final IkString text = new IkString("Some text", 64);
    private final IkString lines = new IkString("One\nTwo\nThree", 64);
    private final IkInt listItem = new IkInt(1);
    private final boolean[] selected = new boolean[20];
    private static final String[] ITEMS = {"Apple", "Banana", "Cherry", "Date"};
    private static final String[] ROW_LABELS = new String[40];
    private static final String[] CELL_LABELS = new String[40 * 3];

    static {
        for (int i = 0; i < ROW_LABELS.length; ++i) {
            ROW_LABELS[i] = "Row " + i;
        }
        for (int i = 0; i < CELL_LABELS.length; ++i) {
            CELL_LABELS[i] = "Cell " + i;
        }
    }

    /** Skip where the allocation counts would mean nothing. */
    @BeforeAll
    static void requireMeaningfulCounts() {
        Allocations.requireMeaningfulCounts();
    }

    @BeforeEach
    void setUp() {
        context.io.configFlags |= ConfigFlags.DOCKING_ENABLE;
        // A frame takes all of its input, so none piles up
        context.io.configInputTrickleEventQueue = false;
        // Resting over the scene's first widgets
        moveMouse(140, 150);
    }

    @ParameterizedTest
    @EnumSource(Family.class)
    void eachFamilyStaysWithinItsBudget(Family family) {
        final Runnable ui = () -> scene(family);
        prepare(family, ui);
        final long best =
                Allocations.perRun(
                        () -> {
                            input(family);
                            frame(ui);
                        });
        checkPrepared(family);
        System.out.printf(
                "Allocation %s: %d bytes per frame (budget %d)%n", family, best, family.budget);
        assertTrue(
                best <= family.budget,
                family
                        + " allocates "
                        + best
                        + " bytes per frame, over its budget of "
                        + family.budget);
    }

    /**
     * Send a frame's input, for the families that measure handling it.
     *
     * @param family The family.
     */
    private void input(Family family) {
        ++step;
        final boolean odd = (step & 1) == 1;
        switch (family) {
            case TYPING -> {
                // A character and taking it back, so the text stays short
                if (odd) {
                    context.io.addInputCharacter('x');
                }
                context.io.addKeyEvent(Key.BACKSPACE, !odd);
            }
            case MOVING_CURSOR -> {
                context.io.addKeyEvent(Key.ARROW_LEFT, odd);
                context.io.addKeyEvent(Key.ARROW_RIGHT, !odd);
            }
                // Different places for many frames, so the colors' texts are ones not shown lately
            case DRAGGED_COLOR -> moveMouse(itemX + (step * 7) % 97, itemY + (step * 13) % 101);
            case DRAGGED_COLOR_FIELD -> moveMouse(itemX + (step * 7) % 97, itemY);
            default -> {
                // Drawn as it is
            }
        }
    }

    /**
     * Bring a scene that shows something open, active or dragged into that state.
     *
     * @param family The family.
     * @param ui Draws its scene.
     */
    private void prepare(Family family, Runnable ui) {
        switch (family) {
            case OPEN_MENUS -> {
                frames(3, ui);
                click(menuX, menuY, ui);
                frames(3, ui);
                moveMouse(subMenuX, subMenuY);
                // Hovering opens it after a while
                frames(60, ui);
            }
            case DRAGGED_COLOR, DRAGGED_COLOR_FIELD -> {
                frames(3, ui);
                moveMouse(itemX, itemY);
                frame(ui);
                mouseDown();
                frames(2, ui);
            }
            case OPEN_ARRAY_COMBO, PASSWORD, ACTIVE_TEXT, TYPING, MOVING_CURSOR -> {
                frames(3, ui);
                click(itemX, itemY, ui);
                frames(3, ui);
            }
            case HELD_KEY -> {
                context.io.addKeyEvent(Key.SPACE, true);
                frames(60, ui);
            }
            case DOCK_PREVIEW -> {
                frames(3, ui);
                // The title bar of the loose window
                moveMouse(DRAGGED_X + 60, DRAGGED_Y + 8);
                frame(ui);
                mouseDown();
                frames(2, ui);
                moveMouse(300, 300);
                frames(5, ui);
            }
            case WINDOW_LIST -> {
                context.io.configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD;
                frames(3, ui);
                context.io.addKeyEvent(Key.LEFT_CTRL, true);
                context.io.addKeyEvent(Key.MOD_CTRL, true);
                frame(ui);
                context.io.addKeyEvent(Key.TAB, true);
                frame(ui);
                context.io.addKeyEvent(Key.TAB, false);
                frames(60, ui);
            }
            default -> {
                // Drawn as it is
            }
        }
    }

    /**
     * Check that a scene really showed what its family measures.
     *
     * @param family The family.
     */
    private void checkPrepared(Family family) {
        final Window scene = find("Scene");
        final boolean shown =
                switch (family) {
                    case OPEN_MENUS -> context.openPopupStack.size() == 2;
                    case OPEN_ARRAY_COMBO, DIMMED_BY_MODAL -> context.openPopupStack.size() == 1;
                    case PASSWORD,
                                    ACTIVE_TEXT,
                                    TYPING,
                                    MOVING_CURSOR,
                                    DRAGGED_COLOR,
                                    DRAGGED_COLOR_FIELD ->
                            context.activeID != 0;
                    case HELD_KEY -> repeats > 0;
                    case FLOATING_DOCK_NODES -> splitNodeID != 0;
                    case DOCK_PREVIEW -> context.dragDropActive;
                    case WINDOW_LIST -> context.navWindowingTarget != null;
                    case EMPTY_WINDOW -> scene.active;
                        // Wide enough for the menus
                    case MENU_BAR -> scene.menuBarOffset.x > 60;
                    case POPUP_AND_TOOLTIP -> context.openPopupStack.size() == 1;
                    case DOCKING -> find(ROW_LABELS[0]).dockIsActive;
                        // Anything that didn't begin would leave the window empty
                    default -> scene.contentSize.y > 0;
                };
        assertTrue(shown, family + " wasn't shown as meant");
    }

    /**
     * Draw a family's scene in a fixed window.
     *
     * @param family The family.
     */
    private void scene(Family family) {
        final boolean docking = family == Family.DOCKING;
        IkGui.setNextWindowPos(100, 100, Condition.ALWAYS);
        IkGui.setNextWindowSize(600, 500, Condition.ALWAYS);
        IkGui.begin(
                "Scene",
                null,
                family == Family.MENU_BAR ? WindowFlags.MENU_BAR : WindowFlags.NO_SAVED_SETTINGS);
        switch (family) {
            case EMPTY_WINDOW -> {
                // The frame and the window alone
            }
            case BUTTONS -> {
                for (int i = 0; i < 10; ++i) {
                    IkGui.button(ROW_LABELS[i]);
                }
            }
            case CHECKBOXES_AND_RADIOS -> {
                for (int i = 0; i < 8; ++i) {
                    IkGui.checkbox(ROW_LABELS[i], (i & 1) == 0);
                    IkGui.radioButton(CELL_LABELS[i], i == 2);
                }
            }
            case SELECTABLES -> {
                for (int i = 0; i < 12; ++i) {
                    IkGui.selectable(ROW_LABELS[i], i == 3);
                }
            }
            case TREES -> {
                for (int i = 0; i < 4; ++i) {
                    if (IkGui.treeNodeEx(ROW_LABELS[i], TreeNodeFlags.DEFAULT_OPEN)) {
                        IkGui.textUnformatted(CELL_LABELS[i]);
                        IkGui.treePop();
                    }
                }
            }
            case TABLES -> table(TableFlags.BORDERS | TableFlags.ROW_BACKGROUND, 0, 0, 10);
            case FROZEN_TABLE ->
                    table(TableFlags.BORDERS | TableFlags.SCROLL_Y | TableFlags.SCROLL_X, 1, 1, 40);
            case MULTI_SELECT -> {
                IkGui.beginMultiSelect(MultiSelectFlags.NONE);
                for (int i = 0; i < selected.length; ++i) {
                    IkGui.setNextItemSelectionUserData(i);
                    IkGui.selectable(ROW_LABELS[i], selected[i]);
                }
                IkGui.endMultiSelect();
            }
            case SLIDERS_AND_DRAGS -> {
                for (int i = 0; i < 4; ++i) {
                    IkGui.sliderFloat(ROW_LABELS[i], value, 0, 1);
                    IkGui.dragFloat(CELL_LABELS[i], value);
                }
            }
            case INPUT_TEXT -> {
                IkGui.inputText("Line", text);
                IkGui.inputTextMultiline("Lines", lines);
            }
            case COLOR_EDIT -> IkGui.colorEdit4("Color", color);
            case COLOR_PICKER -> IkGui.colorPicker4("Picker", color);
            case COMBO_AND_LIST -> {
                if (IkGui.beginCombo("Combo", ITEMS[1])) {
                    IkGui.endCombo();
                }
                IkGui.listBox("List", listItem, ITEMS);
            }
            case MENU_BAR -> {
                if (IkGui.beginMenuBar()) {
                    for (int i = 0; i < 3; ++i) {
                        if (IkGui.beginMenu(ROW_LABELS[i])) {
                            IkGui.endMenu();
                        }
                    }
                    IkGui.endMenuBar();
                }
            }
            case POPUP_AND_TOOLTIP -> {
                IkGui.button("Hover me");
                IkGui.setTooltip("A tooltip");
                if (!IkGui.isPopupOpen("Menu")) {
                    IkGui.openPopup("Menu");
                }
                if (IkGui.beginPopup("Menu")) {
                    for (int i = 0; i < 4; ++i) {
                        IkGui.menuItem(ROW_LABELS[i]);
                    }
                    IkGui.endPopup();
                }
            }
            case TAB_BAR -> {
                if (IkGui.beginTabBar("Tabs")) {
                    for (int i = 0; i < 4; ++i) {
                        if (IkGui.beginTabItem(ROW_LABELS[i])) {
                            IkGui.textUnformatted(CELL_LABELS[i]);
                            IkGui.endTabItem();
                        }
                    }
                    IkGui.endTabBar();
                }
            }
            case CHILD_SCROLLING -> {
                IkGui.beginChild("Child", 300, 200, ChildFlags.BORDERS);
                for (int i = 0; i < ROW_LABELS.length; ++i) {
                    IkGui.textUnformatted(ROW_LABELS[i]);
                }
                IkGui.endChild();
            }
            case DOCKING -> dockSpaceID = IkGui.dockSpace(IkGui.getID("Dock"), 500, 400);
            case PLOTS_AND_PROGRESS -> {
                IkGui.plotLines("Lines", PLOTTED, PLOTTED.length);
                IkGui.plotHistogram("Bars", PLOTTED, PLOTTED.length);
                IkGui.progressBar(0.4f);
            }
            case NUMBER_FIELDS -> {
                IkGui.inputFloat("Float", value, 0.1f, 1.5f);
                IkGui.inputDouble("Double", doubleValue, 0.25, 2.5);
                IkGui.inputInt("Int", intValue, 1, 1000);
                IkGui.inputFloat3("Floats", color);
            }
            case COLOR_PICKER_3 -> IkGui.colorPicker3("Picker", color);
            case COLOR_PICKER_ORIGINAL ->
                    IkGui.colorPicker4("Picker", color, ColorEditFlags.INPUT_HSV, ORIGINAL_COLOR);
            case TEXT_LINKS -> {
                for (int i = 0; i < 6; ++i) {
                    IkGui.textLink(ROW_LABELS[i]);
                }
            }
            case CLOSABLE_TABS -> {
                if (IkGui.beginTabBar("Tabs")) {
                    for (int i = 0; i < 4; ++i) {
                        if (IkGui.beginTabItem(ROW_LABELS[i], open, TabItemFlags.NONE)) {
                            IkGui.endTabItem();
                        }
                    }
                    IkGui.endTabBar();
                }
            }
            case CLOSABLE_HEADERS -> {
                for (int i = 0; i < 4; ++i) {
                    IkGui.collapsingHeader(ROW_LABELS[i], open);
                }
            }
            case OPEN_MENUS -> {
                if (IkGui.beginMenu(ROW_LABELS[0])) {
                    if (IkGui.beginMenu(ROW_LABELS[1])) {
                        IkGui.menuItem(ROW_LABELS[2]);
                        IkGui.endMenu();
                    }
                    subMenuX = IkGui.getItemRectMinX() + 5;
                    subMenuY = IkGui.getItemRectMinY() + 5;
                    IkGui.endMenu();
                }
                menuX = IkGui.getItemRectMinX() + 5;
                menuY = IkGui.getItemRectMinY() + 5;
            }
            case ARRAY_COMBO, OPEN_ARRAY_COMBO -> {
                IkGui.combo("Combo", listItem, ITEMS);
                markItem();
            }
            case TYPING, MOVING_CURSOR -> {
                IkGui.inputText("Line", text);
                markItem();
            }
            case DRAGGED_COLOR -> {
                IkGui.colorPicker4("Picker", color);
                markItem();
            }
            case DRAGGED_COLOR_FIELD -> {
                IkGui.colorEdit4("Color", color);
                markItem();
            }
            case ANGLED_HEADERS -> {
                if (IkGui.beginTable("Table", 3, TableFlags.BORDERS, 500, 300)) {
                    for (int i = 0; i < 3; ++i) {
                        IkGui.tableSetupColumn(ANGLED_LABELS[i], TableColumnFlags.ANGLED_HEADER);
                    }
                    IkGui.tableAngledHeadersRow();
                    IkGui.tableHeadersRow();
                    IkGui.endTable();
                }
            }
            case PASSWORD -> {
                IkGui.inputText("Password", text, InputTextFlags.PASSWORD);
                markItem();
                IkGui.inputText("Idle", text, InputTextFlags.PASSWORD);
            }
            case ACTIVE_TEXT -> {
                IkGui.inputText("Line", text, InputTextFlags.CALLBACK_ALWAYS, CALLBACK);
                markItem();
            }
            case HELD_KEY -> {
                if (IkGui.isKeyPressed(Key.SPACE)) {
                    ++repeats;
                }
            }
            case DIMMED_BY_MODAL -> {
                if (!IkGui.isPopupOpen("Modal")) {
                    IkGui.openPopup("Modal");
                }
                if (IkGui.beginPopupModal("Modal")) {
                    IkGui.textUnformatted(ROW_LABELS[0]);
                    IkGui.endPopup();
                }
            }
            case FLOATING_DOCK_NODES, DOCK_PREVIEW, WINDOW_LIST -> {
                // Their windows are drawn after this one
            }
        }
        IkGui.end();
        switch (family) {
            case FLOATING_DOCK_NODES -> floatingDockNodes();
            case DOCK_PREVIEW -> {
                IkGui.setNextWindowPos(DRAGGED_X, DRAGGED_Y, Condition.ONCE);
                IkGui.setNextWindowSize(200, 100, Condition.ONCE);
                IkGui.begin("Dragged");
                IkGui.end();
            }
            case WINDOW_LIST -> {
                IkGui.begin("Other");
                IkGui.end();
            }
            default -> {
                // Only the one window
            }
        }
        if (docking) {
            // Two windows docked as tabs in the scene's dock space
            for (int i = 0; i < 2; ++i) {
                IkGui.setNextWindowDockID(dockSpaceID);
                IkGui.begin(ROW_LABELS[i], null, WindowFlags.NO_SAVED_SETTINGS);
                IkGui.textUnformatted(CELL_LABELS[i]);
                IkGui.end();
            }
        }
    }

    /** Remember where the last item is, to click it. */
    private void markItem() {
        itemX = IkGui.getItemRectMinX() + 5;
        itemY = IkGui.getItemRectMinY() + 5;
    }

    /** Draw a floating dock node split in two, each half with a window. */
    private void floatingDockNodes() {
        if (splitNodeID == 0) {
            splitNodeID = IkGuiInternal.dockBuilderAddNode(0, DockNodeFlags.NONE);
            IkGuiInternal.dockBuilderSetNodePos(splitNodeID, 750, 100);
            IkGuiInternal.dockBuilderSetNodeSize(splitNodeID, 400, 300);
            final IkInt left = new IkInt();
            final IkInt right = new IkInt();
            IkGuiInternal.dockBuilderSplitNode(splitNodeID, Direction.LEFT, 0.5f, left, right);
            IkGuiInternal.dockBuilderDockWindow(ROW_LABELS[0], left.get());
            IkGuiInternal.dockBuilderDockWindow(ROW_LABELS[1], right.get());
            IkGuiInternal.dockBuilderFinish(splitNodeID);
        }
        for (int i = 0; i < 2; ++i) {
            IkGui.begin(ROW_LABELS[i]);
            IkGui.end();
        }
    }

    /** Where the window dragged over the scene starts. */
    private static final float DRAGGED_X = 800;

    /** See {@link #DRAGGED_X}. */
    private static final float DRAGGED_Y = 200;

    private static final float[] ORIGINAL_COLOR = {0.1f, 0.2f, 0.3f, 1};

    /** Called for the active text field every frame. */
    private static final GuiInputTextCallback CALLBACK =
            new GuiInputTextCallback() {
                @Override
                public void accept(GuiInputTextCallbackData data) {
                    // Only that it is called matters
                }
            };

    private final double[] doubleValue = {1.25};
    private final int[] intValue = {12_345};
    private final IkBoolean open = new IkBoolean(true);

    /** Where the item to click is, as drawn last. */
    private float itemX;

    /** See {@link #itemX}. */
    private float itemY;

    /** Where the outer menu is, as drawn last. */
    private float menuX;

    /** See {@link #menuX}. */
    private float menuY;

    /** Where the menu inside the outer one is, as drawn last. */
    private float subMenuX;

    /** See {@link #subMenuX}. */
    private float subMenuY;

    /** How many frames' input were sent, see {@link #input}. */
    private int step;

    /** Labels for angled headers: plain, on two lines, and with a hidden ID. */
    private static final String[] ANGLED_LABELS = {"Plain", "Two\nlines", "Shown##hidden"};

    /** How often the held key counted as pressed. */
    private int repeats;

    /** The floating node split in two, 0 before it is made. */
    private int splitNodeID;

    /** Values for the plots. */
    private static final float[] PLOTTED = {0.1f, 0.5f, 0.3f, 0.9f, 0.4f, 0.7f};

    /** The scene's dock space's ID, as drawn last. */
    private int dockSpaceID;

    /**
     * Draw a table of labels.
     *
     * @param flags Its flags.
     * @param frozenColumns Columns kept in view while scrolling.
     * @param frozenRows Rows kept in view while scrolling.
     * @param rows How many rows.
     */
    private static void table(int flags, int frozenColumns, int frozenRows, int rows) {
        if (IkGui.beginTable("Table", 3, flags, 500, 300)) {
            if (frozenColumns > 0 || frozenRows > 0) {
                IkGui.tableSetupScrollFreeze(frozenColumns, frozenRows);
            }
            for (int row = 0; row < rows; ++row) {
                IkGui.tableNextRow();
                for (int column = 0; column < 3; ++column) {
                    IkGui.tableNextColumn();
                    IkGui.textUnformatted(CELL_LABELS[row * 3 + column]);
                }
            }
            IkGui.endTable();
        }
    }
}
