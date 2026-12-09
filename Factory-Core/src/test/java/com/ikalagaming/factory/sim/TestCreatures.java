package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.ecs.World;

import org.junit.jupiter.api.Test;

/** Tests for creatures stepping in world frames, apart from players. */
class TestCreatures {

    /** Ground below y = 0. */
    private static final BlockView FLOOR = BlockView.where((x, y, z) -> y < 0);

    /** A slow gait: walking at 1 m/s. */
    private static final Gait SLOW =
            new Gait(Fixed.perFrame(1, 1), Fixed.perFrame(2, 1), 0, 0, 0, 0);

    /** A body half a meter across and tall. */
    private static final Body SMALL = new Body(Fixed.ONE / 4, Fixed.ONE / 2, Fixed.ONE * 3 / 8);

    /** Standing on the floor. */
    private static final Movement STANDING =
            new Movement(MoveMode.WALKING, Fixed.ONE / 2, 0, Fixed.ONE / 2, 0, 0, 0, 0, 0, true);

    /** Walking forward, toward -z. */
    private static final PlayerInput FORWARD = new PlayerInput(PlayerInput.FORWARD, 0, 0);

    /**
     * A world with one creature walking forward and one player walking forward.
     *
     * @param world The world to fill.
     * @return The creature's and the player's entities.
     */
    private static long[] walkers(World world) {
        final long creature = world.create();
        world.set(Creatures.CREATURE, creature, new Creature("test:rat", SMALL, SLOW));
        world.set(PlayerSimulation.MOVEMENT, creature, STANDING);
        world.set(PlayerSimulation.INPUT, creature, FORWARD);
        world.set(PlayerSimulation.BLOCKS, creature, FLOOR);
        final long player = world.create();
        world.set(PlayerSimulation.MOVEMENT, player, STANDING);
        world.set(PlayerSimulation.INPUT, player, FORWARD);
        world.set(PlayerSimulation.BLOCKS, player, FLOOR);
        return new long[] {creature, player};
    }

    /** A creature walks at its own gait in world frames. */
    @Test
    void testStepsWithItsGait() {
        final World world = new World();
        final long creature = walkers(world)[0];
        for (int i = 0; i < 60; ++i) {
            Creatures.step(world, FLOOR, (x, y, z) -> true);
        }
        final Movement after = world.get(PlayerSimulation.MOVEMENT, creature);
        assertEquals(-SLOW.walkSpeed(), after.vz());
        assertTrue(after.z() < STANDING.z() - Fixed.ONE / 2, "walked to " + after.z());
        assertTrue(after.onGround());
    }

    /** The players' schedule leaves creatures alone, and the creatures' step leaves players. */
    @Test
    void testApart() {
        final World world = new World();
        final long[] both = walkers(world);
        final var schedule = PlayerSimulation.schedule();
        for (int i = 0; i < 10; ++i) {
            schedule.run(world);
        }
        assertEquals(STANDING, world.get(PlayerSimulation.MOVEMENT, both[0]));
        final Movement player = world.get(PlayerSimulation.MOVEMENT, both[1]);
        assertTrue(player.z() < STANDING.z(), "the player walked");
        for (int i = 0; i < 10; ++i) {
            Creatures.step(world, FLOOR, (x, y, z) -> true);
        }
        assertEquals(player, world.get(PlayerSimulation.MOVEMENT, both[1]));
        assertTrue(world.get(PlayerSimulation.MOVEMENT, both[0]).z() < STANDING.z());
    }

    /** A creature where the world isn't simulated waits. */
    @Test
    void testWaitsOutsideTheSimulatedWorld() {
        final World world = new World();
        final long creature = walkers(world)[0];
        for (int i = 0; i < 10; ++i) {
            Creatures.step(world, FLOOR, (x, y, z) -> false);
        }
        assertEquals(STANDING, world.get(PlayerSimulation.MOVEMENT, creature));
    }
}
