package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import org.joml.Vector2f;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tests that the help on breaking into the debugger names the method that debug breaks really call,
 * as that is where it says to put a breakpoint.
 */
class DebugBreakHelpTest extends IkGuiHeadless {

    /** A class and its debugBreak method, as help texts name it. */
    private static final Pattern NAMED = Pattern.compile("(\\w+)\\.debugBreak\\(\\)");

    /**
     * Check a help text.
     *
     * @param texts The texts shown, one of which names the method.
     */
    private static void assertNamesTheMethod(List<String> texts) {
        final String shown = String.join("\n", texts);
        final Matcher named = NAMED.matcher(shown);
        assertTrue(named.find(), () -> "No method named in " + shown);
        assertTrue(
                IkGuiImplDebugTools.class.getSimpleName().equals(named.group(1)),
                () -> named.group() + " isn't what debug breaks call");
        assertTrue(
                Arrays.stream(IkGuiImplDebugTools.class.getDeclaredMethods())
                        .anyMatch(method -> "debugBreak".equals(method.getName())),
                "There is no such method any more");
    }

    /** The tooltip on the debug break buttons. */
    @Test
    void theButtonsTooltipNamesTheMethod() {
        final List<String> texts = new ArrayList<>();
        try (MockedStatic<IkGuiImplPopups> popups = mockStatic(IkGuiImplPopups.class);
                MockedStatic<IkGuiImplLayout> layout = mockStatic(IkGuiImplLayout.class);
                MockedStatic<IkGuiImplText> text = mockStatic(IkGuiImplText.class)) {
            popups.when(IkGuiImplPopups::beginItemTooltip).thenReturn(true);
            text.when(() -> IkGuiImplText.textUnformatted(anyString()))
                    .thenAnswer(call -> texts.add(call.getArgument(0)) ? null : null);
            IkGuiImplDebugTools.debugBreakButtonTooltip(false, "in begin()");
        }
        assertNamesTheMethod(texts);
    }

    /** The help marker in the metrics window's tools. */
    @Test
    void theMetricsHelpNamesTheMethod() {
        final List<String> texts = new ArrayList<>();
        try (MockedStatic<IkGui> gui = mockStatic(IkGui.class);
                MockedStatic<IkGuiImplLayout> layout = mockStatic(IkGuiImplLayout.class);
                MockedStatic<IkGuiImplMetrics> metrics =
                        mockStatic(IkGuiImplMetrics.class, CALLS_REAL_METHODS)) {
            gui.when(() -> IkGui.treeNode("Tools")).thenReturn(true);
            gui.when(() -> IkGui.calcTextSize(anyString())).thenReturn(new Vector2f());
            metrics.when(() -> IkGuiImplMetrics.metricsHelpMarker(anyString()))
                    .thenAnswer(call -> texts.add(call.getArgument(0)) ? null : null);
            IkGuiImplMetrics.showToolsSection();
        }
        assertNamesTheMethod(texts);
    }
}
