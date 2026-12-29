package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.kvt.KvtFiles;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.save.ChunkStore;
import com.ikalagaming.factory.save.PlayerFiles;
import com.ikalagaming.factory.save.RegionFile;
import com.ikalagaming.factory.save.Saves;
import com.ikalagaming.factory.sim.ItemEntities;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.factory.world.gen.WorldGenerator;
import com.ikalagaming.factory.world.gen.WorldType;
import com.ikalagaming.factory.world.gen.density.DensityNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/** Tests for saving changed chunks and item entities. */
class TestWorldSaving {
    private static final Block STONE = new Block("t:stone", null);

    private static final Block GLASS = new Block("t:glass", null);

    private static final String APPLE = "t:apple";

    /** Where a world's file has its time. */
    private static final String KEY_TIME = "time";

    private static final SpawnFinder.Spawn SPAWN = new SpawnFinder.Spawn(0, 64, 0, false);

    @TempDir Path saveFolder;

    private ServerWorld open() {
        return new ServerWorld(saveFolder, "world", TestServerWorld.emptyWorld(), SPAWN, 1, 0);
    }

    private Path folder(String name) {
        return saveFolder.resolve(Saves.WORLDS_FOLDER).resolve("world").resolve(name);
    }

    /** Load a chunk and spawn its saved entities, as the tick thread would. */
    private static void load(ServerWorld world, ChunkPos pos) throws Exception {
        world.chunk(pos).get(30, TimeUnit.SECONDS);
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!world.itemEntities().isReady(pos)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("The chunk's entities never loaded");
            }
            world.runTasks();
            Thread.sleep(1);
        }
    }

    private static Block blockAt(ServerWorld world, ChunkPos pos, int x, int y, int z) {
        return world.loadedChunk(pos).orElseThrow().getBlock(x, y, z);
    }

    private static long files(Path folder) throws Exception {
        if (!Files.exists(folder)) {
            return 0;
        }
        try (Stream<Path> list = Files.list(folder)) {
            return list.count();
        }
    }

    /**
     * A chunk changed and saved before its roads came gets them when it is next loaded, where it
     * still is as it was made, and keeps the change.
     */
    @Test
    void testRoadsFollowAChunkSavedWithoutThem() throws Exception {
        final WorldGenerator reference = TestServerWorld.roadWorld();
        final ChunkPos pos = TestServerWorld.roadChunk(reference);
        final Chunk after = reference.generate(pos);
        final List<int[]> road =
                TestServerWorld.differences(reference.generateWithoutRoads(pos), after);
        assertFalse(road.isEmpty());
        final Path worldFile = folder(Saves.WORLD_FILE);
        Files.createDirectories(worldFile.getParent());
        final Node worldNode = new Node();
        worldNode.add("name", "world");
        KvtFiles.write(worldNode, worldFile);
        // Somewhere the road doesn't change
        int[] built = null;
        for (int x = 0; x < World.CHUNK_SIZE && built == null; ++x) {
            final int[] at = {x, World.CHUNK_SIZE - 1, 0};
            if (road.stream().noneMatch(r -> java.util.Arrays.equals(r, at))) {
                built = at;
            }
        }
        assertNotNull(built, "The road changes every block tried");
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.roadWorld(), SPAWN, 1, 0)) {
            load(world, pos);
            assertEquals(
                    reference.generateWithoutRoads(pos).contentHash(),
                    world.loadedChunk(pos).orElseThrow().contentHash(),
                    "It came with its roads");
            assertTrue(
                    world.setBlock(
                            (int) pos.blockX() + built[0],
                            (int) pos.blockY() + built[1],
                            (int) pos.blockZ() + built[2],
                            GLASS));
        }
        assertEquals(Set.of(pos), Saves.readRoadsPending(saveFolder, "world"));

        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.roadWorld(), SPAWN, 1, 0)) {
            load(world, pos);
            final int[] laid = road.getFirst();
            final Block expected = after.getBlock(laid[0], laid[1], laid[2]);
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (!expected.equals(blockAt(world, pos, laid[0], laid[1], laid[2]))) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("The roads never came");
                }
                world.runTasks();
                Thread.sleep(1);
            }
            assertEquals(GLASS, blockAt(world, pos, built[0], built[1], built[2]));
            for (int[] at : road) {
                assertEquals(
                        after.getBlock(at[0], at[1], at[2]),
                        blockAt(world, pos, at[0], at[1], at[2]));
            }
        }
        assertEquals(Set.of(), Saves.readRoadsPending(saveFolder, "world"));

        // No longer waiting for its roads, it must load with them and the change
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.roadWorld(), SPAWN, 1, 0)) {
            load(world, pos);
            assertEquals(GLASS, blockAt(world, pos, built[0], built[1], built[2]));
            for (int[] at : road) {
                assertEquals(
                        after.getBlock(at[0], at[1], at[2]),
                        blockAt(world, pos, at[0], at[1], at[2]),
                        "The roads laid later weren't saved");
            }
        }
    }

    @Test
    void testChangedChunkSurvivesClosing() throws Exception {
        final ChunkPos pos = new ChunkPos(2, -1, 3);
        final ChunkPos untouched = new ChunkPos(-40, 0, 0);
        try (ServerWorld world = open()) {
            load(world, pos);
            load(world, untouched);
            assertTrue(world.setBlock(33, -15, 50, STONE));
        }
        assertEquals(1, files(folder(ChunkStore.REGIONS_FOLDER)), "Only changed chunks are saved");
        try (ServerWorld world = open()) {
            load(world, pos);
            assertEquals(STONE, blockAt(world, pos, 1, 1, 2));
            assertEquals(World.AIR, blockAt(world, pos, 0, 1, 2));
        }
    }

    @Test
    void testChangedChunkUnloadsAndComesBack() throws Exception {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        try (ServerWorld world = open()) {
            load(world, pos);
            assertTrue(world.setBlock(1, 2, 3, STONE));
            assertTrue(world.unload(pos));
            load(world, pos);
            assertEquals(STONE, blockAt(world, pos, 1, 2, 3));
        }
    }

    @Test
    void testItemsSavedWithTheirChunk() throws Exception {
        final ChunkPos pos = new ChunkPos(1, 0, 0);
        try (ServerWorld world = open()) {
            load(world, pos);
            world.itemEntities().drop(APPLE, 20, 4, 5);
            world.itemEntities().drop(APPLE, 21, 4, 5);
        }
        assertEquals(1, files(folder(ChunkStore.ENTITIES_FOLDER)));
        try (ServerWorld world = open()) {
            assertEquals(List.of(), world.itemEntities().items());
            load(world, pos);
            assertEquals(
                    List.of(new ItemEntities.Item(APPLE, 1), new ItemEntities.Item(APPLE, 1)),
                    world.itemEntities().items());
        }
    }

    @Test
    void testUnloadingTakesItemsAlong() throws Exception {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        try (ServerWorld world = open()) {
            load(world, pos);
            world.itemEntities().drop(APPLE, 1, 4, 5);
            assertTrue(world.unload(pos));
            assertEquals(List.of(), world.itemEntities().items());
            load(world, pos);
            assertEquals(List.of(new ItemEntities.Item(APPLE, 1)), world.itemEntities().items());
        }
    }

    @Test
    void testItemsOutsideLoadedChunksSavedOnClose() throws Exception {
        final ChunkPos loaded = new ChunkPos(0, 0, 0);
        final ChunkPos away = new ChunkPos(10, 0, 0);
        try (ServerWorld world = open()) {
            load(world, loaded);
            world.itemEntities().drop(APPLE, 1, 1, 1);
            world.itemEntities().drop("t:pear", 165, 1, 1);
        }
        try (ServerWorld world = open()) {
            load(world, away);
            assertEquals(List.of(new ItemEntities.Item("t:pear", 1)), world.itemEntities().items());
        }
        try (ServerWorld world = open()) {
            load(world, loaded);
            load(world, away);
            assertEquals(2, world.itemEntities().items().size(), "Nothing was lost or doubled");
        }
    }

    /** The time is saved with the chunks while the world runs, not only when it closes. */
    @Test
    void testProgressIsSavedWhileRunning() throws Exception {
        final Path worldFile = folder(Saves.WORLD_FILE);
        Files.createDirectories(worldFile.getParent());
        final Node worldNode = new Node();
        worldNode.add("name", "world");
        KvtFiles.write(worldNode, worldFile);
        try (ServerWorld world = open()) {
            final ServerWorld.Access memory = world.getAccess();
            world.setAccess(
                    new ServerWorld.Access(
                            memory.host(),
                            memory.accounts(),
                            memory.registration(),
                            true,
                            memory.permissions()));
            final Accounts.Account account =
                    memory.accounts()
                            .register(
                                    "Owner",
                                    new byte[] {1},
                                    Accounts.Role.OWNER,
                                    false,
                                    Clock.systemUTC());
            final ServerPlayer player = world.join(account, new ServerFixtures.Recorder());
            for (long i = 0; i < ServerWorld.SAVE_EVERY_TICKS; ++i) {
                world.upkeep();
            }
            final Path playerFile = PlayerFiles.fileFor(saveFolder, account.id());
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!Files.exists(playerFile)
                    || !KvtFiles.tryRead(worldFile).orElseThrow().hasChild(Saves.KEY_WEATHER)) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("The player, time and weather were never saved");
                }
                Thread.sleep(5);
            }
            assertTrue(KvtFiles.tryRead(worldFile).orElseThrow().hasChild(KEY_TIME));
            // Leaving and coming back at once finds what was saved, on disk or not
            world.leave(player);
            assertEquals(player.getY(), world.join(account, new ServerFixtures.Recorder()).getY());
        }
    }

    @Test
    void testUnreadableSaveIsNotWrittenOver() throws Exception {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        final Path region = folder(ChunkStore.REGIONS_FOLDER).resolve(RegionFile.name(0, 0, 0));
        Files.createDirectories(region.getParent());
        final byte[] broken = new byte[RegionFile.HEADER_SECTORS * RegionFile.SECTOR_BYTES];
        broken[0] = 0x7F;
        broken[3] = 1;
        Files.write(region, broken);
        try (ServerWorld world = open()) {
            load(world, pos);
            assertEquals(World.AIR, blockAt(world, pos, 1, 2, 3), "Generated instead");
            assertTrue(world.setBlock(1, 2, 3, STONE));
        }
        assertArrayEquals(broken, Files.readAllBytes(region));
        assertFalse(Files.exists(region.resolveSibling(RegionFile.name(0, 0, 0) + ".tmp")));
    }

    /**
     * A world whose terrain can't be worked out while something is wrong.
     *
     * @param broken Whether something is.
     * @return The generator.
     */
    private static WorldGenerator failingWorld(AtomicBoolean broken) {
        final WorldType type = TestServerWorld.emptyWorld().getWorldType();
        final DensityNode density =
                (DensityNode)
                        Proxy.newProxyInstance(
                                DensityNode.class.getClassLoader(),
                                new Class<?>[] {DensityNode.class},
                                (proxy, method, arguments) -> {
                                    if (broken.get()) {
                                        throw new IllegalStateException("Broken for a test");
                                    }
                                    return method.invoke(type.density(), arguments);
                                });
        return new WorldGenerator(
                new WorldType(
                        type.id(),
                        density,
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
                1);
    }

    /** A chunk that failed to load is tried again after a while, and not at once. */
    @Test
    void testFailedChunkIsTriedAgain() throws Exception {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        final AtomicBoolean broken = new AtomicBoolean();
        final WorldGenerator generator = failingWorld(broken);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", generator, SPAWN, 1, 0)) {
            broken.set(true);
            final CompletableFuture<Chunk> failed = world.chunk(pos);
            assertThrows(ExecutionException.class, () -> failed.get(30, TimeUnit.SECONDS));
            broken.set(false);
            assertSame(failed, world.chunk(pos), "Not tried again at once");
            // The world hears of the failure on another thread, so this may take a few more
            for (int i = 0; world.chunk(pos) == failed; ++i) {
                assertTrue(i < 100 * WorldChunks.CHUNK_RETRY_TICKS, "Never tried again");
                world.runTasks();
                world.upkeep();
            }
            load(world, pos);
            assertEquals(World.AIR, blockAt(world, pos, 1, 2, 3));
        }
    }
}
