package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.Align;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Button;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Image;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.MenuItem;
import com.ikalagaming.graphics.ui.Scroll;
import com.ikalagaming.graphics.ui.Selectable;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.TextInput;
import com.ikalagaming.graphics.ui.UiManager;
import com.ikalagaming.graphics.ui.automation.UiTestDriver;

import org.joml.Vector2f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.List;

/** Text input, selectable rows, scrolling and immediate areas, on a headless IkGui context. */
class UIWidgetsTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create().navigation();

    private Context context;
    private UiManager manager;
    private GraphicsContext owner;

    @BeforeEach
    void setUp() {
        context = ui.context();
        manager = ui.manager();
        owner = ui.owner();
    }

    /** A fixed size surface in the top left, holding some content. */
    private void show(String id, Column content) {
        manager.add(
                owner,
                new Surface(id)
                        .anchors(Anchors.topLeft())
                        .width(Sizing.fixed(400))
                        .height(Sizing.fixed(300))
                        .content(content));
    }

    @Test
    void textInputSubmitsOnEnter() {
        List<String> submitted = new ArrayList<>();
        TextInput input = new TextInput("path", "").onSubmit(submitted::add);
        show("form", new Column("content").add(input));
        ui.frames(2);

        ui.click(input.getRect());
        context.io.addInputCharacters("abc");
        ui.frame();
        assertEquals("abc", input.text());
        assertTrue(submitted.isEmpty(), "Typing alone doesn't submit");

        ui.press(Key.ENTER);
        assertEquals(List.of("abc"), submitted, "Enter submits once, leaving doesn't repeat it");
    }

    @Test
    void textInputSubmitsWhenLeftAfterAnEdit() {
        List<String> submitted = new ArrayList<>();
        TextInput input = new TextInput("path", "start").onSubmit(submitted::add);
        Selectable other = new Selectable("other", "Other").width(Sizing.grow());
        show("form", new Column("content").add(input, other));
        ui.frames(2);

        ui.click(input.getRect());
        context.io.addInputCharacters("!");
        ui.frame();
        ui.click(other.getRect());

        assertEquals(List.of("start!"), submitted);
    }

    @Test
    void selectableRowsClickAndShowSelection() {
        int[] clicks = new int[1];
        Selectable row = new Selectable("row", "Row").width(Sizing.grow());
        row.onClick(() -> ++clicks[0]).selected(true);
        show("list", new Column("content").add(row));
        ui.frames(2);

        assertEquals(400 - 2 * context.style.variable.windowPadding.x, row.getRect().getWidth(), 1);
        ui.click(row.getRect());

        assertEquals(1, clicks[0]);
        assertTrue(row.isSelected());
    }

    /** A scroll holding 50 rows, each tall enough that most are out of view. */
    private List<Selectable> scrollingList(int[] clicks) {
        Column rows = new Column("rows").align(Align.STRETCH);
        List<Selectable> created = new ArrayList<>();
        for (int i = 0; i < 50; ++i) {
            final int index = i;
            Selectable row =
                    new Selectable("row" + i, "Row " + i)
                            .height(Sizing.fixed(20))
                            .onClick(() -> clicks[0] = index);
            rows.add(row);
            created.add(row);
        }
        show("scrolling", new Column("content").add(new Scroll("scroll").content(rows)));
        return created;
    }

    @Test
    void scrollingRevealsRowsBelowTheView() {
        int[] clicked = {-1};
        List<Selectable> rows = scrollingList(clicked);
        ui.frames(2);

        Selectable last = rows.getLast();
        float bottomBefore = last.getRect().getBottom();
        assertTrue(bottomBefore > 300, "The last row starts out of view");

        context.io.addMousePosEvent(100, 100);
        ui.frame();
        context.io.addMouseWheelEvent(0, -200);
        ui.frames(3);

        assertTrue(last.getRect().getBottom() < bottomBefore, "Scrolled up into view");
        ui.click(last.getRect());
        assertEquals(49, clicked[0]);
    }

    @Test
    void gamepadNavigationScrollsToTheFocusedRow() {
        int[] clicked = {-1};
        List<Selectable> rows = scrollingList(clicked);
        ui.frame();
        IkGui.setWindowFocus(UiTestDriver.surfaceWindowName("scrolling"));
        ui.frames(2);
        ui.click(rows.getFirst().getRect());

        for (int i = 0; i < 20; ++i) {
            ui.press(Key.GAMEPAD_DPAD_DOWN);
        }
        ui.press(Key.GAMEPAD_FACE_DOWN);

        assertEquals(20, clicked[0]);
        assertTrue(rows.get(20).getRect().getBottom() <= 300, "The focused row was scrolled to");
    }

    @Test
    void immediateContentRunsAtItsRectangle() {
        Vector2f cursor = new Vector2f();
        Immediate area = new Immediate("table", frame -> cursor.set(IkGui.getCursorScreenPos()));
        show("tool", new Column("content").add(area));
        ui.frames(2);

        RectFloat rect = area.getRect();
        assertTrue(rect.getWidth() > 300, "Grows to fill the surface");
        // As in Dear ImGui, child windows without a border have no padding
        assertEquals(rect.getLeft(), cursor.x, 1);
        assertEquals(rect.getTop(), cursor.y, 1);
    }

    /**
     * An image dragged onto a button drops its value, shows a tooltip, and the button's menu opens.
     */
    @Test
    void dragImageOntoButton() {
        final List<String> dropped = new ArrayList<>();
        final List<String> chosen = new ArrayList<>();
        final UiTestDriver driver = ui.driver();
        Image source =
                new Image("swatch")
                        .size(64, 64)
                        .dragSource("color", () -> "red", "Red")
                        .tooltip("A swatch");
        Button target =
                new Button("slot", "Drop here")
                        .dropTarget("color", String.class, dropped::add)
                        .contextMenu(
                                new MenuItem("Clear", () -> chosen.add("clear")),
                                new MenuItem("Open", () -> chosen.add("open")));
        manager.add(
                owner,
                new Surface("drag")
                        .anchors(Anchors.topLeft())
                        .content(
                                new Column("root")
                                        .gap(40)
                                        .width(Sizing.fixed(300))
                                        .add(source, target)));
        driver.frames(2);
        RectFloat from = source.getRect();
        RectFloat to = target.getRect();
        driver.run(
                steps ->
                        steps.mouseDrag(
                                from.getCenterX(),
                                from.getCenterY(),
                                to.getCenterX(),
                                to.getCenterY()));
        driver.frames(2);
        assertEquals(List.of("red"), dropped);

        // The tooltip shows once the mouse rests on the image
        driver.run(steps -> steps.mouseMove(from.getCenterX(), from.getCenterY()));
        driver.frames(30);
        assertTrue(
                IkGui.getContext().windowDisplayOrder.stream()
                        .anyMatch(w -> w.active && w.name.startsWith("##Tooltip_")),
                "tooltip shown");

        // Right click opens the menu; choose its second entry
        driver.run(steps -> steps.mouseClick(to.getCenterX(), to.getCenterY(), MouseButton.RIGHT));
        driver.frames(2);
        driver.run(steps -> steps.clickItem("*", "Open"));
        driver.frames(2);
        assertEquals(List.of("open"), chosen);
    }
}
