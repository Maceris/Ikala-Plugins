package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for walking among shaped blocks: standing on them, stepping up, and bumping into them. */
class TestShapedBlocks {

    /** Walking forward, which is toward -z at yaw 0. */
    private static final PlayerInput FORWARD = new PlayerInput(PlayerInput.FORWARD, 0, 0);

    /** Standing on the ground in the middle of block (0, 0, 0). */
    private static final Movement START =
            new Movement(MoveMode.WALKING, Fixed.ONE / 2, 0, Fixed.ONE / 2, 0, 0, 0, 0, 0, true);

    /**
     * Step one input for a number of frames.
     *
     * @param start Where to start.
     * @param input The input, every frame.
     * @param frames How many frames.
     * @param blocks The blocks.
     * @return Where it ends.
     */
    private static Movement run(Movement start, PlayerInput input, int frames, BlockView blocks) {
        Movement movement = start;
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
        }
        return movement;
    }

    /** Standing on a slab rests on its top, half a block up. */
    @Test
    void testStandOnSlab() {
        final BlockView slabs =
                (x, y, z) ->
                        y < 0 ? BlockShape.FULL : y == 0 ? TestBlockShape.SLAB : BlockShape.EMPTY;
        final Movement after =
                run(
                        Movement.at(MoveMode.WALKING, Fixed.ONE / 2, Fixed.ONE, Fixed.ONE / 2),
                        PlayerInput.NONE,
                        60,
                        slabs);
        assertEquals(Fixed.ONE / 2, after.y());
        assertTrue(after.onGround());
    }

    /** Walking into slabs steps up onto them without a jump. */
    @Test
    void testStepOntoSlab() {
        final BlockView ledge =
                (x, y, z) ->
                        y < 0
                                ? BlockShape.FULL
                                : y == 0 && z <= -2 ? TestBlockShape.SLAB : BlockShape.EMPTY;
        final Movement after = run(START, FORWARD, 60, ledge);
        assertEquals(Fixed.ONE / 2, after.y());
        assertTrue(after.z() < -Fixed.ofMeters(2));
        assertTrue(after.onGround());
    }

    /** Stairs facing the way walked are walked up, onto the block behind them. */
    @Test
    void testWalkUpStairs() {
        final BlockView stairs =
                (x, y, z) -> {
                    if (y < 0 || (y == 0 && z <= -3)) {
                        return BlockShape.FULL;
                    }
                    return y == 0 && z == -2 ? TestBlockShape.STAIRS : BlockShape.EMPTY;
                };
        final Movement after = run(START, FORWARD, 90, stairs);
        assertEquals(Fixed.ONE, after.y());
        assertTrue(after.z() < -Fixed.ofMeters(3));
    }

    /** Stairs met from their tall back are a full block's climb, which walking won't do. */
    @Test
    void testStairsFromBehind() {
        final BlockShape backwards = TestBlockShape.STAIRS.turned(2);
        final BlockView stairs =
                (x, y, z) -> {
                    if (y < 0) {
                        return BlockShape.FULL;
                    }
                    return y == 0 && z == -2 ? backwards : BlockShape.EMPTY;
                };
        final Movement after = run(START, FORWARD, 90, stairs);
        assertEquals(0, after.y());
        assertEquals(-Fixed.ONE + PlayerSimulation.HALF_WIDTH, after.z());
    }

    /** A slab hanging from above leaves 1.5 m, too low for a 1.8 m walker to pass under. */
    @Test
    void testLowSlabCeiling() {
        final BlockShape upperSlab = BlockShape.of(0, 8, 0, 16, 16, 16);
        final BlockView low =
                (x, y, z) -> {
                    if (y < 0) {
                        return BlockShape.FULL;
                    }
                    return y == 1 && z <= -2 ? upperSlab : BlockShape.EMPTY;
                };
        final Movement after = run(START, FORWARD, 90, low);
        assertEquals(0, after.y());
        assertEquals(-Fixed.ONE + PlayerSimulation.HALF_WIDTH, after.z());
    }

    /** Thin posts in the middle of a block stop a box only where they are. */
    @Test
    void testPostsLeaveRoom() {
        final BlockShape post = BlockShape.of(6, 0, 6, 10, 16, 10);
        final BlockView posts =
                (x, y, z) -> {
                    if (y < 0) {
                        return BlockShape.FULL;
                    }
                    return x == 0 && (y == 0 || y == 1) && z == -2 ? post : BlockShape.EMPTY;
                };
        // Down the middle of x = 0 the post is in the way, its south face at z = -2 + 10/16
        final Movement blocked = run(START, FORWARD, 90, posts);
        assertEquals(
                -Fixed.ofMeters(2) + Fixed.ofMeters(10, 16) + PlayerSimulation.HALF_WIDTH,
                blocked.z());
        // A walker whose box clears the post's side goes by it
        final Movement aside =
                new Movement(
                        MoveMode.WALKING,
                        Fixed.ofMeters(95, 100),
                        0,
                        Fixed.ONE / 2,
                        0,
                        0,
                        0,
                        0,
                        0,
                        true);
        final Movement passed = run(aside, FORWARD, 90, posts);
        assertTrue(passed.z() < -Fixed.ofMeters(3));
    }
}
