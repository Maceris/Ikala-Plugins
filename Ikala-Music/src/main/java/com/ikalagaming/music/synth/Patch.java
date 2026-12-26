package com.ikalagaming.music.synth;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * An instrument's settings.
 *
 * @param name What genres call it.
 * @param kind How its sound is made.
 * @param values Its settings, by name; see the top of instruments.yml.
 */
public record Patch(@NonNull String name, @NonNull Kind kind, @NonNull Map<String, Object> values) {
    /** Ways to make a sound. */
    public enum Kind {
        /** Bright waves through a filter: pads, basses, leads, guitars. */
        SUBTRACTIVE,
        /** One wave bending another: electric pianos, bells, mallets. */
        FM,
        /** A plucked string. */
        PLUCK,
        /** A falling tone with a click: kicks and toms. */
        THUMP,
        /** A big tuned drum struck with felt. */
        KETTLEDRUM,
        /** Filtered noise, with some tone: snares, hats, cymbals. */
        NOISE,
        /** Struck strings: a piano. */
        PIANO,
        /** Bowed or blown players, alone or in a section, with a real instrument's overtones. */
        MEASURED
    }

    /**
     * Read an instrument.
     *
     * @param name Its name.
     * @param values Its settings, including its kind.
     * @return The instrument.
     */
    public static Patch of(String name, Map<String, Object> values) {
        final Object kind = values.get("kind");
        if (kind == null) {
            throw new IllegalArgumentException("needs a kind");
        }
        return new Patch(
                name, Kind.valueOf(kind.toString().toUpperCase(Locale.ROOT)), Map.copyOf(values));
    }

    /**
     * A number setting.
     *
     * @param key Its name.
     * @param otherwise What it is when left out.
     * @return The value.
     */
    public double number(String key, double otherwise) {
        return values.get(key) instanceof Number found ? found.doubleValue() : otherwise;
    }

    /**
     * A setting that is a list of numbers.
     *
     * @param key Its name.
     * @return The values, none if left out.
     */
    public double[] numbers(String key) {
        return values.get(key) instanceof List<?> found
                ? found.stream().mapToDouble(value -> ((Number) value).doubleValue()).toArray()
                : new double[0];
    }

    /**
     * A text setting.
     *
     * @param key Its name.
     * @param otherwise What it is when left out.
     * @return The value.
     */
    public String text(String key, String otherwise) {
        return values.containsKey(key) ? values.get(key).toString() : otherwise;
    }
}
