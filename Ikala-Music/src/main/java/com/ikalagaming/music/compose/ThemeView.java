package com.ikalagaming.music.compose;

import lombok.NonNull;

/**
 * A theme, for people to look at.
 *
 * @param name Its name.
 * @param origin Where it came from.
 * @param chords Its chords.
 * @param plays Phrases it has played in.
 * @param familiarity How well the listener knows it now, from 0 to 1.
 * @param playing Whether it is playing now.
 */
public record ThemeView(
        @NonNull String name,
        @NonNull String origin,
        @NonNull String chords,
        int plays,
        double familiarity,
        boolean playing) {}
