package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Tests for keeping nav chunks up to date as chunks load, unload and change. */
class TestNavigation {

    /** How many chunks along each side of the test world. */
    private static final int SIDE = 4;

    /** Builds waiting to run, run in any order. */
    private final List<Runnable> pending = new ArrayList<>();

    /** Tasks for the tick thread. */
    private final List<Runnable> tick = new ArrayList<>();

    /** How many builds were started. */
    private int started;

    /** Navigation, its builds and tick tasks run by hand. */
    private final Navigation navigation =
            new Navigation(
                    NavFixtures.BLOCKS,
                    build -> {
                        ++started;
                        pending.add(build);
                    },
                    tick::add);

    /** Run every tick task waiting. */
    private void runTick() {
        while (!tick.isEmpty()) {
            tick.removeFirst().run();
        }
    }

    /** Run every build and tick task until nothing is left. */
    private void drain() {
        while (!pending.isEmpty() || !tick.isEmpty()) {
            while (!pending.isEmpty()) {
                pending.removeFirst().run();
            }
            runTick();
        }
    }

    /**
     * A random block, mostly air above the middle and mostly stone below it.
     *
     * @param random The random numbers.
     * @param y The block's y.
     * @return The block.
     */
    private static Block randomBlock(Random random, int y) {
        final int roll = random.nextInt(10);
        if (roll < 6) {
            return y < SIDE * World.CHUNK_SIZE / 2 ? NavFixtures.STONE : World.AIR;
        }
        return NavFixtures.ALL.get(random.nextInt(NavFixtures.ALL.size()));
    }

    /**
     * Whether a chunk is inside the test world, away from its edges, so it has every neighbor.
     *
     * @param pos The chunk.
     * @return True if it can have a summary.
     */
    private static boolean inner(ChunkPos pos) {
        return pos.x() > 0
                && pos.x() < SIDE - 1
                && pos.y() > 0
                && pos.y() < SIDE - 1
                && pos.z() > 0
                && pos.z() < SIDE - 1;
    }

    /**
     * After loading, a seeded run of edits, unloads and reloads with builds finishing in any order,
     * each chunk's summary equals a fresh build of the world as it ends.
     */
    @Test
    void testRebuildEqualsFreshBuild() {
        final Random random = new Random(20261205L);
        final Map<ChunkPos, Chunk> world = new HashMap<>();
        for (int cy = 0; cy < SIDE; ++cy) {
            for (int cz = 0; cz < SIDE; ++cz) {
                for (int cx = 0; cx < SIDE; ++cx) {
                    final Chunk chunk = NavFixtures.air();
                    for (int y = 0; y < World.CHUNK_SIZE; ++y) {
                        for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                            for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                                chunk.setBlock(
                                        x, y, z, randomBlock(random, cy * World.CHUNK_SIZE + y));
                            }
                        }
                    }
                    world.put(new ChunkPos(cx, cy, cz), chunk);
                }
            }
        }
        final List<ChunkPos> order = new ArrayList<>(world.keySet());
        order.sort(
                (a, b) ->
                        Integer.compare(
                                a.x() * 31 + a.y() * 7 + a.z() * 13,
                                b.x() * 31 + b.y() * 7 + b.z() * 13));
        for (ChunkPos pos : order) {
            navigation.chunkLoaded(pos, world.get(pos).copy());
        }
        drain();
        assertEquals(8, navigation.builtCount());
        final int loadBuilds = started;

        final int size = SIDE * World.CHUNK_SIZE;
        for (int batch = 0; batch < 200; ++batch) {
            final Map<ChunkPos, Chunk> changed = new HashMap<>();
            final List<int[]> cells = new ArrayList<>();
            for (int edit = 0; edit < 1 + random.nextInt(5); ++edit) {
                final int x = random.nextInt(size);
                final int y = random.nextInt(size);
                final int z = random.nextInt(size);
                NavFixtures.set(world, x, y, z, randomBlock(random, y));
                changed.put(ChunkPos.containing(x, y, z), null);
                cells.add(new int[] {x, y, z});
            }
            changed.replaceAll((pos, ignored) -> world.get(pos).copy());
            navigation.blocksChanged(changed, cells);
            if (random.nextInt(20) == 0) {
                // Drop a chunk and load it again, maybe later
                final ChunkPos pos = order.get(random.nextInt(order.size()));
                navigation.chunkUnloaded(pos);
                if (inner(pos)) {
                    assertTrue(navigation.chunk(pos).isEmpty());
                }
                tick.add(() -> navigation.chunkLoaded(pos, world.get(pos).copy()));
            }
            // Finish some builds, newest and oldest mixed
            while (!pending.isEmpty() && random.nextBoolean()) {
                pending.remove(random.nextInt(pending.size())).run();
            }
            if (random.nextBoolean()) {
                runTick();
            }
        }
        drain();

        assertEquals(0, navigation.buildingCount());
        assertEquals(8, navigation.builtCount());
        // The edits reached the summaries often enough to test something
        assertTrue(started - loadBuilds > 50, "Only " + (started - loadBuilds) + " rebuilds");
        for (ChunkPos pos : order) {
            if (!inner(pos)) {
                assertTrue(navigation.chunk(pos).isEmpty(), pos.toString());
                continue;
            }
            final NavChunk kept = navigation.chunk(pos).orElseThrow();
            final NavChunk fresh = NavBuilder.build(pos, 0, world::get, NavFixtures.BLOCKS);
            assertTrue(kept.sameAs(fresh), pos.toString());
            assertTrue(kept.placeCount() > 0, pos.toString());
        }
    }

    /** An edit rebuilds the chunks whose places can see it, with newer versions. */
    @Test
    void testEditRebuildsNeighbors() {
        final Map<ChunkPos, Chunk> world = new HashMap<>();
        for (int cy = 0; cy < SIDE; ++cy) {
            for (int cz = 0; cz < SIDE; ++cz) {
                for (int cx = 0; cx < SIDE; ++cx) {
                    final ChunkPos pos = new ChunkPos(cx, cy, cz);
                    world.put(pos, NavFixtures.air());
                }
            }
        }
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
        drain();
        final ChunkPos low = new ChunkPos(1, 1, 1);
        final ChunkPos high = new ChunkPos(2, 1, 1);
        final long lowVersion = navigation.chunk(low).orElseThrow().version();
        final long highVersion = navigation.chunk(high).orElseThrow().version();

        // Stone at the low edge of the high chunk: a floor for the cell above it, and in reach
        // of big bodies standing in the low chunk
        final int x = 2 * World.CHUNK_SIZE;
        final int y = World.CHUNK_SIZE + 4;
        final int z = World.CHUNK_SIZE + 4;
        NavFixtures.set(world, x, y, z, NavFixtures.STONE);
        navigation.blocksChanged(
                Map.of(high, world.get(high).copy()), List.of(new int[] {x, y, z}));
        drain();
        final NavChunk lowAfter = navigation.chunk(low).orElseThrow();
        final NavChunk highAfter = navigation.chunk(high).orElseThrow();
        assertTrue(lowAfter.version() > lowVersion);
        assertTrue(highAfter.version() > highVersion);
        assertTrue(highAfter.isPlace(0, 5, 4));
        assertFalse(lowAfter.isPlace(15, 5, 4));

        // The dirty chunks are those a place's reach can see the cell from
        final Set<ChunkPos> dirty = new LinkedHashSet<>();
        Navigation.dirtyAround(x, y, z, dirty);
        assertEquals(Set.of(low, high), dirty);
    }

    /** A build that finishes after a newer one started is dropped. */
    @Test
    void testStaleBuildDropped() {
        final Map<ChunkPos, Chunk> world = new HashMap<>();
        for (int cy = -1; cy <= 1; ++cy) {
            for (int cz = -1; cz <= 1; ++cz) {
                for (int cx = -1; cx <= 1; ++cx) {
                    world.put(new ChunkPos(cx, cy, cz), NavFixtures.air());
                }
            }
        }
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk));
        final ChunkPos origin = new ChunkPos(0, 0, 0);
        assertEquals(1, pending.size());
        final Runnable first = pending.removeFirst();

        final Chunk floor = NavFixtures.air();
        floor.setBlock(3, 3, 3, NavFixtures.STONE);
        navigation.blocksChanged(Map.of(origin, floor), List.<int[]>of(new int[] {3, 3, 3}));
        assertEquals(1, pending.size());
        pending.removeFirst().run();
        runTick();
        first.run();
        runTick();
        assertTrue(navigation.chunk(origin).orElseThrow().isPlace(3, 4, 3));
        assertEquals(0, navigation.buildingCount());
    }
}
