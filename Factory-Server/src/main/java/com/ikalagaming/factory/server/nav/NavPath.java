package com.ikalagaming.factory.server.nav;

import lombok.NonNull;

import java.util.List;

/**
 * What a search found: the moves from the start, and whether they reach the goal. When the goal
 * can't be reached, or the search ran out of nodes, the moves lead to the reachable place nearest
 * the goal instead.
 *
 * @param moves The moves, the first a {@link Move.Kind#START} at the start place.
 * @param reached Whether the last move ends at the goal.
 * @param cost What the moves cost together, in milliseconds.
 * @param expanded How many places the search expanded.
 * @param onTheWay Whether the moves are the first piece of a longer path that reaches the goal,
 *     ending where the next piece starts: a search from there goes on.
 */
public record NavPath(
        @NonNull List<Move> moves, boolean reached, long cost, int expanded, boolean onTheWay) {

    /** Copy the moves. */
    public NavPath {
        moves = List.copyOf(moves);
    }

    /**
     * A whole path, or one to the nearest place.
     *
     * @param moves The moves, the first a {@link Move.Kind#START} at the start place.
     * @param reached Whether the last move ends at the goal.
     * @param cost What the moves cost together, in milliseconds.
     * @param expanded How many places the search expanded.
     */
    public NavPath(@NonNull List<Move> moves, boolean reached, long cost, int expanded) {
        this(moves, reached, cost, expanded, false);
    }

    /**
     * No path at all: the start isn't a place.
     *
     * @return The empty result.
     */
    public static NavPath none() {
        return new NavPath(List.of(), false, 0, 0);
    }

    /**
     * Whether there is anything to follow.
     *
     * @return True if there are moves past the start.
     */
    public boolean isEmpty() {
        return moves.size() < 2;
    }
}
