package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.IkBoolean;
import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.BackendFlags;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for the About window. */
class IkGuiAboutWindowTest extends IkGuiHeadless {

    /** The ID of the "Copy to clipboard" button, captured while drawing. */
    private int copyButtonID;

    @BeforeEach
    void setUp() {
        context.io.configInputTrickleEventQueue = false;
        context.platformIO.openInShellFunction = path -> true;
    }

    private Runnable aboutUI(IkBoolean open) {
        return () -> {
            IkGui.setNextWindowPos(10, 10, Condition.FIRST_USE_EVER);
            IkGui.showAboutWindow(open);
            // Appending to the window gives the same ID stack as the button
            IkGui.begin("About IkGui", open, 0);
            copyButtonID = IkGui.getID("Copy to clipboard");
            IkGui.end();
        };
    }

    @Test
    void testAboutWindowShowsWithAndWithoutConfigInfo() {
        final IkBoolean open = new IkBoolean(true);
        final Runnable ui = aboutUI(open);
        for (int i = 0; i < 3; ++i) {
            frame(ui);
        }
        final Window window = find("About IkGui");
        final float collapsedHeight = window.size.y;
        assertTrue(window.size.x > 0 && collapsedHeight > 0);

        IkGuiDemo.aboutShowConfigInfo.set(true);
        for (int i = 0; i < 3; ++i) {
            frame(ui);
        }
        // Auto-resized to fit the information
        assertTrue(window.size.y > collapsedHeight);
        assertTrue(open.get());
    }

    @Test
    void testCopyConfigInfoToClipboard() {
        IkGuiDemo.aboutShowConfigInfo.set(true);
        final Runnable ui = aboutUI(null);
        for (int i = 0; i < 3; ++i) {
            frame(ui);
        }
        final Window window = find("About IkGui");

        // Move down the left side of the window until the button is hovered
        final float x = window.position.x + context.style.variable.windowPadding.x + 4;
        boolean found = false;
        for (float y = window.position.y; y < window.position.y + window.size.y; y += 4) {
            moveMouse(x, y);
            frame(ui);
            if (context.hoveredID == copyButtonID) {
                found = true;
                break;
            }
        }
        assertTrue(found, "Couldn't find the copy button");
        mouseDown();
        frame(ui);
        mouseUp();
        frame(ui);
        frame(ui);

        final String copied = IkGui.getClipboardText();
        assertTrue(copied.contains("```"), copied);
        assertTrue(copied.contains("IkGui, ported from Dear ImGui " + IkGui.DEAR_IMGUI_VERSION));
        assertTrue(copied.contains("Java: " + System.getProperty("java.version")), copied);
        assertTrue(copied.contains("style.itemSpacing"), copied);
    }

    @Test
    void testSetFlagNames() {
        assertEquals(
                List.of("NAV_ENABLE_KEYBOARD", "DOCKING_ENABLE"),
                IkGuiDemo.setFlagNames(
                        ConfigFlags.class,
                        ConfigFlags.NAV_ENABLE_KEYBOARD | ConfigFlags.DOCKING_ENABLE));
        assertTrue(IkGuiDemo.setFlagNames(BackendFlags.class, BackendFlags.NONE).isEmpty());
    }

    @Test
    void testDemoMenuOpensAboutWindow() {
        // The demo's About window shows up with the rest of the demo, without errors
        frame(IkGui::showDemoWindow);
        assertNull(IkGuiInternal.findWindowByName("About IkGui"));
        // What the Tools menu item toggles
        IkGuiDemo.showAbout.set(true);
        frame(IkGui::showDemoWindow);
        assertNotNull(IkGuiInternal.findWindowByName("About IkGui"));
        assertNotNull(IkGuiInternal.findWindowByName("IkGui Demo Window"));
    }
}
