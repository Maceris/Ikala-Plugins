package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;

import lombok.NonNull;

/**
 * One edge of the graph: a move from a place to another, and what it costs.
 *
 * @param kind How the body gets there.
 * @param x The x of the place it ends at.
 * @param y The y of the place it ends at.
 * @param z The z of the place it ends at.
 * @param feet Where the body's feet end, in 1/16 m grid steps: at an air leaf, its bottom.
 * @param cost How long it takes, in milliseconds.
 * @param side The side of the air leaf it ends in, in blocks; 1 for every other place.
 * @param special What a special move was made with, for what its link needs: a leap's rise in grid
 *     steps, a glide's ratio in sixteenths, a blink's length in whole blocks; 0 for every other
 *     move.
 */
public record Move(
        @NonNull Kind kind, int x, int y, int z, int feet, int cost, int side, int special) {

    /**
     * A move that isn't special.
     *
     * @param kind How the body gets there.
     * @param x The x of the place it ends at.
     * @param y The y of the place it ends at.
     * @param z The z of the place it ends at.
     * @param feet Where the body's feet end, in 1/16 m grid steps.
     * @param cost How long it takes, in milliseconds.
     * @param side The side of the air leaf it ends in, in blocks; 1 for every other place.
     */
    public Move(@NonNull Kind kind, int x, int y, int z, int feet, int cost, int side) {
        this(kind, x, y, z, feet, cost, side, 0);
    }

    /**
     * A move to a place that isn't an air leaf larger than a block.
     *
     * @param kind How the body gets there.
     * @param x The x of the place it ends at.
     * @param y The y of the place it ends at.
     * @param z The z of the place it ends at.
     * @param feet Where the body's feet end, in 1/16 m grid steps.
     * @param cost How long it takes, in milliseconds.
     */
    public Move(@NonNull Kind kind, int x, int y, int z, int feet, int cost) {
        this(kind, x, y, z, feet, cost, 1);
    }

    /**
     * The same move with another cost.
     *
     * @param cost The cost, in milliseconds.
     * @return The move.
     */
    public Move withCost(int cost) {
        return new Move(kind, x, y, z, feet, cost, side, special);
    }

    /**
     * The x of the middle of where it ends: the middle of the cell, or of the air leaf.
     *
     * @return The x, in blocks.
     */
    public double middleX() {
        return x + side / 2.0;
    }

    /**
     * Where the feet are aimed at where it ends: the feet, or in an air leaf larger than a block,
     * the bottom of the cell nearest its middle, so the body fits there.
     *
     * @return The height, in blocks.
     */
    public double middleFeet() {
        return (double) feet / BlockShape.CELL + side / 2;
    }

    /**
     * The z of the middle of where it ends.
     *
     * @return The z, in blocks.
     */
    public double middleZ() {
        return z + side / 2.0;
    }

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
        WALL_DOWN,
        /** Rising from a standing place into the air beside or above it, for a flier. */
        TAKE_OFF,
        /** Flying from one air leaf to the next, for a flier. */
        FLY,
        /** Flying from the air down or across onto a standing place, for a flier. */
        LAND,
        /**
         * From a standing place into the water leaf above it, beside it, or below the edge beside
         * it, for a swimmer: swimming up off the bottom, or walking off a bank into the water.
         */
        SWIM_IN,
        /** Swimming from one water leaf to the next, for a swimmer. */
        SWIM,
        /**
         * Out of the water onto a standing place: across one of its faces, or up onto a bank, for a
         * swimmer.
         */
        SWIM_OUT,
        /**
         * Leaping straight out from a standing place to one up to the profile's leap away, over
         * whatever is in between that the arc clears, with the ability button.
         */
        LEAP,
        /**
         * Walking off an edge with the ability button held and gliding straight out, sinking as
         * the profile's glide ratio says, to the first floor in the way.
         */
        GLIDE,
        /** Teleporting from a standing place to one near it, through anything in between. */
        BLINK;

        /**
         * Whether it is one of the special moves, which come from abilities.
         *
         * @return True for leaps, glides and blinks.
         */
        public boolean special() {
            return this == LEAP || this == GLIDE || this == BLINK;
        }

        /**
         * Whether it is one of the climbing moves, which only climbers make.
         *
         * @return True if it is.
         */
        public boolean climbs() {
            return this == CLIMB_UP || this == CLIMB_DOWN || this == CLIMB_ON;
        }

        /**
         * Whether it is one of the flying moves, which only fliers make.
         *
         * @return True if it is.
         */
        public boolean flies() {
            return this == TAKE_OFF || this == FLY || this == LAND;
        }

        /**
         * Whether it is one of the swimming moves, which only swimmers make.
         *
         * @return True for swimming in, across and out.
         */
        public boolean swims() {
            return this == SWIM_IN || this == SWIM || this == SWIM_OUT;
        }

        /**
         * Whether it ends in a leaf, of air or water.
         *
         * @return True for take-offs, flights, swimming in and swimming across.
         */
        public boolean intoLeaf() {
            return this == TAKE_OFF || this == FLY || this == SWIM_IN || this == SWIM;
        }

        /**
         * Whether it goes from leaf to leaf.
         *
         * @return True for flights and swimming across.
         */
        public boolean leafToLeaf() {
            return this == FLY || this == SWIM;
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
