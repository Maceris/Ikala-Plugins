package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A piece of a pattern. */
sealed interface Token {

    /** Words and slots, such as {@code {adjective}*}. */
    Pattern PIECE = Pattern.compile("\\{([a-z0-9_]+)(?::([\\w.]+))?}([?*])?|[^\\s{}]+|\\s+");

    /**
     * A word that has to be there.
     *
     * @param word The word, evened out.
     */
    record Word(@NonNull String word) implements Token {}

    /**
     * A place for something.
     *
     * @param name What goes there.
     * @param form The form it has to have, or null.
     * @param isOptional Whether it can be left out.
     * @param isRepeated Whether there can be several.
     */
    record Slot(@NonNull String name, String form, boolean isOptional, boolean isRepeated)
            implements Token {}

    /**
     * Read a pattern.
     *
     * @param text The pattern.
     * @param writing Evens out its words.
     * @return Its pieces.
     * @throws IllegalArgumentException If it can't be read, with the rest from where it can't.
     */
    static List<Token> read(@NonNull String text, @NonNull Writing writing) {
        final List<Token> out = new ArrayList<>();
        final Matcher pieces = PIECE.matcher(text);
        int at = 0;
        while (at < text.length()) {
            if (!pieces.find(at) || pieces.start() != at) {
                throw new IllegalArgumentException(text.substring(at));
            }
            at = pieces.end();
            if (pieces.group(1) != null) {
                final String many = pieces.group(3);
                out.add(new Slot(pieces.group(1), pieces.group(2), many != null, "*".equals(many)));
            } else if (!pieces.group().isBlank()) {
                out.add(new Word(writing.word(pieces.group())));
            }
        }
        return List.copyOf(out);
    }
}
