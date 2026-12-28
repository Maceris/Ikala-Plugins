package com.ikalagaming.rpg.rules;

import lombok.NonNull;

/**
 * What sets a rule off.
 *
 * @param kind The kind of happening.
 * @param what What was applied, the pool that went down, or the state it is about.
 */
public record Trigger(@NonNull Kind kind, @NonNull String what) {

    /** Kinds of happenings. */
    public enum Kind {
        /** Something was done to a thing, such as damage. */
        APPLIED,
        /** A pool of a thing went down. */
        LOWERED,
        /** A thing went into a state. */
        BECOMES,
        /** Another round has passed since a thing went into a state it is still in. */
        EACH_ROUND,
        /** A creature walked into a thing that is in a state. */
        ENTERED
    }
}
