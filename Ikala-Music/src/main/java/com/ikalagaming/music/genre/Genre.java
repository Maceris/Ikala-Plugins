package com.ikalagaming.music.genre;

import com.ikalagaming.music.theory.Scale;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * Everything that makes a genre itself, read from a file.
 *
 * @param id What scripts and files call it.
 * @param name What people see.
 * @param family How it builds music.
 * @param tempoLow Its slowest beats per minute.
 * @param tempoHigh Its fastest.
 * @param pulse Whether it has a steady beat to feel.
 * @param beats Beats in a bar.
 * @param stepsPerBeat Steps in a beat in its rhythms: 4, or 3 for triplets.
 * @param swing How much longer the first of each pair of steps is than the second; 1 is even.
 * @param volume What to multiply its loudness by, so that genres match each other.
 * @param scales Its scales, brightest first. Tension picks among them.
 * @param chordSize How many notes chords have.
 * @param barsPerChord How long each chord lasts.
 * @param loopLength Chords in a loop: 1 stays on the home chord.
 * @param cadence Whether each phrase ends on a cadence, rather than looping.
 * @param forms Chord sequences to choose from instead of making one up, as degrees from 0, a chord
 *     a bar. Empty for most genres.
 * @param borrowing Which chords take notes from outside the scale.
 * @param modulates Whether new themes may arrive in a neighboring key.
 * @param expression How far players bend the tempo and swell through a phrase, from 0 to 1.
 * @param odds How likely each chord is to follow each, by degree from 1.
 * @param phraseBars Bars in a phrase.
 * @param melodyBars Bars one motif takes.
 * @param restful Whether the tune leaves long gaps.
 * @param stay How much it likes to go on with a theme.
 * @param contrast How much it likes new themes.
 * @param comeBack How much it likes old themes coming back.
 * @param parts The roles it has.
 */
public record Genre(
        @NonNull String id,
        @NonNull String name,
        @NonNull Family family,
        double tempoLow,
        double tempoHigh,
        boolean pulse,
        int beats,
        int stepsPerBeat,
        double swing,
        double volume,
        @NonNull List<Scale> scales,
        int chordSize,
        int barsPerChord,
        int loopLength,
        boolean cadence,
        @NonNull List<List<Integer>> forms,
        @NonNull Borrowing borrowing,
        boolean modulates,
        double expression,
        @NonNull Map<Integer, Map<Integer, Double>> odds,
        int phraseBars,
        int melodyBars,
        boolean restful,
        double stay,
        double contrast,
        double comeBack,
        @NonNull Map<Role, Part> parts) {

    /**
     * Steps in a bar of its rhythms.
     *
     * @return The number of steps.
     */
    public int stepsPerBar() {
        return beats * stepsPerBeat;
    }

    /**
     * Whether it has a drummer, whose beat clashes with any other.
     *
     * @return True if it does.
     */
    public boolean drummed() {
        return parts.containsKey(Role.KICK);
    }

    /**
     * Its middle tempo.
     *
     * @return Beats per minute.
     */
    public double tempo() {
        return (tempoLow + tempoHigh) / 2;
    }

    /**
     * Pick a scale for a tension: the brightest at 0, the darkest at 10.
     *
     * @param tension The tension.
     * @return Its place in {@link #scales()}.
     */
    public int scaleFor(double tension) {
        final int last = scales.size() - 1;
        return (int) Math.max(0, Math.min(last, Math.floor(tension / 10 * scales.size())));
    }
}
