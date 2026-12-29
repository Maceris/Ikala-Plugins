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
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.BlockShape;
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
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.EvalCache;
import com.ikalagaming.factory.world.gen.density.Interval;

import lombok.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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

    /**
     * Run frames until a player has every chunk around the corner at 0, 64, 0. A block set in a
     * chunk that hasn't loaded is lost, and a player is only told about chunks they have, so tests
     * that build around the spawn wait for these first.
     *
     * @param world The world.
     * @param player The player.
     * @throws InterruptedException If interrupted while waiting.
     */
    static void awaitSpawnChunks(ServerWorld world, ServerPlayer player)
            throws InterruptedException {
        final Set<ChunkPos> around = new HashSet<>();
        for (int corner = 0; corner < 8; ++corner) {
            around.add(
                    ChunkPos.containing(-(corner & 1), 64 - (corner >> 1 & 1), -(corner >> 2 & 1)));
        }
        tickUntil(world, () -> player.sent.containsAll(around));
    }

    /** Where a road with ends runs, in a line of {@link WorldGenerator#describeRoads}. */
    private static final java.util.regex.Pattern ROUTE =
            java.util.regex.Pattern.compile(
                    "from (-?\\d+) -?\\d+ (-?\\d+) to (-?\\d+) -?\\d+ (-?\\d+) \\(");

    /** How many points along a road are tried for a chunk it changes. */
    private static final int ROAD_TRIES = 16;

    /** How far each way from the origin roads are looked for, in blocks. */
    private static final int ROAD_AREA = 1024;

    /**
     * A flat world, solid below y 0, with a post in each 512 block cell and a road between
     * neighboring posts.
     */
    static WorldGenerator roadWorld() {
        Map<Kind, Map<String, String>> files = new EnumMap<>(Kind.class);
        files.computeIfAbsent(Kind.PARAMETER, k -> new TreeMap<>()).put("t:p", "{density:0.0}");
        files.computeIfAbsent(Kind.BIOME, k -> new TreeMap<>())
                .put("t:plain", "{climate:{p:[D;-1.0,1.0]}}");
        files.computeIfAbsent(Kind.TEMPLATE, k -> new TreeMap<>())
                .put(
                        "t:post",
                        "{ground:1, palette:[N;{key:\"s\", block:\"t:stone\"},"
                                + " {key:\"#\", block:\"t:post\"}],"
                                + " layers:[N;{rows:[T;\"sss\",\"sss\",\"sss\"]},"
                                + " {rows:[T;\"   \",\" # \",\"   \"]}]}");
        files.computeIfAbsent(Kind.STRUCTURE, k -> new TreeMap<>())
                .put(
                        "t:post",
                        "{type:\"template\", template:\"t:post\", rotation:\"none\","
                                + " anchor:{min_air:3, max_step:2}, clearance:1}");
        files.computeIfAbsent(Kind.STRUCTURE_SET, k -> new TreeMap<>())
                .put(
                        "t:posts",
                        "{structures:[N;{id:\"t:post\"}], spacing:512, separation:128,"
                                + " chance:1.0, biomes:[T;\"t:plain\"], y_range:[I;-64,128]}");
        files.computeIfAbsent(Kind.ROAD, k -> new TreeMap<>())
                .put(
                        "t:road",
                        "{sites:[T;\"t:posts\"], link:\"neighbors\", max_length:1200, width:3,"
                                + " surface:\"t:road\", edge:\"t:edge\", fill:\"t:dirt\","
                                + " max_grade:0.1}");
        files.computeIfAbsent(Kind.WORLD_TYPE, k -> new TreeMap<>())
                .put(
                        "t:world",
                        "{default_block:\"t:stone\", parameters:[T;\"t:p\"],"
                                + " biomes:[T;\"t:plain\"], fallback_biome:\"t:plain\","
                                + " density:{type:\"neg\", arg:{type:\"axis\", axis:\"y\"}}}");
        WorldgenCompiler compiler = new WorldgenCompiler(WorldgenData.fromText(files), 1, null);
        WorldType type =
                compiler.worldType("t:world", null)
                        .orElseThrow(() -> new AssertionError(compiler.getDiagnostics()));
        assertFalse(compiler.hasErrors(), () -> compiler.getDiagnostics().toString());
        return new WorldGenerator(type, 1);
    }

    /**
     * A chunk a road changes in the road world.
     *
     * @param reference A road world's generator, which routes the roads.
     * @return The chunk.
     */
    static ChunkPos roadChunk(WorldGenerator reference) {
        for (String line :
                reference.describeRoads(-ROAD_AREA, -ROAD_AREA, ROAD_AREA, ROAD_AREA, ROAD_AREA)) {
            final java.util.regex.Matcher route = ROUTE.matcher(line);
            if (!route.find()) {
                continue;
            }
            final long x0 = Long.parseLong(route.group(1));
            final long z0 = Long.parseLong(route.group(2));
            final long x1 = Long.parseLong(route.group(3));
            final long z1 = Long.parseLong(route.group(4));
            for (int i = 1; i < ROAD_TRIES; ++i) {
                final double t = (double) i / ROAD_TRIES;
                final ChunkPos pos =
                        ChunkPos.containing(
                                Math.round(x0 + (x1 - x0) * t), -1, Math.round(z0 + (z1 - z0) * t));
                if (reference.generate(pos).contentHash()
                        != reference.generateWithoutRoads(pos).contentHash()) {
                    return pos;
                }
            }
        }
        throw new AssertionError("No chunk a road changes, so this tests nothing");
    }

    /**
     * The blocks of a chunk that differ between two versions of it.
     *
     * @param before One version.
     * @param after The other.
     * @return Each differing block, as x, y and z within the chunk.
     */
    static List<int[]> differences(Chunk before, Chunk after) {
        final List<int[]> out = new java.util.ArrayList<>();
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    if (!before.getBlock(x, y, z).equals(after.getBlock(x, y, z))) {
                        out.add(new int[] {x, y, z});
                    }
                }
            }
        }
        return out;
    }

    /**
     * A chunk whose roads take time to route comes at once without them; once they are routed they
     * are laid, except where someone changed a block first.
     */
    @Test
    void testRoadsComeAfterTheChunk() throws Exception {
        final WorldGenerator reference = roadWorld();
        final ChunkPos pos = roadChunk(reference);
        final Chunk before = reference.generateWithoutRoads(pos);
        final Chunk after = reference.generate(pos);
        final List<int[]> road = differences(before, after);
        assertTrue(road.size() > 1, "The road changes too little to test with");
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", roadWorld(), spawn, 2, 0)) {
            final Chunk first = world.chunk(pos).get(30, TimeUnit.SECONDS);
            assertEquals(before.contentHash(), first.contentHash(), "It came with its roads");

            // Someone builds where the road will go before it comes
            final int[] kept = road.getFirst();
            final Block glass = new Block("t:glass", null);
            world.post(
                    () ->
                            world.setBlock(
                                    (int) pos.blockX() + kept[0],
                                    (int) pos.blockY() + kept[1],
                                    (int) pos.blockZ() + kept[2],
                                    glass));
            final int[] laid = road.getLast();
            final Block expected = after.getBlock(laid[0], laid[1], laid[2]);
            tickUntil(
                    world,
                    () ->
                            world.loadedChunk(pos)
                                    .map(
                                            c ->
                                                    expected.equals(
                                                            c.getBlock(laid[0], laid[1], laid[2])))
                                    .orElse(false));
            final Chunk now = world.loadedChunk(pos).orElseThrow();
            assertEquals(glass, now.getBlock(kept[0], kept[1], kept[2]), "The road built over it");
            for (int[] at : road.subList(1, road.size())) {
                assertEquals(
                        after.getBlock(at[0], at[1], at[2]),
                        now.getBlock(at[0], at[1], at[2]),
                        "At " + at[0] + " " + at[1] + " " + at[2]);
            }
        }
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

    /**
     * Terrain that can't be worked out.
     *
     * @param tries Counts how often it was tried.
     */
    private record Broken(@NonNull AtomicInteger tries) implements DensityNode {
        /** Count a try, and fail. */
        private IllegalStateException fail() {
            tries.incrementAndGet();
            return new IllegalStateException("This terrain is broken on purpose");
        }

        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            throw fail();
        }

        @Override
        public Interval bounds(@NonNull Box box) {
            throw fail();
        }

        @Override
        public int axes() {
            return ALL;
        }

        @Override
        public String type() {
            return "broken";
        }

        @Override
        public List<DensityNode> children() {
            return List.of();
        }
    }

    /**
     * A chunk that can't be made isn't asked for again until it is time to retry, rather than for
     * every player near it on every tick.
     */
    @Test
    void testFailedChunksWaitForTheirRetry() throws Exception {
        final AtomicInteger tries = new AtomicInteger();
        final WorldType type = emptyWorld().getWorldType();
        final WorldGenerator generator =
                new WorldGenerator(
                        new WorldType(
                                type.id(),
                                new Broken(tries),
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
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", generator, spawn, 4, 0)) {
            // Few enough to be asked for all at once
            world.setViewRadius(1, 1);
            final ServerPlayer[] players = new ServerPlayer[1];
            world.post(
                    () -> {
                        players[0] = world.join("Tester", new Recorder());
                        world.setGameMode(players[0], GameMode.SPECTATOR);
                    });
            world.frame();
            final ServerPlayer player = players[0];
            final long[] asked = {world.upkeeps()};
            tickUntil(
                    world,
                    () -> {
                        if (!player.pending.isEmpty()) {
                            asked[0] = world.upkeeps();
                        }
                        return tries.get() > 0 && world.upkeeps() > asked[0] + 2;
                    });
            final int first = tries.get();
            final long failed = world.upkeeps();
            while (world.upkeeps() < failed + 5) {
                world.frame();
                assertTrue(player.pending.isEmpty(), "asked again for " + player.pending);
            }
            assertEquals(first, tries.get());
            tickUntil(world, () -> tries.get() > first);
            assertTrue(world.upkeeps() > failed + 5);
            assertTrue(player.sent.isEmpty());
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
                    (2 * ServerWorld.DEFAULT_VIEW_RADIUS + 1)
                            * (2 * ServerWorld.DEFAULT_VIEW_RADIUS + 1)
                            * (2 * ServerWorld.DEFAULT_VERTICAL_RADIUS + 1);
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
            int width = 2 * ServerWorld.DEFAULT_VIEW_RADIUS + 1;
            int height = 2 * ServerWorld.DEFAULT_VERTICAL_RADIUS + 1;
            int dropped = (10 - ServerWorld.DROP_MARGIN) * width * height;
            tickUntil(world, () -> client.count(ChunkUnload.class) >= dropped);
            world.frame();
            assertEquals(dropped, client.count(ChunkUnload.class));
        }
    }

    /**
     * Chunks just past a player's view stay loaded for as long as their client keeps them, since
     * the client isn't sent them again when the player walks back.
     */
    @Test
    void testChunksKeptByAClientStayLoaded() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", emptyWorld(), spawn, 4, 0)) {
            final Recorder client = new Recorder();
            world.post(() -> world.setGameMode(world.join("Tester", client), GameMode.SPECTATOR));
            world.setViewRadius(1, 1);
            tickUntil(world, () -> client.count(ChunkData.class) >= 27);
            final ServerPlayer player = world.players().iterator().next();
            world.post(() -> world.teleport(player, World.CHUNK_SIZE + 0.5, 64, 0.5));
            tickUntil(world, () -> client.count(ChunkData.class) >= 36);
            assertEquals(0, client.count(ChunkUnload.class));
            for (long i = 0; i < 2 * ServerWorld.IDLE_TICKS; ++i) {
                world.upkeep();
            }
            assertEquals(36, player.sent.size());
            for (ChunkPos pos : player.sent) {
                assertTrue(world.loadedChunk(pos).isPresent(), pos + " was unloaded");
            }
        }
    }

    @Test
    void testViewRadiusChangesWhatIsSent() throws Exception {
        SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world = new ServerWorld(saveFolder, "world", emptyWorld(), spawn, 4, 0)) {
            Recorder client = new Recorder();
            world.post(() -> world.setGameMode(world.join("Tester", client), GameMode.SPECTATOR));
            int vertical = 2 * ServerWorld.DEFAULT_VERTICAL_RADIUS + 1;
            int wide = 2 * (ServerWorld.DEFAULT_VIEW_RADIUS + 2) + 1;
            tickUntil(world, () -> client.count(ChunkData.class) > 0);

            // Wider: the ring the view gains is sent too
            world.post(
                    () ->
                            world.setViewRadius(
                                    ServerWorld.DEFAULT_VIEW_RADIUS + 2,
                                    ServerWorld.DEFAULT_VERTICAL_RADIUS));
            int all = wide * wide * vertical;
            tickUntil(world, () -> client.count(ChunkData.class) >= all);
            world.frame();
            assertEquals(all, client.count(ChunkData.class));

            // Narrower: what is more than a chunk past the new view is dropped
            world.post(() -> world.setViewRadius(2, 1));
            int keptWide = 2 * (2 + ServerWorld.DROP_MARGIN) + 1;
            int kept = keptWide * keptWide * (2 * (1 + ServerWorld.DROP_MARGIN) + 1);
            tickUntil(world, () -> client.count(ChunkUnload.class) >= all - kept);
            world.frame();
            assertEquals(all - kept, client.count(ChunkUnload.class));
            assertEquals(2, world.viewRadius());
            assertEquals(1, world.verticalRadius());

            // Kept within its bounds
            world.post(() -> world.setViewRadius(1000, 0));
            tickUntil(world, () -> world.viewRadius() == ServerWorld.MAX_VIEW_RADIUS);
            assertEquals(1, world.verticalRadius());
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
    void testOtherPlayersSent() {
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
