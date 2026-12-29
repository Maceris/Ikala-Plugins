package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.ContentFolders;
import com.ikalagaming.content.ContentLoader;
import com.ikalagaming.content.TagFile;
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

import org.junit.jupiter.api.BeforeEach;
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

    /** Holds the plugins' folders. */
    @TempDir private Path base;

    /** The content folder of the {@code Test} plugin. */
    private Path folder;

    private final Registries registries = new Registries();

    @BeforeEach
    void setUp() {
        folder = base.resolve("Test/data");
    }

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
        final Path file = folder.resolve(kind).resolve(name + ContentLoader.EXTENSION);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /**
     * Write a block of the {@code Test} plugin.
     *
     * @param name The block's name, without its namespace.
     * @param text The file's contents.
     * @throws IOException If it can't be written.
     */
    private void block(String name, String text) throws IOException {
        write(folder, DefinitionLoader.BLOCKS_FOLDER, name, text);
    }

    /**
     * Write a movement profile of the {@code Test} plugin.
     *
     * @param name The profile's name, without its namespace.
     * @param text The file's contents.
     * @throws IOException If it can't be written.
     */
    private void movement(String name, String text) throws IOException {
        write(folder, DefinitionLoader.MOVEMENT_FOLDER, name, text);
    }

    /**
     * Write a creature kind of the {@code Test} plugin.
     *
     * @param name The kind's name, without its namespace.
     * @param text The file's contents.
     * @throws IOException If it can't be written.
     */
    private void creature(String name, String text) throws IOException {
        write(folder, DefinitionLoader.CREATURES_FOLDER, name, text);
    }

    /**
     * A block that was loaded.
     *
     * @param name Its full name.
     * @return Its definition.
     */
    private BlockDefinition loaded(String name) {
        return registries.getBlockRegistry().find(name).orElseThrow();
    }

    /**
     * Tags, then blocks and their items, load in order from a folder, a file for each block.
     *
     * @throws IOException If the files can't be written.
     */
    @Test
    void testLoadAll() throws IOException {
        Files.createDirectories(folder);
        Files.writeString(
                folder.resolve(TagFile.FILE_NAME), "solid: # Solid things\n  aaa_rock:\nliquid:\n");
        write(folder, ContentLoader.MATERIALS_FOLDER, "metal", "{tags:[T;\"solid\"]}");
        write(folder, ContentLoader.MATERIALS_FOLDER, "bronze", "{parent:\"metal\"}");
        block("stone", "{tags:[T;\"solid\", \"aaa_rock\"]}");
        block("water", "{tags:[T;\"liquid\"], item:false, collision:\"none\"}");
        block("odd", "{item:false, collision:\"wobbly\"}");
        write(folder, DefinitionLoader.ITEMS_FOLDER, "gear", "{material:\"bronze\"}");
        DefinitionLoader.loadAll(List.of(folder), registries);

        assertTrue(registries.getTagRegistry().findTag("aaa_rock").isPresent());
        assertTrue(registries.getMaterialRegistry().findMaterial("bronze").isPresent());
        assertEquals(List.of("solid", "aaa_rock"), loaded("test:stone").tags());
        assertEquals(BlockShape.FULL, loaded("test:stone").shape());
        assertEquals(BlockShape.EMPTY, loaded("test:water").shape());
        // A collision this doesn't know is full, so nothing unknown can be walked through
        assertEquals(BlockShape.FULL, loaded("test:odd").shape());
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
     * @throws IOException If the files can't be written.
     */
    @Test
    void testOverrides() throws IOException {
        final Path game = base.resolve("Game/data");
        final Path mod = base.resolve("Mod2/data");
        write(game, DefinitionLoader.BLOCKS_FOLDER, "stone", "{}");
        write(mod, DefinitionLoader.BLOCKS_FOLDER, "ore", "{}");
        write(
                mod,
                ContentFolders.OVERRIDES_FOLDER + "/game/" + DefinitionLoader.BLOCKS_FOLDER,
                "stone",
                "{item:false}");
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
     * @throws IOException If the files can't be written.
     */
    @Test
    void testShapesAndMedia() throws IOException {
        block(
                "stairs",
                "{collision:[N;{from:[I;0,0,0], to:[I;16,8,16]},"
                        + " {from:[I;0,8,0], to:[I;16,16,8]}]}");
        block("water", "{collision:\"none\", medium:\"fluid\"}");
        block("goo", "{medium:\"sticky\"}");
        block("tuft", "{collision:\"none\", outline:[N;{from:[I;2,0,2], to:[I;14,13,14]}]}");
        block(
                "ladder",
                "{collision:[N;{from:[I;0,0,0], to:[I;16,16,2]}], climb:\"front\","
                        + " support:\"front\"}");
        block("huge", "{collision:[N;{from:[I;0,0,0], to:[I;16,32,16]}]}");
        block("bits", "{collision:[N;{from:[F;0.5,0,0], to:[I;16,8,16]}]}");
        DefinitionLoader.loadAll(List.of(folder), registries);

        assertEquals(
                BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8),
                loaded("test:stairs").shape());
        assertEquals(Medium.AIR, loaded("test:stairs").medium());
        assertEquals(BlockShape.EMPTY, loaded("test:water").shape());
        assertEquals(Medium.FLUID, loaded("test:water").medium());
        assertNull(loaded("test:water").outline());
        assertEquals(0, loaded("test:water").climb());
        assertEquals(1 << Aim.NORTH, loaded("test:ladder").climb());
        assertEquals(1 << Aim.NORTH, loaded("test:ladder").support());
        assertEquals(0, loaded("test:water").support());
        assertEquals(BlockShape.EMPTY, loaded("test:tuft").shape());
        assertEquals(BlockShape.of(2, 0, 2, 14, 13, 14), loaded("test:tuft").outline());
        assertEquals(Medium.AIR, loaded("test:goo").medium());
        assertFalse(registries.getBlockRegistry().containsKey("test:huge"));
        assertFalse(registries.getBlockRegistry().containsKey("test:bits"));
    }

    /**
     * Movement profiles load with defaults for what they leave out, and a bad size is skipped.
     *
     * @throws IOException If the files can't be written.
     */
    @Test
    void testMovement() throws IOException {
        movement(
                "spider",
                "{size:\"small\", jump_height:2.5, gap:4, climbing:\"any\", climb_speed:1.5}");
        movement("walker", "{size:\"medium\"}");
        movement("blob", "{size:\"enormous\"}");
        movement("villager", "{size:\"medium\", doors:true, harmful:\"refuse\", harmful_cost:200}");
        movement("salamander", "{harmful:\"swim\"}");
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
     * @throws IOException If the files can't be written.
     */
    @Test
    void testCreatures() throws IOException {
        movement("critter", "{size:\"small\"}");
        movement("person", "{size:\"medium\"}");
        creature(
                "rat",
                "{movement:\"test:critter\", width:0.4, height:0.3, eye_height:0.2,"
                        + " color:\"#806040\"}");
        creature("villager", "{movement:\"test:person\"}");
        creature("ogre", "{movement:\"test:critter\", width:0.9, height:1.8, eye_height:1.6}");
        creature("ghost", "{movement:\"test:nobody\"}");
        creature("drifter", "{}");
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
     * @throws IOException If the files can't be written.
     */
    @Test
    void testBreakRules() throws IOException {
        block("dirt", "{break:{action:\"dig\", hardness:0.15}}");
        block("steel", "{break:{tier:1, hardness:5}}");
        block("plain", "{}");
        block("odd", "{break:{tier:-1}}");
        DefinitionLoader.loadAll(List.of(folder), registries);

        assertEquals(new BreakRule(BreakRule.DIG, 0, 150), loaded("test:dirt").breaking());
        assertEquals(new BreakRule(BreakRule.BREAK, 1, 5000), loaded("test:steel").breaking());
        assertEquals(BreakRule.DEFAULT, loaded("test:plain").breaking());
        assertFalse(registries.getBlockRegistry().containsKey("test:odd"));
    }

    /**
     * States, orient kinds, forms and place kinds load; a block whose kind lacks what it needs, or
     * names a kind there isn't, is left out.
     *
     * @throws IOException If the files can't be written.
     */
    @Test
    void testStates() throws IOException {
        block(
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
        block("log", "{states:{axis:[T;\"y\",\"x\",\"z\"]}, orient:\"axis\", place:\"axis_face\"}");
        block("broken_stairs", "{states:{facing:[T;\"north\"]}, orient:\"stairs\"}");
        block("odd", "{orient:\"sideways\"}");
        DefinitionLoader.loadAll(List.of(folder), registries);

        final BlockDefinition stairs = loaded("test:stairs");
        assertEquals(OrientKind.STAIRS, stairs.states().orient());
        assertEquals(PlaceKind.STAIRS, stairs.states().place());
        assertEquals(40, stairs.states().list().count());
        assertEquals("north", stairs.states().list().value(0, OrientKind.KEY_FACING));
        assertEquals(
                Set.of(OrientKind.STRAIGHT, OrientKind.INNER, OrientKind.OUTER),
                stairs.states().forms().keySet());
        // The default state's form is the block's shape
        assertEquals(stairs.states().forms().get(OrientKind.STRAIGHT), stairs.shape());
        final BlockDefinition log = loaded("test:log");
        assertEquals(OrientKind.AXIS, log.states().orient());
        assertEquals(PlaceKind.AXIS_FACE, log.states().place());
        assertEquals(BlockShape.FULL, log.shape());
        assertFalse(registries.getBlockRegistry().containsKey("test:broken_stairs"));
        assertFalse(registries.getBlockRegistry().containsKey("test:odd"));
    }

    /** The world generation fixture's blocks come from its own definitions. */
    @Test
    void testBlockIds() {
        assertEquals(
                WorldgenFixtures.BLOCKS,
                DefinitionLoader.blockIds(List.of(WorldgenFixtures.folder())));
    }

    /** A folder with no blocks defines none, without errors. */
    @Test
    void testNoDefinitions() {
        assertEquals(Set.of(), DefinitionLoader.blockIds(List.of(base.resolve("Empty/data"))));
    }
}
