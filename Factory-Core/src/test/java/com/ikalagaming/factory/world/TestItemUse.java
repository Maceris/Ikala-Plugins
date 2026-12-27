package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.ContentLoader;
import com.ikalagaming.content.TagFile;
import com.ikalagaming.factory.registry.DefinitionLoader;
import com.ikalagaming.factory.registry.Registries;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Tests for items whose use places a block, like a flint and steel's fire. */
class TestItemUse {

    /** The stone block, which is also an item. */
    private static final String STONE = "test:stone";

    /** The fire block, which has no item. */
    private static final String FIRE = "test:fire";

    /** The item that sets fire. */
    private static final String STRIKER = "test:striker";

    /** An item that names a block that doesn't exist. */
    private static final String BROKEN = "test:broken";

    /** An item that does nothing. */
    private static final String GEAR = "test:gear";

    /**
     * Write a definition file.
     *
     * @param folder The data folder.
     * @param kind The kind's folder.
     * @param name The file name, without its extension.
     * @param text What it holds.
     * @throws IOException If it can't be written.
     */
    private static void write(Path folder, String kind, String name, String text)
            throws IOException {
        final Path file = folder.resolve(kind).resolve(name + ".kvt");
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /**
     * Load a stone block, a fire block with no item, and items that set fire or don't.
     *
     * @param base A temporary folder.
     * @return The definitions.
     * @throws IOException If the files can't be written.
     */
    private static Registries load(Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        Files.createDirectories(folder);
        Files.writeString(
                folder.resolve(TagFile.FILE_NAME), Placing.REPLACEABLE_TAG + ":\nsolid:\n");
        write(folder, ContentLoader.MATERIALS_FOLDER, "flint", "{tags:[T;\"solid\"]}");
        write(folder, DefinitionLoader.BLOCKS_FOLDER, "stone", "{}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "fire",
                "{tags:[T;\"replaceable\"], item:false, collision:\"none\","
                        + " outline:[N;{from:[I;0, 0, 0], to:[I;16, 16, 16]}],"
                        + " support:\"down\", break:{hardness:0}}");
        write(
                folder,
                DefinitionLoader.ITEMS_FOLDER,
                "striker",
                "{material:\"flint\", use:{place:\"test:fire\"}}");
        write(folder, DefinitionLoader.ITEMS_FOLDER, "broken", "{use:{place:\"test:nothing\"}}");
        write(folder, DefinitionLoader.ITEMS_FOLDER, "gear", "{}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        return registries;
    }

    /**
     * An item's use loads as the block it places; items without one place nothing.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testLoads(@TempDir Path base) throws IOException {
        final Registries registries = load(base);
        assertEquals(FIRE, registries.getItemRegistry().find(STRIKER).orElseThrow().places());
        assertNull(registries.getItemRegistry().find(GEAR).orElseThrow().places());
        assertNull(registries.getItemRegistry().find(STONE).orElseThrow().places());
        // Fire has no item, so it can't be placed or picked by its own name
        assertFalse(registries.getItemRegistry().containsKey(FIRE));
        assertEquals(
                BlockShape.EMPTY, registries.getBlockRegistry().find(FIRE).orElseThrow().shape());
    }

    /**
     * Using the item puts its block down without using it up; a block's own item is used up, and
     * items that place nothing, or a block that doesn't exist, put nothing down.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testBlockOf(@TempDir Path base) throws IOException {
        final Placing rules = Placing.of(load(base));
        assertEquals(FIRE, rules.blockOf(STRIKER));
        assertFalse(rules.usedUp(STRIKER));
        assertFalse(rules.placeable(STRIKER));
        assertEquals(STONE, rules.blockOf(STONE));
        assertTrue(rules.usedUp(STONE));
        assertNull(rules.blockOf(GEAR));
        assertNull(rules.blockOf(BROKEN));
        assertNull(rules.blockOf(FIRE));
        assertTrue(rules.replaceable(FIRE));
    }

    /**
     * Fire set on top of stone stays; set on a wall with air below, it has nothing to stand on and
     * isn't placed. A block placed into fire takes its place.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testSupport(@TempDir Path base) throws IOException {
        final Placing rules = Placing.of(load(base));
        final Block stone = new Block(STONE, null);
        final Placing.Target origin = new Placing.Target(0, 0, 0);

        final Placing.BlockAt floor = (x, y, z) -> y < 0 ? stone : World.AIR;
        final Aim.Hit top = new Aim.Hit(0, -1, 0, Aim.UP, Fixed.ONE);
        assertEquals(origin, rules.target(top, (x, y, z) -> floor.block(x, y, z).getName()));
        final Block fire = rules.placed(rules.blockOf(STRIKER), top, origin, 0, floor);
        assertNotNull(fire);
        assertEquals(FIRE, fire.getName());

        // A wall to the east, nothing below the cell beside it
        final Placing.BlockAt wall = (x, y, z) -> x > 0 ? stone : World.AIR;
        final Aim.Hit side = new Aim.Hit(1, 0, 0, Aim.WEST, Fixed.ONE);
        assertNull(rules.placed(rules.blockOf(STRIKER), side, origin, 0, wall));

        // Stone aimed at the fire goes into its cell
        final Placing.BlockNames burning =
                (x, y, z) -> y < 0 ? STONE : y == 0 && x == 0 && z == 0 ? FIRE : World.AIR_NAME;
        final Aim.Hit atFire = new Aim.Hit(0, 0, 0, Aim.UP, Fixed.ONE);
        assertEquals(origin, rules.target(atFire, burning));
    }
}
