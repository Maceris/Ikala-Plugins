package com.ikalagaming.factory.sim;

import lombok.NonNull;

/**
 * What movement and aiming see of the blocks: the shape of each one that stops a moving box, and
 * the outline each one is aimed at by. The server's view is the chunks it has sent the player, and
 * the client's the chunks it has received, so that blocks outside them are full on both sides and
 * the two agree at the edge of the loaded area.
 *
 * <p>A view must answer the same way for the same blocks every time it is asked within a frame, and
 * must not change the simulation.
 */
@FunctionalInterface
public interface BlockView {

    /** Nothing is solid. */
    BlockView EMPTY = (x, y, z) -> BlockShape.EMPTY;

    /** Everything is solid, as for a player with no chunks yet. */
    BlockView SOLID = (x, y, z) -> BlockShape.FULL;

    /** Whether a whole block is solid, for views made of full and empty blocks only. */
    @FunctionalInterface
    interface SolidTest {
        /**
         * Whether a block is solid.
         *
         * @param x The block's x.
         * @param y The block's y.
         * @param z The block's z.
         * @return True if the whole block is solid.
         */
        boolean solid(int x, int y, int z);
    }

    /**
     * A view where each block is full or empty.
     *
     * @param test Which blocks are full.
     * @return The view.
     */
    static BlockView where(@NonNull SolidTest test) {
        return (x, y, z) -> test.solid(x, y, z) ? BlockShape.FULL : BlockShape.EMPTY;
    }

    /**
     * What of a block stops movement.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return Its shape: {@link BlockShape#FULL} if it is missing.
     */
    BlockShape shape(int x, int y, int z);

    /**
     * What of a block is aimed at: its outline, which for most blocks is its collision, but which
     * blocks without collision, like grass tufts, give so they can be aimed at.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return Its outline: its {@link #shape} unless the view knows better.
     */
    default BlockShape outline(int x, int y, int z) {
        return shape(x, y, z);
    }

    /**
     * The faces of a block's cell a body inside climbs by, like a ladder's board.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return A mask of {@code 1 << face}, faces as {@link Aim#WEST} to {@link Aim#SOUTH}; 0 unless
     *     the view knows better.
     */
    default int climbFaces(int x, int y, int z) {
        return 0;
    }

    /**
     * Whether a block's open part is a fluid to swim in, like water.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return False unless the view knows better.
     */
    default boolean fluid(int x, int y, int z) {
        return false;
    }

    /**
     * A view of the same blocks for a body that never leaves a fluid, like a fish: every block that
     * isn't a fluid is solid to it.
     *
     * @param blocks The blocks.
     * @return The view.
     */
    static BlockView fluidOnly(@NonNull BlockView blocks) {
        return new BlockView() {
            @Override
            public BlockShape shape(int x, int y, int z) {
                return blocks.fluid(x, y, z) ? blocks.shape(x, y, z) : BlockShape.FULL;
            }

            @Override
            public boolean fluid(int x, int y, int z) {
                return blocks.fluid(x, y, z);
            }
        };
    }

    /**
     * Whether something that clings to any surface can hold on to a block's collision box: false
     * for blocks too slick to climb, like ice.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return True unless the view knows better.
     */
    default boolean holds(int x, int y, int z) {
        return true;
    }
}
