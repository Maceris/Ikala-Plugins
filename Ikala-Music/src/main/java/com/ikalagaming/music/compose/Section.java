package com.ikalagaming.music.compose;

/** What a phrase does in the music's shape. Chosen one at a time, never as a finished plan. */
enum Section {
    /** The usual state: verses, or a groove that slowly changes. */
    GROOVE("groove"),
    /** Fuller: a chorus, or everything coming back after a breakdown. */
    LIFT("lift"),
    /** The beat drops out and builds up again. */
    BREAK("breakdown"),
    /** The band only hits the start of each bar, and the tune fills the holes. */
    STOP("stop-time"),
    /** Everyone lands on the home chord and lets it ring. */
    END("ending");

    /** What people see. */
    final String label;

    Section(String label) {
        this.label = label;
    }
}
