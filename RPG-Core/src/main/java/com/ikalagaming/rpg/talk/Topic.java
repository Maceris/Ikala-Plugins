package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.rules.Formula;

import lombok.NonNull;

/**
 * Something that anyone can be asked about. A pool of the same ID has what a menu calls it and what
 * people say about it, so that everyone can have their own answer in their voice.
 *
 * @param id Its ID.
 * @param file The file it is in.
 * @param test What has to be true for a character to ask about it, or null if nothing.
 */
public record Topic(@NonNull String id, @NonNull PackFile file, Formula test) {

    /** What a reply in a dialog uses to ask about these. */
    public static final String TOPICS = "topics";

    /** What formulas call whoever is asked. */
    public static final String OTHER = "other";
}
