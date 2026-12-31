package com.ikalagaming.rpg.server;

import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/**
 * A conversation a character has.
 *
 * @param with Whom it is with.
 * @param dialog The ID of the dialog.
 * @param line The name of the line that was said last.
 * @param number How much has been said.
 * @param at When the last line was said.
 * @param isAgain Whether the character had heard it before.
 * @param picked The name of the reply that the player picked, or null before that.
 */
record Talk(
        @NonNull ThingId with,
        @NonNull String dialog,
        @NonNull String line,
        int number,
        long at,
        boolean isAgain,
        String picked,
        boolean isRolled) {

    /**
     * Where the conversation is.
     *
     * @return The place.
     */
    DialogRunner.Place place() {
        return new DialogRunner.Place(dialog, line);
    }

    /**
     * This with a reply picked.
     *
     * @param reply The name of the reply, or null for none.
     * @return The conversation.
     */
    Talk pick(String reply) {
        return new Talk(with, dialog, line, number, at, isAgain, reply, false);
    }

    /**
     * This with the dice thrown for the reply that was picked.
     *
     * @return The conversation.
     */
    Talk roll() {
        return new Talk(with, dialog, line, number, at, isAgain, picked, true);
    }
}
