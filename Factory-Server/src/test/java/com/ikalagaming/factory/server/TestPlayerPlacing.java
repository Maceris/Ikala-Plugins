package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.server.ServerFixtures.Member;
import com.ikalagaming.factory.server.ServerFixtures.Session;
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
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.RelativeFace;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for players placing and breaking blocks on the server. */
@ExtendWith(ServerFixtures.PermissionNodes.class)
class TestPlayerPlacing {
    /** Where the world saves players' files. */
    @TempDir Path saveFolder;

    /** The world's ground. */
    private static final String STONE = "t:stone";

    /** A block to place. */
    private static final String DIRT = "t:dirt";

    /** Full stone and dirt. */
    private static final BlockShapes FULL_BLOCKS =
            BlockShapes.of(Map.of(STONE, BlockShape.FULL, DIRT, BlockShape.FULL));

    /** A ladder's name. */
    private static final String LADDER = "t:ladder";

    /** The hotbar slot the block to place is in. */
    private static final int SLOT = 3;

    /**
     * Join a player who stands at 0.5, 64, 0.5 with their eyes at 65.62, looking level at a wall
     * three blocks north, with dirt selected and none held.
     *
     * @param session The world.
     * @return The player.
     */
    private static Member joinAtWall(Session session) throws InterruptedException {
        session.world.setItems(List.of(STONE, DIRT));
        session.world.setPlacing(new Placing(Set.of(STONE, DIRT), Set.of()));
        final Member player = session.joinOwner().awaitSpawnChunks();
        session.set(0, 65, -3, new Block(STONE, null));
        player.setHotbarSlot(SLOT, DIRT);
        return player;
    }

    /**
     * A survival player places the selected block against the wall, one item each and no faster
     * than the repeat, and is told each place was answered, after what it changed.
     */
    @Test
    void testPlacing() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, FULL_BLOCKS)) {
            final Member player = joinAtWall(session);
            // None held: refused, but answered
            long frame = player.press(PlayerInput.PLACE, SLOT);
            assertEquals(World.AIR, session.block(0, 65, -2));
            assertEquals(frame, player.lastAnswer());

            player.give(DIRT, 2);
            // Too soon after the last
            player.press(PlayerInput.PLACE, SLOT);
            assertEquals(World.AIR, session.block(0, 65, -2));
            session.frames(Placing.REPEAT_FRAMES);
            frame = player.press(PlayerInput.PLACE, SLOT);
            assertEquals(new Block(DIRT, null), session.block(0, 65, -2));
            assertEquals(1, player.player().inventory.count(DIRT));
            final BlockChanges changes = player.lastChanges();
            assertEquals(frame, changes.getFrame());
            assertEquals(List.of(0, 65, -2), changes.getPositions());
            assertEquals(List.of(DIRT), changes.getBlocks());
            assertEquals(frame, player.lastAnswer());
            final List<Request> sent = player.client().sent;
            assertTrue(
                    sent.indexOf(changes)
                            < sent.lastIndexOf(player.client().newest(BlockActionsAnswered.class)),
                    "The changes come before the answer");

            // Against the block just placed
            session.frames(Placing.REPEAT_FRAMES);
            player.press(PlayerInput.PLACE, SLOT);
            assertEquals(new Block(DIRT, null), session.block(0, 65, -1));
            assertEquals(0, player.player().inventory.count(DIRT));
        }
    }

    /** An empty slot places nothing, though the player holds blocks. */
    @Test
    void testEmptySlotPlacesNothing() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, FULL_BLOCKS)) {
            final Member player = joinAtWall(session);
            player.give(DIRT, 1);
            player.press(PlayerInput.PLACE, SLOT + 1);
            assertEquals(World.AIR, session.block(0, 65, -2));
            session.frames(Placing.REPEAT_FRAMES);
            player.press(PlayerInput.PLACE, SLOT);
            assertEquals(new Block(DIRT, null), session.block(0, 65, -2));
        }
    }

    /** Creative players place with none held, but not into themselves; spectators don't place. */
    @Test
    void testPlacingByGameMode() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, FULL_BLOCKS)) {
            final Member player = joinAtWall(session);
            session.set(0, 65, -2, new Block(DIRT, null));
            player.setGameMode(GameMode.CREATIVE);
            player.press(PlayerInput.PLACE, SLOT);
            assertEquals(new Block(DIRT, null), session.block(0, 65, -1));
            assertEquals(0, player.player().inventory.count(DIRT));

            session.frames(Placing.REPEAT_FRAMES);
            player.press(PlayerInput.PLACE, SLOT);
            assertEquals(World.AIR, session.block(0, 65, 0), "Would be inside the player");

            session.set(0, 65, -1, World.AIR);
            player.setGameMode(GameMode.SPECTATOR);
            session.frames(Placing.REPEAT_FRAMES);
            player.press(PlayerInput.PLACE, SLOT);
            assertEquals(World.AIR, session.block(0, 65, -1));
        }
    }

    /**
     * The states of stone and a ladder.
     *
     * @param faces The faces the ladder is climbed by and hangs on, facing north, a mask of {@code
     *     1 << face}.
     * @return The states.
     */
    private static StateTable ladderStates(int faces) {
        return StateTable.of(
                Map.of(
                        STONE,
                        new BlockDefinition("t", "stone", null, List.of()),
                        LADDER,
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
                                faces,
                                faces)));
    }

    /**
     * Placing works out the state, and the change carries it; {@code /setblock} takes a state and
     * turns away keys and values the block doesn't have.
     */
    @Test
    void testStates() throws Exception {
        final StateTable states = ladderStates(0);
        final Block north = states.block(LADDER, "facing=north");
        final Block east = states.block(LADDER, "facing=east");
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(states))) {
            session.world.setItems(List.of(STONE, LADDER));
            session.world.setPlacing(new Placing(Set.of(STONE, LADDER), Set.of(), states));
            final Member player = session.joinOwner().awaitSpawnChunks();
            session.set(0, 65, -3, new Block(STONE, null));
            player.setGameMode(GameMode.CREATIVE);
            player.setHotbarSlot(0, LADDER);

            // Looking north at the wall's south face: the ladder faces north, into the wall
            player.press(PlayerInput.PLACE, 0);
            assertEquals(north, session.block(0, 65, -2));
            final BlockChanges changes = player.lastChanges();
            assertEquals(List.of("facing=north"), changes.getStates());
            assertEquals(north, changes.block(0));

            // A state by command, then a value and a key it doesn't have
            player.say("/setblock 0 65 -1 ladder[facing=east]");
            assertEquals(east, session.block(0, 65, -1));
            assertEquals(List.of("facing=east"), player.lastChanges().getStates());
            assertTrue(
                    player.say("/setblock 0 65 -1 ladder[facing=up]")
                            .startsWith("facing can't be up"));
            assertEquals(
                    "t:ladder has no state colour.",
                    player.say("/setblock 0 65 -1 ladder[colour=red]"));
            assertEquals(east, session.block(0, 65, -1));
            // Without a state, the default; a block without states has no data
            player.say("/setblock 0 65 -1 ladder");
            player.say("/setblock 0 66 -1 stone[facing=east]");
            assertEquals(north, session.block(0, 65, -1));
            assertEquals(World.AIR, session.block(0, 66, -1));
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
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(states))) {
            session.world.setPlacing(new Placing(Set.of(stairs), Set.of(), states));
            final Member player = session.joinOwner().awaitSpawnChunks();
            final Block north = states.block(stairs, "facing=north");
            session.set(0, 65, -1, north);
            // A west stair behind it, to the north: it turns an outer corner on the left
            session.set(0, 65, -2, states.block(stairs, "facing=west"));
            final Block outer = states.block(stairs, "facing=north,shape=outer_left");
            assertEquals(outer, session.block(0, 65, -1));
            final BlockChanges changes = player.lastChanges();
            assertEquals(2, changes.size());
            assertTrue(
                    List.of(changes.block(0), changes.block(1)).contains(outer),
                    "the corner was sent");
            // Taken away, it is straight again
            session.set(0, 65, -2, World.AIR);
            assertEquals(north, session.block(0, 65, -1));
        }
    }

    /**
     * A ladder needs the wall it faces: taking out its wall breaks it in the same batch of changes
     * and drops its item, while a ladder whose wall stays keeps hanging.
     */
    @Test
    void testLaddersNeedTheirWall() throws Exception {
        final StateTable states = ladderStates(1 << RelativeFace.FRONT.face());
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(states))) {
            session.world.setItems(List.of(STONE, LADDER));
            session.world.setPlacing(new Placing(Set.of(STONE, LADDER), Set.of(), states));
            final Member player = session.joinOwner().awaitSpawnChunks();
            final Block north = states.block(LADDER, "facing=north");
            session.run(
                    () -> {
                        session.world.setBlock(0, 65, -3, new Block(STONE, null));
                        session.world.setBlock(0, 66, -3, new Block(STONE, null));
                        session.world.setBlock(0, 65, -2, north);
                        session.world.setBlock(0, 66, -2, north);
                    });
            assertEquals(north, session.block(0, 65, -2));
            assertEquals(north, session.block(0, 66, -2));

            // The upper wall block goes: its ladder goes with it, in the same batch, and drops
            session.set(0, 66, -3, World.AIR);
            assertEquals(World.AIR, session.block(0, 66, -2));
            assertEquals(north, session.block(0, 65, -2), "the lower ladder's wall stays");
            final BlockChanges changes = player.lastChanges();
            assertEquals(2, changes.size(), "the wall and the ladder together");
            final ItemUpdates dropped = lastItems(player);
            assertEquals(List.of(LADDER), dropped.getItems());
        }
    }

    /**
     * A survival player holding use on a block breaks it once they have held it its whole time, and
     * is told their breaking was answered; a block needing a tool tier never breaks by hand, and in
     * creative it breaks at once.
     */
    @Test
    void testBreaking() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, FULL_BLOCKS)) {
            final ServerWorld world = session.world;
            world.setItems(List.of(STONE, DIRT));
            // 32 ms with a pick, so 160 ms or ten frames by hand
            world.setHardness(
                    new Hardness(
                            Map.of(
                                    STONE, new BreakRule(BreakRule.BREAK, 0, 32),
                                    DIRT, new BreakRule(BreakRule.DIG, 1, 32)),
                            Set.of()));
            final Member player = session.joinOwner().awaitSpawnChunks();
            session.set(0, 65, -3, new Block(STONE, null));
            session.set(0, 65, -4, new Block(DIRT, null));

            for (int i = 0; i < 9; ++i) {
                player.press(PlayerInput.USE, 0);
            }
            assertEquals(new Block(STONE, null), session.block(0, 65, -3));
            final long frame = player.press(PlayerInput.USE, 0);
            assertEquals(World.AIR, session.block(0, 65, -3));
            assertEquals(frame, player.lastChanges().getFrame());
            assertEquals(frame, player.lastAnswer());

            // Dirt needs a tier: nothing by hand however long
            for (int i = 0; i < 100; ++i) {
                player.press(PlayerInput.USE, 0);
            }
            assertEquals(new Block(DIRT, null), session.block(0, 65, -4));
            assertTrue(player.lastAnswer() >= world.getFrames() - ServerWorld.BREAK_ANSWER_FRAMES);
            // Letting go is answered
            final long released = world.getFrames();
            player.player().inputs.offer(released, released, new PlayerInput(0, 0, 0, 0));
            world.frame();
            assertEquals(released, player.lastAnswer());

            player.setGameMode(GameMode.CREATIVE);
            player.press(PlayerInput.USE, 0);
            assertEquals(World.AIR, session.block(0, 65, -4));

            // A click whose frame ran before it arrived breaks too, but no sooner after the last
            session.set(0, 65, -3, new Block(STONE, null));
            lateUse(player);
            assertEquals(new Block(STONE, null), session.block(0, 65, -3));
            session.frames(Breaking.CREATIVE_GAP_MILLIS / Frames.FRAME_MILLIS + 1);
            final long clicked = lateUse(player);
            assertEquals(World.AIR, session.block(0, 65, -3));
            assertEquals(clicked, player.lastChanges().getFrame());
            assertEquals(clicked, player.lastAnswer());
        }
    }

    /**
     * Click use straight ahead, in an input that arrives a frame late, with use let go by then.
     *
     * @param member The player.
     * @return The frame run once it arrived.
     */
    private static long lateUse(Member member) {
        final ServerWorld world = member.session().world;
        final InputBuffer inputs = member.player().inputs;
        final long next = world.getFrames();
        inputs.offer(next, next, new PlayerInput(0, 0, 0, 0));
        world.frame();
        world.frame();
        final long frame = world.getFrames();
        inputs.offer(frame, frame - 1, new PlayerInput(PlayerInput.USE, 0, 0, 0));
        inputs.offer(frame, frame, new PlayerInput(0, 0, 0, 0));
        world.frame();
        return frame;
    }

    /**
     * A block broken in survival drops its item, which the player picks up once its delay is over;
     * throwing takes one, or every one, from the selected slot.
     */
    @Test
    void testDropsAndPickup() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, FULL_BLOCKS)) {
            final ServerWorld world = session.world;
            world.setItems(List.of(STONE, DIRT));
            world.setHardness(
                    new Hardness(Map.of(STONE, new BreakRule(BreakRule.BREAK, 0, 0)), Set.of()));
            final Member player = session.joinOwner().awaitSpawnChunks();
            session.set(0, 63, 0, new Block(STONE, null));
            session.set(0, 64, -1, new Block(STONE, null));
            session.set(0, 65, -1, new Block(STONE, null));
            // The drop is tossed a way that depends on the frame: keep it within reach
            for (int[] wall : new int[][] {{-1, -1}, {1, -1}, {0, -2}}) {
                session.set(wall[0], 65, wall[1], new Block(STONE, null));
            }
            session.frames(30);

            player.press(PlayerInput.USE, 0);
            assertEquals(World.AIR, session.block(0, 65, -1));
            final ItemUpdates appeared = lastItems(player);
            assertEquals(List.of(STONE), appeared.getItems());
            assertEquals(List.of(1L), appeared.getCounts());
            final long item = appeared.getIds().getFirst();

            // Picked up once the half second is over
            player.player()
                    .inputs
                    .offer(world.getFrames(), world.getFrames(), new PlayerInput(0, 0, 0, 0));
            session.frames(20);
            assertEquals(0, player.player().inventory.count(STONE), "Not before the delay");
            session.frames(30);
            assertEquals(1, player.player().inventory.count(STONE));
            assertEquals(List.of(item), lastItems(player).getGone());
            assertEquals(List.of(player.player().getEntity()), lastItems(player).getCollectors());

            // Throwing one, then all
            player.give(DIRT, 5);
            player.setHotbarSlot(2, DIRT);
            // Just after items merge, so the two thrown don't become one before they are seen
            while (Math.floorMod(world.getFrames(), ItemEntities.MERGE_EVERY) != 1) {
                world.frame();
            }
            player.press(PlayerInput.DROP, 2);
            assertEquals(4, player.player().inventory.count(DIRT));
            assertEquals(List.of(DIRT), lastItems(player).getItems());
            player.press(PlayerInput.DROP | PlayerInput.DROP_ALL, 2);
            assertEquals(0, player.player().inventory.count(DIRT));
            assertTrue(lastItems(player).getCounts().contains(4L), "The rest thrown as one");
        }
    }

    /**
     * The last item updates a player got.
     *
     * @param member The player.
     * @return The updates.
     */
    private static ItemUpdates lastItems(Member member) {
        return member.client().newest(ItemUpdates.class);
    }
}
