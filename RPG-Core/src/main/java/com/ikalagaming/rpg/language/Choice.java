package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Something that can be done with a thing, as {@link KnownWorld#choices} finds it.
 *
 * @param action The ID of an action or a {@link GameCommand}.
 * @param role What the thing is to it: {@link Rules#PATIENT} if it is done to the thing, or {@link
 *     Rules#INSTRUMENT} if it is done with it, to something that is still to be picked.
 * @param instruments What the character has that it can be done with.
 * @param mayBeBare Whether it can be done with nothing.
 * @param reason Why it can't be done now, or null if it can.
 * @param harms Whether it does harm.
 * @param click How much a click means this, or 0 if it doesn't.
 */
public record Choice(
        @NonNull String action,
        @NonNull String role,
        @NonNull List<ThingId> instruments,
        boolean mayBeBare,
        Reason reason,
        boolean harms,
        long click) {

    /**
     * Why something can't be done.
     *
     * @param message The ID of the message that says it.
     * @param about What it is about, by the names of the message's values.
     */
    public record Reason(@NonNull String message, @NonNull Map<String, ThingId> about) {
        /** Makes the map unchangeable. */
        public Reason {
            about = Collections.unmodifiableMap(new TreeMap<>(about));
        }
    }

    /** Makes the list unchangeable. */
    public Choice {
        instruments = List.copyOf(instruments);
    }

    /**
     * Whether something else has to be picked to do it to.
     *
     * @return True if so.
     */
    public boolean needsTarget() {
        return Rules.INSTRUMENT.equals(role);
    }

    /**
     * Whether it has to be picked what it is done with.
     *
     * @return True if there is more than one way.
     */
    public boolean needsInstrument() {
        return instruments.size() + (mayBeBare ? 1 : 0) > 1;
    }
}
