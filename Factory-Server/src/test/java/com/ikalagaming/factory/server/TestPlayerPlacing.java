package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.SpawnFinder;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Tests for players placing blocks on the server. */
class TestPlayerPlacing {
    /** Where the world saves players' files. */
    @TempDir Path saveFolder;

    /** Who declares the nodes in these tests. */
    private static final String OWNER = "TestPlayerPlacing";

    /** The world's ground. */
    private static final String STONE = "t:stone";

    /** A block to place. */
    private static final String DIRT = "t:dirt";

    /** Declare the permission nodes. */
    @BeforeAll
    static void declare() throws Exception {
        ServerFixtures.declarePermissions(OWNER);
    }

    /** Forget the nodes. */
    @AfterAll
    static void forget() {
        ServerFixtures.forgetPermissions(OWNER);
    }

    /**
     * A survival player looking level at a wall places the selected block against it, one item
     * each, no faster than the repeat, never into themselves, and is told each place was answered.
     */
    @Test
    void testPlacing() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(
                        saveFolder,
                        "world",
                        TestServerWorld.emptyWorld(),
                        spawn,
                        2,
                        0,
                        BlockShapes.of(Map.of(STONE, BlockShape.FULL, DIRT, BlockShape.FULL)))) {
            world.setItems(List.of(STONE, DIRT));
            world.setPlacing(new Placing(Set.of(STONE, DIRT), Set.of()));
            final Accounts.Account account =
                    world.getAccess()
                            .accounts()
                            .register(
                                    "Owner",
                                    new byte[] {1},
                                    Accounts.Role.OWNER,
                                    false,
                                    Clock.systemUTC());
            final Recorder client = new Recorder();
            final ServerPlayer[] joined = new ServerPlayer[1];
            world.post(() -> joined[0] = world.join(account, client));
            world.frame();
            final ServerPlayer player = joined[0];
            // Standing at 0.5, 64, 0.5 with the eyes at 65.62: a wall three blocks north
            final ChunkPos here = ChunkPos.containing(0, 64, 0);
            tickUntil(world, () -> player.sent.contains(here));
            world.post(() -> world.setBlock(0, 65, -3, new Block(STONE, null)));
            world.post(() -> world.setHotbarSlot(player, 3, DIRT));
            world.frame();

            // None held: refused, but answered
            long frame = place(world, player, 3);
            assertEquals(World.AIR, block(world, 0, 65, -2));
            assertEquals(frame, lastAnswer(client));

            world.post(() -> world.give(player, DIRT, 2));
            world.frame();
            // Too soon after the last
            frame = place(world, player, 3);
            assertEquals(World.AIR, block(world, 0, 65, -2));
            skip(world, Placing.REPEAT_FRAMES);
            frame = place(world, player, 3);
            assertEquals(new Block(DIRT, null), block(world, 0, 65, -2));
            assertEquals(1, player.inventory.count(DIRT));
            final BlockChanges changes = lastChanges(client);
            assertEquals(frame, changes.getFrame());
            assertEquals(List.of(0, 65, -2), changes.getPositions());
            assertEquals(List.of(DIRT), changes.getBlocks());
            assertEquals(frame, lastAnswer(client));
            assertTrue(
                    client.sent.indexOf(changes)
                            < client.sent.lastIndexOf(
                                    client.sent.stream()
                                            .filter(BlockActionsAnswered.class::isInstance)
                                            .toList()
                                            .getLast()),
                    "The changes come before the answer");

            // An empty slot places nothing
            skip(world, Placing.REPEAT_FRAMES);
            place(world, player, 4);
            assertEquals(World.AIR, block(world, 0, 65, -1));

            // Against the placed block, then not into the player
            skip(world, Placing.REPEAT_FRAMES);
            place(world, player, 3);
            assertEquals(new Block(DIRT, null), block(world, 0, 65, -1));
            assertEquals(0, player.inventory.count(DIRT));
            world.post(() -> world.setGameMode(player, GameMode.CREATIVE));
            world.frame();
            skip(world, Placing.REPEAT_FRAMES);
            place(world, player, 3);
            assertEquals(World.AIR, block(world, 0, 65, 0), "Would be inside the player");

            // Creative places with none held
            world.post(() -> world.setBlock(0, 65, -1, World.AIR));
            world.frame();
            skip(world, Placing.REPEAT_FRAMES);
            place(world, player, 3);
            assertEquals(new Block(DIRT, null), block(world, 0, 65, -1));
            assertEquals(0, player.inventory.count(DIRT));

            // Spectators don't
            world.post(() -> world.setBlock(0, 65, -1, World.AIR));
            world.post(() -> world.setGameMode(player, GameMode.SPECTATOR));
            world.frame();
            skip(world, Placing.REPEAT_FRAMES);
            place(world, player, 3);
            assertEquals(World.AIR, block(world, 0, 65, -1));
        }
    }

    /**
     * Run a frame where the player presses place, looking level to the north.
     *
     * @param world The world.
     * @param player The player.
     * @param slot The hotbar slot selected.
     * @return The frame.
     */
    private static long place(ServerWorld world, ServerPlayer player, int slot) {
        final long frame = world.getFrames();
        player.inputs.offer(frame, frame, new PlayerInput(PlayerInput.PLACE, 0, 0, slot));
        world.frame();
        return frame;
    }

    /**
     * Run frames with nothing pressed.
     *
     * @param world The world.
     * @param count How many.
     */
    private static void skip(ServerWorld world, int count) {
        for (int i = 0; i < count; ++i) {
            world.frame();
        }
    }

    /**
     * A loaded block.
     *
     * @param world The world.
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The block.
     */
    private static Block block(ServerWorld world, int x, int y, int z) {
        final Chunk chunk = world.loadedChunk(ChunkPos.containing(x, y, z)).orElseThrow();
        return chunk.getBlock(
                Math.floorMod(x, World.CHUNK_SIZE),
                Math.floorMod(y, World.CHUNK_SIZE),
                Math.floorMod(z, World.CHUNK_SIZE));
    }

    /**
     * The frame of the last answer a client got.
     *
     * @param client The client.
     * @return The frame.
     */
    private static long lastAnswer(Recorder client) {
        return client.sent.stream()
                .filter(BlockActionsAnswered.class::isInstance)
                .map(BlockActionsAnswered.class::cast)
                .toList()
                .getLast()
                .getFrame();
    }

    /**
     * The last block changes a client got.
     *
     * @param client The client.
     * @return The changes.
     */
    private static BlockChanges lastChanges(Recorder client) {
        return client.sent.stream()
                .filter(BlockChanges.class::isInstance)
                .map(BlockChanges.class::cast)
                .toList()
                .getLast();
    }

    /** Run frames until a condition holds, failing after a while. */
    private static void tickUntil(ServerWorld world, java.util.function.BooleanSupplier done)
            throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out");
            }
            world.frame();
            Thread.sleep(1);
        }
    }
}
