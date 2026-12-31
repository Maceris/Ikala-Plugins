package com.ikalagaming.rpg.content;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * How time and moving work in a ruleset. A round is as long in real time as in turns, so how far a
 * creature may go in one turn is also how fast it walks.
 *
 * @param round How long a round is, in thousandths of a second.
 * @param move How far a creature may walk in one turn, in thousandths of a meter.
 * @param climb The highest step a creature can take, in thousandths of a meter.
 * @param near How close to someone taking turns the world waits for them, in thousandths of a
 *     meter.
 * @param actions How many actions a creature has in a round.
 * @param slowed How much of the way a creature gets in some states, in thousandths, by the state as
 *     written.
 * @param helpless The states in which a creature can't do or notice anything.
 * @param attack The ID of the action that those do who fight someone, or null if there is none.
 */
public record TurnRules(
        int round,
        int move,
        int climb,
        int near,
        int actions,
        @NonNull SortedMap<String, Integer> slowed,
        @NonNull List<State> helpless,
        String attack) {

    /** Makes the collections unchangeable. */
    public TurnRules {
        slowed = Collections.unmodifiableSortedMap(new TreeMap<>(slowed));
        helpless = List.copyOf(helpless);
    }
}
