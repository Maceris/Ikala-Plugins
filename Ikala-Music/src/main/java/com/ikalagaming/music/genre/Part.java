package com.ikalagaming.music.genre;

import lombok.NonNull;

import java.util.List;

/**
 * How a genre plays one role.
 *
 * @param role The role.
 * @param patch The instrument, from instruments.yml.
 * @param style How notes are chosen.
 * @param from The energy it comes in at.
 * @param to The energy it drops out above.
 * @param low The lowest pitch it plays.
 * @param high The highest pitch it plays.
 * @param level Its loudness.
 * @param pan Where it sits, from -1 (left) to 1 (right).
 * @param reverb How much goes to the reverb.
 * @param delay How much goes to the echo.
 * @param duck How much the kick pushes it down.
 * @param amp How hard it drives a guitar amplifier, or 0 for none.
 * @param ring How much a piano's other strings ring along, from 0 to 1.
 * @param alt A second instrument for steps marked a, like an open hat or a muted guitar; empty for
 *     none.
 * @param patterns Rhythms to choose from.
 */
public record Part(
        @NonNull Role role,
        @NonNull String patch,
        @NonNull Style style,
        double from,
        double to,
        int low,
        int high,
        float level,
        float pan,
        float reverb,
        float delay,
        float duck,
        float amp,
        float ring,
        @NonNull String alt,
        @NonNull List<Pattern> patterns) {
    /**
     * A rhythm, one character per step: x is a hit, X an accent, o a quiet hit that may be left
     * out, a the second instrument, and a dot is a rest.
     *
     * @param energy The energy it suits best.
     * @param grid The steps, a whole number of bars.
     */
    public record Pattern(double energy, @NonNull String grid) {}

    /**
     * Whether it plays at an energy.
     *
     * @param energy The energy.
     * @return How far outside its range the energy is, or 0 inside it.
     */
    public double outside(double energy) {
        return Math.max(0, Math.max(from - energy, energy - to));
    }
}
