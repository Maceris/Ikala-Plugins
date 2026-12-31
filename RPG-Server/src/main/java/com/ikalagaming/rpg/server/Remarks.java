package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * What someone said without being spoken to, and what they have seen and so won't be surprised by.
 *
 * @param said What they said, each once.
 * @param noticed What they have seen.
 */
record Remarks(@NonNull List<Said> said, @NonNull List<Noticed> noticed) {

    /** Nothing yet. */
    static final Remarks NONE = new Remarks(List.of(), List.of());

    /** Makes the lists unchangeable. */
    Remarks {
        said = List.copyOf(said);
        noticed = List.copyOf(noticed);
    }

    /**
     * Something they said.
     *
     * @param bark The ID of it.
     * @param at When they said it last.
     */
    record Said(@NonNull String bark, long at) {}

    /**
     * Something they have seen.
     *
     * @param bark The ID of what there is to say about it.
     * @param what What they saw.
     */
    record Noticed(@NonNull String bark, @NonNull ThingId what) {}

    /**
     * When they said something last.
     *
     * @param bark The ID of it.
     * @return The time, or null if they never did.
     */
    Long at(@NonNull String bark) {
        return said.stream()
                .filter(one -> one.bark().equals(bark))
                .map(Said::at)
                .findFirst()
                .orElse(null);
    }

    /**
     * When they said anything last.
     *
     * @return The time, or -1 if they never did.
     */
    long latest() {
        return said.stream().mapToLong(Said::at).max().orElse(-1);
    }
}
