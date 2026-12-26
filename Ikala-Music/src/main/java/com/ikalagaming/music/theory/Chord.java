package com.ikalagaming.music.theory;

import java.util.ArrayList;
import java.util.List;

/**
 * A chord, as degrees of whatever scale is in use.
 *
 * @param root The degree it is built on, from 0.
 * @param size How many notes are stacked: 2 is root and fifth, 3 a plain chord, 4 a seventh, 5 a
 *     ninth.
 * @param dominant Whether its third is raised and its seventh lowered as needed to make it pull to
 *     the chord a fourth above, borrowing notes from outside the scale.
 */
public record Chord(int root, int size, boolean dominant) {
    /** Names of the degrees, as chords. */
    private static final String[] NUMERALS = {"I", "II", "III", "IV", "V", "VI", "VII"};

    /** Names of the pitches in an octave. */
    private static final String[] PITCHES = {
        "C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"
    };

    /** Semitones from a dominant chord's root to its third, fifth and seventh. */
    private static final double[] DOMINANT = {0, 4, 7, 10};

    /** Semitones in a major third, at least. */
    private static final double MAJOR_THIRD = 3.5;

    /**
     * Make a chord from the scale's own notes.
     *
     * @param root The degree it is built on, from 0.
     * @param size How many notes are stacked.
     */
    public Chord(int root, int size) {
        this(root, size, false);
    }

    /**
     * The notes in use while this chord sounds: the scale, with any borrowed notes in place of its
     * own. It has as many degrees as the scale, so tunes can move between them.
     *
     * @param scale The scale in use.
     * @return The scale for this chord.
     */
    public Scale over(Scale scale) {
        if (!dominant || scale.size() != Scale.SEVEN) {
            return scale;
        }
        final List<Double> steps = new ArrayList<>(scale.steps());
        final double from = scale.pitch(0, root);
        for (int i = 1; i < DOMINANT.length; ++i) {
            final int degree = root + i * 2;
            final double move = from + DOMINANT[i] - scale.pitch(0, degree);
            final int step = Math.floorMod(degree, scale.size());
            steps.set(step, steps.get(step) + move);
        }
        return new Scale(scale.name(), List.copyOf(steps));
    }

    /**
     * The chord's notes, lowest first, as degrees.
     *
     * @param scale The scale in use.
     * @return The degrees.
     */
    public int[] degrees(Scale scale) {
        if (scale.size() < Scale.SEVEN) {
            // Too few notes to stack thirds: the home note, and those nearest a fourth and fifth
            return new int[] {root, root + 2, root + 3};
        }
        if (size == 2) {
            return new int[] {root, root + 4};
        }
        final int[] notes = new int[size];
        for (int i = 0; i < size; ++i) {
            notes[i] = root + i * 2;
        }
        return notes;
    }

    /**
     * Whether a melody can rest on a degree while this chord sounds: it is the root, third or
     * fifth.
     *
     * @param scale The scale in use.
     * @param degree The degree, in any octave.
     * @return True if it is stable.
     */
    public boolean holds(Scale scale, int degree) {
        final int above = Math.floorMod(degree - root, scale.size());
        if (scale.size() < Scale.SEVEN) {
            return above == 0 || above == 2 || above == 3;
        }
        return above == 0 || above == 2 || above == 4;
    }

    /**
     * The nearest degree a melody can rest on.
     *
     * @param scale The scale in use.
     * @param degree Where to look from.
     * @param up Whether to prefer going up when two are as near.
     * @return The degree.
     */
    public int nearest(Scale scale, int degree, boolean up) {
        final int first = up ? 1 : -1;
        for (int distance = 0; ; ++distance) {
            if (holds(scale, degree + distance * first)) {
                return degree + distance * first;
            }
            if (holds(scale, degree - distance * first)) {
                return degree - distance * first;
            }
        }
    }

    /**
     * Name the chord for people, by its place in the key: capitals for major.
     *
     * @param scale The scale in use.
     * @return The name.
     */
    public String describe(Scale scale) {
        final int degree = Math.floorMod(root, scale.size());
        final String numeral = NUMERALS[degree];
        if (scale.size() < Scale.SEVEN || size == 2) {
            return numeral;
        }
        if (dominant) {
            return numeral + "7";
        }
        final double third = scale.pitch(0, degree + 2) - scale.pitch(0, degree);
        return third > MAJOR_THIRD ? numeral : numeral.toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Name a pitch without its octave.
     *
     * @param pitch The pitch in semitones.
     * @return The nearest name.
     */
    public static String pitchName(double pitch) {
        return PITCHES[Math.floorMod((int) Math.round(pitch), PITCHES.length)];
    }
}
