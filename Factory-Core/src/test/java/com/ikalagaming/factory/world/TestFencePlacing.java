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
import com.ikalagaming.factory.sim.Orientation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests for fences: the form and turn their four joined sides pick, and how placing and changes
 * beside them join them to fences and walls.
 */
class TestFencePlacing {

    /** A solid block. */
    private static final String STONE = "test:stone";

    /** A block with no collision, which a fence doesn't join. */
    private static final String POST = "test:post";

    /** The fence. */
    private static final String FENCE = "test:fence";

    /** The gate. */
    private static final String GATE = "test:gate";

    /** A fence missing a form. */
    private static final String BROKEN = "test:broken";

    /** The end form's collision, its arm to the north. */
    private static final BlockShape END = BlockShape.of(6, 0, 6, 10, 16, 10, 7, 0, 0, 9, 16, 6);

    /** Where the fence goes. */
    private static final Placing.Target ORIGIN = new Placing.Target(0, 0, 0);

    /** Aimed at the top of the block below the origin. */
    private static final Aim.Hit TOP = new Aim.Hit(0, -1, 0, Aim.UP, Fixed.ONE);

    /** The four sides' state keys and values for a fence joined to the north. */
    private static final String NORTH_ONLY = "east=false,north=true,south=false,west=false";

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
     * A fence definition with some of the forms.
     *
     * @param forms The form names to give it.
     * @return Its text.
     */
    private static String fence(List<String> forms) {
        final StringBuilder text =
                new StringBuilder(
                        "{states:{north:[T;\"false\", \"true\"], east:[T;\"false\", \"true\"],"
                                + " south:[T;\"false\", \"true\"], west:[T;\"false\", \"true\"]},"
                                + " orient:\"fence\", place:\"fence\", forms:{");
        for (int i = 0; i < forms.size(); ++i) {
            text.append(i == 0 ? "" : ", ")
                    .append(forms.get(i))
                    .append(":{collision:[N;{from:[I;6, 0, 6], to:[I;10, 16, 10]}");
            if (!OrientKind.POST.equals(forms.get(i))) {
                text.append(", {from:[I;7, 0, 0], to:[I;9, 16, 6]}");
            }
            text.append("]}");
        }
        return text.append("}}").toString();
    }

    /**
     * Load stone, a post, a fence, a gate, and a fence missing its cross form.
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
        block(
                folder,
                "fence",
                fence(
                        List.of(
                                OrientKind.POST,
                                OrientKind.END,
                                OrientKind.STRAIGHT,
                                OrientKind.CORNER,
                                OrientKind.TEE,
                                OrientKind.CROSS)));
        block(
                folder,
                "broken",
                fence(
                        List.of(
                                OrientKind.POST,
                                OrientKind.END,
                                OrientKind.STRAIGHT,
                                OrientKind.CORNER,
                                OrientKind.TEE)));
        block(
                folder,
                "gate",
                "{states:{facing:[T;\"north\", \"east\", \"south\", \"west\"],"
                        + " open:[T;\"false\", \"true\"]}, orient:\"gate\","
                        + " place:\"facing_player\", forms:{"
                        + " closed:{collision:[N;{from:[I;0, 0, 6], to:[I;16, 16, 10]}]},"
                        + " opened:{collision:\"none\"}}}");
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        return registries;
    }

    /**
     * The sides a fence is joined on pick its form, and turn the form's arms from the north onto
     * those sides.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testForms(@TempDir Path base) throws IOException {
        final Registries registries = load(base);
        final StateTable states = StateTable.of(registries.getBlockRegistry());
        // Each value of north, east, south and west in turn, as a mask in that order
        final Map<Integer, String> expected = new HashMap<>();
        expected.put(0b0000, OrientKind.POST);
        expected.put(0b0101, OrientKind.STRAIGHT);
        expected.put(0b1010, OrientKind.STRAIGHT);
        expected.put(0b1111, OrientKind.CROSS);
        for (int sides = 0; sides < 16; ++sides) {
            final StringBuilder values = new StringBuilder();
            for (int side = 0; side < 4; ++side) {
                values.append(side == 0 ? "" : ",")
                        .append(OrientKind.SIDES.get(side))
                        .append('=')
                        .append((sides & 1 << side) != 0);
            }
            final int id = states.id(states.block(FENCE, values.toString()));
            final String form =
                    expected.getOrDefault(
                            sides,
                            switch (Integer.bitCount(sides)) {
                                case 1 -> OrientKind.END;
                                case 2 -> OrientKind.CORNER;
                                default -> OrientKind.TEE;
                            });
            assertEquals(form, states.form(id), "form of " + values);
            // The form's arms, turned, land on exactly the joined sides
            final StateList list =
                    registries.getBlockRegistry().find(FENCE).orElseThrow().states().list();
            assertEquals(sides, OrientKind.fenceSides(list, states.state(id)));
            final int turned = turnedArms(form, states.orientation(id));
            assertEquals(sides, turned, "arms of " + values);
        }
        final int east =
                states.id(states.block(FENCE, "east=true,north=false,south=false,west=false"));
        assertEquals(END.turned(states.orientation(east)), states.shape(east));
        assertEquals(END, states.shape(states.id(states.block(FENCE, NORTH_ONLY))));

        // A fence must have every form
        assertFalse(registries.getBlockRegistry().containsKey(BROKEN));
    }

    /**
     * Where a form's arms point once turned.
     *
     * @param form The form.
     * @param orientation Its turn.
     * @return A mask of {@code 1 << side} by index in {@link OrientKind#SIDES}.
     */
    private static int turnedArms(String form, Orientation orientation) {
        final int written =
                switch (form) {
                    case OrientKind.POST -> 0b0000;
                    case OrientKind.END -> 0b0001;
                    case OrientKind.STRAIGHT -> 0b0101;
                    case OrientKind.CORNER -> 0b0011;
                    case OrientKind.TEE -> 0b0111;
                    default -> 0b1111;
                };
        int out = 0;
        for (int side = 0; side < 4; ++side) {
            if ((written & 1 << side) != 0) {
                final int face = orientation.face(OrientKind.faceOf(OrientKind.SIDES.get(side)));
                out |= 1 << OrientKind.SIDES.indexOf(OrientKind.facingOf(face));
            }
        }
        return out;
    }

    /**
     * A placed fence joins fences and solid sides beside it, not blocks without solid sides, and a
     * fence beside it joins back once the change reaches it.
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
        final Block post = new Block(POST, null);
        final Block lone = states.block(FENCE, "east=false,north=false,south=false,west=false");

        // A wall to the north, a post to the west, a lone fence to the east
        final Map<List<Integer>, Block> world = new HashMap<>();
        world.put(List.of(0, 0, -1), stone);
        world.put(List.of(-1, 0, 0), post);
        world.put(List.of(1, 0, 0), lone);
        final Placing.BlockAt blocks =
                (x, y, z) -> y < 0 ? stone : world.getOrDefault(List.of(x, y, z), World.AIR);
        final Block placed = rules.placed(FENCE, TOP, ORIGIN, 0, blocks);
        assertNotNull(placed);
        final int id = states.id(placed);
        assertEquals("true", states.value(id, "north"));
        assertEquals("true", states.value(id, "east"));
        assertEquals("false", states.value(id, "south"));
        assertEquals("false", states.value(id, "west"));
        assertEquals(OrientKind.CORNER, states.form(id));

        // The lone fence joins back toward the new one
        world.put(List.of(0, 0, 0), placed);
        final Block reshaped = rules.reshaped(1, 0, 0, blocks);
        assertNotNull(reshaped);
        assertEquals("true", states.value(states.id(reshaped), "west"));
        assertEquals(OrientKind.END, states.form(states.id(reshaped)));
        // Nothing else changes, and blocks that aren't fences or stairs never do
        world.put(List.of(1, 0, 0), reshaped);
        assertNull(rules.reshaped(1, 0, 0, blocks));
        assertNull(rules.reshaped(0, 0, -1, blocks));

        // Taking the wall away leaves the new fence joined only to the east
        world.remove(List.of(0, 0, -1));
        final Block unjoined = rules.reshaped(0, 0, 0, blocks);
        assertNotNull(unjoined);
        assertEquals("false", states.value(states.id(unjoined), "north"));
        assertEquals(OrientKind.END, states.form(states.id(unjoined)));

        // Sides whose blocks aren't known keep what they had
        final Placing.BlockAt unknown = (x, y, z) -> x == 0 && y == 0 && z == 0 ? placed : null;
        assertNull(rules.reshaped(0, 0, 0, unknown));
        assertTrue(rules.placeable(FENCE));
    }

    /**
     * A gate opens and closes alone, picking its form, and fences join its ends but not its front.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testGate(@TempDir Path base) throws IOException {
        final Registries registries = load(base);
        final Placing rules = Placing.of(registries);
        final StateTable states = StateTable.of(registries.getBlockRegistry());
        final Doors doors = rules.getDoors();
        final Map<List<Integer>, Block> world = new HashMap<>();
        final Placing.BlockAt blocks =
                (x, y, z) -> world.getOrDefault(List.of(x, y, z), World.AIR);

        final Block closed = states.block(GATE, "facing=north,open=false");
        world.put(List.of(0, 0, 0), closed);
        // One over it and one beside it stay as they are
        world.put(List.of(0, 1, 0), closed);
        world.put(List.of(1, 0, 0), closed);
        assertTrue(doors.isDoor(closed));
        assertFalse(doors.isOpen(closed));
        assertNull(doors.upperOf(closed), "A gate is one cell");
        assertEquals(OrientKind.GATE_CLOSED, states.form(states.id(closed)));
        final List<Placing.Change> changes = doors.toggled(0, 0, 0, blocks);
        assertEquals(1, changes.size());
        final Block open = changes.getFirst().block();
        assertTrue(doors.isOpen(open));
        assertEquals("north", states.value(states.id(open), OrientKind.KEY_FACING));
        assertEquals(OrientKind.GATE_OPENED, states.form(states.id(open)));
        assertTrue(doors.opened(0, 0, 0, false, blocks).isEmpty(), "Already closed");

        // The gate lies east to west: a fence to its west joins it, one to its south doesn't
        world.remove(List.of(1, 0, 0));
        final Block lone = states.block(FENCE, "east=false,north=false,south=false,west=false");
        world.put(List.of(-1, 0, 0), lone);
        world.put(List.of(0, 0, 1), lone);
        final Block joined = rules.reshaped(-1, 0, 0, blocks);
        assertNotNull(joined);
        assertEquals("true", states.value(states.id(joined), "east"));
        assertNull(rules.reshaped(0, 0, 1, blocks));
    }
}
