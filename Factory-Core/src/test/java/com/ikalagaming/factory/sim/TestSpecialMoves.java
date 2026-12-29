package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import org.junit.jupiter.api.Test;

/**
 * Tests for special moves in movement: a leaper leaps as far as its profile says with the ability
 * button and steers in the air, a glider sinks slowly and goes across at its glide speed, and a
 * teleport moves a body only where it fits.
 */
class TestSpecialMoves {

    /** A floor below y 0, with a stone pillar at x and z 5 rising to y 3. */
    private static final BlockView GROUND =
            new BlockView() {
                @Override
                public BlockShape shape(int x, int y, int z) {
                    if (y < 0) {
                        return BlockShape.FULL;
                    }
                    return x == 5 && z == 5 && y < 3 ? BlockShape.FULL : BlockShape.EMPTY;
                }

                @Override
                public boolean fluid(int x, int y, int z) {
                    return false;
                }
            };

    /** A frog-sized body. */
    private static final Body TINY = Meters.body(0.4, 0.3, 0.2);

    /** Facing +x. */
    private static final int EAST = Angle.TURN / 4;

    /** The most frames anything here takes. */
    private static final int FRAMES = 2000;

    /**
     * A tiny walker with special moves.
     *
     * @param specials The moves.
     * @return The profile.
     */
    private static MovementProfile tiny(MovementProfile.Specials specials) {
        return new MovementProfile(
                        "t:tiny",
                        SizeClass.TINY,
                        1,
                        1.5,
                        0.3,
                        0,
                        1,
                        2,
                        500,
                        MovementProfile.Climbing.NONE,
                        0,
                        false,
                        MovementProfile.Harmful.AVOID,
                        5000,
                        0,
                        0,
                        true)
                .withSpecials(specials);
    }

    /** A frog: leaps 4 blocks, 1.5 m high. */
    private static final MovementProfile FROG =
            tiny(new MovementProfile.Specials(4, 1.5, 0, 0, 0, 0, 0));

    /** A glider: 4 m/s across, sinking 1.5 m/s. */
    private static final MovementProfile GLIDER =
            tiny(new MovementProfile.Specials(0, 0, 4, 1.5, 0, 0, 0));

    /**
     * A body standing at a point.
     *
     * @param x The x, in meters.
     * @param y The feet, in meters.
     * @param z The z, in meters.
     * @param onGround Whether it stands on something.
     * @return The movement.
     */
    private static Movement at(double x, double y, double z, boolean onGround) {
        return new Movement(
                MoveMode.WALKING,
                Meters.units(x),
                Meters.units(y),
                Meters.units(z),
                0,
                0,
                0,
                0,
                0,
                onGround);
    }

    /**
     * Move a body until it lands, holding some buttons facing east.
     *
     * @param from Where it starts.
     * @param gait Its gait.
     * @param buttons What it holds.
     * @return Where it lands.
     */
    private static Movement untilLanded(Movement from, Gait gait, int buttons) {
        Movement movement = from;
        final PlayerInput input = new PlayerInput(buttons, EAST, 0);
        for (int frame = 0; frame < FRAMES; ++frame) {
            movement = PlayerSimulation.move(movement, input, GROUND, TINY, gait);
            if (frame > 0 && movement.onGround()) {
                return movement;
            }
        }
        throw new AssertionError("never landed: " + movement);
    }

    /**
     * The x in meters.
     *
     * @param movement The movement.
     * @return The x.
     */
    private static double x(Movement movement) {
        return (double) movement.x() / Fixed.ONE;
    }

    /**
     * The feet in meters.
     *
     * @param movement The movement.
     * @return The feet.
     */
    private static double y(Movement movement) {
        return (double) movement.y() / Fixed.ONE;
    }

    /**
     * Leaping from rest on level ground with the ability button and forward held, a frog lands at
     * least its leap and the take-off allowance away, and its feet rise the leap height; a jump
     * without the ability button rises only a jump.
     */
    @Test
    void testLeapsItsLength() {
        final Gait gait = FROG.gait();
        assertTrue(gait.leaps());
        assertTrue(Gait.rise(gait.leapJumpSpeed()) >= Meters.units(1.5));
        final Movement start = at(0.5, 0, 0.5, true);
        final Movement landed = untilLanded(start, gait, PlayerInput.ABILITY | PlayerInput.FORWARD);
        assertTrue(x(landed) - 0.5 >= 4 + MovementProfile.LEAP_TAKEOFF, "landed at " + x(landed));
        // Not wildly further either: the leap speed is only as fast as it needs to be
        assertTrue(x(landed) - 0.5 < 5.5, "landed at " + x(landed));
        double highest = 0;
        Movement movement = start;
        final PlayerInput leap = new PlayerInput(PlayerInput.ABILITY, EAST, 0);
        for (int frame = 0; frame < 100; ++frame) {
            movement = PlayerSimulation.move(movement, leap, GROUND, TINY, gait);
            highest = Math.max(highest, y(movement));
        }
        assertTrue(highest >= 1.5 && highest < 1.7, "rose " + highest);
        final Movement jumped = untilLanded(start, gait, PlayerInput.UP | PlayerInput.FORWARD);
        assertTrue(x(jumped) < 2, "a plain jump at " + x(jumped));
    }

    /** In the air a leaper steers its leap: letting go of forward stops it short. */
    @Test
    void testLeapSteers() {
        final Gait gait = FROG.gait();
        Movement movement = at(0.5, 0, 0.5, true);
        movement =
                PlayerSimulation.move(
                        movement,
                        new PlayerInput(PlayerInput.ABILITY | PlayerInput.FORWARD, EAST, 0),
                        GROUND,
                        TINY,
                        gait);
        final Movement stopped = untilLanded(movement, gait, PlayerInput.ABILITY);
        assertTrue(x(stopped) < 1, "came down at " + x(stopped));
    }

    /** Only a gait that leaps leaps: the ability button does nothing for a player. */
    @Test
    void testPlayersDontLeap() {
        final Movement standing = at(0.5, 0, 0.5, true);
        final Movement after =
                PlayerSimulation.move(
                        standing,
                        new PlayerInput(PlayerInput.ABILITY, EAST, 0),
                        GROUND,
                        Body.PLAYER,
                        Gait.PLAYER);
        assertEquals(0, after.vy());
        assertTrue(after.onGround());
    }

    /**
     * Gliding down from high up with the ability button held, a glider falls no faster than its
     * glide sink and goes across at its glide speed, so it lands about its glide ratio's worth out
     * for each meter it fell; without the button it falls fast and straight.
     */
    @Test
    void testGlides() {
        final Gait gait = GLIDER.gait();
        assertTrue(gait.glides());
        final Movement high = at(0.5, 10, 20.5, false);
        Movement movement = high;
        final PlayerInput input =
                new PlayerInput(PlayerInput.ABILITY | PlayerInput.FORWARD, EAST, 0);
        for (int frame = 0; frame < FRAMES && !movement.onGround(); ++frame) {
            movement = PlayerSimulation.move(movement, input, GROUND, TINY, gait);
            assertTrue(-movement.vy() <= gait.glideSink(), "falling at " + movement.vy());
            if (frame > 0 && !movement.onGround()) {
                assertEquals(gait.glideSpeed(), movement.vx());
            }
        }
        assertTrue(movement.onGround());
        final double across = x(movement) - 0.5;
        final double ratio = 4 / 1.5;
        assertTrue(across > 10 * ratio * 0.95 && across < 10 * ratio * 1.05, "across " + across);
        final Movement fell = untilLanded(high, gait, PlayerInput.FORWARD);
        assertTrue(x(fell) < 1, "fell to " + x(fell));
    }

    /** A glider that lets go of forward while gliding stops going across and sinks. */
    @Test
    void testGlideStops() {
        final Gait gait = GLIDER.gait();
        final Movement landed = untilLanded(at(0.5, 4, 20.5, false), gait, PlayerInput.ABILITY);
        assertEquals(0.5, x(landed), 1e-9);
    }

    /**
     * A teleport moves a body to its feet at a point, at rest and on the ground when it lands on
     * something, wherever it was; not into a block, nor out of water for a fish.
     */
    @Test
    void testTeleport() {
        final Gait gait = FROG.gait();
        final Movement before =
                new Movement(MoveMode.WALKING, 0, Fixed.ONE, 0, 100, -100, 50, EAST, 0, false);
        final Movement onTop =
                PlayerSimulation.teleport(
                        before,
                        Meters.units(5.5),
                        Meters.units(3),
                        Meters.units(5.5),
                        GROUND,
                        TINY,
                        gait);
        assertNotNull(onTop);
        assertEquals(Meters.units(3), onTop.y());
        assertEquals(0, onTop.vx());
        assertEquals(0, onTop.vy());
        assertTrue(onTop.onGround());
        assertEquals(EAST, onTop.yaw());
        final Movement inAir =
                PlayerSimulation.teleport(
                        before, Meters.units(2.5), Meters.units(4), 0, GROUND, TINY, gait);
        assertNotNull(inAir);
        assertFalse(inAir.onGround());
        assertNull(
                PlayerSimulation.teleport(
                        before,
                        Meters.units(5.5),
                        Meters.units(2),
                        Meters.units(5.5),
                        GROUND,
                        TINY,
                        gait),
                "into the pillar");
        final Gait fish =
                new Gait(
                        Meters.perFrame(1),
                        Meters.perFrame(1),
                        0,
                        0,
                        0,
                        0,
                        false,
                        0,
                        Meters.perFrame(3),
                        false);
        assertNull(
                PlayerSimulation.teleport(
                        before, Meters.units(2.5), 0, Meters.units(2.5), GROUND, TINY, fish),
                "a fish out of water");
    }

    /** A jump's time in the air, stepped as walking steps it. */
    @Test
    void testAirFrames() {
        final long speed = FROG.gait().leapJumpSpeed();
        Movement movement = at(0.5, 0, 0.5, true);
        int frames = 0;
        final PlayerInput leap = new PlayerInput(PlayerInput.ABILITY, EAST, 0);
        do {
            movement = PlayerSimulation.move(movement, leap, GROUND, TINY, FROG.gait());
            ++frames;
        } while (!movement.onGround() && frames < FRAMES);
        assertTrue(movement.onGround(), "never landed: " + movement);
        assertEquals(frames, Gait.airFrames(speed, 0));
        assertEquals(-1, Gait.airFrames(speed, Gait.rise(speed) + 1));
        assertTrue(Gait.airFrames(speed, Meters.units(1)) < frames);
        assertTrue(Gait.airFrames(speed, -Meters.units(1)) > frames);
    }

    /** Special moves' numbers are checked, and count in the cheapest time a meter takes. */
    @Test
    void testNumbers() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MovementProfile.Specials(17, 1, 0, 0, 0, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MovementProfile.Specials(2, 0, 0, 0, 0, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MovementProfile.Specials(0, 0, 3, 0, 0, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MovementProfile.Specials(0, 0, 0, 0, 4, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MovementProfile.Specials(0, Double.NaN, 0, 0, 0, 0, 0));
        final MovementProfile walker = tiny(MovementProfile.Specials.NONE);
        assertEquals(1000, walker.cheapestMillisPerMeter(), 1e-9);
        assertTrue(FROG.cheapestMillisPerMeter() < 1000 / FROG.leapSpeed() + 1e-9);
        assertEquals(250, GLIDER.cheapestMillisPerMeter(), 1e-9);
        final MovementProfile blinker = tiny(new MovementProfile.Specials(0, 0, 0, 0, 4, 0.4, 0));
        assertTrue(blinker.specials().blinks());
        assertEquals(100, blinker.cheapestMillisPerMeter(), 1e-9);
        assertEquals(25, blinker.teleportFrames());
        final MovementProfile caster = tiny(new MovementProfile.Specials(0, 0, 0, 0, 8, 0.5, 5));
        assertFalse(caster.specials().blinks());
        assertEquals(1000, caster.cheapestMillisPerMeter(), 1e-9, "a cooldown isn't planned with");
        assertEquals(313, caster.teleportFrames());
    }
}
