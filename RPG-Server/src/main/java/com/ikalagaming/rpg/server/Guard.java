package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * What someone who minds the party being somewhere has noticed.
 *
 * @param watch The ID of what they mind, or null if they have noticed nobody.
 * @param whom Whom they go to because of that, or null.
 * @param looks When they could have noticed those who hid last, each once.
 */
record Guard(String watch, ThingId whom, @NonNull List<Look> looks) {

    /** Someone who has noticed nothing. */
    static final Guard NONE = new Guard(null, null, List.of());

    /** Makes the list unchangeable. */
    Guard {
        looks = List.copyOf(looks);
    }

    /**
     * That they looked at someone who hid.
     *
     * @param whom Whom.
     * @param at At which step of time.
     * @param encounter The encounter whose turns that character took, or 0.
     * @param round In which round of it.
     */
    record Look(@NonNull ThingId whom, long at, int encounter, int round) {}

    /**
     * When they looked at someone last.
     *
     * @param whom Whom.
     * @return That, or null if they never did.
     */
    Look lookAt(@NonNull ThingId whom) {
        return looks.stream().filter(one -> one.whom().equals(whom)).findFirst().orElse(null);
    }

    /**
     * This after another look.
     *
     * @param look The look.
     * @return The changed one.
     */
    Guard with(@NonNull Look look) {
        final List<Look> all = new ArrayList<>(looks);
        all.removeIf(one -> one.whom().equals(look.whom()));
        all.add(look);
        return new Guard(watch, whom, all);
    }

    /**
     * This with someone to go to.
     *
     * @param newWatch The ID of what they mind.
     * @param newWhom Whom to go to.
     * @return The changed one.
     */
    Guard after(@NonNull String newWatch, @NonNull ThingId newWhom) {
        return new Guard(newWatch, newWhom, looks);
    }

    /**
     * Whether someone is on the way to a character to say something.
     *
     * @param guard What they have noticed, or null.
     * @return True if so.
     */
    static boolean isBusy(Guard guard) {
        return guard != null && guard.whom() != null;
    }

    /**
     * This with nobody to go to.
     *
     * @return The changed one.
     */
    Guard calm() {
        return new Guard(null, null, looks);
    }
}
