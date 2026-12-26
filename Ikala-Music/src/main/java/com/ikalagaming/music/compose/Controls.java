package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Role;

import lombok.NonNull;
import lombok.With;

import java.util.Map;

/**
 * Settings for how the composer works, apart from what the music should become.
 *
 * @param way How to change genre.
 * @param wander Whether energy drifts a little by itself while nothing changes.
 * @param gaps Whether to leave a silence now and then.
 * @param playMinutes About how long to play between silences.
 * @param gapSeconds About how long a silence lasts.
 * @param tempoScale Multiplies the tempo, for trying things out.
 * @param forced Roles held on (true) or off (false), whatever the energy.
 */
@With
public record Controls(
        @NonNull Way way,
        boolean wander,
        boolean gaps,
        double playMinutes,
        double gapSeconds,
        double tempoScale,
        @NonNull Map<Role, Boolean> forced) {
    /** The usual settings. */
    public static final Controls DEFAULT = new Controls(Way.AUTO, true, true, 7, 20, 1, Map.of());
}
