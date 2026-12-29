package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.server.ServerFixtures.Member;
import com.ikalagaming.factory.server.ServerFixtures.Session;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockDefinition;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.RelativeFace;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tests for doors on the server: a player places both halves at once, opens and closes a door with
 * the place button, sneaks to place against it, and breaks it whole; the server opens and closes
 * doors by position; and listeners such as navigation are told opening apart from editing.
 */
@ExtendWith(ServerFixtures.PermissionNodes.class)
class TestServerDoors {
    /** Where the world saves players' files. */
    @TempDir Path saveFolder;

    /** Stone. */
    private static final String STONE = "t:stone";

    /** Dirt. */
    private static final String DIRT = "t:dirt";

    /** A door. */
    private static final String DOOR = "t:door";

    /** A closed door's panel, facing north. */
    private static final BlockShape PANEL = BlockShape.of(0, 0, 13, 16, 16, 16);

    /** A closed door's lower half, hinged on the left. */
    private static final String LOWER = "facing=north,half=lower,hinge=left,open=false";

    /** Its upper half. */
    private static final String UPPER = "facing=north,half=upper,hinge=left,open=false";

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

    /** What a listener to the world heard. */
    private final Heard heard = new Heard();

    /**
     * Join a player who stands at 0.5, 64, 0.5 with their eyes at 65.62, looking level at a wall
     * three blocks north, with a step in front of it for a door to stand on. They hold one door, in
     * their first slot, and have dirt in the next.
     *
     * @param session The world.
     * @return The player.
     */
    private Member joinAtWall(Session session) throws InterruptedException {
        final ServerWorld world = session.world;
        world.setItems(List.of(STONE, DIRT, DOOR));
        world.setPlacing(new Placing(Set.of(STONE, DIRT, DOOR), Set.of(), STATES));
        world.setHardness(
                new Hardness(Map.of(DOOR, new BreakRule(BreakRule.BREAK, 0, 32)), Set.of()));
        world.addListener(heard);
        final Member player = session.joinOwner().awaitSpawnChunks();
        session.set(0, 65, -3, new Block(STONE, null));
        session.set(0, 64, -2, new Block(STONE, null));
        player.setHotbarSlot(0, DOOR);
        player.setHotbarSlot(1, DIRT);
        player.give(DOOR, 1);
        heard.clear();
        return player;
    }

    /**
     * Join a player as {@link #joinAtWall(Session)} does, with a closed door on the step.
     *
     * @param session The world.
     * @return The player.
     */
    private Member joinAtDoor(Session session) throws InterruptedException {
        final Member player = joinAtWall(session);
        setDoor(session, 65);
        heard.clear();
        return player;
    }

    /**
     * Set a closed door two blocks north of the spawn.
     *
     * @param session The world.
     * @param y Where its lower half goes.
     */
    private static void setDoor(Session session, int y) {
        session.run(
                () -> {
                    session.world.setBlock(0, y, -2, STATES.block(DOOR, LOWER));
                    session.world.setBlock(0, y + 1, -2, STATES.block(DOOR, UPPER));
                });
    }

    /** A door placed against the wall takes one item and sets both halves at once, as an edit. */
    @Test
    void testPlacesBothHalves() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final Member player = joinAtWall(session);
            player.press(PlayerInput.PLACE, 0);
            assertEquals(STATES.block(DOOR, LOWER), session.block(0, 65, -2));
            assertEquals(STATES.block(DOOR, UPPER), session.block(0, 66, -2));
            assertEquals(0, player.player().inventory.count(DOOR));
            assertEquals(List.of(0, 65, -2, 0, 66, -2), player.lastChanges().getPositions());
            assertTrue(heard.changed.contains(List.of(0, 65, -2)), "placing is an edit");
            assertTrue(heard.changed.contains(List.of(0, 66, -2)));
            assertTrue(heard.toggled.isEmpty());
        }
    }

    /** The place button on a door opens it, whatever is selected, without an edit. */
    @Test
    void testPlaceButtonOpens() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final Member player = joinAtDoor(session);
            final long opened = player.press(PlayerInput.PLACE, 1);
            assertTrue(session.world.doorOpen(0, 65, -2));
            assertTrue(session.world.doorOpen(0, 66, -2), "both halves");
            assertEquals(opened, player.lastChanges().getFrame());
            assertEquals(List.of(0, 65, -2, 0, 66, -2), player.lastChanges().getPositions());
            assertTrue(heard.changed.isEmpty(), "opening isn't an edit: " + heard.changed);
            assertEquals(List.of(List.of(0, 65, -2), List.of(0, 66, -2)), heard.toggled);
            assertEquals(List.of("true", "true"), heard.toggledOpen, "seen in the snapshot");
        }
    }

    /** A door is opened and closed by the position of either half, as a creature would. */
    @Test
    void testOpensByPosition() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final ServerWorld world = session.world;
            joinAtDoor(session);
            assertTrue(session.ask(() -> world.setDoorOpen(0, 65, -2, true)));
            assertTrue(world.doorOpen(0, 66, -2));
            heard.clear();
            assertTrue(session.ask(() -> world.setDoorOpen(0, 66, -2, false)));
            assertFalse(world.doorOpen(0, 65, -2));
            assertEquals(2, heard.toggled.size());
            assertFalse(session.ask(() -> world.setDoorOpen(0, 65, -2, false)), "already shut");
            assertFalse(session.ask(() -> world.toggleDoor(0, 64, -2)), "stone isn't a door");
        }
    }

    /**
     * A click whose frame ran before it arrived opens a door, once, though the client looks away by
     * then, and is answered.
     */
    @Test
    void testLateClickOpensOnce() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final ServerWorld world = session.world;
            final Member player = joinAtDoor(session);
            final long late = world.getFrames() - 1;
            final PlayerInput away = new PlayerInput(0, Angle.QUARTER, 0, 1);
            for (int i = 0; i < 3; ++i) {
                final long next = world.getFrames();
                player.player()
                        .inputs
                        .offer(next, late, new PlayerInput(PlayerInput.PLACE, 0, 0, 1));
                player.player().inputs.offer(next, next, away);
                world.frame();
                assertTrue(world.doorOpen(0, 65, -2));
            }
            assertEquals(late + 1, player.lastChanges().getFrame());
            assertEquals(2, heard.toggled.size(), "clicked once");
            assertTrue(
                    player.client().all(BlockActionsAnswered.class).stream()
                            .anyMatch(answer -> answer.getFrame() == late + 1));
        }
    }

    /** Sneaking places against a door instead of opening it. */
    @Test
    void testSneakingPlacesAgainstIt() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final Member player = joinAtDoor(session);
            player.setGameMode(GameMode.CREATIVE);
            player.press(PlayerInput.PLACE | PlayerInput.DOWN, 1);
            assertFalse(session.world.doorOpen(0, 65, -2));
            assertEquals(new Block(DIRT, null), session.block(0, 65, -1));
        }
    }

    /** Breaking the lower half takes the upper with it. */
    @Test
    void testBreaksWhole() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final Member player = joinAtDoor(session);
            player.setGameMode(GameMode.CREATIVE);
            player.press(PlayerInput.USE, 0);
            assertEquals(World.AIR, session.block(0, 65, -2));
            assertEquals(World.AIR, session.block(0, 66, -2));
        }
    }

    /** A door isn't placed without room for its upper half. */
    @Test
    void testNeedsRoomAbove() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final Member player = joinAtWall(session);
            session.set(0, 66, -2, new Block(STONE, null));
            player.press(PlayerInput.PLACE, 0);
            assertEquals(World.AIR, session.block(0, 65, -2));
            assertEquals(1, player.player().inventory.count(DOOR));
        }
    }

    /**
     * A creature kind for the door tests.
     *
     * @param name Its name.
     * @param opensDoors Whether it opens doors.
     * @param body Its body.
     * @return The kind.
     */
    private static CreatureKind kind(String name, boolean opensDoors, Body body) {
        return new CreatureKind(
                name,
                new MovementProfile(
                        name,
                        SizeClass.MEDIUM,
                        2,
                        3,
                        0.5,
                        1,
                        2,
                        4,
                        500,
                        MovementProfile.Climbing.NONE,
                        0,
                        opensDoors,
                        MovementProfile.Harmful.AVOID,
                        0),
                body,
                0x808080);
    }

    /**
     * A creature presses the place button at a door looking a little up: one that opens doors opens
     * it, aiming from its own low eyes, while from a player's eyes the same look passes over the
     * door, and a kind that doesn't open doors leaves it shut.
     */
    @Test
    void testCreatureOpensDoor() throws Exception {
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(STATES))) {
            final ServerWorld world = session.world;
            world.setPlacing(new Placing(Set.of(DOOR), Set.of(), STATES));
            final CreatureKind low = kind("t:low", true, Meters.body(0.5, 0.6, 0.45));
            final CreatureKind tall = kind("t:tall", true, Body.PLAYER);
            final CreatureKind shut = kind("t:shut", false, Meters.body(0.5, 0.6, 0.45));
            world.creatures().setKinds(List.of(low, tall, shut));
            session.joinOwner().awaitSpawnChunks();
            // A stone floor, the world being empty, and a door on it two blocks north, its panel's
            // face 1.5 m from the creatures
            for (int z = -2; z <= 0; ++z) {
                session.set(0, 63, z, new Block(STONE, null));
            }
            setDoor(session, 64);
            // Twenty degrees up: from 0.45 m the ray meets the door just under 65, from 1.62 m it
            // passes over the door's top at 66
            final int up = -Angle.TURN * 20 / 360;
            final BotBehavior press =
                    (frame, self, players) -> new PlayerInput(PlayerInput.PLACE, 0, up);
            for (CreatureKind kind : List.of(shut, tall, low)) {
                final long added = session.ask(() -> world.creatures().add(kind, 0.5, 64, 0.5, 0));
                world.post(() -> world.creatures().steer(added, press));
                // Up to a second of frames for it to press, however busy the machine is
                for (int i = 0; i < 60 && !world.doorOpen(0, 64, -2); ++i) {
                    world.frame();
                }
                session.run(() -> world.creatures().remove(added));
                assertEquals(
                        kind == low, world.doorOpen(0, 64, -2), kind.name() + " opens the door");
            }
            assertTrue(world.doorOpen(0, 65, -2), "both halves");
        }
    }
}
