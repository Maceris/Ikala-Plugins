package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.density.DensityNode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests for how high a structure set looks for the ground. */
class TestStructureHeights {

    /** A ceiling far above the fixture's terrain, as for settlements in high mountains. */
    private static final int HIGH_CEILING = 3000;

    /**
     * A floor and ceiling close enough together that the search looks down every block, and still
     * around the fixture's ground.
     */
    private static final int LOW_FLOOR = -20;

    /** The ceiling of the short range. */
    private static final int LOW_CEILING = 100;

    /** How far each way from the origin probe columns are compared, in blocks. */
    private static final int PROBE_AREA = 1500;

    /** How far each way from the origin probe columns beside each other are compared, in blocks. */
    private static final int HINT_AREA = 256;

    /** How far apart the probe columns compared are, in blocks. */
    private static final int PROBE_STEP = 37;

    /** How far below the floor the probes look. */
    private static final int PROBE_BOTTOM = -148;

    /** How many cells across are looked at for structures that ask for flat or steep ground. */
    private static final int SPAN_CELLS = 24;

    /** How far over the hut's bottom its anchor is. */
    private static final int HUT_GROUND = 1;

    /** How far over or under its anchor the ground under it may be. */
    private static final int SPAN_STEP = 24;

    /** The most the ground spans under the fixture that asks for flat ground, in blocks. */
    private static final int FLAT_SPAN = 1;

    /** The least it spans under the one that asks for steep ground. */
    private static final int STEEP_SPAN = 3;

    /** How many cells each way from the origin are compared. */
    private static final int CELLS = 3;

    /**
     * A world type like another, but with every structure set's height range changed.
     *
     * @param type The world type.
     * @param floor The new floor.
     * @param ceiling The new ceiling.
     * @return The copy.
     */
    private static WorldType withRange(WorldType type, int floor, int ceiling) {
        final List<StructureSet> sets = new ArrayList<>();
        for (StructureSet set : type.structureSets()) {
            sets.add(
                    new StructureSet(
                            set.id(),
                            set.structures(),
                            set.weights(),
                            set.spacing(),
                            set.separation(),
                            set.chance(),
                            set.biomes(),
                            floor,
                            ceiling,
                            set.priority(),
                            set.salt()));
        }
        return new WorldType(
                type.id(),
                type.density(),
                type.interpolation(),
                type.border(),
                type.killDistance(),
                type.defaultBlock(),
                type.parameters(),
                type.biomes(),
                type.fallbackBiome(),
                type.fluids(),
                type.climates(),
                type.spawn(),
                type.features(),
                sets,
                type.roads(),
                type.styles());
    }

    /**
     * Every piece placed in the cells near the origin, as its set, position and height.
     *
     * @param structures The layer.
     * @param sets How many sets there are.
     * @return Each piece.
     */
    private static List<String> pieces(Structures structures, int sets) {
        final List<String> out = new ArrayList<>();
        for (int s = 0; s < sets; ++s) {
            for (long cz = -CELLS; cz <= CELLS; ++cz) {
                for (long cx = -CELLS; cx <= CELLS; ++cx) {
                    for (Structures.Instance piece : structures.placement(s, cx, cz).pieces()) {
                        out.add(s + " " + piece.x() + " " + piece.y() + " " + piece.z());
                    }
                }
            }
        }
        return out;
    }

    /**
     * A ceiling thousands of blocks above the ground finds the same ground as a short range does:
     * the tall search looks near where the terrain functions put the ground, and the short one
     * looks down every block.
     */
    @Test
    void testHighCeilingFindsTheSameGround() {
        final WorldType type = TestStructures.generator("roads").getWorldType();
        final WorldGenerator low =
                new WorldGenerator(withRange(type, LOW_FLOOR, LOW_CEILING), WorldgenFixtures.SEED);
        final WorldGenerator high =
                new WorldGenerator(withRange(type, LOW_FLOOR, HIGH_CEILING), WorldgenFixtures.SEED);
        final int sets = type.structureSets().size();
        final List<String> expected = pieces(low.getStructures(), sets);
        assertTrue(expected.size() > 1, "Too few pieces near the origin to test with");
        assertEquals(expected, pieces(high.getStructures(), sets));
    }

    /**
     * The probe finds the same ground in a column wherever its search starts, so a structure set's
     * ceiling doesn't move its settlements or the roads between them.
     */
    @Test
    void testProbeDoesNotDependOnItsTop() {
        final WorldType type = TestStructures.generator("roads").getWorldType();
        final TerrainProbe low =
                new TerrainProbe(type.density(), type.fluids(), LOW_CEILING, PROBE_BOTTOM);
        final TerrainProbe high =
                new TerrainProbe(type.density(), type.fluids(), HIGH_CEILING, PROBE_BOTTOM);
        int found = 0;
        for (int z = -PROBE_AREA; z < PROBE_AREA; z += PROBE_STEP) {
            for (int x = -PROBE_AREA; x < PROBE_AREA; x += PROBE_STEP) {
                final TerrainProbe.Column column = low.column(x, z);
                assertEquals(column, high.column(x, z), "At " + x + " " + z);
                if (column.ground() != TerrainProbe.NONE) {
                    ++found;
                }
            }
        }
        assertTrue(found > 0, "No ground found, so this tests nothing");
    }

    /**
     * The probe skips what the density's bounds show is open, and still finds what looking at every
     * lattice position from the top would: the skips only save work.
     */
    @Test
    void testProbeMatchesLookingEverywhere() {
        final WorldType type = TestStructures.generator("roads").getWorldType();
        final TerrainProbe probe =
                new TerrainProbe(type.density(), type.fluids(), HIGH_CEILING, PROBE_BOTTOM);
        int found = 0;
        for (int z = -PROBE_AREA; z < PROBE_AREA; z += PROBE_STEP) {
            for (int x = -PROBE_AREA; x < PROBE_AREA; x += PROBE_STEP) {
                final int expected = groundEverywhere(type.density(), x, z);
                assertEquals(expected, probe.column(x, z).ground(), "At " + x + " " + z);
                if (expected != TerrainProbe.NONE) {
                    ++found;
                }
            }
        }
        assertTrue(found > 0, "No ground found, so this tests nothing");
    }

    /**
     * Columns one step of a route's grid apart, as a search asks for them, start looking just above
     * the ground found beside them, and still find what looking at every lattice position would.
     */
    @Test
    void testProbeWithHintsMatchesLookingEverywhere() {
        final WorldType type = TestStructures.generator("roads").getWorldType();
        final TerrainProbe probe =
                new TerrainProbe(type.density(), type.fluids(), HIGH_CEILING, PROBE_BOTTOM);
        int found = 0;
        for (int z = -HINT_AREA; z < HINT_AREA; z += RoadRouter.FINE_STEP) {
            for (int x = -HINT_AREA; x < HINT_AREA; x += RoadRouter.FINE_STEP) {
                final int expected = groundEverywhere(type.density(), x, z);
                assertEquals(expected, probe.column(x, z).ground(), "At " + x + " " + z);
                if (expected != TerrainProbe.NONE) {
                    ++found;
                }
            }
        }
        assertTrue(found > 0, "No ground found, so this tests nothing");
    }

    /** Structures that ask for flat or steep ground only stand on it. */
    @Test
    void testHeightSpan() {
        final WorldGenerator generator = TestStructures.generator("structures", "spans");
        // The same ground with nothing built on it
        final WorldGenerator bare = TestStructures.generator();
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        final Structures structures = generator.getStructures();
        final int[] placed = new int[structures.sets().size()];
        for (int set = 0; set < placed.length; ++set) {
            final String id = structures.sets().get(set).id();
            final boolean flat = "spn:flat".equals(id);
            if (!flat && !"spn:steep".equals(id)) {
                continue;
            }
            int refused = 0;
            for (int cell = 0; cell < SPAN_CELLS * SPAN_CELLS; ++cell) {
                final Structures.Placement placement =
                        structures.placement(
                                set,
                                cell % SPAN_CELLS - SPAN_CELLS / 2,
                                cell / SPAN_CELLS - SPAN_CELLS / 2);
                if (placement.structure() == null) {
                    if ((flat ? "ground not flat enough" : "ground too flat")
                            .equals(placement.reason())) {
                        ++refused;
                    }
                    continue;
                }
                ++placed[set];
                final long span = span(bare, chunks, placement.pieces().getFirst());
                assertTrue(flat ? span <= FLAT_SPAN : span >= STEEP_SPAN, id + " spans " + span);
            }
            assertTrue(placed[set] > 0, "No " + id + " stands, so this tests nothing");
            assertTrue(refused > 0, "No " + id + " was refused, so this tests nothing");
        }
    }

    /**
     * How far the ground under a piece spans, from lowest to highest.
     *
     * @param bare The world with nothing built in it.
     * @param chunks Its chunks so far.
     * @param piece The piece.
     * @return The span, in blocks.
     */
    private static long span(
            WorldGenerator bare, Map<ChunkPos, Chunk> chunks, Structures.Instance piece) {
        final int mask = World.CHUNK_SIZE - 1;
        long least = Long.MAX_VALUE;
        long most = Long.MIN_VALUE;
        for (int z = 0; z < piece.sizeZ(); ++z) {
            for (int x = 0; x < piece.sizeX(); ++x) {
                final long blockX = piece.x() + x;
                final long blockZ = piece.z() + z;
                // Down from as far over its anchor as the ground may be
                long ground = piece.y() + HUT_GROUND + SPAN_STEP;
                while (World.AIR.equals(
                        chunks.computeIfAbsent(
                                        ChunkPos.containing(blockX, ground - 1, blockZ),
                                        bare::generate)
                                .getBlock(
                                        (int) blockX & mask,
                                        (int) (ground - 1) & mask,
                                        (int) blockZ & mask))) {
                    --ground;
                }
                least = Math.min(least, ground);
                most = Math.max(most, ground);
            }
        }
        return most - least;
    }

    /**
     * The ground in a column by looking at every lattice position down from the high ceiling, then
     * halving the gap between the first solid one and the open one above it, as the probe does.
     *
     * @param density The terrain.
     * @param x The column's x.
     * @param z The column's z.
     * @return The first open position above solid ground, or {@link TerrainProbe#NONE}.
     */
    private static int groundEverywhere(DensityNode density, int x, int z) {
        final int step = TerrainProbe.STEP;
        final int start = Math.ceilDiv(HIGH_CEILING, step) * step;
        if (density.value(x, start, z, null) > 0) {
            return TerrainProbe.NONE;
        }
        for (int y = start - step; y >= PROBE_BOTTOM; y -= step) {
            if (density.value(x, y, z, null) > 0) {
                int solid = y;
                int open = y + step;
                while (open - solid > 1) {
                    final int middle = solid + (open - solid) / 2;
                    if (density.value(x, middle, z, null) > 0) {
                        solid = middle;
                    } else {
                        open = middle;
                    }
                }
                return open;
            }
        }
        return TerrainProbe.NONE;
    }
}
