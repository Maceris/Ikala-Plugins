package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.IkGuiInternal;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Button;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.CustomItem;
import com.ikalagaming.graphics.ui.ItemState;
import com.ikalagaming.graphics.ui.Label;
import com.ikalagaming.graphics.ui.Layer;
import com.ikalagaming.graphics.ui.Length;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.automation.UiTestDriver;
import com.ikalagaming.graphics.ui.style.Style;
import com.ikalagaming.graphics.ui.style.StyleKey;
import com.ikalagaming.graphics.ui.style.StyleState;
import com.ikalagaming.graphics.ui.style.Theme;

import lombok.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Retained UI submitted to a headless IkGui context. */
class UISubmissionTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create().navigation();

    private static final class Slot extends CustomItem<Slot> {
        ItemState lastState;
        int lastBackground;

        Slot(String id) {
            super(id);
            width(Sizing.fixed(40));
            height(Sizing.fixed(40));
        }

        @Override
        protected void draw(
                @NonNull DrawList drawList, @NonNull RectFloat bounds, @NonNull ItemState state) {
            lastState = state;
            lastBackground = color(StyleKey.BACKGROUND, state, 0);
            drawList.addRectFilled(
                    bounds.getLeft(), bounds.getTop(), bounds.getRight(), bounds.getBottom(), -1);
        }
    }

    private final int[] presses = new int[3];
    private Button first;
    private Button second;
    private Slot slot;

    /** A menu of two buttons and a custom slot, with the first button taking focus. */
    private Surface menu(String id) {
        first = new Button("first", "First").autofocus(true).onClick(() -> ++presses[0]);
        second = new Button("second", "Second").onClick(() -> ++presses[1]);
        slot = new Slot("slot").onActivate(() -> ++presses[2]);
        Column column = new Column("buttons").gap(8);
        column.add(first, second, slot);
        return new Surface(id).content(column);
    }

    private void show(Surface surface) {
        ui.manager().add(ui.owner(), surface);
    }

    @Test
    void surfacesArePlacedByTheirAnchors() {
        show(
                new Surface("placed")
                        .anchors(Anchors.topLeft().offset(Length.u(10), Length.u(20)))
                        .width(Sizing.fixed(200))
                        .height(Sizing.fixed(100)));
        ui.frames(2);

        var window = UiTestDriver.surfaceWindow("placed");
        assertNotNull(window);
        assertEquals(10, window.position.x, 1e-3);
        assertEquals(20, window.position.y, 1e-3);
        assertEquals(200, window.size.x, 1e-3);
        assertEquals(100, window.size.y, 1e-3);
    }

    @Test
    void centeredSurfacesFitTheirContent() {
        show(menu("menu"));
        ui.frames(2);

        var window = UiTestDriver.surfaceWindow("menu");
        assertEquals(640, window.position.x + window.size.x / 2, 1, "Centered horizontally");
        assertEquals(360, window.position.y + window.size.y / 2, 1, "Centered vertically");
        RectFloat content = second.getRect();
        assertTrue(content.getLeft() >= window.position.x);
        assertTrue(content.getBottom() <= window.position.y + window.size.y);
    }

    @Test
    void clickingAButtonRunsItsAction() {
        show(menu("menu"));
        ui.frames(2);

        RectFloat rect = second.getRect();
        ui.click(rect.getCenterX(), rect.getCenterY());

        assertEquals(0, presses[0]);
        assertEquals(1, presses[1]);
    }

    @Test
    void customItemsAreClickable() {
        show(menu("menu"));
        ui.frames(2);

        RectFloat rect = slot.getRect();
        ui.context().io.addMousePosEvent(rect.getCenterX(), rect.getCenterY());
        ui.frame();
        assertTrue(slot.lastState.hovered());
        ui.click(rect.getCenterX(), rect.getCenterY());

        assertEquals(1, presses[2]);
    }

    @Test
    void gamepadMovesFocusAndActivates() {
        show(menu("menu"));
        ui.frame();
        IkGui.setWindowFocus(UiTestDriver.surfaceWindowName("menu"));
        ui.frames(2);

        ui.press(Key.GAMEPAD_DPAD_DOWN);
        ui.press(Key.GAMEPAD_FACE_DOWN);
        assertEquals(0, presses[0], "The first button had focus, so down moved off it");
        assertEquals(1, presses[1]);

        ui.press(Key.GAMEPAD_DPAD_DOWN);
        assertTrue(slot.lastState.focused());
        ui.press(Key.GAMEPAD_FACE_DOWN);
        assertEquals(1, presses[2], "Custom items activate like buttons");
    }

    @Test
    void keyboardTabAndSpaceActivate() {
        show(menu("menu"));
        ui.frame();
        IkGui.setWindowFocus(UiTestDriver.surfaceWindowName("menu"));
        ui.frames(2);

        // As in Dear ImGui, the first Tab only shows the nav cursor on the focused item
        ui.press(Key.TAB);
        ui.press(Key.SPACE);
        assertEquals(1, presses[0]);

        ui.press(Key.TAB);
        ui.press(Key.SPACE);
        assertEquals(1, presses[1], "Tab moved on to the second button");
    }

    @Test
    void idsSurviveRebuildingTheTree() {
        show(menu("menu"));
        ui.frame();
        IkGui.setWindowFocus(UiTestDriver.surfaceWindowName("menu"));
        ui.frames(2);
        ui.press(Key.GAMEPAD_DPAD_DOWN);
        int focused = ui.context().navID;

        // A new tree with the same IDs keeps the focused item
        show(menu("menu"));
        ui.frames(2);
        assertEquals(focused, ui.context().navID);
        ui.press(Key.GAMEPAD_FACE_DOWN);
        assertEquals(1, presses[1]);
    }

    private int displayIndex(String name) {
        return ui.context().windowDisplayOrder.indexOf(IkGuiInternal.findWindowByName(name));
    }

    @Test
    void backgroundSurfacesStayBehindToolWindows() {
        show(
                new Surface("backdrop")
                        .anchors(Anchors.fill())
                        .layer(Layer.BACKGROUND)
                        .content(new Column("content")));
        Runnable tool =
                () -> {
                    IkGui.setNextWindowPos(100, 100);
                    IkGui.setNextWindowSize(200, 200);
                    IkGui.begin("Tool");
                    IkGui.end();
                };
        ui.frame(tool);
        ui.frame(tool);

        // Clicking the backdrop focuses it, but it stays at the back
        ui.context().io.addMousePosEvent(900, 600);
        ui.frame(tool);
        ui.context().io.addMouseButtonEvent(MouseButton.LEFT, true);
        ui.frame(tool);
        ui.context().io.addMouseButtonEvent(MouseButton.LEFT, false);
        ui.frame(tool);

        assertTrue(displayIndex(UiTestDriver.surfaceWindowName("backdrop")) < displayIndex("Tool"));
    }

    @Test
    void overlaySurfacesStayInFrontOfFocusedWindows() {
        show(
                new Surface("toast")
                        .anchors(Anchors.topLeft())
                        .layer(Layer.OVERLAY)
                        .width(Sizing.fixed(300))
                        .height(Sizing.fixed(300)));
        Runnable tool =
                () -> {
                    IkGui.setNextWindowPos(100, 100);
                    IkGui.setNextWindowSize(200, 200);
                    IkGui.begin("Tool");
                    IkGui.end();
                };
        ui.frame(tool);
        IkGui.setWindowFocus("Tool");
        ui.frame(tool);
        ui.frame(tool);

        assertTrue(displayIndex(UiTestDriver.surfaceWindowName("toast")) > displayIndex("Tool"));
    }

    @Test
    void labelsAreMeasuredAtTheFontSizeTheyAreDrawnWith() throws IOException {
        try (InputStream stream = getClass().getResourceAsStream("/fonts/NotoSans.ttf")) {
            assertNotNull(stream);
            assertTrue(ui.context().io.fonts.loadFont("NotoSans", stream.readAllBytes()));
        }
        IkGui.setFont("NotoSans", 12);
        Label label = new Label("label", "top right");
        show(new Surface("text").content(new Column("content").add(label)));
        ui.frames(2);

        float[] drawn = new float[1];
        ui.frame(() -> drawn[0] = IkGui.calcTextSize("top right").x);

        assertTrue(drawn[0] > 0);
        assertEquals(drawn[0], label.getRect().getWidth(), 0.5f);
    }

    @Test
    void hidingAFocusedSurfaceReleasesTheKeyboard() {
        Surface surface = menu("menu");
        show(surface);
        ui.frame();
        IkGui.setWindowFocus(UiTestDriver.surfaceWindowName("menu"));
        ui.frames(2);
        assertTrue(ui.context().io.wantCaptureKeyboard, "Keyboard nav captures keys while focused");

        ui.manager().setVisible(ui.owner(), "menu", false);
        ui.frames(3);

        assertFalse(ui.context().io.wantCaptureKeyboard, "Camera keys work again");
    }

    @Test
    void themesStyleNodesAndBalanceTheirPushes() {
        Theme theme =
                Theme.builder("test")
                        .type(
                                "custom",
                                Style.builder()
                                        .color(StyleKey.BACKGROUND, 0x112233FF)
                                        .state(
                                                StyleState.HOVERED,
                                                Style.builder()
                                                        .color(StyleKey.BACKGROUND, 0x445566FF)
                                                        .build())
                                        .build())
                        .type(
                                "button",
                                Style.builder().color(StyleKey.BACKGROUND, 0xFF0000FF).build())
                        .build();
        ui.manager().useTheme(ui.owner(), theme);
        show(menu("menu"));
        ui.frames(2);
        assertEquals(0x112233FF, slot.lastBackground);
        UiTestDriver.assertStacksBalanced();

        RectFloat rect = slot.getRect();
        ui.context().io.addMousePosEvent(rect.getCenterX(), rect.getCenterY());
        ui.frames(2);

        assertEquals(0x445566FF, slot.lastBackground, "The hovered state's color");
        UiTestDriver.assertStacksBalanced();
    }

    @Test
    void unloadingDropsThatPluginsTheme() {
        Theme theme = Theme.builder("test").build();
        ui.manager().useTheme(ui.owner(), theme);
        show(menu("menu"));
        ui.frame();
        assertEquals(theme, ui.manager().getActiveTheme().getTheme());

        ui.manager().removeAllOwnedBy(ui.owner());
        ui.frames(2);

        assertEquals(ui.manager().getDefaultTheme(), ui.manager().getActiveTheme().getTheme());
    }

    @Test
    void unloadingRemovesOnlyThatPluginsSurfaces() {
        GraphicsContext other = new GraphicsContext("Other-Plugin", null);
        show(new Surface("mine"));
        ui.manager().add(other, new Surface("theirs"));

        ui.manager().removeAllOwnedBy(ui.owner());
        assertEquals(2, ui.manager().surfaceCount(), "Removal waits for the next frame");
        ui.frame();

        assertEquals(1, ui.manager().surfaceCount());
        assertNotNull(ui.manager().get("theirs"));
    }

    @Test
    void toolsAreListedUntilTheirPluginUnloads() {
        GraphicsContext other = new GraphicsContext("Other-Plugin", null);
        int[] opened = {0};
        ui.manager()
                .addTool(
                        ui.owner(),
                        new com.ikalagaming.graphics.ui.Tool("a", "A", () -> opened[0]++));
        ui.manager().addTool(other, new com.ikalagaming.graphics.ui.Tool("b", "B", () -> {}));
        assertEquals(
                List.of("a", "b"),
                ui.manager().getTools().get().stream()
                        .map(com.ikalagaming.graphics.ui.Tool::id)
                        .toList());

        // The same ID replaces, and opening runs the tool's callback
        ui.manager()
                .addTool(
                        ui.owner(),
                        new com.ikalagaming.graphics.ui.Tool("a", "A2", () -> opened[0]++));
        assertEquals(2, ui.manager().getTools().get().size());
        int[] back = {0};
        ui.manager().getTools().get().get(1).open().accept(() -> back[0]++);
        assertEquals(1, opened[0]);
        assertEquals(1, back[0], "A tool given a plain action leaves the menu up");

        ui.manager().removeAllOwnedBy(ui.owner());
        ui.frame();
        assertEquals(
                List.of("b"),
                ui.manager().getTools().get().stream()
                        .map(com.ikalagaming.graphics.ui.Tool::id)
                        .toList());
        ui.manager().removeTool(other, "b");
        assertEquals(List.of(), ui.manager().getTools().get());
    }

    @Test
    void postedChangesRunInOrderOnTheNextFrame() {
        List<Integer> order = new ArrayList<>();
        ui.manager().post(() -> order.add(1));
        ui.manager().post(() -> order.add(2));
        assertTrue(order.isEmpty());

        ui.frame();

        assertEquals(List.of(1, 2), order);
    }

    @Test
    void closedContextsCantShowSurfaces() {
        ui.owner().close();
        show(new Surface("late"));
        assertEquals(0, ui.manager().surfaceCount());
    }
}
