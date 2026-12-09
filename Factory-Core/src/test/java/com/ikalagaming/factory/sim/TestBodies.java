package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import org.junit.jupiter.api.Test;

/** Tests for bodies and gaits: movement for things other than the player. */
class TestBodies {

    /**
     * The course hash the player's movement gave before bodies and gaits, so the player still moves
     * exactly as it did.
     */
    private static final long PLAYER_COURSE = -1871720341633689452L;

    /** Ground below y = 0. */
    private static final BlockView FLOOR = BlockView.where((x, y, z) -> y < 0);

    /** Ground, with a row of blocks at y = 1 over z = -3, leaving a 1 m gap under them. */
    private static final BlockView LOW_GAP =
            BlockView.where((x, y, z) -> y < 0 || y == 1 && z == -3);

    /** Standing on the floor in the middle of a block. */
    private static final Movement STANDING =
            new Movement(MoveMode.WALKING, Fixed.ONE / 2, 0, Fixed.ONE / 2, 0, 0, 0, 0, 0, true);

    /** Walking forward, toward -z. */
    private static final PlayerInput FORWARD = new PlayerInput(PlayerInput.FORWARD, 0, 0);

    /** A body 0.5 m across and 0.8 m tall. */
    private static final Body SMALL = Meters.body(0.5, 0.8, 0.6);

    /**
     * A player running a fixed course of walls, ledges and turns, hashed frame by frame.
     *
     * @return The hash.
     */
    private static long course() {
        final BlockView blocks =
                BlockView.where(
                        (x, y, z) ->
                                y < 0
                                        || y == 0 && z == -4
                                        || y <= 1 && z == -9
                                        || x == 3 && y <= 2);
        Movement movement = STANDING;
        long hash = 17;
        for (int frame = 0; frame < 600; ++frame) {
            int buttons = PlayerInput.FORWARD;
            if (frame % 40 < 6) {
                buttons |= PlayerInput.UP;
            }
            if (frame > 200) {
                buttons |= PlayerInput.SPRINT | PlayerInput.RIGHT;
            }
            if (frame > 400 && frame % 90 < 30) {
                buttons = PlayerInput.BACK | PlayerInput.LEFT;
            }
            final int yaw = (frame * 97) & 0xFFFF;
            movement =
                    PlayerSimulation.step(
                            movement, new PlayerInput(buttons, yaw, 0), blocks, GameMode.SURVIVAL);
            hash =
                    hash * 31
                            + movement.x() * 7
                            + movement.y() * 11
                            + movement.z() * 13
                            + movement.vx() * 17
                            + movement.vy() * 19
                            + movement.vz() * 23
                            + (movement.onGround() ? 1 : 0);
        }
        return hash;
    }

    /**
     * Walk a body from {@link #STANDING} for a number of frames.
     *
     * @param body The body.
     * @param gait Its gait.
     * @param input The input, every frame.
     * @param frames How many frames.
     * @param blocks The blocks.
     * @return Where it ends.
     */
    private static Movement walk(
            Body body, Gait gait, PlayerInput input, int frames, BlockView blocks) {
        Movement movement = STANDING;
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.walk(movement, input, blocks, body, gait);
        }
        return movement;
    }

    /** The player moves exactly as before bodies and gaits. */
    @Test
    void testPlayerUnchanged() {
        assertEquals(PLAYER_COURSE, course());
    }

    /** A small body walks under a 1 m gap that stops a player. */
    @Test
    void testSmallBodyUnderGap() {
        final Movement player = walk(Body.PLAYER, Gait.PLAYER, FORWARD, 120, LOW_GAP);
        assertEquals(-2 * Fixed.ONE + PlayerSimulation.HALF_WIDTH, player.z());
        final Movement small = walk(SMALL, Gait.PLAYER, FORWARD, 120, LOW_GAP);
        assertTrue(small.z() < -4 * Fixed.ONE, "small body reached " + small.z());
        assertEquals(0, small.y());
    }

    /** A body's speeds come from its gait. */
    @Test
    void testGaitSpeed() {
        final Gait slow = new Gait(Meters.perFrame(1), Meters.perFrame(2), 0, 0, 0, 0);
        final Movement movement = walk(SMALL, slow, FORWARD, 60, FLOOR);
        assertEquals(-slow.walkSpeed(), movement.vz());
    }

    /** The jump speed found for a height rises at least that high, and one unit less doesn't. */
    @Test
    void testJumpSpeedFor() {
        assertEquals(0, Gait.jumpSpeedFor(0));
        for (long height :
                new long[] {
                    Fixed.ONE / 4, Fixed.ONE / 2, Fixed.ONE, Fixed.ofMeters(125, 100), 3 * Fixed.ONE
                }) {
            final long speed = Gait.jumpSpeedFor(height);
            assertTrue(Gait.rise(speed) >= height, "speed " + speed + " for " + height);
            assertTrue(Gait.rise(speed - 1) < height, "speed " + speed + " for " + height);
        }
        // The player's jump rises a little over 1.3 m
        assertTrue(Gait.rise(PlayerSimulation.JUMP_SPEED) > Fixed.ofMeters(13, 10));
    }

    /** A profile's jump, walked, rises its jump height and less than a frame's rise more. */
    @Test
    void testProfileJump() {
        final MovementProfile hopper =
                new MovementProfile("test:hopper", SizeClass.SMALL, 2, 3, 2.5, 3, 3, 10, 500);
        final Gait gait = hopper.gait();
        Movement movement =
                PlayerSimulation.walk(
                        STANDING, new PlayerInput(PlayerInput.UP, 0, 0), FLOOR, SMALL, gait);
        long highest = movement.y();
        for (int i = 0; i < 200 && !movement.onGround(); ++i) {
            movement = PlayerSimulation.walk(movement, PlayerInput.NONE, FLOOR, SMALL, gait);
            highest = Math.max(highest, movement.y());
        }
        assertTrue(movement.onGround());
        assertTrue(highest >= Fixed.ofMeters(25, 10), "rose " + highest);
        assertTrue(highest < Fixed.ofMeters(25, 10) + gait.jumpSpeed(), "rose " + highest);
    }

    /** The player's profile gives the player's speeds back. */
    @Test
    void testPlayerProfileGait() {
        final Gait gait = MovementProfile.PLAYER.gait();
        assertEquals(Gait.PLAYER.walkSpeed(), gait.walkSpeed());
        assertEquals(Gait.PLAYER.sprintSpeed(), gait.sprintSpeed());
        assertEquals(Gait.PLAYER.climbSpeed(), gait.climbSpeed());
        assertEquals(Gait.PLAYER.climbSlideSpeed(), gait.climbSlideSpeed());
        assertEquals(Gait.PLAYER.climbSideSpeed(), gait.climbSideSpeed());
    }

    /** A profile that climbs nothing gets no climbing speed. */
    @Test
    void testNoClimbing() {
        final MovementProfile walker =
                new MovementProfile("test:walker", SizeClass.MEDIUM, 2, 3, 1, 1, 3, 10, 500);
        assertEquals(0, walker.gait().climbSpeed());
    }

    /** Bodies are sized in meters and checked. */
    @Test
    void testBodySizes() {
        assertEquals(Body.PLAYER, Meters.body(0.6, 1.8, 1.62));
        assertEquals(Fixed.ONE / 2, SMALL.width());
        assertThrows(IllegalArgumentException.class, () -> Meters.body(0, 1, 0.5));
        assertThrows(IllegalArgumentException.class, () -> Meters.body(1, 1, 1.5));
        assertThrows(IllegalArgumentException.class, () -> Meters.body(Double.NaN, 1, 0.5));
    }

    /** A body fits a size class no smaller than it. */
    @Test
    void testFits() {
        assertTrue(SizeClass.MEDIUM.fits(Body.PLAYER));
        assertFalse(SizeClass.SMALL.fits(Body.PLAYER));
        assertTrue(SizeClass.SMALL.fits(Meters.body(1, 1, 0.5)));
        assertFalse(SizeClass.TINY.fits(Meters.body(0.6, 0.4, 0.3)));
        assertTrue(SizeClass.TINY.fits(Meters.body(0.5, 0.5, 0.3)));
    }
}
