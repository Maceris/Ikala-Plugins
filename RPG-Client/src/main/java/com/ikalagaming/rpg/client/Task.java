package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/**
 * A quest someone has heard of, in the player's language.
 *
 * @param quest The ID of the quest.
 * @param state The state it is in.
 * @param title What it is called.
 * @param text What it is about now.
 * @param of The character whose it is, or null if it is everyone's.
 * @param isOver Whether there is nothing left to do for it.
 */
public record Task(
        @NonNull String quest,
        @NonNull String state,
        @NonNull String title,
        @NonNull String text,
        ThingId of,
        boolean isOver) {}
