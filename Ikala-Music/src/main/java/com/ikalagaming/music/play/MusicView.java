package com.ikalagaming.music.play;

import com.ikalagaming.music.compose.Bar;
import com.ikalagaming.music.compose.Controls;
import com.ikalagaming.music.compose.Decision;
import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.compose.ThemeView;

import lombok.NonNull;

import java.util.List;

/**
 * What the music is doing, for people to look at. Made anew at each bar and each change, and never
 * changed after.
 *
 * @param genre The genre's ID.
 * @param genreName The genre's name.
 * @param target What the music should be.
 * @param controls How the composer works.
 * @param blend The change of genre under way, or an empty string.
 * @param fading Whether older music is still fading out.
 * @param resting Whether it is in a silence.
 * @param seed The seed.
 * @param played The latest bars, oldest first, ending with the one playing.
 * @param draft The bars that come next if nothing changes.
 * @param decisions The latest decisions, newest first.
 * @param themes The themes, oldest first.
 */
public record MusicView(
        @NonNull String genre,
        @NonNull String genreName,
        @NonNull Target target,
        @NonNull Controls controls,
        @NonNull String blend,
        boolean fading,
        boolean resting,
        long seed,
        @NonNull List<Bar> played,
        @NonNull List<Bar> draft,
        @NonNull List<Decision> decisions,
        @NonNull List<ThemeView> themes) {}
