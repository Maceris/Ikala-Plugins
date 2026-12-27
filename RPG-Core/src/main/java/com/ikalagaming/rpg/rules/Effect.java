package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;

import lombok.NonNull;

import java.util.List;

/** One thing a rule does to its patient. */
public sealed interface Effect {

    /**
     * Put it into a state.
     *
     * @param state The state.
     */
    record SetState(@NonNull State state) implements Effect {}

    /**
     * Take something off a pool.
     *
     * @param stat The pool.
     * @param by How much.
     */
    record Lower(@NonNull String stat, @NonNull Formula by) implements Effect {}

    /**
     * Do something to it that other rules answer.
     *
     * @param what What, such as {@code damage}. The answering rules can use its amount by this
     *     name.
     * @param amount How much.
     */
    record Apply(@NonNull String what, @NonNull Formula amount) implements Effect {}

    /**
     * Put other things in its place. What was on it drops to the floor.
     *
     * @param with A product of its material, or the ID of a blueprint.
     * @param count How many.
     * @param keep The groups of states the new things take over from it.
     */
    record Replace(@NonNull String with, @NonNull Formula count, @NonNull List<String> keep)
            implements Effect {
        /** Makes the list unchangeable. */
        public Replace {
            keep = List.copyOf(keep);
        }
    }

    /**
     * Make things next to it.
     *
     * @param what A product of its material, or the ID of a blueprint.
     * @param count How many.
     */
    record Spawn(@NonNull String what, @NonNull Formula count) implements Effect {}

    /**
     * Move the patient or the instrument somewhere else.
     *
     * @param what Which of them.
     * @param relation How it is to be on something, or null for on the floor next to the actor.
     * @param holder Who or what it is to be on, or null for the floor.
     */
    record Move(@NonNull String what, Relation relation, String holder) implements Effect {}

    /** Take it out of the world. */
    record Destroy() implements Effect {}

    /** Have whoever keeps doing this give up. */
    record Stop() implements Effect {}
}
