package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockDefinition;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.RelativeFace;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.SpawnFinder;

import lombok.NonNull;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Tests for doors on the server: a player places both halves at once, opens and closes a door with
 * the place button, sneaks to place against it, and breaks it whole; the server opens and closes
 * doors by position; and listeners such as navigation are told opening apart from editing.
 */
class TestServerDoors {
    /** Where the world saves players' files. */
    @TempDir Path saveFolder;

    /** Who declares the nodes in these tests. */
    private static final String OWNER = "TestServerDoors";

    /** Stone. */
    private static final String STONE = "t:stone";

    /** Dirt. */
    private static final String DIRT = "t:dirt";

    /** A door. */
    private static final String DOOR = "t:door";

    /** A closed door's panel, facing north. */
    private static final BlockShape PANEL = BlockShape.of(0, 0, 13, 16, 16, 16);

    /** Declare the nodes. */
    @BeforeAll
    static void declare() throws Exception {
        ServerFixtures.declarePermissions(OWNER);
    }

    /** Forget the nodes. */
    @AfterAll
    static void forget() {
        ServerFixtures.forgetPermissions(OWNER);
    }

    /** What a listener heard. */
    private static final class Heard implements ServerWorld.ChunkListener {
        /** Cells changed, as x, y and z. */
        final List<List<Integer>> changed = new ArrayList<>();

        /** Cells only opened or closed. */
        final List<List<Integer>> toggled = new ArrayList<>();

        /** The open state of the door at the toggled cells, read from the snapshots given. */
        final List<String> toggledOpen = new ArrayList<>();

        @Override
        public void chunkLoaded(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
            // Nothing to keep
        }

        @Override
        public void chunkUnloaded(@NonNull ChunkPos pos) {
            // Nothing to drop
        }

        @Override
        public void blocksChanged(
                @NonNull Map<ChunkPos, Chunk> chunks, @NonNull List<int[]> cells) {
            for (int[] at : cells) {
                changed.add(List.of(at[0], at[1], at[2]));
            }
        }

        @Override
        public void blocksToggled(
                @NonNull Map<ChunkPos, Chunk> chunks, @NonNull List<int[]> cells) {
            for (int[] at : cells) {
                toggled.add(List.of(at[0], at[1], at[2]));
                final Chunk chunk = chunks.get(ChunkPos.containing(at[0], at[1], at[2]));
                final Block block =
                        chunk.getBlock(
                                Math.floorMod(at[0], World.CHUNK_SIZE),
                                Math.floorMod(at[1], World.CHUNK_SIZE),
                                Math.floorMod(at[2], World.CHUNK_SIZE));
                toggledOpen.add(STATES.value(STATES.id(block), OrientKind.KEY_OPEN));
            }
        }

        /** Forget what was heard. */
        void clear() {
            changed.clear();
            toggled.clear();
            toggledOpen.clear();
        }
    }

    /** The blocks' states. */
    private static final StateTable STATES =
            StateTable.of(
                    Map.of(
                            STONE,
                            new BlockDefinition("t", "stone", null, List.of()),
                            DIRT,
                            new BlockDefinition("t", "dirt", null, List.of()),
                            DOOR,
                            new BlockDefinition(
                                    "t",
                                    "door",
                                    null,
                                    List.of("door"),
                                    PANEL,
                                    Medium.AIR,
                                    BreakRule.DEFAULT,
                                    new BlockDefinition.States(
                                            new StateList(
                                                    List.of(
                                                            OrientKind.KEY_FACING,
                                                            OrientKind.KEY_HALF,
                                                            OrientKind.KEY_HINGE,
                                                            OrientKind.KEY_OPEN),
                                                    List.of(
                                                            OrientKind.SIDES,
                                                            OrientKind.DOOR_HALVES,
                                                            OrientKind.HINGES,
                                                            OrientKind.OPEN_VALUES)),
                                            OrientKind.DOOR,
                                            Map.of(
                                                    OrientKind.LEFT,
                                                    PANEL,
                                                    OrientKind.RIGHT,
                                                    PANEL,
                                                    OrientKind.UPPER,
                                                    PANEL),
                                            PlaceKind.DOOR),
                                    null,
                                    0,
                                    1 << RelativeFace.DOWN.face())));

    /**
     * Place a door, open and close it by the place button and by position, sneak to place against
     * it, and break it.
     */
    @Test
    void testDoor() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(
                        saveFolder,
                        "world",
                        TestServerWorld.emptyWorld(),
                        spawn,
                        2,
                        0,
                        BlockShapes.of(STATES))) {
            world.setItems(List.of(STONE, DIRT, DOOR));
            world.setPlacing(new Placing(Set.of(STONE, DIRT, DOOR), Set.of(), STATES));
            world.setHardness(
                    new Hardness(Map.of(DOOR, new BreakRule(BreakRule.BREAK, 0, 32)), Set.of()));
            final Heard heard = new Heard();
            world.addListener(heard);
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
            // Standing at 0.5, 64, 0.5 with the eyes at 65.62: a wall three blocks north, and a
            // step for the door to stand on in front of it
            tickUntil(world, () -> player.sent.contains(ChunkPos.containing(0, 64, 0)));
            world.post(() -> world.setBlock(0, 65, -3, new Block(STONE, null)));
            world.post(() -> world.setBlock(0, 64, -2, new Block(STONE, null)));
            world.post(() -> world.setHotbarSlot(player, 0, DOOR));
            world.post(() -> world.setHotbarSlot(player, 1, DIRT));
            world.post(() -> world.give(player, DOOR, 1));
            world.frame();
            heard.clear();

            // Against the wall's face, looking north: both halves at once, one item
            press(world, player, PlayerInput.PLACE, 0);
            assertEquals(
                    STATES.block(DOOR, "facing=north,half=lower,hinge=left,open=false"),
                    block(world, 0, 65, -2));
            assertEquals(
                    STATES.block(DOOR, "facing=north,half=upper,hinge=left,open=false"),
                    block(world, 0, 66, -2));
            assertEquals(0, player.inventory.count(DOOR));
            final BlockChanges placed = lastChanges(client);
            assertEquals(List.of(0, 65, -2, 0, 66, -2), placed.getPositions());
            assertTrue(heard.changed.contains(List.of(0, 65, -2)), "placing is an edit");
            assertTrue(heard.changed.contains(List.of(0, 66, -2)));
            assertTrue(heard.toggled.isEmpty());
            heard.clear();

            // The place button on the door opens it, whatever is selected, without an edit
            skip(world, Placing.REPEAT_FRAMES);
            final long opened = press(world, player, PlayerInput.PLACE, 1);
            assertTrue(world.doorOpen(0, 65, -2));
            assertTrue(world.doorOpen(0, 66, -2), "both halves");
            assertEquals(opened, lastChanges(client).getFrame());
            assertEquals(List.of(0, 65, -2, 0, 66, -2), lastChanges(client).getPositions());
            assertTrue(heard.changed.isEmpty(), "opening isn't an edit: " + heard.changed);
            assertEquals(List.of(List.of(0, 65, -2), List.of(0, 66, -2)), heard.toggled);
            assertEquals(List.of("true", "true"), heard.toggledOpen, "seen in the snapshot");
            heard.clear();

            // By position, as a creature would
            world.post(() -> assertTrue(world.setDoorOpen(0, 66, -2, false)));
            world.frame();
            assertFalse(world.doorOpen(0, 65, -2));
            assertEquals(2, heard.toggled.size());
            world.post(() -> assertFalse(world.setDoorOpen(0, 65, -2, false), "already shut"));
            world.post(() -> assertFalse(world.toggleDoor(0, 64, -2), "stone isn't a door"));
            world.frame();
            heard.clear();

            // Sneaking places against the door instead, here behind the player's own cell
            world.post(() -> world.setGameMode(player, GameMode.CREATIVE));
            world.frame();
            skip(world, Placing.REPEAT_FRAMES);
            press(world, player, PlayerInput.PLACE | PlayerInput.DOWN, 1);
            assertFalse(world.doorOpen(0, 65, -2));
            assertEquals(new Block(DIRT, null), block(world, 0, 65, -1));
            world.post(() -> world.setBlock(0, 65, -1, World.AIR));
            world.frame();

            // Breaking the lower half takes the upper with it
            press(world, player, PlayerInput.USE, 0);
            assertEquals(World.AIR, block(world, 0, 65, -2));
            assertEquals(World.AIR, block(world, 0, 66, -2));

            // No room above: refused
            world.post(() -> world.setBlock(0, 66, -2, new Block(STONE, null)));
            world.frame();
            skip(world, Placing.REPEAT_FRAMES);
            press(world, player, 0, 0);
            press(world, player, PlayerInput.PLACE, 0);
            assertEquals(World.AIR, block(world, 0, 65, -2));
        }
    }

    /**
     * Run a frame where the player presses buttons, looking level to the north.
     *
     * @param world The world.
     * @param player The player.
     * @param buttons The buttons.
     * @param slot The hotbar slot selected.
     * @return The frame.
     */
    private static long press(ServerWorld world, ServerPlayer player, int buttons, int slot) {
        final long frame = world.getFrames();
        player.inputs.offer(frame, frame, new PlayerInput(buttons, 0, 0, slot));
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

    /**
     * Run frames until a condition holds, failing after a while.
     *
     * @param world The world.
     * @param done The condition.
     * @throws InterruptedException If interrupted while waiting.
     */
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
