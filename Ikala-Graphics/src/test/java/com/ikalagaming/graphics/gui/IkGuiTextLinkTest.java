package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.IkInt;
import com.ikalagaming.graphics.gui.data.PlatformIO;
import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.enums.MouseCursor;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;
import com.ikalagaming.graphics.gui.flags.ItemFlags;

import org.joml.Vector2f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests for text links, small helpers and the combo clipper. */
class IkGuiTextLinkTest extends IkGuiHeadless {

    /** The paths that were opened with the shell. */
    private final List<String> opened = new ArrayList<>();

    /** How many times the link was clicked. */
    private int clicks;

    /** The middle of the item in the context menu of the link. */
    private final Vector2f menuItemCenter = new Vector2f();

    @BeforeEach
    void setUp() {
        context.io.configInputTrickleEventQueue = false;
        context.io.configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD;
        // Never actually open anything during tests
        context.platformIO.openInShellFunction =
                path -> {
                    opened.add(path);
                    return true;
                };
    }

    private void clickLink(MouseButton button, Runnable ui) {
        click(button, (itemMin.x + itemMax.x) * 0.5f, (itemMin.y + itemMax.y) * 0.5f, ui);
    }

    /** A window with a link that opens a URL. */
    private Runnable linkUI(String label, String url) {
        return host(
                () -> {
                    if (IkGui.textLinkOpenURL(label, url)) {
                        clicks++;
                    }
                    // The context menu of the link is the last opened popup
                    if (!context.openPopupStack.isEmpty()) {
                        final Window popup = context.openPopupStack.getLast().window;
                        if (popup != null && popup.active) {
                            menuItemCenter.set(popup.size).mul(0.5f).add(popup.position);
                        }
                    }
                });
    }

    @Test
    void testTextLinkClick() {
        final Runnable ui =
                host(
                        () -> {
                            if (IkGui.textLink("A link")) {
                                clicks++;
                            }
                        });
        frames(2, ui);
        // The link is the size of the text
        final Vector2f textSize = IkGui.calcTextSize("A link");
        assertEquals(textSize.x, itemMax.x - itemMin.x, 0.001f);
        assertEquals(textSize.y, itemMax.y - itemMin.y, 0.001f);

        clickLink(MouseButton.LEFT, ui);
        assertEquals(1, clicks);
        // Links are not opened by the plain version
        assertTrue(opened.isEmpty());
    }

    @Test
    void testTextLinkHoverCursor() {
        final Runnable ui = linkUI("Link", "https://example.com");
        frames(2, ui);
        moveMouse(itemMin.x + 1, itemMin.y + 1);
        frames(2, ui);
        assertEquals(MouseCursor.HAND, IkGui.getMouseCursor());

        moveMouse(itemMax.x + 50, itemMax.y + 50);
        frames(2, ui);
        assertNotEquals(MouseCursor.HAND, IkGui.getMouseCursor());
    }

    @Test
    void testTextLinkOpenURL() {
        final Runnable ui = linkUI("Homepage", "https://example.com");
        frames(2, ui);
        clickLink(MouseButton.LEFT, ui);
        assertEquals(1, clicks);
        assertEquals(List.of("https://example.com"), opened);
    }

    @Test
    void testTextLinkOpenURLUsesLabel() {
        final Runnable ui = linkUI("https://example.com/label", null);
        frames(2, ui);
        clickLink(MouseButton.LEFT, ui);
        assertEquals(List.of("https://example.com/label"), opened);
    }

    @Test
    void testTextLinkOpenURLWithoutHandler() {
        context.platformIO.openInShellFunction = null;
        final Runnable ui = linkUI("Homepage", "https://example.com");
        frames(2, ui);
        clickLink(MouseButton.LEFT, ui);
        // Still reports the click, but has nothing to open with
        assertEquals(1, clicks);
    }

    @Test
    void testTextLinkCopyLink() {
        final Runnable ui = linkUI("Homepage", "https://example.com/copy");
        frames(2, ui);
        clickLink(MouseButton.RIGHT, ui);
        frames(2, ui);
        assertFalse(context.openPopupStack.isEmpty(), "The context menu should be open");
        // The context menu only has one item
        click(menuItemCenter.x, menuItemCenter.y, ui);
        frames(2, ui);
        assertEquals("https://example.com/copy", IkGui.getClipboardText());
        assertTrue(context.openPopupStack.isEmpty());
        assertTrue(opened.isEmpty());
    }

    @Test
    void testClearPlatformHandlersKeepsDefaultShell() {
        context.platformIO.clearPlatformHandlers();
        assertNotNull(context.platformIO.openInShellFunction);
        assertFalse(PlatformIO.openInShellDefault(""));
        assertFalse(PlatformIO.openInShellDefault(null));
    }

    @Test
    void testTextLinkColorInEveryTheme() {
        IkGui.styleColorsLight();
        assertEquals(IkGui.getColor(ColorType.HEADER_ACTIVE), IkGui.getColor(ColorType.TEXT_LINK));
        IkGui.styleColorsClassic();
        assertEquals(IkGui.getColor(ColorType.HEADER_ACTIVE), IkGui.getColor(ColorType.TEXT_LINK));
        IkGui.styleColorsDark();
        assertEquals(IkGui.getColor(ColorType.HEADER_ACTIVE), IkGui.getColor(ColorType.TEXT_LINK));
    }

    @Test
    void testGetItemFlags() {
        final int[] flags = new int[2];
        frame(
                host(
                        () -> {
                            IkGui.button("Normal");
                            flags[0] = IkGui.getItemFlags();
                            IkGui.pushItemFlag(ItemFlags.NO_TAB_STOP, true);
                            IkGui.button("No tab stop");
                            flags[1] = IkGui.getItemFlags();
                            IkGui.popItemFlag();
                        }));
        assertEquals(0, flags[0] & ItemFlags.NO_TAB_STOP);
        assertEquals(ItemFlags.NO_TAB_STOP, flags[1] & ItemFlags.NO_TAB_STOP);
    }

    @Test
    void testGetWindowDpiScale() {
        final float[] scale = new float[2];
        frame(
                host(
                        () -> {
                            scale[0] = IkGui.getWindowDpiScale();
                            scale[1] = IkGui.getWindowViewport().dpiScale;
                        }));
        assertEquals(scale[1], scale[0]);
    }

    @Test
    void testComboClipsItemsAndKeepsSelection() {
        final String[] items = new String[1000];
        for (int i = 0; i < items.length; ++i) {
            items[i] = "Item " + i;
        }
        final IkInt item = new IkInt(900);
        final Runnable ui =
                host(
                        () -> {
                            IkGui.combo("combo", item, items);
                        });
        frames(3, ui);
        press(Key.ARROW_DOWN, ui);
        press(Key.ENTER, ui);
        frames(2, ui);
        assertFalse(context.openPopupStack.isEmpty());
        // The selected item is always submitted, so it can be focused and scrolled to
        final Window popup = context.openPopupStack.getLast().window;
        assertTrue(popup.scrollPosition.y > 0, "The popup should scroll to the selected item");
        press(Key.ARROW_DOWN, ui);
        press(Key.ENTER, ui);
        frames(2, ui);
        assertEquals(901, item.get());
        assertTrue(context.openPopupStack.isEmpty());
    }
}
