package com.ikalagaming.factory.server.nav;

import lombok.NonNull;

/**
 * One edge of the graph: a move from a place to another, and what it costs.
 *
 * @param kind How the body gets there.
 * @param x The x of the place it ends at.
 * @param y The y of the place it ends at.
 * @param z The z of the place it ends at.
 * @param feet Where the body's feet end, in 1/16 m grid steps.
 * @param cost How long it takes, in milliseconds.
 */
public record Move(@NonNull Kind kind, int x, int y, int z, int feet, int cost) {

    /** How a move gets the body from one place to the next. */
    public enum Kind {
        /** Where a path starts: no move at all. */
        START,
        /** Walking to a neighbor, stepping up or down at most half a block. */
        WALK,
        /** Jumping onto a ledge too high to step onto. */
        JUMP_UP,
        /** Jumping across empty blocks to a floor no higher than the start. */
        GAP,
        /** Walking off an edge and falling to the first floor below. */
        DROP,
        /**
         * Climbing up a climbable face to the clinging place above, or at the top, out and onto a
         * floor beside it.
         */
        CLIMB_UP,
        /**
         * Sliding down a climbable face to the clinging place below, or off its bottom onto the
         * floor under it.
         */
        CLIMB_DOWN,
        /**
         * Getting onto a climbable face from beside it: stepping over onto a ladder from its top or
         * side, or across from one ladder to the next.
         */
        CLIMB_ON,
        /**
         * Climbing straight up a solid wall onto the floor on top, for something that clings to any
         * surface.
         */
        WALL_UP,
        /**
         * Climbing down a solid wall from the edge on top to the floor at its foot, for something
         * that clings to any surface, where dropping would hurt or is too far.
         */
        WALL_DOWN;

        /**
         * Whether it is one of the climbing moves, which only climbers make.
         *
         * @return True if it is.
         */
        public boolean climbs() {
            return this == CLIMB_UP || this == CLIMB_DOWN || this == CLIMB_ON;
        }
    }

    /**
     * Where the move ends, packed as {@link NavView#pack} does.
     *
     * @return The packed place.
     */
    public long place() {
        return NavView.pack(x, y, z);
    }
}
