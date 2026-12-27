package com.ikalagaming.rpg.content;

import lombok.NonNull;

import java.util.List;

/**
 * States of which a thing is in one at a time.
 *
 * @param name The group's name, like {@code fire}.
 * @param tags What it is for: things with any of these tags.
 * @param states Its states. The first is what things start in, unless their blueprint or map says
 *     otherwise.
 */
public record StateGroup(
        @NonNull String name, @NonNull List<String> tags, @NonNull List<String> states) {

    /** Makes the lists unchangeable. */
    public StateGroup {
        tags = List.copyOf(tags);
        states = List.copyOf(states);
    }

    /**
     * Whether a kind of thing has these states.
     *
     * @param blueprint The kind of thing.
     * @return True if it does.
     */
    public boolean isFor(@NonNull Blueprint blueprint) {
        return tags.stream().anyMatch(blueprint::has);
    }

    /**
     * The state things start in.
     *
     * @return The first state.
     */
    public State first() {
        return new State(name, states.getFirst());
    }
}
