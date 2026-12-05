package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.TextFilter;
import com.ikalagaming.graphics.gui.enums.Condition;

import org.joml.Vector2f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/** Tests for the TextFilter helper. */
class IkGuiTextFilterTest extends IkGuiHeadless {
    private static final List<String> LINES =
            List.of(
                    "aaa1.c",
                    "bbb1.c",
                    "ccc1.c",
                    "aaa2.cpp",
                    "bbb2.cpp",
                    "ccc2.cpp",
                    "abc.h",
                    "hello, world");

    private static List<String> filter(String filterText) {
        final TextFilter filter = new TextFilter(filterText);
        return LINES.stream().filter(filter::passFilter).toList();
    }

    @Test
    void testEmptyFilterPassesEverything() {
        final TextFilter filter = new TextFilter();
        assertFalse(filter.isActive());
        assertTrue(filter.passFilter("anything"));
        assertTrue(filter.passFilter(null));
        assertEquals(LINES, filter("   "));
    }

    /** Filters, the lines of {@link #LINES} they pass in order, and what the case shows. */
    static Stream<Arguments> filters() {
        return Stream.of(
                Arguments.of("AAA", List.of("aaa1.c", "aaa2.cpp"), "a single word ignores case"),
                Arguments.of("aaa cpp", List.of("aaa2.cpp"), "spaces require all words"),
                Arguments.of("aaa,.h", List.of("aaa1.c", "aaa2.cpp", "abc.h"), "commas match any"),
                Arguments.of(
                        "aaa cpp,bbb 1",
                        List.of("bbb1.c", "aaa2.cpp"),
                        "each comma separated sequence can have several required words"),
                Arguments.of(
                        "-aaa",
                        List.of(
                                "bbb1.c",
                                "ccc1.c",
                                "bbb2.cpp",
                                "ccc2.cpp",
                                "abc.h",
                                "hello, world"),
                        "exclusions"),
                Arguments.of("aaa -cpp", List.of("aaa1.c"), "exclusions apply on top"),
                Arguments.of("aaa,-cpp", List.of("aaa1.c"), "exclusions apply anywhere"),
                Arguments.of("\"o, w\"", List.of("hello, world"), "quotes match exactly"),
                Arguments.of(
                        "\"lo, wor",
                        List.of("hello, world"),
                        "an unterminated quote runs to the end"));
    }

    @ParameterizedTest(name = "{2}: {0}")
    @MethodSource("filters")
    void testFilter(String filterText, List<String> expected, String description) {
        assertEquals(expected, filter(filterText), description);
    }

    @Test
    void testClearAndRebuild() {
        final TextFilter filter = new TextFilter("abc");
        assertTrue(filter.isActive());
        assertFalse(filter.passFilter("xyz"));
        filter.inputBuffer.set("xy");
        filter.build();
        assertTrue(filter.passFilter("xyz"));
        filter.clear();
        assertFalse(filter.isActive());
        assertTrue(filter.passFilter("anything"));
    }

    @Test
    void testDrawRebuildsWhenTyping() {
        final TextFilter filter = new TextFilter();
        final boolean[] changed = new boolean[1];
        final Vector2f min = new Vector2f();
        final Vector2f max = new Vector2f();
        final Runnable ui =
                () -> {
                    IkGui.setNextWindowPos(50, 50, Condition.FIRST_USE_EVER);
                    IkGui.setNextWindowSize(300, 200, Condition.FIRST_USE_EVER);
                    IkGui.begin("Filter");
                    changed[0] |= filter.draw("Filter");
                    IkGui.getItemRectMin(min);
                    IkGui.getItemRectMax(max);
                    IkGui.end();
                };
        frames(2, ui);
        click(min.x + 5, (min.y + max.y) * 0.5f, ui);
        context.io.addInputCharacters("bb");
        frames(2, ui);
        assertTrue(changed[0]);
        assertEquals("bb", filter.inputBuffer.get());
        assertEquals(
                Arrays.asList("bbb1.c", "bbb2.cpp"),
                LINES.stream().filter(filter::passFilter).toList());
    }
}
