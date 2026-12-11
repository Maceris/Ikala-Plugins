package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import org.junit.jupiter.api.Test;

/**
 * Tests for creatures that fly: holding the flight button flies at the gait's own speed, stopped by
 * blocks, and letting go falls; something without a flying speed walks whatever it holds.
 */
class TestCreatureFlight {

    /** A bird's movement: small, flies at 6 m/s. */
    private static final MovementProfile BIRD =
            new MovementProfile(
                    "t:bird",
                    SizeClass.SMALL,
                    1.5,
                    2,
                    0.6,
                    1,
                    3,
                    6,
                    500,
                    MovementProfile.Climbing.NONE,
                    0,
                    false,
                    MovementProfile.Harmful.AVOID,
                    5000,
                    6);

    /** Its gait. */
    private static final Gait FLIES = BIRD.gait();

    /** A body 0.4 m across and 0.4 m tall. */
    private static final Body BODY = Meters.body(0.4, 0.4, 0.3);

    /** Ground below y = 0 and a ceiling from y = 5 up. */
    private static final BlockView ROOM = BlockView.where((x, y, z) -> y < 0 || y >= 5);

    /** Standing on the floor in the middle of a block. */
    private static final Movement STANDING =
            new Movement(MoveMode.WALKING, Fixed.ONE / 2, 0, Fixed.ONE / 2, 0, 0, 0, 0, 0, true);

    /**
     * Move for some frames with the same buttons, facing north (toward -z).
     *
     * @param from Where it starts.
     * @param gait Its gait.
     * @param buttons The buttons.
     * @param frames How many frames.
     * @return Where it ends.
     */
    private static Movement move(Movement from, Gait gait, int buttons, int frames) {
        Movement movement = from;
        final PlayerInput input = new PlayerInput(buttons, 0, 0);
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.move(movement, input, ROOM, BODY, gait);
        }
        return movement;
    }

    /** Only profiles with a flying speed fly, at that speed. */
    @Test
    void testWhoFlies() {
        assertTrue(FLIES.flies());
        assertEquals(Meters.perFrame(6), FLIES.flySpeed());
        assertFalse(Gait.PLAYER.flies());
        assertFalse(MovementProfile.PLAYER.gait().flies());
        assertTrue(BIRD.flies());
        assertEquals(1000.0 / 6, BIRD.flyMillis(1), 1e-9);
        assertEquals(BIRD.flyMillis(1), BIRD.cheapestMillisPerMeter(), 1e-9);
        assertEquals(
                MovementProfile.PLAYER.walkMillis(1),
                MovementProfile.PLAYER.cheapestMillisPerMeter(),
                1e-9);
    }

    /**
     * Flying up rises at the flying speed until the box meets the ceiling, then hovers there; it
     * flies forward at the same speed, and letting go falls back to the floor.
     */
    @Test
    void testFliesAndFalls() {
        final Movement up = move(STANDING, FLIES, PlayerInput.FLY | PlayerInput.UP, 10);
        assertEquals(MoveMode.FLYING, up.mode());
        assertEquals(10 * FLIES.flySpeed(), up.y());
        final Movement top = move(up, FLIES, PlayerInput.FLY | PlayerInput.UP, 200);
        assertEquals(5 * Fixed.ONE - BODY.height(), top.y(), "stopped by the ceiling");
        final Movement hovering = move(top, FLIES, PlayerInput.FLY, 50);
        assertEquals(top.y(), hovering.y(), "hovers with nothing held");
        final Movement ahead = move(hovering, FLIES, PlayerInput.FLY | PlayerInput.FORWARD, 10);
        assertEquals(hovering.z() - 10 * FLIES.flySpeed(), ahead.z());
        final Movement fallen = move(ahead, FLIES, 0, 200);
        assertEquals(MoveMode.WALKING, fallen.mode());
        assertEquals(0, fallen.y(), "back on the floor");
        assertTrue(fallen.onGround());
    }

    /**
     * Something without a flying speed walks while holding flight: holding jump too, it only jumps.
     */
    @Test
    void testWalkerDoesNotFly() {
        final Gait walker =
                new Gait(
                        FLIES.walkSpeed(),
                        FLIES.sprintSpeed(),
                        FLIES.jumpSpeed(),
                        0,
                        FLIES.climbSlideSpeed(),
                        FLIES.climbSideSpeed());
        Movement movement = STANDING;
        long highest = 0;
        for (int i = 0; i < 100; ++i) {
            movement = move(movement, walker, PlayerInput.FLY | PlayerInput.UP, 1);
            assertEquals(MoveMode.WALKING, movement.mode());
            highest = Math.max(highest, movement.y());
        }
        assertTrue(highest < Fixed.ONE, "only jumps, " + highest);
    }
}
