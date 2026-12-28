package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.text.BreakIterator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Evens out what a language counts as the same writing, both in what is typed and in its words. */
final class Writing {

    /** What spaces mean in a language. */
    enum Spaces {
        /** Words end at them, and nowhere else but at signs. */
        REQUIRED,
        /** They may be there, but words also end elsewhere. */
        OPTIONAL,
        /** They mean nothing. */
        IGNORED;

        /**
         * How files write it.
         *
         * @return The key.
         */
        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** What is between the ends of a range of characters. */
    private static final String RANGE = "-";

    /** What spaces mean. */
    private final Spaces spaces;

    /** What each character is written as instead. */
    private final Map<String, String> same = new HashMap<>();

    Writing(@NonNull Spaces spaces) {
        this.spaces = spaces;
    }

    /**
     * Count some writing as the same as another.
     *
     * @param from One character, or a range of them like {@code a-z}.
     * @param to What it is the same as, which is a range if the other is.
     * @return False if the ranges don't have the same length.
     */
    boolean addSame(@NonNull String from, @NonNull String to) {
        final int[] ones = from.codePoints().toArray();
        final int[] others = to.codePoints().toArray();
        if (!isRange(ones)) {
            same.put(plain(from), plain(to));
            return true;
        }
        if (!isRange(others) || ones[2] - ones[0] != others[2] - others[0]) {
            return false;
        }
        for (int i = 0; i <= ones[2] - ones[0]; ++i) {
            same.put(plain(Character.toString(ones[0] + i)), Character.toString(others[0] + i));
        }
        return true;
    }

    /**
     * Whether some writing can be counted as the same as another. Text is evened out a character at
     * a time, so only one, or a range of them, is ever looked for.
     *
     * @param from The writing.
     * @return True if so.
     */
    static boolean isOneOrRange(@NonNull String from) {
        final BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(from);
        return isRange(from.codePoints().toArray())
                || !from.isEmpty() && characters.following(0) == from.length();
    }

    private static boolean isRange(int @NonNull [] text) {
        return text.length == 3 && text[1] == RANGE.charAt(0);
    }

    /**
     * What any language counts as the same: one way to write each character, in lowercase.
     *
     * @param text The text.
     * @return The text as it is compared.
     */
    private static String plain(@NonNull String text) {
        // By way of uppercase, so that all letters without a lowercase of their own come out equal
        return Normalizer.normalize(
                Normalizer.normalize(text, Normalizer.Form.NFKC)
                        .toUpperCase(Locale.ROOT)
                        .toLowerCase(Locale.ROOT),
                Normalizer.Form.NFKC);
    }

    /**
     * Even out some text.
     *
     * @param typed The text.
     * @return The text as it is compared.
     */
    Evened even(@NonNull String typed) {
        final StringBuilder out = new StringBuilder();
        final BitSet edges = new BitSet();
        final List<Integer> origins = new ArrayList<>();
        final BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(typed);
        int start = characters.first();
        for (int end = characters.next(); end != BreakIterator.DONE; end = characters.next()) {
            String one = plain(typed.substring(start, end));
            if (one.isBlank()) {
                final boolean isKept =
                        spaces == Spaces.REQUIRED
                                && !out.isEmpty()
                                && out.charAt(out.length() - 1) != ' ';
                one = isKept ? " " : "";
            }
            one = same.getOrDefault(one, one);
            edges.set(out.length());
            for (int i = 0; i < one.length(); ++i) {
                origins.add(start);
            }
            out.append(one);
            start = end;
        }
        if (!out.isEmpty() && out.charAt(out.length() - 1) == ' ') {
            out.setLength(out.length() - 1);
            origins.removeLast();
        }
        origins.add(typed.length());
        edges.set(out.length());
        return new Evened(
                out.toString(),
                spaces == Spaces.REQUIRED,
                edges,
                origins.stream().mapToInt(Integer::intValue).toArray(),
                typed);
    }

    /**
     * Even out a word of the language.
     *
     * @param word The word, or several.
     * @return The word as it is compared.
     */
    String word(@NonNull String word) {
        return even(word).text();
    }
}
