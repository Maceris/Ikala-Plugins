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

/** Tests for towns: villages with a paved square, wide main streets and a core of other houses. */
class TestStructureTowns {

    /** What the fixture's main streets are made of. */
    private static final String LANE = "test:lane";

    /** What its side lanes are made of. */
    private static final String SIDE = "test:side";

    /** What its square's steps are made of. */
    private static final String STEPS = "test:steps";

    /** What its square is paved with. */
    private static final String SQUARE = "test:square";

    /** The house outside the core. */
    private static final String HOUSE = "tow:house";

    /** The house in the core. */
    private static final String STONE = "tow:stone";

    /** How far the fixture's core reaches. */
    private static final int CORE_RADIUS = 26;

    /** How far the fixture's square reaches. */
    private static final int GREEN = 10;

    /** How many cells each way from the origin to look at. */
    private static final int CELLS = 1;

    /**
     * The towns placed in the cells around the origin.
     *
     * @param structures The layer.
     * @return The placements that hold a town.
     */
    private static List<Structures.Placement> towns(Structures structures) {
        final List<Structures.Placement> out = new ArrayList<>();
        for (int cz = -CELLS; cz <= CELLS; ++cz) {
            for (int cx = -CELLS; cx <= CELLS; ++cx) {
                final Structures.Placement placement = structures.placement(0, cx, cz);
                if (placement.structure() != null) {
                    out.add(placement);
                }
            }
        }
        assertFalse(out.isEmpty(), "Some town should fit the fixture's plains");
        return out;
    }

    /**
     * A town's square is one round lane around its middle, laid first; its main streets are wide
     * and side lanes narrow, each of its own block.
     */
    @Test
    void testSquareAndStreets() {
        final Structures structures = TestStructures.generator("towns").getStructures();
        boolean sides = false;
        for (Structures.Placement town : towns(structures)) {
            final Structures.Lane square = town.lanes().getFirst();
            assertTrue(square.round(), "The square isn't the first lane");
            assertEquals(SQUARE, square.block().getName());
            assertEquals(2 * GREEN + 1, square.width());
            int mains = 0;
            for (Structures.Lane lane : town.lanes()) {
                if (lane.from() >= 0 || lane.round()) {
                    continue;
                }
                if (LANE.equals(lane.block().getName())) {
                    assertEquals(3, lane.width());
                    ++mains;
                } else {
                    assertEquals(SIDE, lane.block().getName());
                    assertEquals(1, lane.width());
                    sides = true;
                }
                assertFalse(lane.round(), "Only the square is round");
            }
            assertTrue(mains >= 1, "No main street");
        }
        assertTrue(sides, "No side lane anywhere, so this tests nothing");
    }

    /** Houses whose lane point is within the core's radius are the core's; the rest aren't. */
    @Test
    void testCoreHousesNearTheMiddle() {
        final Structures structures = TestStructures.generator("towns").getStructures();
        int core = 0;
        int outer = 0;
        for (Structures.Placement town : towns(structures)) {
            final Structures.Instance middle = town.pieces().getFirst();
            final long midX = middle.x() + middle.sizeX() / 2;
            final long midZ = middle.z() + middle.sizeZ() / 2;
            for (Structures.Lane path : town.lanes()) {
                if (path.from() <= 0 || path.to() >= 0) {
                    continue;
                }
                final String id = town.pieces().get(path.from()).structure().id();
                final double distance = Math.hypot(path.xs()[0] - midX, path.zs()[0] - midZ);
                if (distance < CORE_RADIUS) {
                    assertEquals(STONE, id, "A house in the core isn't a core house");
                    ++core;
                } else {
                    assertEquals(HOUSE, id, "A core house outside the core");
                    ++outer;
                }
            }
        }
        assertTrue(core > 0 && outer > 0, "Core " + core + ", outer " + outer);
    }

    /** The square is flat and paved between the pieces standing on it. */
    @Test
    void testSquareIsPaved() {
        final WorldGenerator generator = TestStructures.generator("towns");
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        for (Structures.Placement town : towns(generator.getStructures())) {
            final Structures.Lane square = town.lanes().getFirst();
            final long x0 = square.xs()[0];
            final long z0 = square.zs()[0];
            final long y0 = square.ys()[0];
            int columns = 0;
            int paved = 0;
            for (long dz = -GREEN + 1; dz < GREEN; dz += 2) {
                for (long dx = -GREEN + 1; dx < GREEN; dx += 2) {
                    if (insideAny(town, x0 + dx, z0 + dz)) {
                        continue;
                    }
                    ++columns;
                    if (pavedAt(generator, chunks, x0 + dx, y0, z0 + dz)) {
                        ++paved;
                    }
                }
            }
            assertTrue(columns > 0);
            // Ground too far above or below it, or under water, stays as it is
            assertTrue(paved * 2 > columns, "Only " + paved + " of " + columns + " paved");
        }
    }

    /** No house stands on the square, and core houses stand wall to wall in rows. */
    @Test
    void testRowsOffTheSquare() {
        final Structures structures = TestStructures.generator("towns").getStructures();
        int touching = 0;
        for (Structures.Placement town : towns(structures)) {
            final Structures.Lane square = town.lanes().getFirst();
            final List<Structures.Instance> pieces = town.pieces();
            for (int i = 1; i < pieces.size(); ++i) {
                final Structures.Footprint a = pieces.get(i).bounds();
                assertFalse(
                        a.minX() <= square.xs()[0] + GREEN
                                && a.maxX() >= square.xs()[0] - GREEN
                                && a.minZ() <= square.zs()[0] + GREEN
                                && a.maxZ() >= square.zs()[0] - GREEN,
                        "A house stands on the square");
                if (!STONE.equals(pieces.get(i).structure().id())) {
                    continue;
                }
                for (int j = 1; j < i; ++j) {
                    final Structures.Footprint b = pieces.get(j).bounds();
                    final boolean alongX =
                            (a.maxX() + 1 == b.minX() || b.maxX() + 1 == a.minX())
                                    && a.minZ() <= b.maxZ()
                                    && b.minZ() <= a.maxZ();
                    final boolean alongZ =
                            (a.maxZ() + 1 == b.minZ() || b.maxZ() + 1 == a.minZ())
                                    && a.minX() <= b.maxX()
                                    && b.minX() <= a.maxX();
                    if (alongX || alongZ) {
                        ++touching;
                    }
                }
            }
        }
        assertTrue(touching > 0, "No two core houses stand wall to wall");
    }

    /**
     * Where the ground beside the square is higher or lower, steps lead up or down to it, each
     * rising one block toward the square or away from it.
     */
    @Test
    void testStepsAroundTheSquare() {
        final WorldGenerator generator = TestStructures.generator("towns");
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        int steps = 0;
        for (Structures.Placement town : towns(generator.getStructures())) {
            final Structures.Lane square = town.lanes().getFirst();
            final long y0 = square.ys()[0];
            // Along the square's west edge, just outside it
            final long x = square.xs()[0] - GREEN - 1;
            for (long z = square.zs()[0] - GREEN; z <= square.zs()[0] + GREEN; ++z) {
                if (insideAny(town, x, z)) {
                    continue;
                }
                for (long y = y0 - 3; y <= y0 + 1; ++y) {
                    final Block block = blockAt(generator, chunks, x, y, z);
                    if (STEPS.equals(block.getName())) {
                        assertEquals(1, Math.abs(y - (y0 - 1)), "A first step isn't a block off");
                        ++steps;
                    }
                }
            }
        }
        assertTrue(steps > 0, "No steps beside any square, so this tests nothing");
    }

    /** A core needs its radius, and its radius a core. */
    @Test
    void testBadTowns() {
        final String rest = "lane:\"test:lane\", houses:[N;{id:\"test:p\"}], center:\"test:p\"";
        assertTrue(compileTown("{" + rest + "}").isEmpty());
        assertTrue(
                compileTown("{" + rest + ", core:[N;{id:\"test:p\"}], core_radius:20}").isEmpty());
        assertFalse(compileTown("{" + rest + ", core:[N;{id:\"test:p\"}]}").isEmpty());
        assertFalse(compileTown("{" + rest + ", core_radius:20}").isEmpty());
    }

    /**
     * Compile a town whose piece {@code test:p} is a one-block template.
     *
     * @param village The town's {@code village} field.
     * @return The errors.
     */
    private static List<Diagnostic> compileTown(String village) {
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
                                "test:x",
                                "{type:\"village\", village:" + village + "}")
                        .compileAll();
        return compiler.getDiagnostics().stream()
                .filter(d -> d.severity() == Diagnostic.Severity.ERROR)
                .toList();
    }

    /**
     * Whether the square's block is the top of the ground in a column at the square's height, with
     * open air above it: the square is flat, and streets and paths aren't laid over it.
     *
     * @param generator The generator.
     * @param chunks Chunks already made.
     * @param x The column's x.
     * @param y The square's height: the first open position above it.
     * @param z The column's z.
     * @return True if so.
     */
    private static boolean pavedAt(
            WorldGenerator generator, Map<ChunkPos, Chunk> chunks, long x, long y, long z) {
        return SQUARE.equals(blockAt(generator, chunks, x, y - 1, z).getName())
                && World.AIR.equals(blockAt(generator, chunks, x, y, z));
    }

    /**
     * Whether a column is inside any of a town's pieces.
     *
     * @param town The town.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if inside one.
     */
    private static boolean insideAny(Structures.Placement town, long x, long z) {
        for (Structures.Instance piece : town.pieces()) {
            final Structures.Footprint in = piece.bounds();
            if (x >= in.minX() && x <= in.maxX() && z >= in.minZ() && z <= in.maxZ()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The block at a position, generating its chunk if needed.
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
