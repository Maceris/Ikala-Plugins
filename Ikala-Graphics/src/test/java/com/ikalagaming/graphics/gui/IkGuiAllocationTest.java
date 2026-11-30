package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.data.IkInt;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;
import com.ikalagaming.graphics.gui.flags.MultiSelectFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.gui.flags.TreeNodeFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.management.ManagementFactory;

/**
 * How much IkGui allocates per frame for each widget family, once warmed up, held to a budget so
 * allocations don't creep back. Each family draws a steady scene with fixed labels, so only IkGui
 * allocates, with the mouse resting over it so hover paths run. Every family allocates nothing.
 */
class IkGuiAllocationTest {
    /**
     * Frames drawn before measuring, so pools and caches reach their size and the JIT has compiled
     * the family's code: before that, objects it would keep off the heap still count.
     */
    private static final int WARMUP = 1000;

    /** Frames in each measurement. */
    private static final int MEASURED = 60;

    /** Measurements per family; the lowest counts, as the JIT settles. */
    private static final int RUNS = 5;

    /** Counts the bytes this thread allocates. */
    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    /**
     * The widget families, with their budgets in bytes per frame: zero for every one, so a change
     * that makes a family allocate fails.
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
        PLOTS_AND_PROGRESS(0);

        /** The most it may allocate per frame, in bytes. */
        final long budget;

        Family(long budget) {
            this.budget = budget;
        }
    }

    private Context context;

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

    @BeforeEach
    void setUp() {
        context = IkGui.createContext();
        context.io.iniFilename = null;
        context.io.displaySize.set(1280, 720);
        context.io.mouseInsideWindow = true;
        context.io.configFlags |= ConfigFlags.DOCKING_ENABLE;
        // Resting over the scene's first widgets
        context.io.addMousePosEvent(140, 150);
    }

    @AfterEach
    void tearDown() {
        IkGui.destroyContext();
    }

    @ParameterizedTest
    @EnumSource(Family.class)
    void eachFamilyStaysWithinItsBudget(Family family) {
        final Runnable ui = () -> scene(family);
        for (int i = 0; i < WARMUP; ++i) {
            frame(ui);
        }
        long best = Long.MAX_VALUE;
        for (int run = 0; run < RUNS; ++run) {
            final long before = THREADS.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < MEASURED; ++i) {
                frame(ui);
            }
            best = Math.min(best, (THREADS.getCurrentThreadAllocatedBytes() - before) / MEASURED);
        }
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

    private static void frame(Runnable ui) {
        IkGui.newFrame();
        ui.run();
        IkGui.render();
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
        }
        IkGui.end();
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
