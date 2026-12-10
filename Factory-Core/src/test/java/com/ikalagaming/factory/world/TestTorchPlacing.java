package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.registry.DefinitionLoader;
import com.ikalagaming.factory.registry.Registries;
import com.ikalagaming.factory.registry.TagFile;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Tests for blocks placed on a floor or a wall, like a torch: forms with their own outline and
 * support, and the place kind that picks between them.
 */
class TestTorchPlacing {

    /** A solid block. */
    private static final String STONE = "test:stone";

    /** A block with no collision, whose sides hold nothing. */
    private static final String POST = "test:post";

    /** The torch. */
    private static final String TORCH = "test:torch";

    /** A torch block missing the attach state its place kind sets. */
    private static final String BROKEN = "test:broken";

    /** The floor form's outline. */
    private static final BlockShape FLOOR_OUTLINE = BlockShape.of(7, 0, 7, 9, 11, 9);

    /** The wall form's outline, facing north. */
    private static final BlockShape WALL_OUTLINE = BlockShape.of(6, 1, 0, 10, 12, 7);

    /** Where the torch goes. */
    private static final Placing.Target ORIGIN = new Placing.Target(0, 0, 0);

    /** Stone. */
    private static final Block STONE_BLOCK = new Block(STONE, null);

    /**
     * Write a definition file.
     *
     * @param folder The data folder.
     * @param name The block's file name, without its extension.
     * @param text What it holds.
     * @throws IOException If it can't be written.
     */
    private static void block(Path folder, String name, String text) throws IOException {
        final Path file = folder.resolve(DefinitionLoader.BLOCKS_FOLDER).resolve(name + ".kvt");
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /**
     * Load stone, a post, a torch, and a torch whose states don't suit its place kind.
     *
     * @param base A temporary folder.
     * @return The definitions.
     * @throws IOException If the files can't be written.
     */
    private static Registries load(Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(TagFile.FILE_NAME), "solid:\n");
        block(folder, "stone", "{}");
        block(folder, "post", "{collision:\"none\"}");
        final String forms =
                " forms:{floor:{collision:\"none\", outline:[N;{from:[I;7, 0, 7], to:[I;9, 11,"
                        + " 9]}], support:\"down\"}, wall:{collision:\"none\","
                        + " outline:[N;{from:[I;6, 1, 0], to:[I;10, 12, 7]}],"
                        + " support:\"front\"}}}";
        block(
                folder,
                "torch",
                "{collision:\"none\", states:{attach:[T;\"floor\", \"wall\"], facing:[T;\"north\","
                        + " \"east\", \"south\", \"west\"]}, orient:\"facing\","
                        + " place:\"floor_or_wall\","
                        + forms);
        block(
                folder,
                "broken",
                "{collision:\"none\", states:{facing:[T;\"north\", \"east\", \"south\","
                        + " \"west\"]}, orient:\"facing\", place:\"floor_or_wall\"}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        return registries;
    }

    /**
     * Each form has its own outline and support, turned with the block.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testForms(@TempDir Path base) throws IOException {
        final Registries registries = load(base);
        final StateTable states = StateTable.of(registries.getBlockRegistry());
        final int floor = states.id(states.block(TORCH, "attach=floor,facing=east"));
        final int wall = states.id(states.block(TORCH, "attach=wall,facing=north"));
        final int east = states.id(states.block(TORCH, "attach=wall,facing=east"));
        assertEquals(OrientKind.FLOOR, states.form(floor));
        assertEquals(OrientKind.WALL, states.form(wall));
        assertEquals(1 << Aim.DOWN, states.supportFaces(floor));
        assertEquals(1 << Aim.NORTH, states.supportFaces(wall));
        assertEquals(1 << Aim.EAST, states.supportFaces(east));
        assertEquals(WALL_OUTLINE, states.outline(wall));
        assertEquals(WALL_OUTLINE.turned(states.orientation(east)), states.outline(east));
        // Turning the floor form's square stick about its middle leaves it as it was
        assertEquals(FLOOR_OUTLINE, states.outline(floor));
        assertEquals(BlockShape.EMPTY, states.shape(floor));

        // Placing it on a floor or wall would set a state it lacks
        assertFalse(registries.getBlockRegistry().containsKey(BROKEN));
    }

    /**
     * On top of a block it stands; against the side of a block it hangs facing into it; against a
     * side that can't hold it, it stands on the block below if there is one; and under a ceiling
     * with nothing below, it can't be placed.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testPlaced(@TempDir Path base) throws IOException {
        final Registries registries = load(base);
        final Placing rules = Placing.of(registries);
        final StateTable states = StateTable.of(registries.getBlockRegistry());

        final Placing.BlockAt ground = (x, y, z) -> y < 0 ? STONE_BLOCK : World.AIR;
        final Aim.Hit top = new Aim.Hit(0, -1, 0, Aim.UP, Fixed.ONE);
        final Block standing = rules.placed(TORCH, top, ORIGIN, 0, ground);
        assertNotNull(standing);
        assertEquals(OrientKind.FLOOR, states.form(states.id(standing)));

        // A wall to the north, nothing below
        final Placing.BlockAt north = (x, y, z) -> z < 0 ? STONE_BLOCK : World.AIR;
        final Aim.Hit side = new Aim.Hit(0, 0, -1, Aim.SOUTH, Fixed.ONE / 2);
        final Block hanging = rules.placed(TORCH, side, ORIGIN, 0, north);
        assertNotNull(hanging);
        final int id = states.id(hanging);
        assertEquals(OrientKind.WALL, states.form(id));
        assertEquals("north", states.value(id, OrientKind.KEY_FACING));

        // The side of a post holds nothing: on the ground it stands, in the air it isn't placed
        final Block post = new Block(POST, null);
        final Placing.BlockAt posted =
                (x, y, z) -> z < 0 && y == 0 ? post : y < 0 ? STONE_BLOCK : World.AIR;
        final Block beside = rules.placed(TORCH, side, ORIGIN, 0, posted);
        assertNotNull(beside);
        assertEquals(OrientKind.FLOOR, states.form(states.id(beside)));
        final Placing.BlockAt floating = (x, y, z) -> z < 0 && y == 0 ? post : World.AIR;
        assertNull(rules.placed(TORCH, side, ORIGIN, 0, floating));

        // Under a ceiling with nothing below
        final Placing.BlockAt ceiling = (x, y, z) -> y > 0 ? STONE_BLOCK : World.AIR;
        final Aim.Hit under = new Aim.Hit(0, 1, 0, Aim.DOWN, Fixed.ONE);
        assertNull(rules.placed(TORCH, under, ORIGIN, 0, ceiling));
        assertTrue(rules.placeable(TORCH));
    }
}
