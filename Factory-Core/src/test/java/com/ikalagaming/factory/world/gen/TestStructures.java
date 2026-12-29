package com.ikalagaming.factory.world.gen;

import static com.ikalagaming.factory.world.gen.StructureFixtures.hasCode;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.data.Diagnostic;
import com.ikalagaming.factory.world.gen.data.Kind;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** Tests for structures: templates, placing them over cells, and stamping them into chunks. */
class TestStructures {

    /** The hut's walls. */
    private static final Block WALL = new Block("test:basalt", null);

    /** The hut's foundation. */
    private static final Block STONE = new Block("test:stone", null);

    /** How many cells each way from the origin to look at. */
    private static final int CELLS = 3;

    /**
     * The structures placed in the cells around the origin.
     *
     * @param structures The layer.
     * @return The instances.
     */
    private static List<Structures.Instance> instances(Structures structures) {
        return StructureFixtures.placed(structures, 0, CELLS).stream()
                .map(Structures.Placement::instance)
                .toList();
    }

    /** Turning a template moves its cells around and turns the blocks that face a way. */
    @Test
    void testTurned() {
        final Block facing = new Block("test:moss", StateList.node(Map.of("facing", "north")));
        final Block fence =
                new Block(
                        "test:fence",
                        StateList.node(
                                Map.of(
                                        "north", "true", "east", "false", "south", "false", "west",
                                        "false")));
        final Block log = new Block("test:log", StateList.node(Map.of("axis", "x")));
        // 3 wide, 1 tall, 2 deep: the north row holds the facing block, then a fence
        final Block[] cells = {facing, fence, null, log, null, WALL};
        final Template template = new Template("test:t", 3, 1, 2, 0, cells);
        assertSame(template, template.turned(0));

        final Template once = template.turned(1);
        assertEquals(2, once.sizeX());
        assertEquals(3, once.sizeZ());
        // The north-west corner goes to the north-east
        assertEquals("east", StateList.valuesIn(once.at(1, 0, 0).getData()).get("facing"));
        // The fence's north arm points east now
        final Map<String, String> arms = StateList.valuesIn(once.at(1, 0, 1).getData());
        assertEquals("true", arms.get("east"));
        assertEquals("false", arms.get("north"));
        // The south-west log turns to the north-west, along z
        assertEquals("z", StateList.valuesIn(once.at(0, 0, 0).getData()).get("axis"));
        assertEquals(WALL, once.at(0, 0, 2));

        final Template whole = template.turned(1).turned(1).turned(1).turned(1);
        assertArrayEquals(template.cells(), whole.cells());
        assertEquals(
                template.turned(2).turned(1).cells().length, template.turned(3).cells().length);
        assertArrayEquals(template.turned(2).turned(1).cells(), template.turned(3).cells());
    }

    /** Templates must have even layers and every character in the palette. */
    @Test
    void testBadTemplates() {
        final String good =
                "{palette:[N;{key:\"#\", block:\"test:stone\"}],"
                        + " layers:[N;{rows:[T;\"##\",\"##\"]}]}";
        assertTrue(compileTemplate(good).isEmpty());
        final List<Diagnostic> ragged =
                compileTemplate(
                        "{palette:[N;{key:\"#\", block:\"test:stone\"}],"
                                + " layers:[N;{rows:[T;\"##\",\"##\"]},{rows:[T;\"#\"]}]}");
        assertTrue(hasCode(ragged, "WORLDGEN_TEMPLATE_ROWS"));
        final List<Diagnostic> unknown =
                compileTemplate(
                        "{palette:[N;{key:\"#\", block:\"test:stone\"}],"
                                + " layers:[N;{rows:[T;\"#x\"]}]}");
        assertTrue(hasCode(unknown, "WORLDGEN_TEMPLATE_KEY"));
        final List<Diagnostic> states =
                compileTemplate(
                        "{palette:[N;{key:\"#\", block:\"test:stone[facing]\"}],"
                                + " layers:[N;{rows:[T;\"#\"]}]}");
        assertTrue(hasCode(states, "WORLDGEN_BAD_BLOCK_STATES"));
    }

    /**
     * Compile one template written as text.
     *
     * @param text The file.
     * @return The errors.
     */
    private static List<Diagnostic> compileTemplate(String text) {
        return StructureFixtures.errors(
                new WorldgenFixtures.Text().add(Kind.TEMPLATE, "test:t", text).compileAll());
    }

    /** Huts land in their cells, fit the ground, and every chunk they reach stamps its share. */
    @Test
    void testPlaced() {
        final WorldGenerator generator = StructureFixtures.generator("structures");
        final StructureFixtures.Blocks blocks = new StructureFixtures.Blocks(generator);
        final Structures structures = generator.getStructures();
        assertNotNull(structures);
        final List<Structures.Instance> huts = instances(structures);
        for (Structures.Instance hut : huts) {
            final Template template = structures.fitter().shape(hut);
            // Inside its cell, clear of the next cell's separation
            final long cellX = Math.floorDiv(hut.x(), 48);
            assertTrue(hut.x() + template.sizeX() <= cellX * 48 + 48 - 8);
            // Walls and roof where the template says
            for (int ty = 1; ty < template.sizeY(); ++ty) {
                for (int tz = 0; tz < template.sizeZ(); ++tz) {
                    for (int tx = 0; tx < template.sizeX(); ++tx) {
                        final Block want = template.at(tx, ty, tz);
                        if (want != null) {
                            assertEquals(want, blocks.at(hut.x() + tx, hut.y() + ty, hut.z() + tz));
                        }
                    }
                }
            }
            // Foundation fills down to the ground under every column
            for (int tz = 0; tz < template.sizeZ(); ++tz) {
                for (int tx = 0; tx < template.sizeX(); ++tx) {
                    final long ground = hut.grounds()[tz * template.sizeX() + tx];
                    for (long y = ground; y < hut.y(); ++y) {
                        assertEquals(STONE, blocks.at(hut.x() + tx, y, hut.z() + tz));
                    }
                }
            }
        }
    }

    /** A hut's blocks are the same whichever chunk is generated first. */
    @Test
    void testOrderFree() {
        final Structures.Instance hut =
                instances(StructureFixtures.generator("structures").getStructures()).getFirst();
        final ChunkPos first = ChunkPos.containing(hut.x(), hut.y() + 1, hut.z());
        final ChunkPos last =
                ChunkPos.containing(
                        hut.x() + hut.sizeX() - 1,
                        hut.y() + hut.sizeY() - 1,
                        hut.z() + hut.sizeZ() - 1);
        final WorldGenerator forward = StructureFixtures.generator("structures");
        final Chunk a1 = forward.generate(first);
        final Chunk a2 = forward.generate(last);
        final WorldGenerator backward = StructureFixtures.generator("structures");
        final Chunk b2 = backward.generate(last);
        final Chunk b1 = backward.generate(first);
        assertChunksEqual(a1, b1);
        assertChunksEqual(a2, b2);
    }

    /**
     * Check two chunks hold the same blocks.
     *
     * @param a One chunk.
     * @param b The other.
     */
    private static void assertChunksEqual(Chunk a, Chunk b) {
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    assertEquals(a.getBlock(x, y, z), b.getBlock(x, y, z));
                }
            }
        }
    }

    /** Trees and tufts keep out of a hut's footprint. */
    @Test
    void testFootprintsKeptClear() {
        final WorldGenerator generator =
                StructureFixtures.generator("structures", "trees", "features");
        final StructureFixtures.Blocks blocks = new StructureFixtures.Blocks(generator);
        final List<Structures.Instance> huts = instances(generator.getStructures());
        final Block log = new Block("test:log", null);
        final Block leaves = new Block("test:leaves", null);
        int checked = 0;
        for (Structures.Instance hut : huts) {
            final Footprint footprint = hut.footprint();
            for (long y = footprint.minY(); y <= footprint.maxY(); ++y) {
                for (long z = footprint.minZ(); z <= footprint.maxZ(); ++z) {
                    for (long x = footprint.minX(); x <= footprint.maxX(); ++x) {
                        final Block block = blocks.at(x, y, z);
                        assertFalse(
                                block.equals(log)
                                        || block.equals(leaves)
                                        || "test:tuft".equals(block.getName())
                                        || "test:flower".equals(block.getName()),
                                () -> block.getName() + " grew in a hut's footprint");
                        ++checked;
                    }
                }
            }
        }
        assertTrue(checked > 0);
    }

    /** A cell whose ground is too rough says why it holds nothing. */
    @Test
    void testRejectedSaysWhy() {
        final Structures structures = StructureFixtures.generator("structures").getStructures();
        int rejected = 0;
        for (int cz = -CELLS; cz <= CELLS; ++cz) {
            for (int cx = -CELLS; cx <= CELLS; ++cx) {
                final Structures.Placement placement = structures.placement(0, cx, cz);
                if (placement.instance() == null) {
                    assertNotNull(placement.reason());
                    ++rejected;
                } else {
                    assertNull(placement.reason());
                }
            }
        }
        // The fixture's hills, sea and desert turn some cells down
        assertTrue(rejected > 0);
    }
}
