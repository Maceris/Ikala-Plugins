package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.util.Color;

/** The colors of what windows say. */
final class Tints {

    static final int PLAIN = Color.rgba(242, 239, 230, 255);
    static final int FAINT = Color.rgba(170, 170, 170, 255);
    static final int GOOD = Color.rgba(150, 220, 140, 255);
    static final int BAD = Color.rgba(240, 120, 100, 255);
    static final int ASKING = Color.rgba(250, 215, 120, 255);
    static final int OWN = Color.rgba(140, 200, 250, 255);

    /** Behind an item in a window. */
    static final int SLOT = Color.rgba(255, 255, 255, 28);

    /** Around one. */
    static final int EDGE = Color.rgba(255, 255, 255, 60);

    /** What is left to move in a turn. */
    static final int MOVE = Color.rgba(70, 120, 90, 255);

    /** What of that would be used. */
    static final int USED = Color.rgba(170, 140, 60, 255);

    /** What is written on {@link #PAPER}. */
    static final int INK = Color.rgba(30, 28, 24, 255);

    /** Behind a character's picture. */
    static final int PAPER = Color.rgba(228, 221, 203, 255);

    /** Behind what is written on a picture. */
    static final int SHADE = Color.rgba(20, 20, 24, 190);

    private Tints() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
