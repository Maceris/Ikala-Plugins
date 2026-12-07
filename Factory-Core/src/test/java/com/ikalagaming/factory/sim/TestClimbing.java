package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Tests for climbing: a ladder four blocks high on the south face of a wall, which runs north from
 * z = -1 and is four blocks high, on a floor.
 */
class TestClimbing {

    /** A ladder's board, against the north face of its cell. */
    private static final BlockShape BOARD = BlockShape.of(0, 0, 0, 16, 16, 2);

    /** The wall's height, in blocks. */
    private static final int HEIGHT = 4;

    /** The floor, the wall, and the ladder in cells x = 0, z = 0. */
    private static final BlockView LADDER =
            new BlockView() {
                @Override
                public BlockShape shape(int x, int y, int z) {
                    if (y < 0 || (z <= -1 && y < HEIGHT)) {
                        return BlockShape.FULL;
                    }
                    return ladderAt(x, y, z) ? BOARD : BlockShape.EMPTY;
                }

                @Override
                public int climbFaces(int x, int y, int z) {
                    return ladderAt(x, y, z) ? 1 << Aim.NORTH : 0;
                }
            };

    /** Facing the wall, which is toward -z at yaw 0. */
    private static final int TOWARD_WALL = 0;

    /**
     * Whether a cell holds the ladder.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return True for the ladder's cells.
     */
    private static boolean ladderAt(int x, int y, int z) {
        return x == 0 && z == 0 && y >= 0 && y < HEIGHT;
    }

    /**
     * Standing or hanging in the ladder's column.
     *
     * @param y The feet's height, in fixed point meters.
     * @param onGround Whether on the floor.
     * @return The movement.
     */
    private static Movement at(long y, boolean onGround) {
        return new Movement(
                MoveMode.WALKING,
                Fixed.ONE / 2,
                y,
                Fixed.ONE / 2,
                0,
                0,
                0,
                TOWARD_WALL,
                0,
                onGround);
    }

    /**
     * Holding some buttons, facing the wall.
     *
     * @param buttons The buttons.
     * @return The input.
     */
    private static PlayerInput holding(int buttons) {
        return new PlayerInput(buttons, TOWARD_WALL, 0);
    }

    /**
     * Step one input for a number of frames.
     *
     * @param start Where to start.
     * @param input The input, every frame.
     * @param frames How many frames.
     * @return Where it ends.
     */
    private static Movement run(Movement start, PlayerInput input, int frames) {
        Movement movement = start;
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.step(movement, input, LADDER, GameMode.SURVIVAL);
        }
        return movement;
    }

    /** Walking into the ladder climbs it at the climbing speed, then walks onto the wall's top. */
    @Test
    void testClimbUpAndOff() {
        final PlayerInput forward = holding(PlayerInput.FORWARD);
        final Movement climbing = run(at(0, true), forward, 30);
        assertEquals(30 * PlayerSimulation.CLIMB_SPEED, climbing.y());
        // Held against the board, not through it
        assertTrue(climbing.z() >= Fixed.ONE / 8 + PlayerSimulation.HALF_WIDTH);

        final Movement off = run(climbing, forward, 240);
        assertEquals(HEIGHT * Fixed.ONE, off.y());
        assertTrue(off.z() < -Fixed.ONE, "walked onto the wall, at z " + off.z());
        assertTrue(off.onGround());
    }

    /** Holding jump climbs without moving into the face. */
    @Test
    void testJumpClimbs() {
        final Movement after = run(at(0, true), holding(PlayerInput.UP), 30);
        assertEquals(30 * PlayerSimulation.CLIMB_SPEED, after.y());
    }

    /** Sneaking holds the body where it is. */
    @Test
    void testSneakHolds() {
        final Movement after = run(at(2 * Fixed.ONE, false), holding(PlayerInput.DOWN), 60);
        assertEquals(2 * Fixed.ONE, after.y());
    }

    /** Holding nothing slides down no faster than the slide speed, to the floor. */
    @Test
    void testSlideDown() {
        Movement movement = at(3 * Fixed.ONE, false);
        for (int i = 0; i < 240; ++i) {
            movement = PlayerSimulation.step(movement, PlayerInput.NONE, LADDER, GameMode.SURVIVAL);
            assertTrue(-movement.vy() <= PlayerSimulation.CLIMB_SLIDE_SPEED);
        }
        assertEquals(0, movement.y());
        assertTrue(movement.onGround());
    }

    /** Moving across the ladder is capped at the climbing side speed. */
    @Test
    void testSideSpeed() {
        final Movement after =
                run(at(Fixed.ONE, false), holding(PlayerInput.RIGHT | PlayerInput.SPRINT), 3);
        assertTrue(after.vx() > 0);
        assertTrue(after.vx() <= PlayerSimulation.CLIMB_SIDE_SPEED);
    }

    /** Stepping back out of the ladder's cell lets go, and the fall is a plain fall. */
    @Test
    void testStepBackLetsGo() {
        Movement movement = at(3 * Fixed.ONE, false);
        long fastest = 0;
        final PlayerInput back = holding(PlayerInput.BACK);
        for (int i = 0; i < 120; ++i) {
            movement = PlayerSimulation.step(movement, back, LADDER, GameMode.SURVIVAL);
            fastest = Math.max(fastest, -movement.vy());
        }
        assertEquals(0, movement.y());
        assertTrue(movement.z() > Fixed.ONE);
        assertTrue(fastest > PlayerSimulation.CLIMB_SLIDE_SPEED, "fell faster than a slide");
        assertFalse(LADDER.climbFaces(0, 0, 1) != 0);
    }
}
