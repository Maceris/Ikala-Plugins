package com.ikalagaming.factory.sim;

import com.ikalagaming.ecs.ComponentType;
import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.World;

import lombok.NonNull;

/**
 * Creatures: things that move on their own and aren't players. A world-thing system: they step in
 * world frames, on foot, with their own body and gait, from the input their behavior gave them.
 */
public final class Creatures {

    /** What makes an entity a creature. */
    public static final ComponentType<Creature> CREATURE =
            ComponentType.simulated("lotomation:creature", Creature.class);

    /** Creatures that take input and move. */
    private static final Query DRIVEN =
            Query.of(CREATURE, PlayerSimulation.MOVEMENT, PlayerSimulation.INPUT);

    /** Not made. */
    private Creatures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Step every creature one world frame, except those where the world isn't simulated, which
     * wait.
     *
     * @param world The world.
     * @param blocks The blocks they move through.
     * @param simulated Whether the world at a place is simulated.
     */
    public static void step(
            @NonNull World world,
            @NonNull BlockView blocks,
            @NonNull ItemEntities.Simulated simulated) {
        world.each(
                DRIVEN,
                entity -> {
                    final Movement before = world.get(PlayerSimulation.MOVEMENT, entity);
                    if (!simulated.at(
                            Fixed.block(before.x()),
                            Fixed.block(before.y()),
                            Fixed.block(before.z()))) {
                        return;
                    }
                    final Creature creature = world.get(CREATURE, entity);
                    world.set(
                            PlayerSimulation.MOVEMENT,
                            entity,
                            PlayerSimulation.move(
                                    before,
                                    world.get(PlayerSimulation.INPUT, entity),
                                    blocks,
                                    creature.body(),
                                    creature.gait()));
                });
    }
}
