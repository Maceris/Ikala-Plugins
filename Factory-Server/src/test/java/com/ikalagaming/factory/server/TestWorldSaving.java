package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.save.ChunkStore;
import com.ikalagaming.factory.save.RegionFile;
import com.ikalagaming.factory.save.Saves;
import com.ikalagaming.factory.sim.ItemEntities;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.SpawnFinder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Tests for saving changed chunks and item entities. */
class TestWorldSaving {
    private static final Block STONE = new Block("t:stone", null);

    private static final String APPLE = "t:apple";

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
        while (!world.entitiesReady(pos)) {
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
            world.dropBlock(APPLE, 20, 4, 5);
            world.dropBlock(APPLE, 21, 4, 5);
        }
        assertEquals(1, files(folder(ChunkStore.ENTITIES_FOLDER)));
        try (ServerWorld world = open()) {
            assertEquals(List.of(), world.itemEntities());
            load(world, pos);
            assertEquals(
                    List.of(new ItemEntities.Item(APPLE, 1), new ItemEntities.Item(APPLE, 1)),
                    world.itemEntities());
        }
    }

    @Test
    void testUnloadingTakesItemsAlong() throws Exception {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        try (ServerWorld world = open()) {
            load(world, pos);
            world.dropBlock(APPLE, 1, 4, 5);
            assertTrue(world.unload(pos));
            assertEquals(List.of(), world.itemEntities());
            load(world, pos);
            assertEquals(List.of(new ItemEntities.Item(APPLE, 1)), world.itemEntities());
        }
    }

    @Test
    void testItemsOutsideLoadedChunksSavedOnClose() throws Exception {
        final ChunkPos loaded = new ChunkPos(0, 0, 0);
        final ChunkPos away = new ChunkPos(10, 0, 0);
        try (ServerWorld world = open()) {
            load(world, loaded);
            world.dropBlock(APPLE, 1, 1, 1);
            world.dropBlock("t:pear", 165, 1, 1);
        }
        try (ServerWorld world = open()) {
            load(world, away);
            assertEquals(List.of(new ItemEntities.Item("t:pear", 1)), world.itemEntities());
        }
        try (ServerWorld world = open()) {
            load(world, loaded);
            load(world, away);
            assertEquals(2, world.itemEntities().size(), "Nothing was lost or doubled");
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
}
