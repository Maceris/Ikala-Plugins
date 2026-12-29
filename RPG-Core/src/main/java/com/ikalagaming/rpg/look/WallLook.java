package com.ikalagaming.rpg.look;

import lombok.NonNull;

/**
 * How a kind of wall looks.
 *
 * @param paint The ID of the paint on both of its sides.
 * @param cut The ID of the paint on its top, which shows where it is cut open to look inside.
 * @param trim The ID of the paint of the board along its foot, or null if it has none.
 * @param trimHeight How high that board is, in meters.
 */
public record WallLook(
        @NonNull String paint, @NonNull String cut, String trim, double trimHeight) {}
