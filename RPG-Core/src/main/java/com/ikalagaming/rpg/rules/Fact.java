package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Something the rules say about a kind of thing, such as how much damage it does. None of it is
 * text to show, so it can be compared and searched, and every language can say it.
 *
 * @param id Which fact it is, as the ruleset calls it.
 * @param place Where it is shown.
 * @param tag The tag it is about, or null.
 * @param amounts Its numbers, by name.
 */
public record Fact(
        @NonNull String id,
        @NonNull Info.Place place,
        String tag,
        @NonNull SortedMap<String, Amount> amounts) {

    /** Makes the map unchangeable. */
    public Fact {
        amounts = Collections.unmodifiableSortedMap(new TreeMap<>(amounts));
    }

    /**
     * How many of a unit there are.
     *
     * @param unit The unit's ID.
     * @param count How many.
     */
    public record Count(@NonNull String unit, int count) {}

    /**
     * A number, which may need dice.
     *
     * @param least The least it can be, in thousandths.
     * @param most The most it can be, in thousandths.
     * @param dice What is rolled, such as {@code 2d6 + 1}, or null if it isn't just dice.
     * @param units The number in units, the biggest first, or empty if it has none.
     */
    public record Amount(long least, long most, String dice, @NonNull List<Count> units) {
        /** Makes the list unchangeable. */
        public Amount {
            units = List.copyOf(units);
        }

        /**
         * Whether it is always the same.
         *
         * @return False if it needs dice.
         */
        public boolean isFixed() {
            return least == most;
        }
    }
}
