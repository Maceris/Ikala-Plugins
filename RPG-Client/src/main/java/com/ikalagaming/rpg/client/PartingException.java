package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.network.Parting;

import lombok.Getter;
import lombok.NonNull;

/** A game over a network can't be joined. */
@Getter
public final class PartingException extends Exception {
    private static final long serialVersionUID = 1L;

    /**
     * Why not.
     *
     * @return The reason, for the game to put into words.
     */
    private final Parting why;

    /**
     * A game that can't be joined.
     *
     * @param why Why not.
     * @param cause What caused it, or null.
     */
    PartingException(@NonNull Parting why, Throwable cause) {
        super(why.name(), cause);
        this.why = why;
    }
}
