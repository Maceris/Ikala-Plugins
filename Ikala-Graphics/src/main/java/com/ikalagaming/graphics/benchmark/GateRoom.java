package com.ikalagaming.graphics.benchmark;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.Locale;

/**
 * The {@code .room=<kind>} option's scene, for measuring traced light where only rays can carry it,
 * in the huts recipe with the huts near the origin cleared away: a closed room 13 blocks square
 * inside and 5 high, stone walls on a plank floor under a plank roof. Builder thread, before any
 * blocks are read for sections.
 *
 * <ul>
 *   <li>{@code bounce}: a hole 3 blocks square in the roof, placed so the sun through it lights a
 *       patch of floor in the middle; everything else inside is lit by light bouncing off that
 *       patch, the far corners only after two bounces or more.
 *   <li>{@code lamps}: no hole, and glowing lamp blocks in place of lights: one in the middle of
 *       the ceiling and one on the floor in a corner, so emissive surfaces are all that light it.
 * </ul>
 */
@Slf4j
final class GateRoom {

    /** The option. */
    static final String OPTION = "room";

    /** What the room is lit by. */
    enum Kind {
        /** The sun through a hole in the roof. */
        BOUNCE,
        /** Glowing blocks. */
        LAMPS
    }

    /** How far the inside reaches from the middle, in blocks. */
    static final int HALF_INSIDE = 6;

    /** The block y of the floor, the huts recipe's ground. */
    private static final int FLOOR = 0;

    /** How tall the inside is, in blocks. */
    static final int HEIGHT = 5;

    /** How far from the origin the huts are cleared, in blocks along x and z. */
    private static final int CLEAR = 10;

    /** How far up the huts are cleared, in blocks. */
    private static final int CLEAR_UP = 6;

    /**
     * The roof hole's corner nearest -x and -z: the default sun travels 0.35 m along x and 0.47 m
     * along z for each meter down, so light through here lands about the middle of the floor.
     */
    private static final int HOLE_X = -3;

    /** The roof hole's corner nearest -z. */
    private static final int HOLE_Z = -4;

    /** How wide the roof hole is, in blocks. */
    private static final int HOLE_SIZE = 3;

    /** Constants and statics only. */
    private GateRoom() {}

    /**
     * Which room the options ask for.
     *
     * @param options The options.
     * @return The kind, or null for none.
     */
    static Kind kind(@NonNull GateOptions options) {
        final String value = options.get(OPTION);
        if (value == null) {
            return null;
        }
        return Kind.valueOf(value.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * Clear the huts near the origin and lay the room, if the option asks. Before any blocks are
     * read for sections.
     *
     * @param options The options.
     * @param world The world, the huts recipe's.
     */
    static void lay(@NonNull GateOptions options, @NonNull SyntheticTerrain world) {
        final Kind kind = kind(options);
        if (kind == null) {
            return;
        }
        if (world.getRecipe() != SyntheticTerrain.Recipe.HUTS) {
            log.warn("Gate benchmark room needs the HUTS recipe, not {}", world.getRecipe());
            return;
        }
        for (int z = -CLEAR; z <= CLEAR; ++z) {
            for (int x = -CLEAR; x <= CLEAR; ++x) {
                for (int y = FLOOR + 1; y <= FLOOR + CLEAR_UP; ++y) {
                    if (world.block(x, y, z) != SyntheticTerrain.AIR) {
                        world.setBlock(x, y, z, SyntheticTerrain.AIR);
                    }
                }
            }
        }
        final int wall = HALF_INSIDE + 1;
        final int roof = FLOOR + HEIGHT + 1;
        // Raises the world's top to the roof, so its blocks are read for sections
        world.addRoof(0, roof, 0, wall);
        for (int z = -wall; z <= wall; ++z) {
            for (int x = -wall; x <= wall; ++x) {
                final boolean edge = Math.abs(x) == wall || Math.abs(z) == wall;
                world.setBlock(
                        x, FLOOR, z, edge ? SyntheticTerrain.STONE : SyntheticTerrain.PLANKS);
                if (edge) {
                    for (int y = FLOOR + 1; y < roof; ++y) {
                        world.setBlock(x, y, z, SyntheticTerrain.STONE);
                    }
                }
            }
        }
        if (kind == Kind.BOUNCE) {
            for (int z = HOLE_Z; z < HOLE_Z + HOLE_SIZE; ++z) {
                for (int x = HOLE_X; x < HOLE_X + HOLE_SIZE; ++x) {
                    world.setBlock(x, roof, z, SyntheticTerrain.AIR);
                }
            }
        } else {
            world.setBlock(0, roof, 0, SyntheticTerrain.LAMP);
            world.setBlock(HALF_INSIDE - 1, FLOOR + 1, -HALF_INSIDE + 1, SyntheticTerrain.LAMP);
        }
        log.info("Gate benchmark room lit by {}", kind.name().toLowerCase(Locale.ROOT));
    }
}
