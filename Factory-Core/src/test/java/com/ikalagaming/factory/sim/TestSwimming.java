package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import org.junit.jupiter.api.Test;

/**
 * Tests for movement in water: a body sinks slowly, swims up, down and across at its swimming
 * speed, wades with its feet in water, climbs out onto a bank, and falls into water slowed; one
 * that doesn't swim walks the bottom, and a fish never leaves the water.
 */
class TestSwimming {

    /** Where the water's surface is: the pool holds water from y 0 up to here. */
    private static final int SURFACE = 4;

    /**
     * A pool 10 by 10 blocks and 4 deep: water at x and z 0 to 9, y 0 to 3, over a floor below y 0.
     * To the west, north and south the bank is level with the water; to the east, from x 10, a
     * block higher.
     */
    private static final BlockView POOL =
            new BlockView() {
                @Override
                public BlockShape shape(int x, int y, int z) {
                    if (y < 0) {
                        return BlockShape.FULL;
                    }
                    final boolean pool = x >= 0 && x < 10 && z >= 0 && z < 10;
                    if (pool) {
                        return BlockShape.EMPTY;
                    }
                    final int bank = x >= 10 ? SURFACE + 1 : SURFACE;
                    return y < bank ? BlockShape.FULL : BlockShape.EMPTY;
                }

                @Override
                public boolean fluid(int x, int y, int z) {
                    return x >= 0 && x < 10 && z >= 0 && z < 10 && y >= 0 && y < SURFACE;
                }
            };

    /** A floor below y 0 with water a block deep over all of it. */
    private static final BlockView SHALLOWS =
            new BlockView() {
                @Override
                public BlockShape shape(int x, int y, int z) {
                    return y < 0 ? BlockShape.FULL : BlockShape.EMPTY;
                }

                @Override
                public boolean fluid(int x, int y, int z) {
                    return y == 0;
                }
            };

    /** A rat-sized body. */
    private static final Body SMALL = Meters.body(0.4, 0.4, 0.3);

    /** A fish: never leaves the water. */
    private static final MovementProfile FISH =
            new MovementProfile(
                    "t:fish",
                    SizeClass.SMALL,
                    0.5,
                    0.5,
                    0,
                    0,
                    0,
                    0,
                    0,
                    MovementProfile.Climbing.NONE,
                    0,
                    false,
                    MovementProfile.Harmful.AVOID,
                    5000,
                    0,
                    3,
                    false);

    /** Something small that doesn't swim. */
    private static final MovementProfile SINKER =
            new MovementProfile("t:sinker", SizeClass.SMALL, 2, 3, 0.6, 1, 3, 6, 500);

    /** Facing +x. */
    private static final int EAST = Angle.TURN / 4;

    /** Facing -x. */
    private static final int WEST = 3 * Angle.TURN / 4;

    /**
     * A body at rest at a point.
     *
     * @param x The x, in meters.
     * @param y The feet's height, in meters.
     * @param z The z, in meters.
     * @return The movement.
     */
    private static Movement at(double x, double y, double z) {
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
                false);
    }

    /**
     * Move a player some frames.
     *
     * @param from Where they start.
     * @param blocks The blocks.
     * @param buttons What they hold.
     * @param yaw Where they face.
     * @param frames How many frames.
     * @return Where they end.
     */
    private static Movement player(
            Movement from, BlockView blocks, int buttons, int yaw, int frames) {
        Movement movement = from;
        final PlayerInput input = new PlayerInput(buttons, yaw, 0);
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
        }
        return movement;
    }

    /**
     * Move a creature some frames.
     *
     * @param from Where it starts.
     * @param gait Its gait.
     * @param buttons What it holds.
     * @param yaw Where it faces.
     * @param frames How many frames.
     * @return Where it ends.
     */
    private static Movement creature(Movement from, Gait gait, int buttons, int yaw, int frames) {
        Movement movement = from;
        final PlayerInput input = new PlayerInput(buttons, yaw, 0);
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.move(movement, input, POOL, SMALL, gait);
        }
        return movement;
    }

    /**
     * The height in meters.
     *
     * @param movement The movement.
     * @return The feet's height.
     */
    private static double y(Movement movement) {
        return (double) movement.y() / Fixed.ONE;
    }

    /** Players swim at 2 m/s; profiles swim only with a swimming speed. */
    @Test
    void testWhoSwims() {
        assertTrue(Gait.PLAYER.swims());
        assertEquals(PlayerSimulation.SWIM_SPEED, Gait.PLAYER.swimSpeed());
        assertEquals(PlayerSimulation.SWIM_SPEED, MovementProfile.PLAYER.gait().swimSpeed());
        assertTrue(MovementProfile.PLAYER.swims());
        assertFalse(SINKER.swims());
        assertFalse(SINKER.gait().swims());
        assertTrue(FISH.swims());
        assertFalse(FISH.gait().leavesFluid());
        assertEquals(1000.0 / 3, FISH.swimMillis(1), 1e-9);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new MovementProfile(
                                "t:stuck",
                                SizeClass.SMALL,
                                1,
                                1,
                                0,
                                0,
                                0,
                                0,
                                0,
                                MovementProfile.Climbing.NONE,
                                0,
                                false,
                                MovementProfile.Harmful.AVOID,
                                5000,
                                0,
                                0,
                                false),
                "never leaves the water but can't swim");
    }

    /** Holding nothing in deep water, a player sinks at the sinking speed down to the bottom. */
    @Test
    void testSinksSlowly() {
        final Movement sinking = player(at(5, 2.5, 5), POOL, 0, 0, 30);
        assertEquals(-PlayerSimulation.SINK_SPEED, sinking.vy());
        final Movement bottom = player(sinking, POOL, 0, 0, 300);
        assertEquals(0, bottom.y());
        assertTrue(bottom.onGround());
    }

    /**
     * Holding jump, a player swims up at the swimming speed and bobs at the surface, two thirds of
     * it under; holding sneak, it swims down.
     */
    @Test
    void testSwimsUpAndDown() {
        final Movement rising = player(at(5, 0, 5), POOL, PlayerInput.UP, 0, 40);
        assertEquals(PlayerSimulation.SWIM_SPEED, rising.vy());
        Movement bobbing = player(rising, POOL, PlayerInput.UP, 0, 200);
        double lowest = Double.MAX_VALUE;
        double highest = -Double.MAX_VALUE;
        for (int i = 0; i < 200; ++i) {
            bobbing = player(bobbing, POOL, PlayerInput.UP, 0, 1);
            lowest = Math.min(lowest, y(bobbing));
            highest = Math.max(highest, y(bobbing));
        }
        final double under = 1.2;
        assertTrue(lowest > SURFACE - under - 0.3, "lowest " + lowest);
        assertTrue(highest < SURFACE - under + 0.3, "highest " + highest);
        final Movement diving = player(bobbing, POOL, PlayerInput.DOWN, 0, 60);
        assertEquals(-PlayerSimulation.SWIM_SPEED, diving.vy());
    }

    /** Across, a player swims at the swimming speed, not the walking one. */
    @Test
    void testSwimsAcross() {
        final Movement swimming =
                player(at(8, 1, 5), POOL, PlayerInput.FORWARD | PlayerInput.UP, WEST, 30);
        assertEquals(-PlayerSimulation.SWIM_SPEED, swimming.vx(), 2);
    }

    /**
     * In water a block deep, under two thirds of its height, a player wades at half the walking
     * speed.
     */
    @Test
    void testWades() {
        final Movement standing = new Movement(MoveMode.WALKING, 0, 0, 0, 0, 0, 0, 0, 0, true);
        final Movement wading = player(standing, SHALLOWS, PlayerInput.FORWARD, EAST, 30);
        assertEquals(PlayerSimulation.WALK_SPEED / PlayerSimulation.WADE_DIVISOR, wading.vx(), 2);
        assertTrue(wading.onGround());
    }

    /**
     * Swimming into the bank holding jump, a player climbs out, onto a bank level with the water
     * and onto one a block higher.
     */
    @Test
    void testClimbsOut() {
        final int keys = PlayerInput.FORWARD | PlayerInput.UP;
        // Holding jump on land jumps, so let go once out
        final Movement level =
                player(player(at(1, 2, 5), POOL, keys, WEST, 200), POOL, 0, WEST, 60);
        assertEquals(SURFACE * Fixed.ONE, level.y(), "on the level bank");
        assertTrue(level.x() < 0);
        final Movement high =
                player(player(at(8.5, 2, 5), POOL, keys, EAST, 200), POOL, 0, EAST, 60);
        assertEquals((SURFACE + 1) * Fixed.ONE, high.y(), "on the high bank");
        assertTrue(high.x() > 10 * Fixed.ONE);
    }

    /** Falling into deep water, a player slows to the sinking speed long before the bottom. */
    @Test
    void testFallsIntoWater() {
        Movement falling = at(5, 30, 5);
        int frames = 0;
        while (y(falling) > 2.5 && frames < 1000) {
            falling = player(falling, POOL, 0, 0, 1);
            ++frames;
        }
        assertTrue(falling.vy() < -Meters.perFrame(10), "fast at first, " + falling.vy());
        falling = player(falling, POOL, 0, 0, 20);
        assertTrue(y(falling) > 0, "slowed before the bottom, at " + y(falling));
        assertTrue(falling.vy() > -Meters.perFrame(1), "slowed, " + falling.vy());
    }

    /** Something that doesn't swim can't rise in deep water; it sinks and walks the bottom. */
    @Test
    void testSinkerWalksTheBottom() {
        final Gait gait = SINKER.gait();
        final Movement sunk = creature(at(5, 2, 5), gait, PlayerInput.UP, 0, 300);
        assertEquals(0, sunk.y());
        final Movement walking = creature(sunk, gait, PlayerInput.FORWARD, EAST, 30);
        assertEquals(gait.walkSpeed() / PlayerSimulation.WADE_DIVISOR, walking.vx(), 2);
    }

    /** A fish holding jump stops under the surface, and swimming into the bank stays in. */
    @Test
    void testFishStaysIn() {
        final Gait gait = FISH.gait();
        final Movement up = creature(at(5, 1, 5), gait, PlayerInput.UP, 0, 200);
        assertEquals(SURFACE * Fixed.ONE - SMALL.height(), up.y());
        final Movement bank = creature(up, gait, PlayerInput.FORWARD | PlayerInput.UP, WEST, 300);
        assertEquals(SMALL.halfWidth(), bank.x(), "against the bank");
        assertTrue(y(bank) < SURFACE);
    }
}
