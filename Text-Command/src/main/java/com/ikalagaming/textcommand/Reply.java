package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;

/**
 * What someone said when they were asked about an {@link Answer.Unclear}. What they typed before is
 * understood again with it, so nobody has to say all of it twice.
 *
 * @param action The ID of the action it is about.
 * @param role The role in the action that wasn't clear.
 * @param things What they could mean.
 * @param isAll Whether they mean all of them, rather than whichever makes the most sense.
 * @param <T> What the game calls things.
 */
public record Reply<T>(
        @NonNull String action, @NonNull String role, @NonNull List<T> things, boolean isAll) {

    /** Makes the list unchangeable. */
    public Reply {
        things = List.copyOf(things);
    }
}
