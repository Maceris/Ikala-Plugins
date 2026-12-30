package com.ikalagaming.rpg.message;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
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
 * @param missing What is missing from its pools, without those that are full.
 */
public record ThingView(
        @NonNull ThingId id,
        @NonNull String blueprint,
        @NonNull Position at,
        Relation relation,
        ThingId holder,
        @NonNull List<State> states,
        long lostAt,
        boolean undisturbed,
        @NonNull List<Missing> missing) {

    /**
     * How much is missing of a pool, such as hit points.
     *
     * @param pool The pool.
     * @param amount How much, in thousandths.
     */
    public record Missing(@NonNull String pool, int amount) {}

    /**
     * A thing that nothing is missing from.
     *
     * @param id What it is called.
     * @param blueprint The ID of the kind of thing it is.
     * @param at Where it is on a map.
     * @param relation How it is on another thing, or null.
     * @param holder What it is on, or null.
     * @param states The states it is in.
     * @param lostAt When it was last in sight, or {@link #IN_SIGHT}.
     * @param undisturbed Whether it was never moved.
     */
    public ThingView(
            @NonNull ThingId id,
            @NonNull String blueprint,
            @NonNull Position at,
            Relation relation,
            ThingId holder,
            @NonNull List<State> states,
            long lostAt,
            boolean undisturbed) {
        this(id, blueprint, at, relation, holder, states, lostAt, undisturbed, List.of());
    }

    /** What {@link #lostAt} is while the thing is in sight. */
    public static final long IN_SIGHT = -1;

    /** Makes the list unchangeable. */
    public ThingView {
        states = List.copyOf(states);
        missing = List.copyOf(missing);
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
     * How much is missing of a pool.
     *
     * @param pool The pool.
     * @return How much, in thousandths.
     */
    public int missing(@NonNull String pool) {
        return missing.stream()
                .filter(one -> one.pool().equals(pool))
                .mapToInt(Missing::amount)
                .findFirst()
                .orElse(0);
    }

    /**
     * This, as it would be somewhere else on its map.
     *
     * @param place Where.
     * @return It.
     */
    public ThingView moved(@NonNull Point place) {
        return new ThingView(
                id,
                blueprint,
                new Position(at.map(), place, at.up(), at.turn()),
                relation,
                holder,
                states,
                lostAt,
                undisturbed,
                missing);
    }

    /**
     * This, as remembered from some time on.
     *
     * @param when When it went out of sight.
     * @return What is remembered.
     */
    public ThingView lost(long when) {
        return new ThingView(
                id, blueprint, at, relation, holder, states, when, undisturbed, missing);
    }
}
