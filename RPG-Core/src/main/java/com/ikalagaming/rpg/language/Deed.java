package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/** One thing that comes of what a player typed. */
public sealed interface Deed {

    /**
     * Something for the character to do, which the server decides about.
     *
     * @param step What.
     */
    record Do(@NonNull Step step) implements Deed {}

    /**
     * Something the game itself does.
     *
     * @param what What.
     * @param thing What it is about, or null.
     */
    record Command(@NonNull GameCommand what, ThingId thing) implements Deed {}
}
