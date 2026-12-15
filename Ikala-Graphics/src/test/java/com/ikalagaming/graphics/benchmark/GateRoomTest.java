package com.ikalagaming.graphics.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.graphics.bake.BakeSource;

import org.junit.jupiter.api.Test;

import java.util.Map;

/** The closed room for traced light: walls, floor and roof, and its hole or lamps. */
class GateRoomTest {

    private static final BakeSource[] SOURCES = BlockMeshes.sources(BlockMeshes.create());

    /** The block y of the roof. */
    private static final int ROOF = GateRoom.HEIGHT + 1;

    /** How far the walls are from the middle. */
    private static final int WALL = GateRoom.HALF_INSIDE + 1;

    /**
     * A world with the room laid as the option asks.
     *
     * @param recipe The world's recipe.
     * @param kind The option's value.
     * @return The world.
     */
    private static SyntheticTerrain laid(SyntheticTerrain.Recipe recipe, String kind) {
        final GateOptions options = new GateOptions();
        options.putAll(Map.of(GateRoom.OPTION, kind));
        final SyntheticTerrain world = new SyntheticTerrain(recipe, 7, SOURCES);
        GateRoom.lay(options, world);
        return world;
    }

    /**
     * Count the blocks of a type in the room's roof.
     *
     * @param world The world.
     * @param block The block type.
     * @return How many.
     */
    private static int inRoof(SyntheticTerrain world, byte block) {
        int count = 0;
        for (int z = -WALL; z <= WALL; ++z) {
            for (int x = -WALL; x <= WALL; ++x) {
                if (world.block(x, ROOF, z) == block) {
                    ++count;
                }
            }
        }
        return count;
    }

    /** Off unless set; an unknown kind is refused. */
    @Test
    void testOff() {
        assertNull(GateRoom.kind(new GateOptions()));
        final GateOptions options = new GateOptions();
        options.putAll(Map.of(GateRoom.OPTION, "disco"));
        assertThrows(IllegalArgumentException.class, () -> GateRoom.kind(options));
    }

    /**
     * Stone walls all round, a plank floor and an empty inside with the camera's corner in it, the
     * roof open only at its hole.
     */
    @Test
    void testBounce() {
        final SyntheticTerrain world = laid(SyntheticTerrain.Recipe.HUTS, "bounce");
        assertEquals(ROOF, world.maxY());
        for (int z = -WALL; z <= WALL; ++z) {
            for (int x = -WALL; x <= WALL; ++x) {
                final boolean edge = Math.abs(x) == WALL || Math.abs(z) == WALL;
                for (int y = 1; y < ROOF; ++y) {
                    assertEquals(
                            edge ? SyntheticTerrain.STONE : SyntheticTerrain.AIR,
                            world.block(x, y, z),
                            x + ", " + y + ", " + z);
                }
                if (!edge) {
                    assertEquals(SyntheticTerrain.PLANKS, world.block(x, 0, z));
                }
            }
        }
        assertEquals(9, inRoof(world, SyntheticTerrain.AIR));
        assertEquals(0, inRoof(world, SyntheticTerrain.LAMP));
        // The presets' camera corner
        assertEquals(SyntheticTerrain.AIR, world.block(-5, 3, 5));
    }

    /** Closed all round, with a lamp in the ceiling and one on the floor. */
    @Test
    void testLamps() {
        final SyntheticTerrain world = laid(SyntheticTerrain.Recipe.HUTS, "lamps");
        assertEquals(0, inRoof(world, SyntheticTerrain.AIR));
        assertEquals(1, inRoof(world, SyntheticTerrain.LAMP));
        int onFloor = 0;
        for (int z = -WALL; z <= WALL; ++z) {
            for (int x = -WALL; x <= WALL; ++x) {
                if (world.block(x, 1, z) == SyntheticTerrain.LAMP) {
                    ++onFloor;
                }
            }
        }
        assertEquals(1, onFloor);
    }

    /** Only the huts recipe has a room laid; another keeps its own blocks. */
    @Test
    void testOtherRecipe() {
        final SyntheticTerrain glass = laid(SyntheticTerrain.Recipe.GLASS, "bounce");
        final SyntheticTerrain plain =
                new SyntheticTerrain(SyntheticTerrain.Recipe.GLASS, 7, SOURCES);
        for (int z = -WALL; z <= WALL; ++z) {
            for (int x = -WALL; x <= WALL; ++x) {
                for (int y = 0; y <= ROOF; ++y) {
                    assertEquals(plain.block(x, y, z), glass.block(x, y, z));
                }
            }
        }
    }
}
