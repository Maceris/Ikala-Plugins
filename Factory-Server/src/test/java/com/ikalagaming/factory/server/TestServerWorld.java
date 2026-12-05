package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.ChunkData;
import com.ikalagaming.factory.networking.request.clientbound.ChunkUnload;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.networking.request.clientbound.PlayerLook;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.networking.request.clientbound.TimeUpdate;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.server.nav.NavBlocks;
import com.ikalagaming.factory.server.nav.Navigation;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.WorldClock;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.factory.world.gen.WorldGenerator;
import com.ikalagaming.factory.world.gen.WorldType;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** Tests for a world open on the server. */
class TestServerWorld {
    /** Where the world would save; worlds here never write to it. */
    @TempDir Path saveFolder;

    /** An empty world: air everywhere. */
    static WorldGenerator emptyWorld() {
        Map<Kind, Map<String, String>> files = new EnumMap<>(Kind.class);
        files.computeIfAbsent(Kind.PARAMETER, k -> new TreeMap<>()).put("t:p", "{density:0.0}");
        files.computeIfAbsent(Kind.BIOME, k -> new TreeMap<>())
                .put("t:plain", "{climate:{p:[D;-1.0,1.0]}}");
        files.computeIfAbsent(Kind.WORLD_TYPE, k -> new TreeMap<>())
                .put(
                        "t:world",
                        "{default_block:\"t:stone\", parameters:[T;\"t:p\"],"
                                + " biomes:[T;\"t:plain\"], fallback_biome:\"t:plain\","
                                + " density:{type:\"constant\", value:-1.0}}");
        WorldgenCompiler compiler = new WorldgenCompiler(WorldgenData.fromText(files), 1, null);
        WorldType type =
                compiler.worldType("t:world", null)
                        .orElseThrow(() -> new AssertionError(compiler.getDiagnostics()));
        return new WorldGenerator(type, 1);
    }

    @Test
    void testChunksGenerateWithPlatform() throws Exception {
        WorldGenerator generator = emptyWorld();
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", generator, spawn, 2, 0)) {
            ChunkPos below = ChunkPos.containing(0, 63, 0);
            Chunk chunk = world.chunk(below).get(30, TimeUnit.SECONDS);

            assertEquals(generator.getWorldType().defaultBlock(), chunk.getBlock(0, 63 & 15, 0));
            assertEquals(World.AIR, chunk.getBlock(0, 0, 0));
            assertTrue(world.loadedChunk(below).isPresent());
            assertEquals(1, world.loadedChunkCount());

            // Somewhere else is only air
            Chunk far = world.chunk(new ChunkPos(10, 10, 10)).get(30, TimeUnit.SECONDS);
            assertTrue(far.isUniform());

            assertTrue(world.unload(below));
            assertFalse(world.loadedChunk(below).isPresent());
            assertFalse(world.unload(below));

            // The first world tick runs in the first world frame to end at or after one tick's
            // time, one world frame to each frame at the normal rate
            final int firstTickFrame =
                    Math.ceilDiv(1000, WorldClock.NORMAL_RATE * Frames.FRAME_MILLIS);
            long time = world.getTime();
            for (int i = 1; i < firstTickFrame; ++i) {
                world.frame();
            }
            assertEquals(0, world.getTicks());
            world.frame();
            assertEquals(1, world.getTicks());
            assertEquals(time + 1, world.getTime());
        }
    }

    /** Tick until a condition holds, failing after a while. */
    private static void tickUntil(ServerWorld world, java.util.function.BooleanSupplier done)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out");
            }
            world.frame();
            Thread.sleep(1);
        }
    }

    @Test
    void testStreamsNearestFirstAndDropsBehind() throws Exception {
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", emptyWorld(), spawn, 4, 0)) {
            Recorder client = new Recorder();
            // A spectator hovers, so the player stays in the chunk they started in
            world.post(() -> world.setGameMode(world.join("Tester", client), GameMode.SPECTATOR));
            int all =
                    (2 * ServerWorld.VIEW_RADIUS + 1)
                            * (2 * ServerWorld.VIEW_RADIUS + 1)
                            * (2 * ServerWorld.VERTICAL_RADIUS + 1);
            tickUntil(world, () -> client.count(ChunkData.class) >= all);

            Joined joined = (Joined) client.sent.getFirst();
            assertEquals(0.5, joined.getX());
            assertEquals(64.0, joined.getY());
            TimeUpdate time = (TimeUpdate) client.sent.get(1);
            assertEquals(Server.TICKS_PER_SECOND, time.getTicksPerSecond());
            ChunkData first =
                    (ChunkData)
                            client.sent.stream()
                                    .filter(ChunkData.class::isInstance)
                                    .findFirst()
                                    .orElseThrow();
            // Chunks are asked for nearest first; threads finish in any order, so the first to
            // arrive is one of the nearest
            long dy = first.getY() - 4L;
            assertTrue(
                    first.getX() * (long) first.getX()
                                    + dy * dy
                                    + first.getZ() * (long) first.getZ()
                            <= 4);
            assertEquals(all, client.count(ChunkData.class));

            // Move 10 chunks east: the chunks more than a chunk past the view behind are dropped
            ServerPlayer player = world.players().iterator().next();
            world.post(() -> world.teleport(player, 160.5, 64, 0.5));
            int width = 2 * ServerWorld.VIEW_RADIUS + 1;
            int height = 2 * ServerWorld.VERTICAL_RADIUS + 1;
            int dropped = (10 - ServerWorld.DROP_MARGIN) * width * height;
            tickUntil(world, () -> client.count(ChunkUnload.class) >= dropped);
            world.frame();
            assertEquals(dropped, client.count(ChunkUnload.class));
        }
    }

    /**
     * The newest state a client was sent.
     *
     * @param client The client.
     * @return The state.
     */
    private static PlayerState newestState(Recorder client) {
        PlayerState newest = null;
        for (Request request : client.sent) {
            if (request instanceof PlayerState state) {
                newest = state;
            }
        }
        return newest;
    }

    /**
     * The looks a client was sent, by entity, in order.
     *
     * @param client The client.
     * @return The entities.
     */
    private static List<Long> looksSent(Recorder client) {
        return client.sent.stream()
                .filter(PlayerLook.class::isInstance)
                .map(r -> ((PlayerLook) r).getEntity())
                .toList();
    }

    /**
     * Players near each other are in each other's states, and are sent each other's looks once,
     * again when one changes, and again when they come back after leaving range.
     */
    @Test
    void testOtherPlayersSent() throws Exception {
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", emptyWorld(), spawn, 2, 0)) {
            Recorder first = new Recorder();
            Recorder second = new Recorder();
            final ServerPlayer[] players = new ServerPlayer[2];
            world.post(
                    () -> {
                        players[0] = world.join("First", first);
                        players[1] = world.join("Second", second);
                        world.setGameMode(players[0], GameMode.SPECTATOR);
                        world.setGameMode(players[1], GameMode.SPECTATOR);
                    });
            world.frame();
            world.frame();
            final long one = players[0].getEntity();
            final long two = players[1].getEntity();
            assertEquals(one, ((Joined) first.sent.getFirst()).getEntity());
            PlayerState state = newestState(first);
            assertEquals(1, state.getOthers().size());
            assertEquals(two, state.getOthers().getFirst().entity());
            assertEquals(List.of(one, two), looksSent(first).stream().sorted().toList());
            PlayerLook look =
                    (PlayerLook)
                            first.sent.stream()
                                    .filter(PlayerLook.class::isInstance)
                                    .findFirst()
                                    .orElseThrow();
            assertEquals(ServerWorld.DEFAULT_DESIGN, look.appearance().design());

            world.post(() -> world.setAppearance(players[1], Appearance.of("t:design/other")));
            world.frame();
            assertEquals(3, looksSent(first).size(), "a changed look is sent again");

            world.post(() -> world.teleport(players[1], 16 * 20.5, 64, 0.5));
            world.frame();
            assertEquals(List.of(), newestState(first).getOthers());
            world.post(() -> world.teleport(players[1], 1.5, 64, 0.5));
            world.frame();
            assertEquals(1, newestState(first).getOthers().size());
            assertEquals(4, looksSent(first).size(), "coming back sends the look again");
        }
    }

    /**
     * A block changed between frames goes to the players who have its chunk, stamped with the frame
     * before, since the next frame's movement already sees it.
     */
    @Test
    void testBlockChangesStamped() throws Exception {
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", emptyWorld(), spawn, 2, 0)) {
            Recorder client = new Recorder();
            world.post(() -> world.setGameMode(world.join("Tester", client), GameMode.SPECTATOR));
            ChunkPos below = ChunkPos.containing(0, 63, 0);
            tickUntil(
                    world,
                    () ->
                            client.sent.stream()
                                    .anyMatch(
                                            r ->
                                                    r instanceof ChunkData data
                                                            && data.getX() == below.x()
                                                            && data.getY() == below.y()
                                                            && data.getZ() == below.z()));
            final Block stone = new Block("t:stone", null);
            final boolean[] changed = {false};
            world.post(() -> changed[0] = world.setBlock(0, 63, 0, stone));
            final long frame = world.getFrames();
            world.frame();
            assertTrue(changed[0]);
            assertEquals(stone, world.loadedChunk(below).orElseThrow().getBlock(0, 63 & 15, 0));
            BlockChanges changes =
                    (BlockChanges)
                            client.sent.stream()
                                    .filter(BlockChanges.class::isInstance)
                                    .findFirst()
                                    .orElseThrow();
            assertEquals(frame - 1, changes.getFrame());
            assertEquals(List.of(0, 63, 0), changes.getPositions());
            assertEquals(List.of("t:stone"), changes.getBlocks());
            // A block in a chunk that isn't loaded can't change
            world.post(() -> changed[0] = world.setBlock(100_000, 0, 0, stone));
            world.frame();
            assertFalse(changed[0]);
        }
    }

    /** Listeners hear of loads, changes as unchanging copies, unloads, and the world closing. */
    @Test
    void testChunkListener() throws Exception {
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        final List<ChunkPos> loaded = new CopyOnWriteArrayList<>();
        final List<ChunkPos> unloaded = new CopyOnWriteArrayList<>();
        final List<Map<ChunkPos, Chunk>> changes = new CopyOnWriteArrayList<>();
        final boolean[] closed = {false};
        final ServerWorld.ChunkListener listener =
                new ServerWorld.ChunkListener() {
                    @Override
                    public void chunkLoaded(ChunkPos pos, Chunk chunk) {
                        loaded.add(pos);
                    }

                    @Override
                    public void chunkUnloaded(ChunkPos pos) {
                        unloaded.add(pos);
                    }

                    @Override
                    public void blocksChanged(Map<ChunkPos, Chunk> chunks, List<int[]> cells) {
                        changes.add(chunks);
                    }

                    @Override
                    public void close() {
                        closed[0] = true;
                    }
                };
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        final Block stone = new Block("t:stone", null);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", emptyWorld(), spawn, 2, 0)) {
            world.addListener(listener);
            world.chunk(pos).get(30, TimeUnit.SECONDS);
            tickUntil(world, () -> loaded.contains(pos));

            world.post(() -> world.setBlock(1, 2, 3, stone));
            world.frame();
            assertEquals(1, changes.size());
            final Chunk first = changes.getFirst().get(pos);
            assertEquals(stone, first.getBlock(1, 2, 3));
            world.post(() -> world.setBlock(1, 2, 4, stone));
            world.frame();
            assertEquals(2, changes.size());
            assertEquals(World.AIR, first.getBlock(1, 2, 4));

            world.post(() -> world.unload(pos));
            world.frame();
            assertEquals(List.of(pos), unloaded);
        }
        assertTrue(closed[0]);
    }

    /** Navigation builds a chunk once its neighbors load, and rebuilds it when a block changes. */
    @Test
    void testNavigationFollowsTheWorld() throws Exception {
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", emptyWorld(), spawn, 2, 0)) {
            final Navigation navigation =
                    new Navigation(
                            NavBlocks.of(Map.of("t:stone", BlockShape.FULL), Map.of()),
                            Runnable::run,
                            world::post);
            world.addListener(navigation);
            final ChunkPos center = new ChunkPos(0, 4, 0);
            for (int dy = -1; dy <= 1; ++dy) {
                for (int dz = -1; dz <= 1; ++dz) {
                    for (int dx = -1; dx <= 1; ++dx) {
                        world.chunk(new ChunkPos(dx, 4 + dy, dz));
                    }
                }
            }
            tickUntil(world, () -> navigation.chunk(center).isPresent());
            assertEquals(0, navigation.chunk(center).orElseThrow().placeCount());

            world.post(() -> world.setBlock(5, 64, 5, new Block("t:stone", null)));
            tickUntil(world, () -> navigation.chunk(center).orElseThrow().placeCount() == 1);
            assertTrue(navigation.chunk(center).orElseThrow().isPlace(5, 1, 5));
        }
    }
}
