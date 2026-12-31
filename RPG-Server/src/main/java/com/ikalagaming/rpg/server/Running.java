package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * A script that runs because of something said. How far it is isn't kept, so it starts over after
 * loading a save.
 *
 * @param id Its number.
 * @param who The character who talked.
 * @param cast Who has which part.
 * @param script The ID of the script.
 * @param label Where in it to start.
 * @param number How much had been said, by which the conversation knows whether it waits for this.
 * @param result How it went if something was tried, or null.
 * @param isAwaited Whether the conversation goes on afterwards.
 */
record Running(
        int id,
        @NonNull ThingId who,
        @NonNull List<ToClient.Part> cast,
        @NonNull String script,
        @NonNull String label,
        int number,
        String result,
        boolean isAwaited) {

    /** Makes the list unchangeable. */
    Running {
        cast = List.copyOf(cast);
    }

    /**
     * All of them.
     *
     * @param all The scripts, the oldest first.
     * @param made How many there ever were, which the numbers go up to.
     */
    record All(@NonNull List<Running> all, int made) {

        /** None yet. */
        static final All NONE = new All(List.of(), 0);

        /** Makes the list unchangeable. */
        All {
            all = List.copyOf(all);
        }
    }
}
