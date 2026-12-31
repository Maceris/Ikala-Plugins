package com.ikalagaming.rpg.server;

import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.TalkFacts;

import lombok.NonNull;

import java.util.List;

/**
 * A conversation a character has.
 *
 * @param with Whom it is with.
 * @param dialog The ID of the dialog.
 * @param line The name of the line that was said last.
 * @param number How much has been said.
 * @param at When the last line was said.
 * @param facts What was true then, see {@link TalkFacts}.
 * @param picked The name of the reply that the player picked, or null before that.
 */
record Talk(
        @NonNull ThingId with,
        @NonNull String dialog,
        @NonNull String line,
        int number,
        long at,
        @NonNull List<String> facts,
        String picked,
        boolean isRolled) {

    /** Makes the list unchangeable. */
    Talk {
        facts = List.copyOf(facts);
    }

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
        return new Talk(with, dialog, line, number, at, facts, reply, false);
    }

    /**
     * This with the dice thrown for the reply that was picked.
     *
     * @return The conversation.
     */
    Talk roll() {
        return new Talk(with, dialog, line, number, at, facts, picked, true);
    }
}
