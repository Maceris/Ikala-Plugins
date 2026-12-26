package com.ikalagaming.music.compose;

import lombok.NonNull;

import java.util.List;

/**
 * Something the composer decided, and what else it could have been.
 *
 * @param bar The bar it took effect at.
 * @param what What was decided, like "Theme" or "Layers".
 * @param chosen What it chose.
 * @param why The reason, in a few words.
 * @param options What it chose from, best first; empty if there was no contest.
 */
public record Decision(
        long bar,
        @NonNull String what,
        @NonNull String chosen,
        @NonNull String why,
        @NonNull List<Option> options) {
    /**
     * A choice that was open.
     *
     * @param name What it was.
     * @param score How good it looked.
     */
    public record Option(@NonNull String name, double score) {}
}
