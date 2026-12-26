package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.Role;

import lombok.NonNull;

/**
 * How one layer sits in the sound over a bar. Levels and tones slide evenly from start to end, so
 * layers come and go without a jolt.
 *
 * @param role What it plays.
 * @param genre The genre it comes from. A role has two layers while one genre takes over another.
 * @param levelStart Its level as the bar starts, from 0 to 1.
 * @param levelEnd Its level as the bar ends.
 * @param toneStart How open its filter is as the bar starts, from 0, muffled, to 1.
 * @param toneEnd How open its filter is as the bar ends.
 */
public record Mix(
        @NonNull Role role,
        @NonNull Genre genre,
        double levelStart,
        double levelEnd,
        double toneStart,
        double toneEnd) {}
