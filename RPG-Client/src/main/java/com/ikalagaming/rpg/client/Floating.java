package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/**
 * A word or a number to be shown for a moment over where something happened.
 *
 * @param thing What it happened to, which may be gone.
 * @param at Where that was.
 * @param text The text.
 * @param color Its color, as {@code 0xRRGGBB}.
 */
public record Floating(
        @NonNull ThingId thing, @NonNull Position at, @NonNull String text, int color) {

    /** The color of what has none of its own. */
    public static final int PLAIN = 0xF2EFE6;
}
