package com.ikalagaming.rpg.server;

import lombok.NonNull;

import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How long a thing has been in its states. Only those that rules ask about each round are counted.
 *
 * @param steps For how many steps of time, by the state as written.
 */
record Clocks(@NonNull SortedMap<String, Integer> steps) {

    /** Nothing is counted yet. */
    static final Clocks NONE = new Clocks(Collections.emptySortedMap());

    /** Makes the map unchangeable. */
    Clocks {
        steps = Collections.unmodifiableSortedMap(new TreeMap<>(steps));
    }

    /**
     * These with one counted from the start again.
     *
     * @param state The state as written.
     * @return The changed ones.
     */
    Clocks without(@NonNull String state) {
        final SortedMap<String, Integer> out = new TreeMap<>(steps);
        out.remove(state);
        return new Clocks(out);
    }
}
