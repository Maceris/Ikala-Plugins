package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.EvalCache;
import com.ikalagaming.factory.world.gen.density.Interval;

import lombok.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;

/** Tests for finding the nearest biome or structure, as {@code /locate} does. */
class TestLocator {
    /** The fixture's desert. */
    private static final String DESERT = "test:desert";

    /** The fixture's plains, tagged {@code test:green}. */
    private static final String PLAINS = "test:plains";

    /** The test hamlet. */
    private static final String HAMLET = "ham:hamlet";

    /** The test hamlet's houses, tagged {@code ham:homes}. */
    private static final String HOUSE = "ham:house";

    /** How far a test biome search looks. */
    private static final int BIOME_RADIUS = 2048;

    /** How far a test structure search looks. */
    private static final int STRUCTURE_RADIUS = 1024;

    /** How many cells each way the brute force structure check looks at. */
    private static final int CELLS = 4;

    /** Where searches start. */
    private static final long START_Y = 16;

    /** IDs, names without namespaces and tags all resolve; unknown and ambiguous names don't. */
    @Test
    void testQueries() {
        final Locator locator = new Locator(StructureFixtures.generator("hamlets"));
        assertEquals(Set.of(DESERT), locator.biomeIds(DESERT));
        assertEquals(Set.of(DESERT), locator.biomeIds("desert"));
        assertEquals(Set.of(PLAINS), locator.biomeIds("#test:green"));
        assertEquals(Set.of(PLAINS), locator.biomeIds("#green"));
        assertTrue(locator.biomeIds("#test:nothing").isEmpty());
        assertTrue(locator.biomeIds("test:nowhere").isEmpty());
        assertEquals(Set.of(HAMLET), locator.structureIds(HAMLET));
        // Pieces of groups count too
        assertEquals(Set.of(HOUSE), locator.structureIds("house"));
        assertEquals(Set.of(HOUSE), locator.structureIds("#ham:homes"));
        assertEquals(Set.of(HOUSE), locator.structureIds("#homes"));
        assertTrue(locator.structureIds(DESERT).isEmpty());
    }

    /** The biome found is the one generation puts there, and no place searched is nearer. */
    @Test
    void testNearestBiome() {
        final WorldGenerator generator = StructureFixtures.generator();
        final Locator locator = new Locator(generator);
        for (String biome : new String[] {DESERT, PLAINS}) {
            final Locator.Result result = locator.biome(Set.of(biome), 0, START_Y, 0, BIOME_RADIUS);
            assertFalse(result.cutShort());
            final Locator.Found found = result.found().orElseThrow();
            assertEquals(biome, found.id());
            assertEquals(biome, biomeAt(generator, found.x(), found.y(), found.z()));
            // Every column nearer, at every height searched, is something else
            final int step = Locator.BIOME_STEP;
            final int rings = (int) Math.ceil(found.distance() / step);
            for (int dz = -rings; dz <= rings; ++dz) {
                for (int dx = -rings; dx <= rings; ++dx) {
                    final long x = (long) dx * step;
                    final long z = (long) dz * step;
                    final int middle = Chunk.BIOME_CELL_SIZE / 2;
                    if (Math.hypot(x + middle, z + middle) >= found.distance()) {
                        continue;
                    }
                    for (int layer = -Locator.BIOME_LAYERS;
                            layer <= Locator.BIOME_LAYERS;
                            ++layer) {
                        final long y = START_Y + (long) layer * Locator.BIOME_LAYER;
                        assertFalse(
                                biome.equals(biomeAt(generator, x, y, z)),
                                "A nearer " + biome + " at " + x + " " + y + " " + z);
                    }
                }
            }
        }
    }

    /** The fallback biome is found too, though nothing can rule places out for it. */
    @Test
    void testFallbackBiome() {
        final WorldGenerator generator = StructureFixtures.generator();
        final String fallback = generator.getWorldType().fallbackBiome().id();
        final Locator.Found found =
                new Locator(generator)
                        .biome(Set.of(fallback), 0, START_Y, 0, BIOME_RADIUS)
                        .found()
                        .orElseThrow();
        assertEquals(fallback, biomeAt(generator, found.x(), found.y(), found.z()));
    }

    /** The structure found is the nearest any cell around holds, alone or as a group's piece. */
    @Test
    void testNearestStructure() {
        final WorldGenerator generator = StructureFixtures.generator("hamlets");
        final Locator locator = new Locator(generator);
        final long startX = 40;
        final long startZ = -70;
        for (String id : new String[] {HAMLET, HOUSE}) {
            final Locator.Result result =
                    locator.structure(
                            Set.of(id), startX, startZ, STRUCTURE_RADIUS, Locator.DEFAULT_MAX_FITS);
            final Locator.Found found = result.found().orElseThrow();
            assertEquals(id, found.id());
            assertFalse(result.cutShort());
            double nearest = Double.MAX_VALUE;
            final Structures structures = generator.getStructures();
            for (int cz = -CELLS; cz <= CELLS; ++cz) {
                for (int cx = -CELLS; cx <= CELLS; ++cx) {
                    for (Structures.Instance piece : structures.placement(0, cx, cz).pieces()) {
                        final boolean group = HAMLET.equals(id);
                        if (!group && !id.equals(piece.structure().id())) {
                            continue;
                        }
                        final Footprint bounds =
                                group ? structures.placement(0, cx, cz).bounds() : null;
                        final long x =
                                group
                                        ? (bounds.minX() + bounds.maxX()) / 2
                                        : piece.x() + piece.sizeX() / 2;
                        final long z =
                                group
                                        ? (bounds.minZ() + bounds.maxZ()) / 2
                                        : piece.z() + piece.sizeZ() / 2;
                        nearest = Math.min(nearest, Math.hypot(x - startX, z - startZ));
                    }
                }
            }
            assertEquals(nearest, found.distance(), 1e-9, id);
        }
    }

    /**
     * Terrain that notes the thread pools it is worked out on.
     *
     * @param terrain The terrain.
     * @param pools The pools so far.
     */
    private record Watched(@NonNull DensityNode terrain, @NonNull Set<ForkJoinPool> pools)
            implements DensityNode {
        /** Note the pool this thread belongs to, if any. */
        private void note() {
            final ForkJoinPool pool = ForkJoinTask.getPool();
            if (pool != null) {
                pools.add(pool);
            }
        }

        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            note();
            return terrain.value(x, y, z, cache);
        }

        @Override
        public Interval bounds(@NonNull Box box) {
            note();
            return terrain.bounds(box);
        }

        @Override
        public int axes() {
            return terrain.axes();
        }

        @Override
        public String type() {
            return terrain.type();
        }

        @Override
        public List<DensityNode> children() {
            return List.of(terrain);
        }
    }

    /**
     * A search for a structure works on threads that end with it, not the shared pool's, which
     * would keep what generating leaves with each thread.
     */
    @Test
    void testSearchUsesItsOwnThreads() {
        final WorldType type = StructureFixtures.generator("hamlets").getWorldType();
        final Set<ForkJoinPool> pools = ConcurrentHashMap.newKeySet();
        final WorldGenerator generator =
                new WorldGenerator(
                        new WorldType(
                                type.id(),
                                new Watched(type.density(), pools),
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
                                type.structureSets(),
                                type.roads(),
                                type.styles()),
                        WorldgenFixtures.SEED);
        assertTrue(
                new Locator(generator)
                        .structure(Set.of(HAMLET), 0, 0, STRUCTURE_RADIUS, Locator.DEFAULT_MAX_FITS)
                        .found()
                        .isPresent());
        assertFalse(pools.isEmpty());
        for (ForkJoinPool pool : pools) {
            assertTrue(pool.isTerminated(), "still running: " + pool);
        }
    }

    /** A search stops at its limit of cells to fit, and says so. */
    @Test
    void testFitLimit() {
        final Locator.Result result =
                new Locator(StructureFixtures.generator("hamlets"))
                        .structure(Set.of(HAMLET), 0, 0, STRUCTURE_RADIUS, 0);
        assertTrue(result.cutShort());
        assertTrue(result.found().isEmpty());
        assertEquals(0, result.looked());
    }

    /**
     * The biome generation puts at a position.
     *
     * @param generator The generator.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The biome's ID.
     */
    private static String biomeAt(WorldGenerator generator, long x, long y, long z) {
        final Chunk chunk = generator.generate(ChunkPos.containing(x, y, z), Stage.BIOMES);
        final int mask = World.CHUNK_SIZE - 1;
        return chunk.getBiome((int) x & mask, (int) y & mask, (int) z & mask);
    }
}
