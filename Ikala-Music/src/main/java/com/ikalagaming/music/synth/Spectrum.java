package com.ikalagaming.music.synth;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** How loud each overtone of a real instrument was measured to be, at pitches over its range. */
final class Spectrum {
    /** The file they are in, among the plugin's resources. */
    private static final String FILE = "music/spectra.yml";

    /** Decibels a letter stands for. */
    private static final double STEP = 2;

    /** Decibels down at which an overtone no longer matters. */
    static final double NOTHING = 50;

    private static final Map<String, Spectrum> ALL = load();

    /** Decibels below the loudest for each overtone, by pitch. */
    private final TreeMap<Integer, double[]> notes = new TreeMap<>();

    /**
     * Get an instrument's.
     *
     * @param name Its name.
     * @return Its overtones.
     */
    static Spectrum named(String name) {
        final Spectrum found = ALL.get(name);
        if (found == null) {
            throw new IllegalArgumentException("no spectrum named " + name);
        }
        return found;
    }

    private static Map<String, Spectrum> load() {
        final Map<String, Map<Integer, String>> read;
        try (InputStream stream = Spectrum.class.getClassLoader().getResourceAsStream(FILE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing from the plugin: " + FILE);
            }
            read = new Yaml(new SafeConstructor(new LoaderOptions())).load(stream);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't read " + FILE, e);
        }
        final Map<String, Spectrum> all = new LinkedHashMap<>();
        read.forEach(
                (name, rows) -> {
                    final Spectrum spectrum = new Spectrum();
                    rows.forEach(
                            (pitch, letters) ->
                                    spectrum.notes.put(
                                            pitch,
                                            letters.chars()
                                                    .mapToDouble(letter -> (letter - 'A') * STEP)
                                                    .toArray()));
                    all.put(name, spectrum);
                });
        return all;
    }

    /**
     * The levels of a pitch's overtones, between those measured either side of it.
     *
     * @param pitch The pitch.
     * @return Decibels, 0 or less, starting with the lowest overtone.
     */
    double[] levels(double pitch) {
        final Map.Entry<Integer, double[]> below = below(pitch);
        final Map.Entry<Integer, double[]> above = above(pitch);
        final int apart = above.getKey() - below.getKey();
        final double part =
                apart == 0 ? 0 : Math.max(0, Math.min(1, (pitch - below.getKey()) / apart));
        final int longest = Math.max(below.getValue().length, above.getValue().length);
        final double[] levels = new double[longest];
        for (int i = 0; i < longest; ++i) {
            levels[i] = -(at(below, i) * (1 - part) + at(above, i) * part);
        }
        return levels;
    }

    /**
     * How the overtones' levels change as the pitch rises, because the body rings at frequencies of
     * its own. This is what makes vibrato shimmer.
     *
     * @param pitch The pitch.
     * @param steepest The most to report.
     * @return Decibels a semitone.
     */
    double[] slopes(double pitch, double steepest) {
        final Map.Entry<Integer, double[]> below = below(pitch);
        Map.Entry<Integer, double[]> above = above(pitch);
        if (above.getKey().equals(below.getKey())) {
            above = notes.higherEntry(below.getKey());
        }
        final double[] slopes = new double[levels(pitch).length];
        if (above == null) {
            return slopes;
        }
        final int apart = above.getKey() - below.getKey();
        for (int i = 0; i < slopes.length; ++i) {
            final double slope = (at(below, i) - at(above, i)) / apart;
            slopes[i] = Math.max(-steepest, Math.min(steepest, slope));
        }
        return slopes;
    }

    private Map.Entry<Integer, double[]> below(double pitch) {
        final var found = notes.floorEntry((int) Math.floor(pitch));
        return found == null ? notes.firstEntry() : found;
    }

    private Map.Entry<Integer, double[]> above(double pitch) {
        final var found = notes.ceilingEntry((int) Math.ceil(pitch));
        return found == null ? notes.lastEntry() : found;
    }

    private static double at(Map.Entry<Integer, double[]> note, int overtone) {
        return overtone < note.getValue().length ? note.getValue()[overtone] : NOTHING + STEP;
    }
}
