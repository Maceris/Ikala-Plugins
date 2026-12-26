package com.ikalagaming.music.compose;

/** Ways to get from one genre to another. */
public enum Way {
    /** Pick the likeliest to work. */
    AUTO,
    /** Change a few parts at a time, keeping the tune and chords. */
    MORPH,
    /**
     * Bring the new genre's beat in quietly under the old music while the tempo slides, then swap.
     */
    BRIDGE,
    /** Fade the old music out while the new fades in, in the same key and with the same tune. */
    CROSSFADE,
    /** Bring the old music to an ending on one last chord, then start the new. */
    SEGUE,
    /** Change everything at the next phrase. */
    CUT
}
