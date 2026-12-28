package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Something to do.
 *
 * @param action The ID of the action.
 * @param things Who and what it involves, by the name of the role.
 * @param guessed The roles nobody mentioned, which were filled in.
 * @param <T> What the game calls things.
 */
public record Order<T>(
        @NonNull String action,
        @NonNull SortedMap<String, T> things,
        @NonNull Set<String> guessed) {

    /** Makes the collections unchangeable. */
    public Order {
        things = Collections.unmodifiableSortedMap(new TreeMap<>(things));
        guessed = Set.copyOf(guessed);
    }

    @Override
    public String toString() {
        final StringBuilder out = new StringBuilder(action).append('(');
        String separator = "";
        for (Map.Entry<String, T> thing : things.entrySet()) {
            out.append(separator).append(thing.getKey()).append(' ').append(thing.getValue());
            if (guessed.contains(thing.getKey())) {
                out.append('?');
            }
            separator = ", ";
        }
        return out.append(')').toString();
    }
}
