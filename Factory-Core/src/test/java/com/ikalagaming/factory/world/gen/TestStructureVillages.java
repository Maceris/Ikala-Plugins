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
        final List<Structures.Placement> out = new ArrayList<>();
        for (int cz = -CELLS; cz <= CELLS; ++cz) {
            for (int cx = -CELLS; cx <= CELLS; ++cx) {
                final Structures.Placement placement = structures.placement(0, cx, cz);
                if (placement.structure() != null) {
                    out.add(placement);
                }
            }
        }
        return out;
    }

    /**
     * Each house faces the lane its path goes to, keeps its gap from every other piece and off
     * every lane, and is inside the village's bounds.
     */
    @Test
    void testHousesLineTheLanes() {
        final Structures structures = TestStructures.generator("villages").getStructures();
        final List<Structures.Placement> villages = villages(structures);
        assertFalse(
                villages.isEmpty(),
                () -> "Some village should fit the fixture's plains: " + reasons(structures));
        for (Structures.Placement village : villages) {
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
                final Structures.Footprint a = pieces.get(i).bounds();
                for (int j = 0; j < i; ++j) {
                    final Structures.Footprint b = pieces.get(j).bounds();
                    assertTrue(
                            a.minX() - GAP > b.maxX()
                                    || a.maxX() + GAP < b.minX()
                                    || a.minZ() - GAP > b.maxZ()
                                    || a.maxZ() + GAP < b.minZ(),
                            "Two pieces are too close");
                }
                if (i > 0) {
                    for (Structures.Lane lane : village.lanes()) {
                        for (int p = 0; lane.from() < 0 && p < lane.xs().length; ++p) {
                            assertFalse(
                                    lane.xs()[p] >= a.minX()
                                            && lane.xs()[p] <= a.maxX()
                                            && lane.zs()[p] >= a.minZ()
                                            && lane.zs()[p] <= a.maxZ(),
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

    /**
     * Why each cell around the origin holds no village, for a failure's message.
     *
     * @param structures The layer.
     * @return The reasons.
     */
    private static String reasons(Structures structures) {
        final List<String> out = new ArrayList<>();
        for (int cz = -CELLS; cz <= CELLS; ++cz) {
            for (int cx = -CELLS; cx <= CELLS; ++cx) {
                out.add(cx + " " + cz + ": " + structures.placement(0, cx, cz).reason());
            }
        }
        return String.join(", ", out);
    }

    /** Lanes lie on top of the ground along their points, and houses' doors have paths. */
    @Test
    void testLanesLieOnTheGround() {
        final WorldGenerator generator = TestStructures.generator("villages");
        final Structures structures = generator.getStructures();
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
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
                    if (laneAt(generator, chunks, lane.xs()[p], lane.ys()[p], lane.zs()[p])) {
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
                    assertTrue(pathNear(generator, chunks, piece), "No path leaves a house");
                    ++doors;
                }
            }
        }
    }

    /**
     * Whether a lane block lies on the ground at a lane's point, with open air above it. A door's
     * path may end on it instead.
     *
     * @param generator The generator.
     * @param chunks Chunks already made.
     * @param x The point's x.
     * @param y The ground's height there, as the lane was walked.
     * @param z The point's z.
     * @return True if so.
     */
    private static boolean laneAt(
            WorldGenerator generator, Map<ChunkPos, Chunk> chunks, long x, long y, long z) {
        for (long at = y - SLACK - 1; at <= y + SLACK; ++at) {
            final String name = blockAt(generator, chunks, x, at, z).getName();
            if (LANE.equals(name) || PATH.equals(name)) {
                return World.AIR.equals(blockAt(generator, chunks, x, at + 1, z));
            }
        }
        return false;
    }

    /**
     * Whether a column is inside any of a village's pieces.
     *
     * @param village The village.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if inside one.
     */
    private static boolean insideAny(Structures.Placement village, long x, long z) {
        for (Structures.Instance piece : village.pieces()) {
            final Structures.Footprint in = piece.bounds();
            if (x >= in.minX() && x <= in.maxX() && z >= in.minZ() && z <= in.maxZ()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a path or lane block is in the ring of columns just outside a piece.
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
                for (long y = in.minY() - SLACK; y <= in.maxY() + SLACK; ++y) {
                    final String name = blockAt(generator, chunks, x, y, z).getName();
                    if (PATH.equals(name) || LANE.equals(name)) {
                        return true;
                    }
                }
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
        final Structures structures = TestStructures.generator("villages").getStructures();
        for (Structures.Placement village : villages(structures)) {
            final Structures.Instance middle = village.pieces().getFirst();
            final long y = middle.y() + middle.structure().ground();
            assertTrue(structures.covers(middle.x(), y, middle.z(), 0), "Trees grow on the green");
            int free = 0;
            final Structures.Footprint bounds = village.bounds();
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
                TestStructures.generator("villages", "hamlets").getStructures();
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
     * Compile a village whose piece {@code test:p} is a one-block template, beside a group {@code
     * test:g} that a village may not hold.
     *
     * @param village The village's {@code village} field.
     * @return The errors.
     */
    private static List<Diagnostic> compileVillage(String village) {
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
                        .add(
                                Kind.STRUCTURE,
                                "test:x",
                                "{type:\"village\", village:" + village + "}")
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
     * Whether one box holds another across.
     *
     * @param outer The outer box.
     * @param inner The inner box.
     * @return True if it does, y included.
     */
    private static boolean contains(Structures.Footprint outer, Structures.Footprint inner) {
        return outer.minX() <= inner.minX()
                && outer.maxX() >= inner.maxX()
                && outer.minY() <= inner.minY()
                && outer.maxY() >= inner.maxY()
                && outer.minZ() <= inner.minZ()
                && outer.maxZ() >= inner.maxZ();
    }

    /**
     * Whether two boxes overlap.
     *
     * @param a One box.
     * @param b The other.
     * @return True if they do.
     */
    private static boolean overlap(Structures.Footprint a, Structures.Footprint b) {
        return a.minX() <= b.maxX()
                && a.maxX() >= b.minX()
                && a.minY() <= b.maxY()
                && a.maxY() >= b.minY()
                && a.minZ() <= b.maxZ()
                && a.maxZ() >= b.minZ();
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
