package com.ikalagaming.rpg.message;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * What a character knows about a thing, which is how it was when they last saw it.
 *
 * @param id What it is called.
 * @param blueprint The ID of the kind of thing it is.
 * @param at Where it is on a map, even if it is on something.
 * @param relation How it is on another thing, or null.
 * @param holder What it is on, or null.
 * @param states The states it is in.
 * @param lostAt When it was last in sight, in steps of the server's clock, or {@link #IN_SIGHT}.
 * @param undisturbed Whether it is still as its map put it, never moved.
 */
public record ThingView(
        @NonNull ThingId id,
        @NonNull String blueprint,
        @NonNull Position at,
        Relation relation,
        ThingId holder,
        @NonNull List<State> states,
        long lostAt,
        boolean undisturbed) {

    /** What {@link #lostAt} is while the thing is in sight. */
    public static final long IN_SIGHT = -1;

    /** Makes the list unchangeable. */
    public ThingView {
        states = List.copyOf(states);
    }

    /**
     * Whether this is how the thing is right now.
     *
     * @return False if it is only remembered.
     */
    public boolean inSight() {
        return lostAt == IN_SIGHT;
    }

    /**
     * This, as remembered from some time on.
     *
     * @param when When it went out of sight.
     * @return What is remembered.
     */
    public ThingView lost(long when) {
        return new ThingView(id, blueprint, at, relation, holder, states, when, undisturbed);
    }
}
