package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.Set;

/**
 * How to find out how well something goes.
 *
 * @param id Its ID.
 * @param total What is rolled, with everything that is added.
 * @param rolled Only what is rolled.
 * @param adds What is added to that, by what it is called.
 * @param against What it is compared with.
 * @param degrees How it can go. The first that fits is how it went, and the last always does.
 * @param isAsked Whether a player decides when to roll, rather than it happening by itself.
 */
public record Check(
        @NonNull String id,
        @NonNull Formula total,
        @NonNull Formula rolled,
        @NonNull SequencedMap<String, Formula> adds,
        @NonNull Formula against,
        @NonNull List<Degree> degrees,
        boolean isAsked) {

    /** What formulas call the total. */
    public static final String TOTAL = "total";

    /** What formulas call what the total is compared with. */
    public static final String AGAINST = "against";

    /** What formulas call how far away it is done from, in meters. */
    public static final String DISTANCE = "distance";

    /** What they call how far it goes well. */
    public static final String NEAR = "near";

    /** What the total and what it is compared with can use. Both are 0 for what takes touching. */
    static final Set<String> DISTANCES = Set.of(DISTANCE, NEAR);

    /**
     * A way it can go.
     *
     * @param name What it is called, such as {@code hit}.
     * @param when What has to be true for it, or null if nothing does.
     */
    public record Degree(@NonNull String name, Formula when) {}

    /** Makes the collections unchangeable. */
    public Check {
        degrees = List.copyOf(degrees);
        adds = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(adds));
    }
}
