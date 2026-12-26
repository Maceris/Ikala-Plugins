package com.ikalagaming.music.theory;

import lombok.NonNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The notes music may use, as distances above a home note. Melodies are stored as degrees of a
 * scale, counted from 0, so the same tune works in any key, mode or tuning.
 *
 * @param name What it is called in genre files.
 * @param steps Semitones above home, rising from 0. Fractions give tunings off the piano's keys.
 */
public record Scale(@NonNull String name, @NonNull List<Double> steps) {
    /** Semitones in an octave. */
    public static final double OCTAVE = 12;

    /** How many notes most Western scales have, which chords are stacked from. */
    public static final int SEVEN = 7;

    /** How far off a piano key counts as a different tuning, in semitones. */
    private static final double TUNING_TOLERANCE = 0.05;

    /** Every known scale by name. */
    private static final Map<String, Scale> ALL = new LinkedHashMap<>();

    static {
        add("lydian", 0, 2, 4, 6, 7, 9, 11);
        add("major", 0, 2, 4, 5, 7, 9, 11);
        add("mixolydian", 0, 2, 4, 5, 7, 9, 10);
        add("dorian", 0, 2, 3, 5, 7, 9, 10);
        add("minor", 0, 2, 3, 5, 7, 8, 10);
        add("harmonic_minor", 0, 2, 3, 5, 7, 8, 11);
        add("phrygian", 0, 1, 3, 5, 7, 8, 10);
        add("phrygian_dominant", 0, 1, 4, 5, 7, 8, 10);
        add("major_pentatonic", 0, 2, 4, 7, 9);
        add("minor_pentatonic", 0, 3, 5, 7, 10);
        add("hirajoshi", 0, 2, 3, 7, 8);
        add("in", 0, 1, 5, 7, 8);
        // Five nearly even steps. Real slendro sets differ from one another
        add("slendro", 0, 2.4, 4.8, 7.2, 9.6);
    }

    private static void add(String name, double... steps) {
        ALL.put(name, new Scale(name, java.util.Arrays.stream(steps).boxed().toList()));
    }

    /**
     * Find a scale.
     *
     * @param name Its name.
     * @return The scale.
     * @throws IllegalArgumentException If there is none by that name.
     */
    public static Scale named(@NonNull String name) {
        final Scale scale = ALL.get(name);
        if (scale == null) {
            throw new IllegalArgumentException("No scale named " + name + ", only " + ALL.keySet());
        }
        return scale;
    }

    /**
     * How many notes it has.
     *
     * @return The number of notes in an octave.
     */
    public int size() {
        return steps.size();
    }

    /**
     * The pitch of a degree.
     *
     * @param home The home note's pitch, where middle C is 60.
     * @param degree The degree, counted from 0; below 0 or past the size reach other octaves.
     * @return The pitch in semitones.
     */
    public double pitch(double home, int degree) {
        return home
                + steps.get(Math.floorMod(degree, size()))
                + OCTAVE * Math.floorDiv(degree, size());
    }

    /**
     * Whether music in this scale is in tune with music in another.
     *
     * @param other The other scale.
     * @return True if both are on piano keys, or both have the same steps.
     */
    public boolean inTuneWith(@NonNull Scale other) {
        return steps.equals(other.steps) || (onKeys() && other.onKeys());
    }

    private boolean onKeys() {
        return steps.stream().allMatch(step -> Math.abs(step - Math.rint(step)) < TUNING_TOLERANCE);
    }
}
