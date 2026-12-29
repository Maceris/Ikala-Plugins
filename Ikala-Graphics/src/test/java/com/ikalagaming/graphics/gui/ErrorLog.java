package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.Context;

import java.util.ArrayList;
import java.util.List;

/** Checks that the library logged exactly the errors that a test expects, usually none. */
final class ErrorLog {
    /** What every error in the debug log contains. */
    private static final String MARKER = "[ikgui-error]";

    /** Part of the line that the first error adds, which isn't an error itself. */
    private static final String SETTINGS = MARKER + " (current settings:";

    private final List<String> expected = new ArrayList<>();

    /**
     * Expect errors, which may be reported any number of times.
     *
     * @param messages Part of the message of each error.
     */
    void expect(String... messages) {
        expected.addAll(List.of(messages));
    }

    /**
     * Check that every logged error was expected, and that every expected error was logged.
     *
     * @param context The context that logged the errors.
     */
    void check(Context context) {
        final List<String> errors =
                context.debugLogBuffer.snapshot().stream()
                        .filter(line -> line.contains(MARKER) && !line.contains(SETTINGS))
                        .toList();
        final List<String> unexpected =
                errors.stream()
                        .filter(line -> expected.stream().noneMatch(line::contains))
                        .distinct()
                        .toList();
        assertTrue(unexpected.isEmpty(), () -> "Unexpected errors: " + unexpected);
        final List<String> missing =
                expected.stream()
                        .filter(
                                message ->
                                        errors.stream().noneMatch(line -> line.contains(message)))
                        .toList();
        assertTrue(missing.isEmpty(), () -> "Missing errors: " + missing + " in " + errors);
        expected.clear();
    }
}
