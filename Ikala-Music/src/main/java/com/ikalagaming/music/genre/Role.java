package com.ikalagaming.music.genre;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** What an instrument does in the music. Each plays one part at a time. */
@Getter
@RequiredArgsConstructor
public enum Role {
    /** Held chords. */
    PAD(false),
    /** Chords with a rhythm. */
    KEYS(false),
    /** Chords one note at a time. */
    ARP(false),
    /** The lowest notes. */
    BASS(false),
    /** The tune. */
    LEAD(false),
    /** Low drum. */
    KICK(true),
    /** The answering drum. */
    SNARE(true),
    /** Steady high drums. */
    HATS(true),
    /** Any other drum. */
    PERC(true),
    /** Crashes, sweeps and rolls that mark a change. No genre has a part for it. */
    FX(true);

    /**
     * Whether it has a rhythm but no pitch.
     *
     * @return True for drums.
     */
    private final boolean drum;
}
