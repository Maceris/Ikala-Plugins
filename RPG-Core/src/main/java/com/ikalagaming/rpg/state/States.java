package com.ikalagaming.rpg.state;

import com.ikalagaming.rpg.content.State;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The states a thing is in, one of each group it has.
 *
 * @param values The states, sorted by group.
 */
public record States(@NonNull List<State> values) {
    /** Makes the list unchangeable. */
    public States {
        values = List.copyOf(values);
    }

    /**
     * The state of one group.
     *
     * @param group The group.
     * @return The state, or null if the thing doesn't have that group.
     */
    public State of(@NonNull String group) {
        for (State state : values) {
            if (state.group().equals(group)) {
                return state;
            }
        }
        return null;
    }

    /**
     * These states with one changed.
     *
     * @param state The new state, of a group the thing has.
     * @return The states.
     */
    public States with(@NonNull State state) {
        final List<State> out = new ArrayList<>(values);
        out.replaceAll(old -> old.group().equals(state.group()) ? state : old);
        return new States(out);
    }
}
