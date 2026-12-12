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
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests for beds: two cells long, the foot where it is placed and the head ahead of it, each half
 * knowing where the other is so that losing one loses both.
 */
class TestBedPlacing {

    /** A solid block. */
    private static final String STONE = "test:stone";

    /** The bed. */
    private static final String BED = "test:bed";

    /** A bed missing its head form. */
    private static final String BROKEN = "test:broken";

    /** Where the foot goes. */
    private static final Placing.Target ORIGIN = new Placing.Target(0, 0, 0);

    /** Aimed at the top of the block below the origin. */
    private static final Aim.Hit TOP = new Aim.Hit(0, -1, 0, Aim.UP, Fixed.ONE);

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
     * Load stone, a bed, and a bed missing a form.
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
        final String states =
                "states:{facing:[T;\"north\", \"east\", \"south\", \"west\"], part:[T;\"foot\","
                        + " \"head\"]}, orient:\"bed\", place:\"bed\", ";
        final String foot = "foot:{collision:[N;{from:[I;0, 0, 0], to:[I;16, 9, 16]}]}";
        final String head = "head:{collision:[N;{from:[I;0, 0, 0], to:[I;16, 9, 16]}]}";
        block(folder, "bed", "{" + states + "forms:{" + foot + ", " + head + "}}");
        block(folder, "broken", "{" + states + "forms:{" + foot + "}}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        return registries;
    }

    /**
     * Each part is its own form, turned by facing, and its other half is ahead of the foot and
     * behind the head.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testHalves(@TempDir Path base) throws IOException {
        final Registries registries = load(base);
        final StateTable states = StateTable.of(registries.getBlockRegistry());
        final int foot = states.id(states.block(BED, "facing=east,part=foot"));
        final int head = states.id(states.block(BED, "facing=east,part=head"));
        assertEquals(OrientKind.FOOT, states.form(foot));
        assertEquals(OrientKind.HEAD, states.form(head));
        assertEquals(Aim.EAST, states.otherHalf(foot));
        assertEquals(Aim.WEST, states.otherHalf(head));
        assertEquals(
                Aim.NORTH,
                states.otherHalf(states.id(states.block(BED, "facing=north,part=foot"))));
        assertFalse(registries.getBlockRegistry().containsKey(BROKEN));
    }

    /**
     * Placing puts the foot where it was placed, facing the way the player looks, and the head
     * ahead, but only where the head has room; each half is whole only beside the other.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testPlaced(@TempDir Path base) throws IOException {
        final Registries registries = load(base);
        final Placing rules = Placing.of(registries);
        final StateTable states = StateTable.of(registries.getBlockRegistry());
        final Block stone = new Block(STONE, null);
        final Map<List<Integer>, Block> world = new HashMap<>();
        final Placing.BlockAt blocks =
                (x, y, z) -> y < 0 ? stone : world.getOrDefault(List.of(x, y, z), World.AIR);

        // Looking east, a quarter turn clockwise from north
        final Block foot = rules.placed(BED, TOP, ORIGIN, Angle.QUARTER, blocks);
        assertNotNull(foot);
        assertEquals("facing=east,part=foot", states.text(states.id(foot)));
        final List<Placing.Change> also = rules.alsoPlaced(foot, ORIGIN);
        assertEquals(1, also.size());
        final Placing.Change head = also.getFirst();
        assertEquals(List.of(1, 0, 0), List.of(head.x(), head.y(), head.z()));
        assertEquals("facing=east,part=head", states.text(states.id(head.block())));

        // Whole only with both halves down
        world.put(List.of(0, 0, 0), foot);
        assertFalse(states.whole(states.id(foot), 0, 0, 0, blocks));
        world.put(List.of(1, 0, 0), head.block());
        assertTrue(states.whole(states.id(foot), 0, 0, 0, blocks));
        assertTrue(states.whole(states.id(head.block()), 1, 0, 0, blocks));
        assertTrue(rules.alsoPlaced(head.block(), new Placing.Target(1, 0, 0)).isEmpty());

        // No room for the head
        world.clear();
        world.put(List.of(1, 0, 0), stone);
        assertNull(rules.placed(BED, TOP, ORIGIN, Angle.QUARTER, blocks));
    }
}
