package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.IkInt;
import com.ikalagaming.graphics.gui.data.Window;

import org.junit.jupiter.api.Test;

/** Tests for list boxes. These run headless, without fonts loaded. */
class IkGuiListBoxTest extends IkGuiHeadless {

    /** How much precision we expect in float comparisons. */
    private static final float DELTA = 0.001f;

    private static final String[] ITEMS = {
        "Apple",
        "Banana",
        "Cherry",
        "Kiwi",
        "Mango",
        "Orange",
        "Pineapple",
        "Strawberry",
        "Watermelon"
    };

    /**
     * Find the child window that hosts a list box.
     *
     * @return The list box window.
     */
    private Window listBoxWindow() {
        final Window host = find("Host");
        assertEquals(1, host.childWindows.size());
        return host.childWindows.getFirst();
    }

    @Test
    void testListBoxSelectsClickedItem() {
        final IkInt current = new IkInt(0);
        final boolean[] changed = {false};
        Runnable ui = host(() -> changed[0] |= IkGui.listBox("Fruit", current, ITEMS, 4));
        frames(3, ui);
        assertFalse(changed[0]);

        final Window list = listBoxWindow();
        // The frame style uses the frame padding inside the list
        assertEquals(context.style.variable.framePadding.x, list.padding.x, DELTA);
        assertEquals(context.style.variable.framePadding.y, list.padding.y, DELTA);
        // 4 items tall, plus a quarter item so it's obvious the list scrolls
        final float lineHeight = IkGui.getTextLineHeightWithSpacing();
        assertEquals(
                (int) (lineHeight * 4.25f + context.style.variable.framePadding.y * 2),
                list.size.y,
                DELTA);
        assertTrue(list.scrollMax.y > 0);

        // Click the third item
        final float itemY = list.position.y + list.padding.y + lineHeight * 2 + 2;
        click(list.position.x + list.padding.x + 4, itemY, ui);
        assertTrue(changed[0]);
        assertEquals(2, current.get());
    }

    @Test
    void testListBoxGroupIncludesLabel() {
        final IkInt current = new IkInt(0);
        final boolean[] hovered = {false};
        Runnable ui =
                host(
                        () -> {
                            IkGui.listBox("A label", current, ITEMS);
                            hovered[0] = IkGui.isItemHovered();
                        });
        frames(3, ui);
        final Window list = listBoxWindow();
        // The last item is the whole group, which extends past the frame to cover the label
        assertEquals(list.position.x, itemMin.x, DELTA);
        assertTrue(itemMax.x > list.position.x + list.size.x);

        // Hovering the label counts as hovering the list box
        moveMouse(itemMax.x - 2, itemMin.y + 4);
        frames(2, ui);
        assertTrue(hovered[0]);
    }

    @Test
    void testDefaultHeightFitsAboutSevenItems() {
        Runnable ui =
                host(
                        () -> {
                            if (IkGui.beginListBox("##custom")) {
                                for (String item : ITEMS) {
                                    IkGui.selectable(item);
                                }
                                IkGui.endListBox();
                            }
                        });
        frames(3, ui);
        final Window list = listBoxWindow();
        final float expected =
                (int)
                        (IkGui.getTextLineHeightWithSpacing() * 7.25f
                                + context.style.variable.framePadding.y * 2);
        assertEquals(expected, list.size.y, DELTA);
        // Hidden labels don't add any width
        assertEquals(list.position.x + list.size.x, itemMax.x, DELTA);
    }

    @Test
    void testCustomWidthAndHeight() {
        Runnable ui =
                host(
                        () -> {
                            if (IkGui.beginListBox("Sized", 120, 60)) {
                                IkGui.text("Inside");
                                IkGui.endListBox();
                            }
                        });
        frames(3, ui);
        final Window list = listBoxWindow();
        assertEquals(120, list.size.x, DELTA);
        assertEquals(60, list.size.y, DELTA);
        assertTrue(context.windowStack.isEmpty());
    }
}
