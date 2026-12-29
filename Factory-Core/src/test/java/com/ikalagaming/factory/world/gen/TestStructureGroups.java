package com.ikalagaming.factory.world.gen;

import static com.ikalagaming.factory.world.gen.StructureFixtures.apart;
import static com.ikalagaming.factory.world.gen.StructureFixtures.hasCode;
import static com.ikalagaming.factory.world.gen.StructureFixtures.insideAny;
import static com.ikalagaming.factory.world.gen.StructureFixtures.overlap;
import static com.ikalagaming.factory.world.gen.StructureFixtures.placed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.StructureFixtures.Blocks;
import com.ikalagaming.factory.world.gen.data.Diagnostic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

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

    /** Each house faces the middle, stands near its height and keeps its gap from the others. */
    @Test
    void testPiecesFaceTheMiddle() {
        final Structures structures = StructureFixtures.generator("hamlets").getStructures();
        final List<Structures.Placement> hamlets = placed(structures, 0, CELLS);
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
                        StructurePlanner.facing(
                                midX - (house.x() + house.sizeX() / 2),
                                midZ - (house.z() + house.sizeZ() / 2)),
                        house.turns(),
                        "A house turned away from the middle");
                final long ground = house.y() + house.structure().ground();
                assertTrue(Math.abs(ground - anchor) <= MAX_STEP, "A house is too far up or down");
                for (int j = 0; j < i; ++j) {
                    assertTrue(
                            apart(house.bounds(), pieces.get(j).bounds(), GAP),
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
        final WorldGenerator generator = StructureFixtures.generator("hamlets");
        final Structures structures = generator.getStructures();
        final Blocks blocks = new Blocks(generator);
        int paths = 0;
        for (Structures.Placement hamlet : placed(structures, 0, CELLS)) {
            final Footprint bounds = hamlet.bounds();
            for (long y = bounds.minY(); y <= bounds.maxY(); ++y) {
                for (long z = bounds.minZ(); z <= bounds.maxZ(); ++z) {
                    for (long x = bounds.minX(); x <= bounds.maxX(); ++x) {
                        if (!PATH.equals(blocks.nameAt(x, y, z))) {
                            continue;
                        }
                        ++paths;
                        assertEquals(World.AIR, blocks.at(x, y + 1, z));
                        assertFalse(insideAny(hamlet, x, z), "A path runs into a piece");
                    }
                }
            }
            // Next to each door's yard, a path starts
            for (int i = 1; i < hamlet.pieces().size(); ++i) {
                assertTrue(
                        blocks.beside(hamlet.pieces().get(i), MAX_STEP, Set.of(PATH)),
                        "No path leaves a house");
            }
        }
        assertTrue(paths > 0);
    }

    /** A later set's structure gives way to an earlier set's, wherever they would meet. */
    @Test
    void testEarlierSetsKeepTheirPlaces() {
        final Structures structures =
                StructureFixtures.generator("hamlets", "structures").getStructures();
        assertEquals("ham:hamlets", structures.sets().get(0).id());
        final List<Structures.Placement> hamlets = placed(structures, 0, CELLS);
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
                    assertFalse(
                            overlap(hut.footprint(), hamlet.footprint()),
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
     * Compile a group.
     *
     * @param group The group's {@code group} field.
     * @return The errors.
     */
    private static List<Diagnostic> compileGroup(String group) {
        return StructureFixtures.compileStructure("group", group);
    }
}
