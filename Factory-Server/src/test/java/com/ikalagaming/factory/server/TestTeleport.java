package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.factory.world.gen.WorldGenerator;
import com.ikalagaming.factory.world.gen.WorldType;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Tests for {@code /tp}. */
class TestTeleport {
    /** Where the world would save; worlds here never write to it. */
    @TempDir Path saveFolder;

    /** Who declares the nodes in these tests. */
    private static final String OWNER = "TestTeleport";

    /** How close places must be, in meters. */
    private static final double CLOSE = 1e-3;

    /** Declare the plugin's nodes, as it does when enabled. */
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
     * Say something as a player, run a frame, and return the last line a client got.
     *
     * @param world The world.
     * @param player Who says it.
     * @param text What they say.
     * @param client The client to read.
     * @return Its last line.
     */
    private static String say(
            ServerWorld world, ServerPlayer player, String text, Recorder client) {
        world.post(() -> world.chat(player, text));
        world.frame();
        return client.last().plain();
    }

    /**
     * Where a player is after the last frame.
     *
     * @param player The player.
     * @return Their x, y and z in meters.
     */
    private static double[] place(ServerPlayer player) {
        return new double[] {player.getX(), player.getY(), player.getZ()};
    }

    /**
     * The last state a client got about its own player.
     *
     * @param client The client.
     * @return The state.
     */
    private static PlayerState lastState(Recorder client) {
        return (PlayerState)
                client.sent.stream()
                        .filter(PlayerState.class::isInstance)
                        .reduce((a, b) -> b)
                        .orElseThrow();
    }

    /** Players are sent to places and to each other, with permission checked. */
    @Test
    void testTeleport() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.emptyWorld(), spawn, 1, 0)) {
            final Accounts accounts = world.getAccess().accounts();
            final Accounts.Account ownerAccount =
                    accounts.register(
                            "Owner", new byte[] {1}, Accounts.Role.OWNER, false, Clock.systemUTC());
            final Accounts.Account bobAccount =
                    accounts.register(
                            "Bob", new byte[] {2}, Accounts.Role.PLAYER, false, Clock.systemUTC());
            final Recorder ownerClient = new Recorder();
            final Recorder bobClient = new Recorder();
            final ServerPlayer[] players = new ServerPlayer[2];
            world.post(
                    () -> {
                        players[0] = world.join(ownerAccount, ownerClient);
                        players[1] = world.join(bobAccount, bobClient);
                        // Spectators hover, so nobody falls in the empty world
                        world.setGameMode(players[0], GameMode.SPECTATOR);
                        world.setGameMode(players[1], GameMode.SPECTATOR);
                    });
            world.frame();
            final ServerPlayer owner = players[0];
            final ServerPlayer bob = players[1];

            // Whole numbers are a cell's middle across and its bottom up
            assertEquals(
                    "You went to 10.50, 70.00, -4.50.",
                    say(world, owner, "/tp 10 70 -5", ownerClient));
            assertArrayEquals(new double[] {10.5, 70, -4.5}, place(owner), CLOSE);
            final PlayerState sent = lastState(ownerClient);
            assertEquals(Math.round(10.5 * Fixed.ONE), sent.movement().x(), "the client is told");

            // ~ is relative to where the player is, decimals are exact
            say(world, owner, "/tp ~1 ~ ~-2.25", ownerClient);
            assertArrayEquals(new double[] {11.5, 70, -6.75}, place(owner), CLOSE);
            say(world, owner, "/tp 3.25 64.5 0.75", ownerClient);
            assertArrayEquals(new double[] {3.25, 64.5, 0.75}, place(owner), CLOSE);

            // Players need permission
            assertEquals(
                    "You don't have permission to do that.",
                    say(world, bob, "/tp 0 0 0", bobClient));

            // Sending a player to a player, and to a place
            assertEquals("Sent Bob to Owner.", say(world, owner, "/tp bob owner", ownerClient));
            assertArrayEquals(place(owner), place(bob), CLOSE);
            assertEquals("Owner sent you to Owner.", bobClient.last().plain());
            say(world, owner, "/tp Bob 1 2 3", ownerClient);
            assertArrayEquals(new double[] {1.5, 2, 3.5}, place(bob), CLOSE);
            assertEquals("You went to Bob.", say(world, owner, "/tp Bob", ownerClient));
            assertArrayEquals(place(bob), place(owner), CLOSE);

            // An operator who isn't the owner may send others too, as the admin node gives
            say(world, owner, "/op bob", ownerClient);
            assertEquals(
                    "Sent Owner to 0.50, 64.00, 0.50.",
                    say(world, bob, "/tp Owner 0 64 0", bobClient));

            // Nonsense
            for (String bad :
                    List.of(
                            "/tp",
                            "/tp 1 2",
                            "/tp 1 2 3 4 5",
                            "/tp 1e3 0 0",
                            "/tp NaN 0 0",
                            "/tp Infinity 0 0",
                            "/tp 0x10 0 0",
                            "/tp 99999999999 0 0",
                            "/tp ~x 0 0")) {
                final String answer = say(world, owner, bad, ownerClient);
                assertTrue(
                        answer.startsWith("Usage") || answer.endsWith("isn't playing."),
                        bad + ": " + answer);
            }
            assertEquals("Nobody isn't playing.", say(world, owner, "/tp Nobody", ownerClient));
        }
    }

    /** Teleporting keeps the way a player looks. */
    @Test
    void testKeepsLook() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.emptyWorld(), spawn, 1, 0)) {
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
                        world.setGameMode(players[0], GameMode.SPECTATOR);
                    });
            world.frame();
            final ServerPlayer owner = players[0];
            // A bot put in front of the owner faces them
            say(world, owner, "/bot add Alpha", ownerClient);
            final ServerPlayer alpha = world.playerNamed("Alpha");
            say(world, owner, "/tp Alpha 5 64 5", ownerClient);
            assertArrayEquals(new double[] {5.5, 64, 5.5}, place(alpha), CLOSE);
            final PlayerState state = lastState(ownerClient);
            final PlayerState.Other seen =
                    state.getOthers().stream()
                            .filter(other -> other.entity() == alpha.getEntity())
                            .findFirst()
                            .orElseThrow();
            assertEquals(Angle.HALF, seen.movement().yaw(), "still facing the owner");
        }
    }

    /**
     * An empty world whose border is 100 blocks out from the middle on every side.
     *
     * @return Its generator.
     */
    private static WorldGenerator borderedWorld() {
        final Map<Kind, Map<String, String>> files = new EnumMap<>(Kind.class);
        files.computeIfAbsent(Kind.PARAMETER, k -> new TreeMap<>()).put("t:p", "{density:0.0}");
        files.computeIfAbsent(Kind.BIOME, k -> new TreeMap<>())
                .put("t:plain", "{climate:{p:[D;-1.0,1.0]}}");
        files.computeIfAbsent(Kind.WORLD_TYPE, k -> new TreeMap<>())
                .put(
                        "t:world",
                        "{default_block:\"t:stone\", parameters:[T;\"t:p\"],"
                                + " biomes:[T;\"t:plain\"], fallback_biome:\"t:plain\","
                                + " density:{type:\"constant\", value:-1.0},"
                                + " border:{min:[D;-100.0,-100.0,-100.0], max:[D;100.0,100.0,100.0]}}");
        final WorldgenCompiler compiler =
                new WorldgenCompiler(WorldgenData.fromText(files), 1, null);
        final WorldType type =
                compiler.worldType("t:world", null)
                        .orElseThrow(() -> new AssertionError(compiler.getDiagnostics()));
        return new WorldGenerator(type, 1);
    }

    /** Places past the world border are refused; players already sent stay put. */
    @Test
    void testBorder() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", borderedWorld(), spawn, 1, 0)) {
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
                        world.setGameMode(players[0], GameMode.SPECTATOR);
                    });
            world.frame();
            final ServerPlayer owner = players[0];
            say(world, owner, "/tp 100 64 -100", ownerClient);
            assertArrayEquals(new double[] {100.5, 64, -99.5}, place(owner), CLOSE);
            assertEquals(
                    "That's outside the world border.",
                    say(world, owner, "/tp 101 64 0", ownerClient));
            assertEquals(
                    "That's outside the world border.",
                    say(world, owner, "/tp ~ ~ ~-1", ownerClient));
            assertArrayEquals(new double[] {100.5, 64, -99.5}, place(owner), CLOSE);
        }
    }
}
