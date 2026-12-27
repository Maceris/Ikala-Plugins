package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.List;

/**
 * How to find out how well something goes.
 *
 * @param id Its ID.
 * @param total What is rolled and added.
 * @param against What it is compared with.
 * @param degrees How it can go. The first that fits is how it went, and the last always does.
 */
public record Check(
        @NonNull String id,
        @NonNull Formula total,
        @NonNull Formula against,
        @NonNull List<Degree> degrees) {

    /** What formulas call the total. */
    public static final String TOTAL = "total";

    /** What formulas call what the total is compared with. */
    public static final String AGAINST = "against";

    /**
     * A way it can go.
     *
     * @param name What it is called, such as {@code hit}.
     * @param when What has to be true for it, or null if nothing does.
     */
    public record Degree(@NonNull String name, Formula when) {}

    /** Makes the list unchangeable. */
    public Check {
        degrees = List.copyOf(degrees);
    }
}
