package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.world.BlockDefinition;
import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.gen.WorldgenFixtures;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Tests for loading definitions from content folders.
 *
 * @author Ches Burks
 */
class TestDefinitionLoader {

    /**
     * Write a definition file.
     *
     * @param folder The content folder.
     * @param kind The kind's folder.
     * @param name The file's name, without its extension.
     * @param text Its contents.
     * @throws IOException If it can't be written.
     */
    private static void write(Path folder, String kind, String name, String text)
            throws IOException {
        final Path file = folder.resolve(kind).resolve(name + DefinitionLoader.EXTENSION);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /**
     * Blocks, their items and their tags load in order from a folder, one file each.
     *
     * @param base A temporary folder, holding the {@code Test} plugin's folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testLoadAll(@TempDir Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        // A child written before its parent's name sorts, so parents must still come first
        write(folder, DefinitionLoader.TAGS_FOLDER, "aaa_rock", "{parent:\"solid\"}");
        write(folder, DefinitionLoader.TAGS_FOLDER, "solid", "/* Solid things */\n{}");
        write(folder, DefinitionLoader.TAGS_FOLDER, "liquid", "{}");
        write(folder, DefinitionLoader.MATERIALS_FOLDER, "metal", "{tags:[T;\"solid\"]}");
        write(folder, DefinitionLoader.MATERIALS_FOLDER, "bronze", "{parent:\"metal\"}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "stone",
                "{tags:[T;\"solid\", \"aaa_rock\"]}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "water",
                "{tags:[T;\"liquid\"], item:false, collision:\"none\"}");
        write(folder, DefinitionLoader.BLOCKS_FOLDER, "odd", "{item:false, collision:\"wobbly\"}");
        write(folder, DefinitionLoader.ITEMS_FOLDER, "gear", "{material:\"bronze\"}");
        Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);

        assertTrue(registries.getTagRegistry().findTag("aaa_rock").isPresent());
        assertTrue(registries.getMaterialRegistry().findMaterial("bronze").isPresent());
        assertEquals(
                List.of("solid", "aaa_rock"),
                registries.getBlockRegistry().find("test:stone").orElseThrow().tags());
        assertEquals(
                BlockShape.FULL,
                registries.getBlockRegistry().find("test:stone").orElseThrow().shape());
        assertEquals(
                BlockShape.EMPTY,
                registries.getBlockRegistry().find("test:water").orElseThrow().shape());
        // A collision this doesn't know is full, so nothing unknown can be walked through
        assertEquals(
                BlockShape.FULL,
                registries.getBlockRegistry().find("test:odd").orElseThrow().shape());
        // Stone registers its item by default, water doesn't, and gear is an item of its own
        assertTrue(registries.getItemRegistry().containsKey("test:stone"));
        assertFalse(registries.getItemRegistry().containsKey("test:water"));
        assertEquals(
                "bronze", registries.getItemRegistry().find("test:gear").orElseThrow().material());
    }

    /**
     * A later plugin replaces an earlier one's block through its overrides, and its own blocks are
     * in its own namespace.
     *
     * @param base A temporary folder, holding the plugins' folders.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testOverrides(@TempDir Path base) throws IOException {
        final Path game = base.resolve("Game/data");
        final Path mod = base.resolve("Mod2/data");
        write(game, DefinitionLoader.BLOCKS_FOLDER, "stone", "{}");
        write(mod, DefinitionLoader.BLOCKS_FOLDER, "ore", "{}");
        write(
                mod,
                ContentFolders.OVERRIDES_FOLDER + "/game/" + DefinitionLoader.BLOCKS_FOLDER,
                "stone",
                "{item:false}");
        Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(game, mod), registries);

        assertEquals(
                Set.of("game:stone", "mod2:ore"),
                Set.copyOf(registries.getBlockRegistry().getNames()));
        assertFalse(registries.getItemRegistry().containsKey("game:stone"));
    }

    /**
     * Collision boxes and media load; boxes that aren't whole steps inside the cell leave the block
     * out, and a medium this doesn't know is air.
     *
     * @param base A temporary folder, holding the {@code Test} plugin's folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testShapesAndMedia(@TempDir Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "stairs",
                "{collision:[N;{from:[I;0,0,0], to:[I;16,8,16]},"
                        + " {from:[I;0,8,0], to:[I;16,16,8]}]}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "water",
                "{collision:\"none\", medium:\"fluid\"}");
        write(folder, DefinitionLoader.BLOCKS_FOLDER, "goo", "{medium:\"sticky\"}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "tuft",
                "{collision:\"none\", outline:[N;{from:[I;2,0,2], to:[I;14,13,14]}]}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "ladder",
                "{collision:[N;{from:[I;0,0,0], to:[I;16,16,2]}], climb:\"front\","
                        + " support:\"front\"}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "huge",
                "{collision:[N;{from:[I;0,0,0], to:[I;16,32,16]}]}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "bits",
                "{collision:[N;{from:[F;0.5,0,0], to:[I;16,8,16]}]}");
        Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        final BlockRegistry blocks = registries.getBlockRegistry();

        assertEquals(
                BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8),
                blocks.find("test:stairs").orElseThrow().shape());
        assertEquals(Medium.AIR, blocks.find("test:stairs").orElseThrow().medium());
        assertEquals(BlockShape.EMPTY, blocks.find("test:water").orElseThrow().shape());
        assertEquals(Medium.FLUID, blocks.find("test:water").orElseThrow().medium());
        assertNull(blocks.find("test:water").orElseThrow().outline());
        assertEquals(0, blocks.find("test:water").orElseThrow().climb());
        assertEquals(1 << Aim.NORTH, blocks.find("test:ladder").orElseThrow().climb());
        assertEquals(1 << Aim.NORTH, blocks.find("test:ladder").orElseThrow().support());
        assertEquals(0, blocks.find("test:water").orElseThrow().support());
        assertEquals(BlockShape.EMPTY, blocks.find("test:tuft").orElseThrow().shape());
        assertEquals(
                BlockShape.of(2, 0, 2, 14, 13, 14),
                blocks.find("test:tuft").orElseThrow().outline());
        assertEquals(Medium.AIR, blocks.find("test:goo").orElseThrow().medium());
        assertFalse(blocks.containsKey("test:huge"));
        assertFalse(blocks.containsKey("test:bits"));
    }

    /**
     * Movement profiles load with defaults for what they leave out, and a bad size is skipped.
     *
     * @param base A temporary folder, holding the {@code Test} plugin's folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testMovement(@TempDir Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        write(
                folder,
                DefinitionLoader.MOVEMENT_FOLDER,
                "spider",
                "{size:\"small\", jump_height:2.5, gap:4, climbing:\"any\", climb_speed:1.5}");
        write(folder, DefinitionLoader.MOVEMENT_FOLDER, "walker", "{size:\"medium\"}");
        write(folder, DefinitionLoader.MOVEMENT_FOLDER, "blob", "{size:\"enormous\"}");
        write(
                folder,
                DefinitionLoader.MOVEMENT_FOLDER,
                "villager",
                "{size:\"medium\", doors:true, harmful:\"refuse\", harmful_cost:200}");
        write(folder, DefinitionLoader.MOVEMENT_FOLDER, "salamander", "{harmful:\"swim\"}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        final MovementRegistry movement = registries.getMovementRegistry();

        final MovementProfile spider = movement.find("test:spider").orElseThrow();
        assertEquals(SizeClass.SMALL, spider.size());
        assertEquals(2.5, spider.jumpHeight());
        assertEquals(4, spider.gap());
        assertTrue(spider.walkSpeed() > 0);
        assertEquals(MovementProfile.Climbing.ANY, spider.climbing());
        assertEquals(1.5, spider.climbSpeed());
        final MovementProfile walker = movement.find("test:walker").orElseThrow();
        assertEquals(MovementProfile.Climbing.NONE, walker.climbing());
        assertFalse(walker.opensDoors());
        assertEquals(MovementProfile.Harmful.AVOID, walker.harmful());
        assertEquals(MovementProfile.HARMFUL_COST, walker.harmfulCost());
        final MovementProfile villager = movement.find("test:villager").orElseThrow();
        assertTrue(villager.opensDoors());
        assertEquals(MovementProfile.Harmful.REFUSE, villager.harmful());
        assertEquals(200, villager.harmfulCost());
        assertFalse(movement.containsKey("test:blob"));
        assertFalse(movement.containsKey("test:salamander"));
    }

    /**
     * Creature kinds load with the profile they name and a body that fits its size; a kind naming
     * no profile, or too big for its profile's size, is left out, and one without a color gets one
     * from its name.
     *
     * @param base A temporary folder, holding the {@code Test} plugin's folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testCreatures(@TempDir Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        write(folder, DefinitionLoader.MOVEMENT_FOLDER, "critter", "{size:\"small\"}");
        write(folder, DefinitionLoader.MOVEMENT_FOLDER, "person", "{size:\"medium\"}");
        write(
                folder,
                DefinitionLoader.CREATURES_FOLDER,
                "rat",
                "{movement:\"test:critter\", width:0.4, height:0.3, eye_height:0.2,"
                        + " color:\"#806040\"}");
        write(folder, DefinitionLoader.CREATURES_FOLDER, "villager", "{movement:\"test:person\"}");
        write(
                folder,
                DefinitionLoader.CREATURES_FOLDER,
                "ogre",
                "{movement:\"test:critter\", width:0.9, height:1.8, eye_height:1.6}");
        write(folder, DefinitionLoader.CREATURES_FOLDER, "ghost", "{movement:\"test:nobody\"}");
        write(folder, DefinitionLoader.CREATURES_FOLDER, "drifter", "{}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        final CreatureRegistry creatures = registries.getCreatureRegistry();

        final CreatureKind rat = creatures.find("test:rat").orElseThrow();
        assertEquals("test:critter", rat.movement().name());
        assertEquals(Meters.body(0.4, 0.3, 0.2), rat.body());
        assertEquals(0x806040, rat.color());
        final CreatureKind villager = creatures.find("test:villager").orElseThrow();
        assertEquals(Body.PLAYER, villager.body(), "a person's body by default");
        assertEquals(CreatureKind.colorFor("test:villager"), villager.color());
        assertFalse(creatures.containsKey("test:ogre"), "too big for a small profile");
        assertFalse(creatures.containsKey("test:ghost"), "no such profile");
        assertFalse(creatures.containsKey("test:drifter"), "no profile at all");
    }

    /**
     * Break rules load with defaults for what they leave out; a file without one gets the default
     * and a negative tier leaves the block out.
     *
     * @param base A temporary folder, holding the {@code Test} plugin's folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testBreakRules(@TempDir Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "dirt",
                "{break:{action:\"dig\", hardness:0.15}}");
        write(folder, DefinitionLoader.BLOCKS_FOLDER, "steel", "{break:{tier:1, hardness:5}}");
        write(folder, DefinitionLoader.BLOCKS_FOLDER, "plain", "{}");
        write(folder, DefinitionLoader.BLOCKS_FOLDER, "odd", "{break:{tier:-1}}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        final BlockRegistry blocks = registries.getBlockRegistry();

        assertEquals(
                new BreakRule(BreakRule.DIG, 0, 150),
                blocks.find("test:dirt").orElseThrow().breaking());
        assertEquals(
                new BreakRule(BreakRule.BREAK, 1, 5000),
                blocks.find("test:steel").orElseThrow().breaking());
        assertEquals(BreakRule.DEFAULT, blocks.find("test:plain").orElseThrow().breaking());
        assertFalse(blocks.containsKey("test:odd"));
    }

    /**
     * States, orient kinds, forms and place kinds load; a block whose kind lacks what it needs, or
     * names a kind there isn't, is left out.
     *
     * @param base A temporary folder, holding the {@code Test} plugin's folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testStates(@TempDir Path base) throws IOException {
        final Path folder = base.resolve("Test/data");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "stairs",
                "{states:{facing:[T;\"north\",\"east\",\"south\",\"west\"],"
                        + " half:[T;\"bottom\",\"top\"],"
                        + " shape:[T;\"straight\",\"inner_left\",\"inner_right\","
                        + "\"outer_left\",\"outer_right\"]},"
                        + " orient:\"stairs\", place:\"stairs\","
                        + " forms:{straight:{collision:[N;{from:[I;0,0,0], to:[I;16,8,16]},"
                        + " {from:[I;0,8,0], to:[I;16,16,8]}]},"
                        + " inner:{collision:[N;{from:[I;0,0,0], to:[I;16,8,16]},"
                        + " {from:[I;0,8,0], to:[I;16,16,8]}, {from:[I;0,8,8], to:[I;8,16,16]}]},"
                        + " outer:{collision:[N;{from:[I;0,0,0], to:[I;16,8,16]},"
                        + " {from:[I;0,8,0], to:[I;8,16,8]}]}}}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "log",
                "{states:{axis:[T;\"y\",\"x\",\"z\"]}, orient:\"axis\", place:\"axis_face\"}");
        write(
                folder,
                DefinitionLoader.BLOCKS_FOLDER,
                "broken_stairs",
                "{states:{facing:[T;\"north\"]}, orient:\"stairs\"}");
        write(folder, DefinitionLoader.BLOCKS_FOLDER, "odd", "{orient:\"sideways\"}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        final BlockRegistry blocks = registries.getBlockRegistry();

        final BlockDefinition stairs = blocks.find("test:stairs").orElseThrow();
        assertEquals(OrientKind.STAIRS, stairs.states().orient());
        assertEquals(PlaceKind.STAIRS, stairs.states().place());
        assertEquals(40, stairs.states().list().count());
        assertEquals("north", stairs.states().list().value(0, OrientKind.KEY_FACING));
        assertEquals(
                Set.of(OrientKind.STRAIGHT, OrientKind.INNER, OrientKind.OUTER),
                stairs.states().forms().keySet());
        // The default state's form is the block's shape
        assertEquals(stairs.states().forms().get(OrientKind.STRAIGHT), stairs.shape());
        final BlockDefinition log = blocks.find("test:log").orElseThrow();
        assertEquals(OrientKind.AXIS, log.states().orient());
        assertEquals(PlaceKind.AXIS_FACE, log.states().place());
        assertEquals(BlockShape.FULL, log.shape());
        assertFalse(blocks.containsKey("test:broken_stairs"));
        assertFalse(blocks.containsKey("test:odd"));
    }

    /** The world generation fixture's blocks come from its own definitions. */
    @Test
    void testBlockIds() {
        assertEquals(
                WorldgenFixtures.BLOCKS,
                DefinitionLoader.blockIds(List.of(WorldgenFixtures.folder())));
    }

    /**
     * A folder with no blocks defines none, without errors.
     *
     * @param base A temporary folder.
     */
    @Test
    void testNoDefinitions(@TempDir Path base) {
        assertEquals(Set.of(), DefinitionLoader.blockIds(List.of(base.resolve("Empty/data"))));
    }
}
