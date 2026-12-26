package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Role;

import lombok.NonNull;

/**
 * One note or drum hit.
 *
 * @param role What plays it.
 * @param layer The ID of the genre whose part this is, or empty for an effect of its own.
 * @param patch The instrument.
 * @param beat When it starts, in beats from the start of its bar.
 * @param length How long it lasts, in beats.
 * @param pitch Its pitch, where middle C is 60 and fractions are allowed; 0 for drums.
 * @param velocity How hard it is played, from 0 to 1.
 * @param bend How far below its pitch it starts, in semitones, before being pulled up to it.
 */
public record Note(
        @NonNull Role role,
        @NonNull String layer,
        @NonNull String patch,
        double beat,
        double length,
        double pitch,
        double velocity,
        double bend) {
    /**
     * Make a note that starts on its pitch.
     *
     * @param role What plays it.
     * @param layer The ID of the genre whose part this is.
     * @param patch The instrument.
     * @param beat When it starts.
     * @param length How long it lasts.
     * @param pitch Its pitch.
     * @param velocity How hard it is played.
     */
    public Note(
            Role role,
            String layer,
            String patch,
            double beat,
            double length,
            double pitch,
            double velocity) {
        this(role, layer, patch, beat, length, pitch, velocity, 0);
    }
}
