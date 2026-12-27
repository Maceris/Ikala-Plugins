package com.ikalagaming.rpg.content;

import lombok.NonNull;

import java.util.Optional;

/**
 * One state something is in, written {@code fire!burning}.
 *
 * @param group The group, like {@code fire}. A thing is in one state of a group at a time.
 * @param value The state, like {@code burning}.
 */
public record State(@NonNull String group, @NonNull String value) {

    /** What is between the group and the state. */
    public static final char SEPARATOR = '!';

    /**
     * Read a state.
     *
     * @param text The state, like {@code fire!burning}.
     * @return The state, or empty if the text isn't one.
     */
    public static Optional<State> parse(@NonNull String text) {
        final int separator = text.indexOf(SEPARATOR);
        if (separator <= 0 || separator == text.length() - 1) {
            return Optional.empty();
        }
        return Optional.of(new State(text.substring(0, separator), text.substring(separator + 1)));
    }

    @Override
    public String toString() {
        return group + SEPARATOR + value;
    }
}
