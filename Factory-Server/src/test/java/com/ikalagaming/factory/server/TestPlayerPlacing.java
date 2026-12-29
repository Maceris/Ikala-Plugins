package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Breaking;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.ItemEntities;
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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for players placing and breaking blocks on the server. */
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
            TestServerWorld.awaitSpawnChunks(world, player);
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
     * Placing works out the state, and the change carries it; {@code /setblock} takes a state and
     * turns away keys and values the block doesn't have.
     */
    @Test
    void testStates() throws Exception {
        final String ladder = "t:ladder";
        final StateTable states =
                StateTable.of(
                        Map.of(
                                STONE,
                                new BlockDefinition("t", "stone", null, List.of()),
                                ladder,
                                new BlockDefinition(
                                        "t",
                                        "ladder",
                                        null,
                                        List.of(),
                                        BlockShape.of(0, 0, 0, 16, 16, 1),
                                        Medium.AIR,
                                        BreakRule.DEFAULT,
                                        new BlockDefinition.States(
                                                new StateList(
                                                        List.of(OrientKind.KEY_FACING),
                                                        List.of(OrientKind.SIDES)),
                                                OrientKind.FACING,
                                                PlaceKind.FACING_FACE))));
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(
                        saveFolder,
                        "world",
                        TestServerWorld.emptyWorld(),
                        spawn,
                        2,
                        0,
                        BlockShapes.of(states))) {
            world.setItems(List.of(STONE, ladder));
            world.setPlacing(new Placing(Set.of(STONE, ladder), Set.of(), states));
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
            TestServerWorld.awaitSpawnChunks(world, player);
            world.post(() -> world.setBlock(0, 65, -3, new Block(STONE, null)));
            world.post(() -> world.setGameMode(player, GameMode.CREATIVE));
            world.post(() -> world.setHotbarSlot(player, 0, ladder));
            world.frame();

            // Looking north at the wall's south face: the ladder faces north, into the wall
            place(world, player, 0);
            assertEquals(states.block(ladder, "facing=north"), block(world, 0, 65, -2));
            final BlockChanges changes = lastChanges(client);
            assertEquals(List.of("facing=north"), changes.getStates());
            assertEquals(states.block(ladder, "facing=north"), changes.block(0));

            // A state by command, then a value and a key it doesn't have
            world.post(() -> world.chat(player, "/setblock 0 65 -1 ladder[facing=east]"));
            world.frame();
            assertEquals(states.block(ladder, "facing=east"), block(world, 0, 65, -1));
            assertEquals(List.of("facing=east"), lastChanges(client).getStates());
            world.post(() -> world.chat(player, "/setblock 0 65 -1 ladder[facing=up]"));
            world.frame();
            assertTrue(client.last().plain().startsWith("facing can't be up"));
            world.post(() -> world.chat(player, "/setblock 0 65 -1 ladder[colour=red]"));
            world.frame();
            assertEquals("t:ladder has no state colour.", client.last().plain());
            assertEquals(states.block(ladder, "facing=east"), block(world, 0, 65, -1));
            // Without a state, the default; a block without states has no data
            world.post(() -> world.chat(player, "/setblock 0 65 -1 ladder"));
            world.post(() -> world.chat(player, "/setblock 0 66 -1 stone[facing=east]"));
            world.frame();
            assertEquals(states.block(ladder, "facing=north"), block(world, 0, 65, -1));
            assertEquals(World.AIR, block(world, 0, 66, -1));
        }
    }

    /**
     * Stairs follow their neighbors: setting a stair beside one turns that one's corner, players
     * are sent both, and taking the stair away straightens it again.
     */
    @Test
    void testStairsFollowNeighbors() throws Exception {
        final String stairs = "t:stairs";
        final Map<String, BlockShape> forms = new LinkedHashMap<>();
        forms.put(OrientKind.STRAIGHT, BlockShape.FULL);
        forms.put(OrientKind.INNER, BlockShape.FULL);
        forms.put(OrientKind.OUTER, BlockShape.FULL);
        final StateTable states =
                StateTable.of(
                        Map.of(
                                stairs,
                                new BlockDefinition(
                                        "t",
                                        "stairs",
                                        null,
                                        List.of(),
                                        BlockShape.FULL,
                                        Medium.AIR,
                                        BreakRule.DEFAULT,
                                        new BlockDefinition.States(
                                                new StateList(
                                                        List.of(
                                                                OrientKind.KEY_FACING,
                                                                OrientKind.KEY_HALF,
                                                                OrientKind.KEY_SHAPE),
                                                        List.of(
                                                                OrientKind.SIDES,
                                                                OrientKind.HALVES,
                                                                OrientKind.STAIR_SHAPES)),
                                                OrientKind.STAIRS,
                                                forms,
                                                PlaceKind.STAIRS))));
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(
                        saveFolder,
                        "world",
                        TestServerWorld.emptyWorld(),
                        spawn,
                        2,
                        0,
                        BlockShapes.of(states))) {
            world.setPlacing(new Placing(Set.of(stairs), Set.of(), states));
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
            TestServerWorld.awaitSpawnChunks(world, player);
            final Block north = states.block(stairs, "facing=north");
            world.post(() -> world.setBlock(0, 65, -1, north));
            world.frame();
            // A west stair behind it, to the north: it turns an outer corner on the left
            world.post(() -> world.setBlock(0, 65, -2, states.block(stairs, "facing=west")));
            world.frame();
            final Block outer = states.block(stairs, "facing=north,shape=outer_left");
            assertEquals(outer, block(world, 0, 65, -1));
            final BlockChanges changes = lastChanges(client);
            assertEquals(2, changes.size());
            assertTrue(
                    List.of(changes.block(0), changes.block(1)).contains(outer),
                    "the corner was sent");
            // Taken away, it is straight again
            world.post(() -> world.setBlock(0, 65, -2, World.AIR));
            world.frame();
            assertEquals(north, block(world, 0, 65, -1));
        }
    }

    /**
     * A ladder needs the wall it faces: taking out its wall breaks it in the same batch of changes
     * and drops its item, while a ladder whose wall stays keeps hanging.
     */
    @Test
    void testLaddersNeedTheirWall() throws Exception {
        final String ladder = "t:ladder";
        final StateTable states =
                StateTable.of(
                        Map.of(
                                STONE,
                                new BlockDefinition("t", "stone", null, List.of()),
                                ladder,
                                new BlockDefinition(
                                        "t",
                                        "ladder",
                                        null,
                                        List.of(),
                                        BlockShape.of(0, 0, 0, 16, 16, 2),
                                        Medium.AIR,
                                        BreakRule.DEFAULT,
                                        new BlockDefinition.States(
                                                new StateList(
                                                        List.of(OrientKind.KEY_FACING),
                                                        List.of(OrientKind.SIDES)),
                                                OrientKind.FACING,
                                                PlaceKind.FACING_FACE),
                                        null,
                                        1 << RelativeFace.FRONT.face(),
                                        1 << RelativeFace.FRONT.face())));
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(
                        saveFolder,
                        "world",
                        TestServerWorld.emptyWorld(),
                        spawn,
                        2,
                        0,
                        BlockShapes.of(states))) {
            world.setItems(List.of(STONE, ladder));
            world.setPlacing(new Placing(Set.of(STONE, ladder), Set.of(), states));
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
            TestServerWorld.awaitSpawnChunks(world, player);
            final Block north = states.block(ladder, "facing=north");
            world.post(
                    () -> {
                        world.setBlock(0, 65, -3, new Block(STONE, null));
                        world.setBlock(0, 66, -3, new Block(STONE, null));
                        world.setBlock(0, 65, -2, north);
                        world.setBlock(0, 66, -2, north);
                    });
            world.frame();
            assertEquals(north, block(world, 0, 65, -2));
            assertEquals(north, block(world, 0, 66, -2));

            // The upper wall block goes: its ladder goes with it, in the same batch, and drops
            world.post(() -> world.setBlock(0, 66, -3, World.AIR));
            world.frame();
            assertEquals(World.AIR, block(world, 0, 66, -2));
            assertEquals(north, block(world, 0, 65, -2), "the lower ladder's wall stays");
            final BlockChanges changes = lastChanges(client);
            assertEquals(2, changes.size(), "the wall and the ladder together");
            final ItemUpdates dropped = lastItems(client);
            assertEquals(List.of(ladder), dropped.getItems());
        }
    }

    /**
     * A survival player holding use on a block breaks it once they have held it its whole time, and
     * is told their breaking was answered; a block needing a tool tier never breaks by hand, and in
     * creative it breaks at once.
     */
    @Test
    void testBreaking() throws Exception {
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
            // 32 ms with a pick, so 160 ms or ten frames by hand
            world.setHardness(
                    new Hardness(
                            Map.of(
                                    STONE, new BreakRule(BreakRule.BREAK, 0, 32),
                                    DIRT, new BreakRule(BreakRule.DIG, 1, 32)),
                            Set.of()));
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
            TestServerWorld.awaitSpawnChunks(world, player);
            world.post(() -> world.setBlock(0, 65, -3, new Block(STONE, null)));
            world.post(() -> world.setBlock(0, 65, -4, new Block(DIRT, null)));
            world.frame();

            for (int i = 0; i < 9; ++i) {
                use(world, player);
            }
            assertEquals(new Block(STONE, null), block(world, 0, 65, -3));
            final long frame = use(world, player);
            assertEquals(World.AIR, block(world, 0, 65, -3));
            assertEquals(frame, lastChanges(client).getFrame());
            assertEquals(frame, lastAnswer(client));

            // Dirt needs a tier: nothing by hand however long
            for (int i = 0; i < 100; ++i) {
                use(world, player);
            }
            assertEquals(new Block(DIRT, null), block(world, 0, 65, -4));
            assertTrue(lastAnswer(client) >= world.getFrames() - ServerWorld.BREAK_ANSWER_FRAMES);
            // Letting go is answered
            final long released = world.getFrames();
            player.inputs.offer(released, released, new PlayerInput(0, 0, 0, 0));
            world.frame();
            assertEquals(released, lastAnswer(client));

            world.post(() -> world.setGameMode(player, GameMode.CREATIVE));
            world.frame();
            use(world, player);
            assertEquals(World.AIR, block(world, 0, 65, -4));

            // A click whose frame ran before it arrived breaks too, but no sooner after the last
            world.post(() -> world.setBlock(0, 65, -3, new Block(STONE, null)));
            world.frame();
            lateUse(world, player);
            assertEquals(new Block(STONE, null), block(world, 0, 65, -3));
            for (int i = 0; i < Breaking.CREATIVE_GAP_MILLIS / Frames.FRAME_MILLIS + 1; ++i) {
                world.frame();
            }
            final long clicked = lateUse(world, player);
            assertEquals(World.AIR, block(world, 0, 65, -3));
            assertEquals(clicked, lastChanges(client).getFrame());
            assertEquals(clicked, lastAnswer(client));
        }
    }

    /**
     * Click use straight ahead, in an input that arrives a frame late, with use let go by then.
     *
     * @param world The world.
     * @param player The player.
     * @return The frame run once it arrived.
     */
    private static long lateUse(ServerWorld world, ServerPlayer player) {
        final long next = world.getFrames();
        player.inputs.offer(next, next, new PlayerInput(0, 0, 0, 0));
        world.frame();
        world.frame();
        final long frame = world.getFrames();
        player.inputs.offer(frame, frame - 1, new PlayerInput(PlayerInput.USE, 0, 0, 0));
        player.inputs.offer(frame, frame, new PlayerInput(0, 0, 0, 0));
        world.frame();
        return frame;
    }

    /**
     * A block broken in survival drops its item, which the player picks up once its delay is over;
     * throwing takes one, or every one, from the selected slot.
     */
    @Test
    void testDropsAndPickup() throws Exception {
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
            world.setHardness(
                    new Hardness(Map.of(STONE, new BreakRule(BreakRule.BREAK, 0, 0)), Set.of()));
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
            TestServerWorld.awaitSpawnChunks(world, player);
            world.post(() -> world.setBlock(0, 63, 0, new Block(STONE, null)));
            world.post(() -> world.setBlock(0, 64, -1, new Block(STONE, null)));
            world.post(() -> world.setBlock(0, 65, -1, new Block(STONE, null)));
            // The drop is tossed a way that depends on the frame: keep it within reach
            for (int[] wall : new int[][] {{-1, -1}, {1, -1}, {0, -2}}) {
                world.post(() -> world.setBlock(wall[0], 65, wall[1], new Block(STONE, null)));
            }
            world.frame();
            skip(world, 30);

            use(world, player);
            assertEquals(World.AIR, block(world, 0, 65, -1));
            final ItemUpdates appeared = lastItems(client);
            assertEquals(List.of(STONE), appeared.getItems());
            assertEquals(List.of(1L), appeared.getCounts());
            final long item = appeared.getIds().getFirst();

            // Picked up once the half second is over
            player.inputs.offer(world.getFrames(), world.getFrames(), new PlayerInput(0, 0, 0, 0));
            for (int i = 0; i < 20; ++i) {
                world.frame();
            }
            assertEquals(0, player.inventory.count(STONE), "Not before the delay");
            for (int i = 0; i < 30; ++i) {
                world.frame();
            }
            assertEquals(1, player.inventory.count(STONE));
            assertEquals(List.of(item), lastItems(client).getGone());
            assertEquals(List.of(player.getEntity()), lastItems(client).getCollectors());

            // Throwing one, then all
            world.post(() -> world.give(player, DIRT, 5));
            world.post(() -> world.setHotbarSlot(player, 2, DIRT));
            world.frame();
            // Just after items merge, so the two thrown don't become one before they are seen
            while (Math.floorMod(world.getFrames(), ItemEntities.MERGE_EVERY) != 1) {
                world.frame();
            }
            press(world, player, PlayerInput.DROP, 2);
            assertEquals(4, player.inventory.count(DIRT));
            assertEquals(List.of(DIRT), lastItems(client).getItems());
            press(world, player, PlayerInput.DROP | PlayerInput.DROP_ALL, 2);
            assertEquals(0, player.inventory.count(DIRT));
            assertTrue(lastItems(client).getCounts().contains(4L), "The rest thrown as one");
        }
    }

    /**
     * Run a frame where the player presses buttons, looking level to the north.
     *
     * @param world The world.
     * @param player The player.
     * @param buttons The buttons.
     * @param slot The hotbar slot selected.
     */
    private static void press(ServerWorld world, ServerPlayer player, int buttons, int slot) {
        final long frame = world.getFrames();
        player.inputs.offer(frame, frame, new PlayerInput(buttons, 0, 0, slot));
        world.frame();
    }

    /**
     * The last item updates a client got.
     *
     * @param client The client.
     * @return The updates.
     */
    private static ItemUpdates lastItems(Recorder client) {
        return client.sent.stream()
                .filter(ItemUpdates.class::isInstance)
                .map(ItemUpdates.class::cast)
                .toList()
                .getLast();
    }

    /**
     * Run a frame where the player holds use, looking level to the north.
     *
     * @param world The world.
     * @param player The player.
     * @return The frame.
     */
    private static long use(ServerWorld world, ServerPlayer player) {
        final long frame = world.getFrames();
        player.inputs.offer(frame, frame, new PlayerInput(PlayerInput.USE, 0, 0, 0));
        world.frame();
        return frame;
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
}
