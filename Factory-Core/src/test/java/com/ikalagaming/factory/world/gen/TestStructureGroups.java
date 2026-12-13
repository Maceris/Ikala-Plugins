package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.data.Diagnostic;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests for groups of structures: hamlets of houses around a middle, joined by paths. */
class TestStructureGroups {

    /** What the fixture's paths are made of. */
    private static final String PATH = "test:path";

    /** How many cells each way from the origin to look at. */
    private static final int CELLS = 2;

    /** The test hamlet's fewest houses. */
    private static final int MIN_HOUSES = 3;

    /** How far the test hamlet's houses keep apart. */
    private static final int GAP = 2;

    /** How far the test hamlet's houses may stand above or below its middle. */
    private static final int MAX_STEP = 6;

    /**
     * The groups placed in the cells around the origin.
     *
     * @param structures The layer.
     * @param set The group set's index.
     * @return The placements that hold a group.
     */
    private static List<Structures.Placement> groups(Structures structures, int set) {
        final List<Structures.Placement> out = new ArrayList<>();
        for (int cz = -CELLS; cz <= CELLS; ++cz) {
            for (int cx = -CELLS; cx <= CELLS; ++cx) {
                final Structures.Placement placement = structures.placement(set, cx, cz);
                if (placement.structure() != null) {
                    out.add(placement);
                }
            }
        }
        return out;
    }

    /** Each house faces the middle, stands near its height and keeps its gap from the others. */
    @Test
    void testPiecesFaceTheMiddle() {
        final Structures structures = TestStructures.generator("hamlets").getStructures();
        final List<Structures.Placement> hamlets = groups(structures, 0);
        assertFalse(hamlets.isEmpty(), "Some hamlet should fit the fixture's plains");
        for (Structures.Placement hamlet : hamlets) {
            final List<Structures.Instance> pieces = hamlet.pieces();
            assertTrue(pieces.size() >= 1 + MIN_HOUSES, "Too few houses: " + pieces.size());
            final Structures.Instance middle = pieces.getFirst();
            assertEquals("ham:post", middle.structure().id());
            final long midX = middle.x() + middle.sizeX() / 2;
            final long midZ = middle.z() + middle.sizeZ() / 2;
            final long anchor = middle.y() + middle.structure().ground();
            for (int i = 1; i < pieces.size(); ++i) {
                final Structures.Instance house = pieces.get(i);
                assertEquals(
                        Structures.facing(
                                midX - (house.x() + house.sizeX() / 2),
                                midZ - (house.z() + house.sizeZ() / 2)),
                        house.turns(),
                        "A house turned away from the middle");
                final long ground = house.y() + house.structure().ground();
                assertTrue(Math.abs(ground - anchor) <= MAX_STEP, "A house is too far up or down");
                for (int j = 0; j < i; ++j) {
                    final Structures.Footprint a = house.bounds();
                    final Structures.Footprint b = pieces.get(j).bounds();
                    assertTrue(
                            a.minX() - GAP > b.maxX()
                                    || a.maxX() + GAP < b.minX()
                                    || a.minZ() - GAP > b.maxZ()
                                    || a.maxZ() + GAP < b.minZ(),
                            "Two pieces are too close");
                }
                // Inside the group's bounds, so every chunk it reaches stamps it
                assertTrue(hamlet.bounds().minX() <= house.bounds().minX());
                assertTrue(hamlet.bounds().maxX() >= house.bounds().maxX());
                assertTrue(hamlet.bounds().minY() <= house.bounds().minY());
                assertTrue(hamlet.bounds().maxY() >= house.bounds().maxY());
            }
        }
    }

    /** Paths lie on top of the ground, outside every piece, and every house's door has one. */
    @Test
    void testPathsJoinTheDoors() {
        final WorldGenerator generator = TestStructures.generator("hamlets");
        final Structures structures = generator.getStructures();
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        int paths = 0;
        for (Structures.Placement hamlet : groups(structures, 0)) {
            final Structures.Footprint bounds = hamlet.bounds();
            for (long y = bounds.minY(); y <= bounds.maxY(); ++y) {
                for (long z = bounds.minZ(); z <= bounds.maxZ(); ++z) {
                    for (long x = bounds.minX(); x <= bounds.maxX(); ++x) {
                        if (!PATH.equals(blockAt(generator, chunks, x, y, z).getName())) {
                            continue;
                        }
                        ++paths;
                        assertEquals(World.AIR, blockAt(generator, chunks, x, y + 1, z));
                        for (Structures.Instance piece : hamlet.pieces()) {
                            final Structures.Footprint in = piece.bounds();
                            assertFalse(
                                    x >= in.minX()
                                            && x <= in.maxX()
                                            && z >= in.minZ()
                                            && z <= in.maxZ(),
                                    "A path runs into a piece");
                        }
                    }
                }
            }
            // Next to each door's yard, a path starts
            for (int i = 1; i < hamlet.pieces().size(); ++i) {
                assertTrue(
                        pathNear(generator, chunks, hamlet.pieces().get(i)),
                        "No path leaves a house");
            }
        }
        assertTrue(paths > 0);
    }

    /**
     * Whether a path block is in the ring of columns just outside a piece.
     *
     * @param generator The generator.
     * @param chunks Chunks already made.
     * @param piece The piece.
     * @return True if one is.
     */
    private static boolean pathNear(
            WorldGenerator generator, Map<ChunkPos, Chunk> chunks, Structures.Instance piece) {
        final Structures.Footprint in = piece.bounds();
        for (long z = in.minZ() - 1; z <= in.maxZ() + 1; ++z) {
            for (long x = in.minX() - 1; x <= in.maxX() + 1; ++x) {
                final boolean inside =
                        x >= in.minX() && x <= in.maxX() && z >= in.minZ() && z <= in.maxZ();
                if (inside) {
                    continue;
                }
                for (long y = in.minY() - MAX_STEP; y <= in.maxY() + MAX_STEP; ++y) {
                    if (PATH.equals(blockAt(generator, chunks, x, y, z).getName())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** A later set's structure gives way to an earlier set's, wherever they would meet. */
    @Test
    void testEarlierSetsKeepTheirPlaces() {
        final Structures structures =
                TestStructures.generator("hamlets", "structures").getStructures();
        assertEquals("ham:hamlets", structures.sets().get(0).id());
        final List<Structures.Placement> hamlets = groups(structures, 0);
        int gaveWay = 0;
        for (int cz = -3 * CELLS; cz <= 3 * CELLS; ++cz) {
            for (int cx = -3 * CELLS; cx <= 3 * CELLS; ++cx) {
                final Structures.Placement hut = structures.placement(1, cx, cz);
                if (hut.structure() == null) {
                    if (hut.reason().startsWith("too near ham:hamlet")) {
                        ++gaveWay;
                    }
                    continue;
                }
                for (Structures.Placement hamlet : hamlets) {
                    final Structures.Footprint a = hut.footprint();
                    final Structures.Footprint b = hamlet.footprint();
                    assertFalse(
                            a.minX() <= b.maxX()
                                    && a.maxX() >= b.minX()
                                    && a.minY() <= b.maxY()
                                    && a.maxY() >= b.minY()
                                    && a.minZ() <= b.maxZ()
                                    && a.maxZ() >= b.minZ(),
                            "A hut stands in a hamlet");
                }
            }
        }
        assertTrue(gaveWay > 0, "No hut gave way, so this tests nothing");
    }

    /** Groups need pieces, ranges lowest first, and can't hold groups. */
    @Test
    void testBadGroups() {
        assertTrue(compileGroup("{center:\"test:p\", pieces:[N;{id:\"test:p\"}]}").isEmpty());
        assertTrue(
                hasCode(
                        compileGroup(
                                "{center:\"test:p\", pieces:[N;{id:\"test:p\"}],"
                                        + " count:[I;5,2]}"),
                        "WORLDGEN_BAD_RANGE"));
        assertTrue(
                hasCode(
                        compileGroup("{center:\"test:p\", count:[I;1,2]}"),
                        "WORLDGEN_BAD_STRUCTURE"));
        assertTrue(
                hasCode(
                        compileGroup("{center:\"test:p\", pieces:[N;{id:\"test:g\"}]}"),
                        "WORLDGEN_BAD_STRUCTURE"));
        assertTrue(
                hasCode(
                        compileGroup(
                                "{pieces:[N;{id:\"test:p\"}], path:\"test:path\","
                                        + " path_width:9}"),
                        "WORLDGEN_BAD_STRUCTURE"));
    }

    /**
     * Compile a group whose piece {@code test:p} is a one-block template, beside another group
     * {@code test:g} that a group may not hold.
     *
     * @param group The group's {@code group} field.
     * @return The errors.
     */
    private static List<Diagnostic> compileGroup(String group) {
        final WorldgenCompiler compiler =
                new WorldgenFixtures.Text()
                        .add(
                                Kind.TEMPLATE,
                                "test:t",
                                "{palette:[N;{key:\"#\", block:\"test:stone\"}],"
                                        + " layers:[N;{rows:[T;\"#\"]}]}")
                        .add(Kind.STRUCTURE, "test:p", "{type:\"template\", template:\"test:t\"}")
                        .add(
                                Kind.STRUCTURE,
                                "test:g",
                                "{type:\"group\", group:{pieces:[N;{id:\"test:p\"}]}}")
                        .add(Kind.STRUCTURE, "test:x", "{type:\"group\", group:" + group + "}")
                        .compileAll();
        return compiler.getDiagnostics().stream()
                .filter(d -> d.severity() == Diagnostic.Severity.ERROR)
                .toList();
    }

    /**
     * Whether any diagnostic has a code.
     *
     * @param diagnostics The diagnostics.
     * @param code The code.
     * @return True if one has it.
     */
    private static boolean hasCode(List<Diagnostic> diagnostics, String code) {
        return diagnostics.stream().anyMatch(d -> code.equals(d.code()));
    }

    /**
     * The block at a position, generating its chunk once.
     *
     * @param generator The generator.
     * @param chunks Chunks already made.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private static Block blockAt(
            WorldGenerator generator, Map<ChunkPos, Chunk> chunks, long x, long y, long z) {
        final int mask = World.CHUNK_SIZE - 1;
        return chunks.computeIfAbsent(ChunkPos.containing(x, y, z), generator::generate)
                .getBlock((int) x & mask, (int) y & mask, (int) z & mask);
    }
}
