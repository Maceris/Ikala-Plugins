package com.ikalagaming.rpg.content;

import lombok.NonNull;

/**
 * A kind of wall. Lengths are in thousandths of a meter.
 *
 * @param id Its ID.
 * @param material What it is made of, or null.
 * @param height How high it is.
 * @param thick How thick it is, half to each side of the line it stands on.
 */
public record WallKind(@NonNull String id, String material, int height, int thick) {}
