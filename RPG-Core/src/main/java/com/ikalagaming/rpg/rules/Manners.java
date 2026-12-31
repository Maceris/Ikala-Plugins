package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;

/**
 * What it is called that people think of each other, and how they speak because of it. What someone
 * thinks of someone else is a number, from {@link #WORST} to {@link #BEST}. It is 0 until something
 * changes it.
 *
 * @param attitudes The least that each word for it stands for, the lowest first.
 * @param manners How people can speak to each other. The first that fits counts.
 */
public record Manners(
        @NonNull SequencedMap<String, Integer> attitudes, @NonNull List<Manner> manners) {

    /** The least anyone can think of someone. */
    public static final int WORST = -100;

    /** The most anyone can think of someone. */
    public static final int BEST = 100;

    /** What formulas call whoever says something. */
    public static final String SPEAKER = "speaker";

    /** What formulas call whoever it is said to. */
    public static final String LISTENER = "listener";

    /** Whom it can matter for how someone speaks. */
    static final Set<String> PEOPLE = Set.of(SPEAKER, LISTENER);

    /** Rules without any words for it. */
    public static final Manners NONE = new Manners(new LinkedHashMap<>(), List.of());

    /** Makes the collections unchangeable. */
    public Manners {
        attitudes = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(attitudes));
        manners = List.copyOf(manners);
    }

    /**
     * A way to speak to someone.
     *
     * @param name What it is called.
     * @param test What has to be true for it, or null if nothing.
     */
    public record Manner(@NonNull String name, Formula test) {}

    /**
     * Keep a number from being more or less than anyone can think of someone.
     *
     * @param attitude The number.
     * @return It, or the closest there can be.
     */
    public static int clamp(int attitude) {
        return Math.clamp(attitude, WORST, BEST);
    }

    /**
     * What it is called that someone thinks of someone else.
     *
     * @param attitude The number for it.
     * @return The word, or null if the rules have none.
     */
    public String attitude(int attitude) {
        String out = null;
        for (Map.Entry<String, Integer> one : attitudes.entrySet()) {
            if (out == null || one.getValue() <= attitude) {
                out = one.getKey();
            }
        }
        return out;
    }

    /**
     * How someone speaks to someone else.
     *
     * @param scope Knows who is {@link #SPEAKER} and {@link #LISTENER}.
     * @return What it is called, or null if the rules have nothing that fits.
     */
    public String manner(@NonNull Scope scope) {
        return manners.stream()
                .filter(one -> one.test() == null || one.test().isTrue(scope))
                .map(Manner::name)
                .findFirst()
                .orElse(null);
    }
}
