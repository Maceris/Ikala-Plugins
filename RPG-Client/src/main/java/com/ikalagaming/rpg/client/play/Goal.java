package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/**
 * Where a thing can be dragged to in a window.
 *
 * @param where What part.
 * @param of Whose, or what it is.
 */
public record Goal(@NonNull Where where, @NonNull ThingId of) {
    /** The part of someone or something. */
    public enum Where {
        /** In someone's hands. */
        HANDS,
        /** With what someone has put away. */
        PACK,
        /** With someone, wherever there is room. */
        CREATURE,
        /** In a container. */
        INSIDE
    }
}
