package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.BitSet;

/**
 * Text whose writing was evened out by a {@link Writing}, which still knows what was typed.
 *
 * @param text The text.
 * @param isSpaced Whether words have to end where a space or a sign is.
 * @param edges Where a character, as a reader sees it, starts or the text ends.
 * @param origins Where each part of it was in what was typed, and how long that was at the end.
 * @param typed What was typed.
 */
record Evened(
        @NonNull String text,
        boolean isSpaced,
        @NonNull BitSet edges,
        int @NonNull [] origins,
        @NonNull String typed) {

    /** Keeps the letters around it apart, as in Persian. */
    private static final int NON_JOINER = 0x200c;

    /** Joins the letters around it, as in Hindi. */
    private static final int JOINER = 0x200d;

    /**
     * How long it is.
     *
     * @return The length of the evened text.
     */
    int length() {
        return text.length();
    }

    /**
     * Where the next word can start.
     *
     * @param at Where the last one ended.
     * @return The same place, or past a space.
     */
    int pastSpace(int at) {
        return at < text.length() && text.charAt(at) == ' ' ? at + 1 : at;
    }

    /**
     * Whether a word can end somewhere.
     *
     * @param end Where, which is after its first character.
     * @return False in the middle of a character, or of a longer word if spaces matter.
     */
    boolean canEnd(int end) {
        return edges.get(end)
                && (!isSpaced
                        || end == text.length()
                        || !isInWord(text.codePointAt(end))
                        || !isInWord(text.codePointBefore(end)));
    }

    /**
     * Whether words are made of a character: letters and digits, the marks that go on them, such as
     * the vowels of Hindi, and what joins or parts letters within a word.
     *
     * @param character The character.
     * @return False if it is between words.
     */
    static boolean isInWord(int character) {
        return Character.isLetterOrDigit(character)
                || switch (Character.getType(character)) {
                    case Character.NON_SPACING_MARK,
                                    Character.COMBINING_SPACING_MARK,
                                    Character.ENCLOSING_MARK ->
                            true;
                    default -> character == NON_JOINER || character == JOINER;
                };
    }

    /**
     * What was typed at a part of the text.
     *
     * @param from Where the part starts.
     * @param to Where it ends.
     * @return The part before it was evened out.
     */
    String typed(int from, int to) {
        return typed.substring(origins[from], origins[to]).strip();
    }

    /**
     * Where a part of the text was typed.
     *
     * @param from Where the part starts.
     * @param to Where it ends.
     * @return The same in what was typed, without spaces around it.
     */
    Explanation.Span span(int from, int to) {
        final int start = origins[Math.min(pastSpace(from), to)];
        return new Explanation.Span(start, start + typed(from, to).length());
    }
}
