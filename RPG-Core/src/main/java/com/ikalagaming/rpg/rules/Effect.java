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
     * Put something back into a pool, which sets nothing off.
     *
     * @param stat The pool.
     * @param by How much. It never gets fuller than full.
     */
    record Raise(@NonNull String stat, @NonNull Formula by) implements Effect {}

    /**
     * Count the rounds a thing has been in a state from the start again.
     *
     * @param state The state.
     */
    record Restart(@NonNull State state) implements Effect {}

    /**
     * Do something to others instead. For what comes of that, they are the patient, and the patient
     * is what it is done with.
     *
     * @param targets Who or what: {@link Rules#ACTOR}, {@link Rules#INSTRUMENT}, {@link #HOLDER},
     *     {@link #TOUCHING}, or the key of a {@link Relation} for all that is related to the
     *     patient this way.
     * @param effect What is done to each.
     */
    record To(@NonNull List<String> targets, @NonNull Effect effect) implements Effect {
        /** Makes the list unchangeable. */
        public To {
            targets = List.copyOf(targets);
        }
    }

    /**
     * Have whoever does it put away what they hold, as far as it takes for the patient to fit into
     * their hands.
     */
    record FreeHands() implements Effect {}

    /** A target: what the patient is on, in, held or worn by. */
    String HOLDER = "holder";

    /** A target: whatever is in the same place on the floor as the patient. */
    String TOUCHING = "touching";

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
