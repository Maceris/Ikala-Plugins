package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One way to say something, such as "{Who} {takes} {the_thing}." What each hole means is up to the
 * {@link Wording}.
 *
 * @param when What has to be true for it: facts, or something about a value, such as {@code
 *     thing:many}.
 * @param text What it says.
 */
public record Line(@NonNull List<String> when, @NonNull String text) {

    /** A hole, and the value it goes with if it says so. */
    private static final Pattern HOLE = Pattern.compile("\\{([^{}:]+)(?::([a-z][a-z0-9_]*))?}");

    /** Makes the list unchangeable. */
    public Line {
        when = List.copyOf(when);
    }

    /** A piece of a line. */
    sealed interface Piece {}

    /**
     * Text that stays as it is.
     *
     * @param text The text.
     */
    record Fixed(@NonNull String text) implements Piece {}

    /**
     * A hole.
     *
     * @param text What is in it.
     * @param of The value it says it goes with, or null.
     */
    record Hole(@NonNull String text, String of) implements Piece {}

    /**
     * The pieces of the text.
     *
     * @return The pieces.
     */
    List<Piece> pieces() {
        final List<Piece> out = new ArrayList<>();
        final Matcher holes = HOLE.matcher(text);
        int at = 0;
        while (holes.find()) {
            if (holes.start() > at) {
                out.add(new Fixed(text.substring(at, holes.start())));
            }
            out.add(new Hole(holes.group(1), holes.group(2)));
            at = holes.end();
        }
        if (at < text.length()) {
            out.add(new Fixed(text.substring(at)));
        }
        return out;
    }
}
