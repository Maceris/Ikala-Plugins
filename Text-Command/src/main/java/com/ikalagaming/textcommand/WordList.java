package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Words with what they mean, for finding every one that starts at some place in a text.
 *
 * @param <T> What they mean.
 */
final class WordList<T> {

    /** Told about each word that is found. */
    @FunctionalInterface
    interface Finder<T> {
        /**
         * A word was found.
         *
         * @param end Where it ends.
         * @param value What it means.
         */
        void found(int end, T value);
    }

    /** All words that start the same way. */
    private static final class Node<T> {
        /** Longer ones, by the next character. */
        private final Map<Character, Node<T>> next = new HashMap<>(4);

        /** What the word that ends here means. */
        private final List<T> values = new ArrayList<>(1);
    }

    /** Where every word starts. */
    private final Node<T> root = new Node<>();

    /**
     * Add a word.
     *
     * @param word The word, evened out. Nothing happens if there is nothing in it.
     * @param value What it means.
     */
    void add(@NonNull String word, @NonNull T value) {
        if (word.isEmpty()) {
            return;
        }
        Node<T> node = root;
        for (int i = 0; i < word.length(); ++i) {
            node = node.next.computeIfAbsent(word.charAt(i), key -> new Node<>());
        }
        if (!node.values.contains(value)) {
            node.values.add(value);
        }
    }

    /** Told about each word that is nearly another. */
    @FunctionalInterface
    interface Neighbor<T> {
        /**
         * A word was found.
         *
         * @param word The word, evened out.
         * @param typos How many typos turn one into the other.
         * @param value What it means.
         */
        void found(@NonNull String word, int typos, @NonNull T value);
    }

    /**
     * Find every word that could have been meant by another. A typo is a character too many, one
     * too few, a wrong one, or two that are the wrong way round.
     *
     * @param word The other, evened out.
     * @param most The most typos there can be.
     * @param finder Told about each.
     */
    void near(@NonNull String word, int most, @NonNull Neighbor<T> finder) {
        final int[] start = new int[word.length() + 1];
        for (int i = 0; i < start.length; ++i) {
            start[i] = i;
        }
        near(root, new StringBuilder(), new int[][] {start}, word, most, finder);
    }

    /**
     * Go on with words that start in some way.
     *
     * @param node Where they go on.
     * @param read How they start.
     * @param rows How many typos are between the last few starts of that and each start of the
     *     word.
     * @param word The word.
     * @param most The most typos there can be.
     * @param finder Told about each.
     */
    private static <T> void near(
            @NonNull Node<T> node,
            @NonNull StringBuilder read,
            int @NonNull [][] rows,
            @NonNull String word,
            int most,
            @NonNull Neighbor<T> finder) {
        final int[] last = rows[rows.length - 1];
        if (last[word.length()] <= most) {
            node.values.forEach(value -> finder.found(read.toString(), last[word.length()], value));
        }
        if (Arrays.stream(last).min().orElseThrow() > most) {
            return;
        }
        node.next.forEach(
                (one, next) -> {
                    final int[] row = new int[last.length];
                    row[0] = last[0] + 1;
                    for (int i = 1; i < row.length; ++i) {
                        final int changed = last[i - 1] + (word.charAt(i - 1) == one ? 0 : 1);
                        row[i] = Math.min(changed, Math.min(last[i], row[i - 1]) + 1);
                        if (rows.length > 1
                                && i > 1
                                && word.charAt(i - 2) == one
                                && word.charAt(i - 1) == read.charAt(read.length() - 1)) {
                            row[i] = Math.min(row[i], rows[rows.length - 2][i - 2] + 1);
                        }
                    }
                    read.append(one);
                    near(next, read, new int[][] {last, row}, word, most, finder);
                    read.setLength(read.length() - 1);
                });
    }

    /**
     * Find every word that starts somewhere.
     *
     * @param text The text.
     * @param at Where the last word ended.
     * @param finder Told about each.
     */
    void find(@NonNull Evened text, int at, @NonNull Finder<T> finder) {
        Node<T> node = root;
        int end = text.pastSpace(at);
        while (end < text.length()) {
            node = node.next.get(text.text().charAt(end));
            if (node == null) {
                return;
            }
            ++end;
            if (!node.values.isEmpty() && text.canEnd(end)) {
                for (T value : node.values) {
                    finder.found(end, value);
                }
            }
        }
    }
}
