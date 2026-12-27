package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.List;

/**
 * What comes of something.
 *
 * @param effects What it does, in order.
 * @param say The ID of the message about it, or null.
 */
public record Outcome(@NonNull List<Effect> effects, String say) {

    /** Nothing. */
    public static final Outcome NOTHING = new Outcome(List.of(), null);

    /** Makes the list unchangeable. */
    public Outcome {
        effects = List.copyOf(effects);
    }
}
