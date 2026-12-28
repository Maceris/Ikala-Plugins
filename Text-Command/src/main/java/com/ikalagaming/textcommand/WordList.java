package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.ArrayList;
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
