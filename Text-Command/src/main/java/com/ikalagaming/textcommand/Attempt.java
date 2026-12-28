package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;

/**
 * What a text means so far, with everything up to some place read.
 *
 * @param at The place.
 * @param world What whoever acts would know by then.
 * @param mentioned What "it" could mean, the most likely first.
 * @param orders What to do.
 * @param unclear The first thing that isn't clear, or null.
 * @param steps How each clause was understood. Empty unless someone wants to know.
 * @param cost How unlikely it is that this was meant.
 * @param <T> What the game calls things.
 */
record Attempt<T>(
        int at,
        @NonNull World<T> world,
        @NonNull List<List<T>> mentioned,
        @NonNull List<Order<T>> orders,
        Answer.Unclear<T> unclear,
        @NonNull List<Explanation.Step<T>> steps,
        int cost) {

    /**
     * What it says, so that the same is only looked at once.
     *
     * @return Something equal for attempts that come to the same.
     */
    Object meaning() {
        return List.of(
                at, String.valueOf(world.self()), orders, String.valueOf(unclear), mentioned);
    }

    /**
     * What it comes to.
     *
     * @return The answer.
     */
    Answer<T> answer() {
        return unclear == null ? new Answer.Understood<>(world.self(), orders, mentioned) : unclear;
    }
}
