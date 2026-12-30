package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.state.GameState;

import lombok.NonNull;

/**
 * That a character is about to do something its player rolls for. Saves don't have it, since the
 * player is asked again when the character goes on.
 *
 * @param step What it is about to do.
 * @param isRolled Whether the player has said to roll.
 */
record Rolling(@NonNull Step step, boolean isRolled) {

    /**
     * What a character waits for. Someone who does something else by now doesn't anymore.
     *
     * @param state The playthrough.
     * @param who The character.
     * @return It, or null if it doesn't wait for dice.
     */
    static Rolling of(@NonNull GameState state, long who) {
        final Rolling rolling = state.get(Parts.ROLLING, who);
        final Orders orders = state.get(Parts.ORDERS, who);
        return rolling == null
                        || orders == null
                        || orders.held()
                        || orders.steps().isEmpty()
                        || !orders.steps().getFirst().equals(rolling.step())
                ? null
                : rolling;
    }
}
