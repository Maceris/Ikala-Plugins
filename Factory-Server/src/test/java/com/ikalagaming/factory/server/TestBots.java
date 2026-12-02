package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.base.Connection;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.ChatMessage;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.permissions.PermissionDefault;
import com.ikalagaming.permissions.PermissionPlugin;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Tests for fake players and the commands that steer them. */
class TestBots {

    /** Who declares the nodes in these tests. */
    private static final String OWNER = "TestBots";

    /** Records what a client is sent. */
    private static final class Recorder implements Connection {
        final List<Request> sent = new CopyOnWriteArrayList<>();

        @Override
        public void connect() {}

        @Override
        public void disconnect() {}

        @Override
        public boolean isLocal() {
            return true;
        }

        @Override
        public void receive(Request request) {}

        @Override
        public void send(Request request) {
            sent.add(request);
        }

        /**
         * The last chat line sent, as plain text.
         *
         * @return The line.
         */
        String last() {
            for (int i = sent.size() - 1; i >= 0; --i) {
                if (sent.get(i) instanceof ChatMessage message) {
                    return message.text().plain();
                }
            }
            throw new AssertionError("No chat sent");
        }
    }

    /** Declare the plugin's nodes, as it does when enabled. */
    @BeforeAll
    static void declare() throws Exception {
        try (InputStream in = TestBots.class.getResourceAsStream("/permissions.yml")) {
            final Map<?, ?> nodes = new Yaml().load(in);
            PermissionPlugin.getRegistry().registerAll(OWNER, nodes, PermissionDefault.OP);
        }
    }

    /** Forget the nodes. */
    @AfterAll
    static void forget() {
        PermissionPlugin.getRegistry().removeAllOwnedBy(OWNER);
    }

    /**
     * Say something in chat and run a frame.
     *
     * @param world The world.
     * @param player Who says it.
     * @param text What they say.
     * @param client Their client.
     * @return The last line they were told.
     */
    private static String say(
            ServerWorld world, ServerPlayer player, String text, Recorder client) {
        world.post(() -> world.chat(player, text));
        world.frame();
        return client.last();
    }

    /**
     * Run frames.
     *
     * @param world The world.
     * @param count How many.
     */
    private static void frames(ServerWorld world, int count) {
        for (int i = 0; i < count; ++i) {
            world.frame();
        }
    }

    /**
     * Where a player is, in meters, along x and z, after the last frame.
     *
     * @param player The player.
     * @return Their x and z.
     */
    private static double[] place(ServerPlayer player) {
        return new double[] {player.getX(), player.getZ()};
    }

    /**
     * Bots are added, steered, dressed, sent to players, made to follow and replay, and removed.
     */
    @Test
    void testBots() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world =
                new ServerWorld(
                        Path.of("save"), "world", TestServerWorld.emptyWorld(), spawn, 1, 0)) {
            final Accounts.Account ownerAccount =
                    world.getAccess()
                            .accounts()
                            .register(
                                    "Owner",
                                    new byte[] {1},
                                    Accounts.Role.OWNER,
                                    false,
                                    Clock.systemUTC());
            final Recorder ownerClient = new Recorder();
            final ServerPlayer[] players = new ServerPlayer[1];
            world.post(
                    () -> {
                        players[0] = world.join(ownerAccount, ownerClient);
                        // Spectators hover, so nobody falls in the empty world
                        world.setGameMode(players[0], GameMode.SPECTATOR);
                    });
            world.frame();
            final ServerPlayer owner = players[0];

            assertEquals("Added Alpha.", say(world, owner, "/bot add Alpha", ownerClient));
            assertEquals(1, world.playerCount(), "bots don't count as people");
            final ServerPlayer alpha = world.playerNamed("Alpha");
            assertTrue(alpha.isBot());
            final double[] start = place(alpha);
            // The owner stands at the middle of the spawn block, facing -z
            assertEquals(0.5, start[0], 1e-3);
            assertEquals(-1.5, start[1], 1e-3, "in front of the owner");
            final PlayerState state =
                    (PlayerState)
                            ownerClient.sent.stream()
                                    .filter(PlayerState.class::isInstance)
                                    .reduce((a, b) -> b)
                                    .orElseThrow();
            assertEquals(alpha.getEntity(), state.getOthers().getFirst().entity());
            assertEquals(Angle.HALF, state.getOthers().getFirst().movement().yaw());

            say(world, owner, "/bot do Alpha walk forward", ownerClient);
            frames(world, 30);
            final double[] walked = place(alpha);
            assertTrue(walked[1] > start[1] + 2, "walked toward +z, facing the owner");

            say(world, owner, "/bot equip Alpha head test:item/helmet", ownerClient);
            final String[] head = new String[1];
            world.post(() -> head[0] = world.appearance(alpha).equipment().get("head"));
            world.frame();
            assertEquals("test:item/helmet", head[0]);

            say(world, owner, "/bot do Alpha follow", ownerClient);
            frames(world, 300);
            final double[] followed = place(alpha);
            assertTrue(
                    Math.hypot(followed[0] - 0.5, followed[1] - 0.5)
                            < BotBehavior.FOLLOW_DISTANCE + 1,
                    () -> "came back near the owner: " + followed[0] + ", " + followed[1]);

            say(world, owner, "/bot record still", ownerClient);
            frames(world, 9);
            assertEquals("Recorded 10 frames.", say(world, owner, "/bot record stop", ownerClient));
            assertEquals(
                    "Alpha will replay still.",
                    say(world, owner, "/bot do Alpha replay still", ownerClient));
            assertEquals(
                    "There's no recording named nothing.",
                    say(world, owner, "/bot do Alpha replay nothing", ownerClient));
            assertEquals(
                    "There's no bot named Owner.",
                    say(world, owner, "/bot do Owner idle", ownerClient));
            assertTrue(say(world, owner, "/bot do Alpha dance", ownerClient).startsWith("Usage"));

            say(world, owner, "/bot add Beta", ownerClient);
            assertEquals("Bots: Alpha, Beta", say(world, owner, "/bot list", ownerClient));
            assertEquals("Removed 2 bots.", say(world, owner, "/bot remove all", ownerClient));
            assertEquals(1, world.players().size());
        }
    }

    /** A circle comes back round to where it started, and following faces the target. */
    @Test
    void testBehaviors() {
        final Movement self = Movement.at(MoveMode.WALKING, 0, 0, 0);
        assertEquals(0, BotBehavior.yawToward(0, -1));
        assertEquals(Angle.QUARTER, BotBehavior.yawToward(1, 0));
        final PlayerInput toward =
                BotBehavior.follow("t")
                        .input(
                                1,
                                self,
                                name -> Movement.at(MoveMode.WALKING, 10 * Fixed.ONE, 0, 0));
        assertEquals(Angle.QUARTER, toward.yaw());
        assertTrue(toward.held(PlayerInput.SPRINT));
        final BotBehavior circle = BotBehavior.circle(5);
        int yaw = 0;
        Movement turning = self;
        final int frames = (int) Math.round(2 * Math.PI * 5 / BotBehavior.WALK_SPEED * 62.5);
        for (int i = 0; i < frames; ++i) {
            yaw = circle.input(i, turning, name -> null).yaw();
            turning = new Movement(MoveMode.WALKING, 0, 0, 0, 0, 0, 0, yaw, 0, true);
        }
        final int off = Math.min(yaw, Angle.TURN - yaw);
        assertTrue(off < Angle.TURN / 50, () -> "a lap ends facing the start, off by " + off);
    }
}
