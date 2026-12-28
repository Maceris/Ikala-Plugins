package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;

/**
 * How something was understood, for whoever teaches a language its words.
 *
 * @param text What was typed, evened out.
 * @param words Every word in it.
 * @param readings Every way to understand it, the best first.
 * @param answer What came of it.
 * @param <T> What the game calls things.
 */
public record Explanation<T>(
        @NonNull String text,
        @NonNull List<Word> words,
        @NonNull List<Reading<T>> readings,
        @NonNull Answer<T> answer) {

    /**
     * A word that was found, whether or not it was used.
     *
     * @param at Where it starts.
     * @param word How it was typed.
     * @param use What it is for.
     */
    public record Word(int at, @NonNull String word, @NonNull String use) {}

    /**
     * One way to understand it.
     *
     * @param answer What it would mean.
     * @param cost How unlikely that is. The least wins.
     */
    public record Reading<T>(@NonNull Answer<T> answer, int cost) {}

    /** Makes the lists unchangeable. */
    public Explanation {
        words = List.copyOf(words);
        readings = List.copyOf(readings);
    }

    /**
     * Whether the best way to understand it is no better than another, so that only the order of
     * files decides.
     *
     * @return True if so, which more or other words should change.
     */
    public boolean isTied() {
        return readings.size() > 1 && readings.getFirst().cost() == readings.get(1).cost();
    }
}
