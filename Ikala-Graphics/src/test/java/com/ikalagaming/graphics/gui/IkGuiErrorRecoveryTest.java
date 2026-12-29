package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ItemFlags;
import com.ikalagaming.graphics.gui.util.Color;

import org.joml.Vector2f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests for error recovery, the error reporting options, and ID conflict highlighting. */
class IkGuiErrorRecoveryTest extends IkGuiHeadless {
    private static final String ERROR_TOOLTIP = "##Tooltip_Error";

    private boolean logContains(String text) {
        return context.debugLogBuffer.snapshot().stream().anyMatch(line -> line.contains(text));
    }

    private boolean errorTooltipActive() {
        final Window tooltip = IkGuiInternal.findWindowByName(ERROR_TOOLTIP);
        return tooltip != null && tooltip.active;
    }

    /** A window that forgets to pop or end several things. */
    private static final Runnable SLOPPY_WINDOW =
            () -> {
                IkGui.begin("Sloppy");
                IkGui.pushID("forgotten");
                IkGui.pushStyleColor(ColorType.TEXT, Color.rgba(255, 0, 0, 255));
                IkGui.beginGroup();
                IkGui.setNextItemOpen(true, Condition.ALWAYS);
                IkGui.treeNode("Node");
                IkGui.text("Hello");
                IkGui.end();
            };

    /** The errors that {@link #SLOPPY_WINDOW} causes. */
    private static final String[] SLOPPY_ERRORS = {
        "Missing treePop()", "Missing endGroup()", "Missing popID()", "Missing popStyleColor()"
    };

    @Test
    void testWindowStateIsRecoveredInEnd() {
        expectErrors(SLOPPY_ERRORS);
        frame(SLOPPY_WINDOW);
        assertTrue(context.colorStack.isEmpty());
        assertTrue(context.groupStack.isEmpty());
        assertTrue(context.windowStack.isEmpty());

        final Window window = find("Sloppy");
        assertEquals(0, window.treeDepth);
    }

    @Test
    void testMissingEndIsRecoveredAtEndOfFrame() {
        expectErrors("Missing endChild()", "Missing end()");
        frame(
                () -> {
                    IkGui.begin("Forgot to end");
                    IkGui.beginChild("Child", 100, 100);
                    IkGui.text("Hello");
                });
        assertTrue(context.windowStack.isEmpty());
    }

    @Test
    void testRecoveryCanBeTurnedOff() {
        context.io.configErrorRecovery = false;
        frame(
                () -> {
                    IkGui.begin("Window");
                    IkGui.pushStyleColor(ColorType.TEXT, Color.rgba(255, 0, 0, 255));
                    IkGui.end();
                });
        // Nothing recovered the color, or reported it
        assertEquals(1, context.colorStack.size());
    }

    @Test
    void testAssertThrows() {
        expectErrors("popID()");
        context.io.configErrorRecoveryEnableAssert = true;
        IkGui.newFrame();
        final IkGuiUserError error = assertThrows(IkGuiUserError.class, IkGui::popID);
        assertTrue(error.getMessage().contains("popID()"), error.getMessage());
    }

    @Test
    void testDebugLogCanBeTurnedOff() {
        context.io.configErrorRecoveryEnableDebugLog = false;
        final List<String> messages = new ArrayList<>();
        context.errorCallback = messages::add;
        frame(SLOPPY_WINDOW);
        assertFalse(logContains("[ikgui-error]"), context.debugLogBuffer.getText());
        // The callback still gets every error
        assertTrue(messages.contains("Missing popID()"), messages.toString());
        assertEquals(4, messages.size(), messages.toString());
    }

    @Test
    void testFirstErrorLogsTheSettings() {
        expectErrors(SLOPPY_ERRORS);
        frame(SLOPPY_WINDOW);
        assertTrue(logContains("(current settings: Assert=0, Log=1, Tooltip=1)"));
        final long settingsLines =
                context.debugLogBuffer.snapshot().stream()
                        .filter(line -> line.contains("current settings"))
                        .count();
        assertEquals(1, settingsLines);
    }

    @Test
    void testErrorTooltip() {
        expectErrors(SLOPPY_ERRORS);
        frame(SLOPPY_WINDOW);
        assertTrue(errorTooltipActive());
        assertEquals(4, context.errorCountCurrentFrame);
        // The tooltip goes away when there are no errors
        frame(() -> {});
        assertFalse(errorTooltipActive());

        context.io.configErrorRecoveryEnableTooltip = false;
        frame(SLOPPY_WINDOW);
        assertFalse(errorTooltipActive());
        assertTrue(context.windowStack.isEmpty());
    }

    @Test
    void testSilentRecoveryIsNotAllowed() {
        expectErrors("Error recovery needs at least one");
        context.io.configErrorRecoveryEnableDebugLog = false;
        context.io.configErrorRecoveryEnableTooltip = false;
        frame(() -> {});
        assertTrue(context.io.configErrorRecoveryEnableDebugLog);
    }

    /**
     * Two buttons with the same ID, with the mouse over the first one.
     *
     * @param allowDuplicates Whether to push ItemFlags.ALLOW_DUPLICATE_ID.
     * @param firstButtonCenter Set to the center of the first button.
     * @param buttonID Set to the ID of the buttons.
     * @return The UI code.
     */
    private static Runnable conflictingButtons(
            boolean allowDuplicates, Vector2f firstButtonCenter, int[] buttonID) {
        return () -> {
            IkGui.setNextWindowPos(0, 0, Condition.FIRST_USE_EVER);
            IkGui.setNextWindowSize(300, 200, Condition.FIRST_USE_EVER);
            IkGui.begin("Conflicts");
            if (allowDuplicates) {
                IkGui.pushItemFlag(ItemFlags.ALLOW_DUPLICATE_ID, true);
            }
            IkGui.button("Same");
            firstButtonCenter.set(IkGui.getItemRectMin()).add(IkGui.getItemRectMax()).mul(0.5f);
            buttonID[0] = IkGui.getItemID();
            IkGui.button("Same");
            if (allowDuplicates) {
                IkGui.popItemFlag();
            }
            IkGui.end();
        };
    }

    @Test
    void testIdConflictsAreHighlighted() {
        final Vector2f center = new Vector2f();
        final int[] id = {0};
        final Runnable ui = conflictingButtons(false, center, id);
        frames(3, ui);
        assertEquals(0, context.debugDrawIdConflictsID);

        moveMouse(center.x, center.y);
        frames(3, ui);
        assertEquals(id[0], context.debugDrawIdConflictsID);
        assertEquals(2, context.debugDrawIdConflictsCount);
        assertTrue(errorTooltipActive());
        // This isn't a recoverable error, so it's only shown in the tooltip
        assertEquals(0, context.errorCountCurrentFrame);

        // Turning the option off removes the highlight
        context.io.configDebugHighlightIdConflicts = false;
        frames(2, ui);
        assertEquals(0, context.debugDrawIdConflictsID);
        assertFalse(errorTooltipActive());
    }

    @Test
    void testAllowDuplicateIdIsNotAConflict() {
        final Vector2f center = new Vector2f();
        final int[] id = {0};
        final Runnable ui = conflictingButtons(true, center, id);
        frames(3, ui);
        moveMouse(center.x, center.y);
        frames(3, ui);
        assertEquals(0, context.debugDrawIdConflictsID);
        assertFalse(errorTooltipActive());
    }
}
