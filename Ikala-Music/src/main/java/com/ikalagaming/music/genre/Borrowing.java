package com.ikalagaming.music.genre;

/** Which chords take notes from outside the scale. */
public enum Borrowing {
    /** None: every chord is made of the scale's own notes. */
    NONE,
    /** Chords are dominant sevenths, so even the home chord sounds restless. */
    BLUES,
    /** The fifth chord always pulls home, even in minor, and others sometimes pull the same way. */
    CLASSICAL
}
