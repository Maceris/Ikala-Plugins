package com.ikalagaming.rpg.map;

import lombok.NonNull;

/**
 * What the ground is like in one cell.
 *
 * @param terrain The ID of its kind of terrain.
 * @param height How high it is, in thousandths of a meter, in steps of {@link #STEP}.
 */
public record Ground(@NonNull String terrain, int height) {
    /** Heights are whole numbers of these. */
    public static final int STEP = 250;
}
