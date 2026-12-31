package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * A paragraph for the player to read.
 *
 * @param text The text, which can have several lines.
 * @param kind What it is.
 * @param about The things it is about, what matters most first. They may be gone.
 * @param detail How it came about, or null if there is nothing to tell.
 */
public record Line(
        @NonNull String text, @NonNull Kind kind, @NonNull List<ThingId> about, String detail) {

    /** What a line is. */
    public enum Kind {
        /** Something happened. */
        TOLD,
        /** What the player wanted to know, or why something isn't clear. */
        ANSWER,
        /** A question about what was typed, with its options. */
        QUESTION,
        /** Someone said something in a conversation. */
        SPEECH,
        /** There is news about a quest. */
        QUEST,
        /** A turn begins. */
        TURN,
        /** Numbers that only those want to know who read everything. */
        NUMBERS
    }

    /** Makes the list unchangeable. */
    public Line {
        about = List.copyOf(about);
    }
}
