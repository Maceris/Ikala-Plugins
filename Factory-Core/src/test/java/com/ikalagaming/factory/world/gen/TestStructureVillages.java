package com.ikalagaming.factory.world.gen;

import static com.ikalagaming.factory.world.gen.StructureFixtures.apart;
import static com.ikalagaming.factory.world.gen.StructureFixtures.hasCode;
import static com.ikalagaming.factory.world.gen.StructureFixtures.inside;
import static com.ikalagaming.factory.world.gen.StructureFixtures.insideAny;
import static com.ikalagaming.factory.world.gen.StructureFixtures.overlap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.StructureFixtures.Blocks;
import com.ikalagaming.factory.world.gen.data.Diagnostic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/** Tests for villages: houses along lanes walked out from a green. */
class TestStructureVillages {

    /** What the fixture's lanes are made of. */
    private static final String LANE = "test:lane";

    /** What the fixture's door paths are made of. */
    private static final String PATH = "test:path";

    /** The test village's house. */
    private static final String HOUSE = "vil:house";

    /** How many cells each way from the origin to look at. */
    private static final int CELLS = 1;

    /** The test village's fewest houses. */
    private static final int MIN_HOUSES = 6;

    /** How far the test village's pieces keep apart. */
    private static final int GAP = 2;

    /** How far the test village's lanes look above and below their points for the ground. */
    private static final int SLACK = 3;

    /**
     * The villages placed in the cells around the origin.
     *
     * @param structures The layer.
     * @return The placements that hold a village.
     */
    private static List<Structures.Placement> villages(Structures structures) {
        return StructureFixtures.placed(structures, 0, CELLS);
    }

    /**
     * Each house faces the lane its path goes to, keeps its gap from every other piece and off
     * every lane, and is inside the village's bounds.
     */
    @Test
    void testHousesLineTheLanes() {
        final Structures structures = StructureFixtures.generator("villages").getStructures();
        for (Structures.Placement village : villages(structures)) {
            final List<Structures.Instance> pieces = village.pieces();
            assertEquals("vil:post", pieces.getFirst().structure().id());
            final long houses =
                    pieces.stream().filter(p -> HOUSE.equals(p.structure().id())).count();
            assertTrue(houses >= MIN_HOUSES, "Too few houses: " + houses);
            assertTrue(
                    village.lanes().stream().filter(lane -> lane.from() < 0).count() >= 1,
                    "No lanes");
            for (Structures.Lane path : village.lanes()) {
                if (path.from() <= 0 || path.to() >= 0) {
                    continue;
                }
                // A house along a lane: its front, south as saved, toward its lane
                final Structures.Instance house = pieces.get(path.from());
                final long dx = path.xs()[0] - (house.x() + house.sizeX() / 2);
                final long dz = path.zs()[0] - (house.z() + house.sizeZ() / 2);
                final int[][] fronts = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};
                final int[] front = fronts[house.turns()];
                assertTrue(front[0] * dx + front[1] * dz > 0, "A house turned from its lane");
            }
            for (int i = 0; i < pieces.size(); ++i) {
                final Footprint a = pieces.get(i).bounds();
                for (int j = 0; j < i; ++j) {
                    assertTrue(apart(a, pieces.get(j).bounds(), GAP), "Two pieces are too close");
                }
                if (i > 0) {
                    for (Structures.Lane lane : village.lanes()) {
                        for (int p = 0; lane.from() < 0 && p < lane.xs().length; ++p) {
                            assertFalse(
                                    inside(a, lane.xs()[p], lane.zs()[p]),
                                    "A lane runs through a piece");
                        }
                    }
                }
                assertTrue(contains(village.bounds(), a), "A piece is outside the bounds");
            }
            for (Structures.Lane lane : village.lanes()) {
                assertTrue(contains(village.bounds(), lane.bounds()), "A lane is outside them");
            }
        }
    }

    /** Lanes lie on top of the ground along their points, and houses' doors have paths. */
    @Test
    void testLanesLieOnTheGround() {
        final WorldGenerator generator = StructureFixtures.generator("villages");
        final Structures structures = generator.getStructures();
        final Blocks blocks = new Blocks(generator);
        for (Structures.Placement village : villages(structures)) {
            int points = 0;
            int found = 0;
            for (Structures.Lane lane : village.lanes()) {
                if (lane.from() >= 0) {
                    continue;
                }
                for (int p = 0; p < lane.xs().length; ++p) {
                    if (insideAny(village, lane.xs()[p], lane.zs()[p])) {
                        continue;
                    }
                    ++points;
                    if (laneAt(blocks, lane.xs()[p], lane.ys()[p], lane.zs()[p])) {
                        ++found;
                    }
                }
            }
            assertTrue(points > 0);
            assertEquals(points, found, "A lane's point has no lane on its ground");

            int doors = 0;
            for (int i = 1; i < village.pieces().size() && doors < MIN_HOUSES; ++i) {
                final Structures.Instance piece = village.pieces().get(i);
                if (HOUSE.equals(piece.structure().id())) {
                    assertTrue(
                            blocks.beside(piece, SLACK, Set.of(PATH, LANE)),
                            "No path leaves a house");
                    ++doors;
                }
            }
        }
    }

    /**
     * Whether a lane block lies on the ground at a lane's point, with open air above it. A door's
     * path may end on it instead.
     *
     * @param blocks The world.
     * @param x The point's x.
     * @param y The ground's height there, as the lane was walked.
     * @param z The point's z.
     * @return True if so.
     */
    private static boolean laneAt(Blocks blocks, long x, long y, long z) {
        for (long at = y - SLACK - 1; at <= y + SLACK; ++at) {
            final String name = blocks.nameAt(x, at, z);
            if (LANE.equals(name) || PATH.equals(name)) {
                return World.AIR.equals(blocks.at(x, at + 1, z));
            }
        }
        return false;
    }

    /**
     * Later layers keep out of a village's pieces and lanes, not its whole box: somewhere inside
     * its bounds is free for trees.
     */
    @Test
    void testFootprintsAreItsParts() {
        final Structures structures = StructureFixtures.generator("villages").getStructures();
        for (Structures.Placement village : villages(structures)) {
            final Structures.Instance middle = village.pieces().getFirst();
            final long y = middle.y() + middle.structure().ground();
            assertTrue(structures.covers(middle.x(), y, middle.z(), 0), "Trees grow on the green");
            int free = 0;
            final Footprint bounds = village.bounds();
            for (long z = bounds.minZ(); z <= bounds.maxZ(); z += 8) {
                for (long x = bounds.minX(); x <= bounds.maxX(); x += 8) {
                    if (!structures.covers(x, y, z, 0)) {
                        ++free;
                    }
                }
            }
            assertTrue(free > 0, "The whole village's box is kept clear");
            // Every lane's points are kept clear
            for (Structures.Lane lane : village.lanes()) {
                for (int p = 0; lane.from() < 0 && p < lane.xs().length; ++p) {
                    assertTrue(
                            structures.covers(lane.xs()[p], lane.ys()[p], lane.zs()[p], 0),
                            "A tree could grow on a lane");
                }
            }
        }
    }

    /** A set with a lower priority is placed first: hamlets give way to villages. */
    @Test
    void testVillagesComeFirst() {
        final Structures structures =
                StructureFixtures.generator("villages", "hamlets").getStructures();
        assertEquals("vil:villages", structures.sets().get(0).id());
        assertEquals("ham:hamlets", structures.sets().get(1).id());
        final List<Structures.Placement> villages = villages(structures);
        int gaveWay = 0;
        for (int cz = -4; cz <= 4; ++cz) {
            for (int cx = -4; cx <= 4; ++cx) {
                final Structures.Placement hamlet = structures.placement(1, cx, cz);
                if (hamlet.structure() == null) {
                    if (hamlet.reason().startsWith("too near vil:village")) {
                        ++gaveWay;
                    }
                    continue;
                }
                for (Structures.Placement village : villages) {
                    assertFalse(
                            overlap(hamlet.footprint(), village.footprint()),
                            "A hamlet stands in a village");
                }
            }
        }
        assertTrue(gaveWay > 0, "No hamlet gave way, so this tests nothing");
    }

    /** Villages need houses, ranges lowest first, a green inside their lanes, and no groups. */
    @Test
    void testBadVillages() {
        final String lane = "lane:\"test:lane\"";
        assertTrue(
                compileVillage("{center:\"test:p\", houses:[N;{id:\"test:p\"}], " + lane + "}")
                        .isEmpty());
        assertFalse(compileVillage("{center:\"test:p\", " + lane + "}").isEmpty());
        assertTrue(
                hasCode(
                        compileVillage(
                                "{center:\"test:p\", houses:[N;{id:\"test:p\"}], count:[I;9,2], "
                                        + lane
                                        + "}"),
                        "WORLDGEN_BAD_RANGE"));
        assertTrue(
                hasCode(
                        compileVillage(
                                "{center:\"test:p\", houses:[N;{id:\"test:p\"}], green:500, "
                                        + lane
                                        + "}"),
                        "WORLDGEN_BAD_STRUCTURE"));
        assertTrue(
                hasCode(
                        compileVillage(
                                "{center:\"test:p\", houses:[N;{id:\"test:g\"}], " + lane + "}"),
                        "WORLDGEN_BAD_STRUCTURE"));
        assertTrue(
                hasCode(
                        compileVillage(
                                "{center:\"test:p\", houses:[N;{id:\"test:p\"}], outskirts_count:"
                                        + "[I;1,2], "
                                        + lane
                                        + "}"),
                        "WORLDGEN_BAD_STRUCTURE"));
    }

    /**
     * Compile a village.
     *
     * @param village The village's {@code village} field.
     * @return The errors.
     */
    private static List<Diagnostic> compileVillage(String village) {
        return StructureFixtures.compileStructure("village", village);
    }

    /**
     * Whether one box holds another across.
     *
     * @param outer The outer box.
     * @param inner The inner box.
     * @return True if it does, y included.
     */
    private static boolean contains(Footprint outer, Footprint inner) {
        return outer.minX() <= inner.minX()
                && outer.maxX() >= inner.maxX()
                && outer.minY() <= inner.minY()
                && outer.maxY() >= inner.maxY()
                && outer.minZ() <= inner.minZ()
                && outer.maxZ() >= inner.maxZ();
    }
}
