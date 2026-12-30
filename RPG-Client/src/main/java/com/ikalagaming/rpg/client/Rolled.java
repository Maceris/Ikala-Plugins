package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * How a roll of one of the player's characters went.
 *
 * @param who The character.
 * @param dice What each die showed.
 * @param total What that makes with everything that is added.
 * @param against What it was compared with.
 * @param isGood Whether it went as hoped.
 * @param word A word for how it went, or empty if there is none.
 */
public record Rolled(
        @NonNull ThingId who,
        @NonNull List<Integer> dice,
        @NonNull String total,
        @NonNull String against,
        boolean isGood,
        @NonNull String word) {
    /** Makes the list unchangeable. */
    public Rolled {
        dice = List.copyOf(dice);
    }
}
