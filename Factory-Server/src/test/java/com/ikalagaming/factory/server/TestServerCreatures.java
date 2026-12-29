package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.WorldClock;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.gen.SpawnFinder;

import lombok.NonNull;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tests for creatures in a world on the server, and the command that adds and steers them. */
class TestServerCreatures {
    /** Where the world would save; worlds here never write to it. */
    @TempDir Path saveFolder;

    /** Who declares the nodes in these tests. */
    private static final String OWNER = "TestServerCreatures";

    /** A small creature that walks at 2 m/s. */
    private static final CreatureKind RAT =
            new CreatureKind(
                    "test:rat",
                    new MovementProfile("test:critter", SizeClass.SMALL, 2, 3, 0.5, 1, 2, 4, 500),
                    Meters.body(0.4, 0.3, 0.2),
                    0x806040);

    /** What adding a creature replies, with its number. */
    private static final Pattern ADDED = Pattern.compile("Added test:rat (\\d+) at .*");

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
        return client.last().plain();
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
     * The creature updates a client was sent, oldest first.
     *
     * @param client The client.
     * @return The updates.
     */
    private static List<CreatureUpdates> updates(Recorder client) {
        return client.sent.stream()
                .filter(CreatureUpdates.class::isInstance)
                .map(CreatureUpdates.class::cast)
                .toList();
    }

    /** A creature that teleports 2 blocks at a time, every 0.4 s. */
    private static final CreatureKind IMP =
            new CreatureKind(
                    "test:imp",
                    new MovementProfile("test:imp", SizeClass.SMALL, 2, 3, 0.5, 1, 2, 4, 500)
                            .withSpecials(new MovementProfile.Specials(0, 0, 0, 0, 2, 0.1, 0.4)),
                    Meters.body(0.4, 0.3, 0.2),
                    0x804060);

    /** Wants to teleport a block back and forth along x in every frame it is asked. */
    private static final class Blinking implements BotBehavior {
        /** Where it was when last asked for its input. */
        private Movement self;

        @Override
        public PlayerInput input(
                long frame, @NonNull Movement self, @NonNull Function<String, Movement> players) {
            this.self = self;
            return PlayerInput.NONE;
        }

        @Override
        public TeleportRequest teleport() {
            final long step = self.x() < Fixed.ONE ? Fixed.ONE : -Fixed.ONE;
            return new TeleportRequest(self.x() + step, self.y(), self.z());
        }
    }

    /**
     * The time between teleports is the world's, like everything else a creature does: at a slower
     * rate it takes as many world frames, so more command frames.
     */
    @Test
    void testTeleportCooldownFollowsTheWorld() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.emptyWorld(), spawn, 1, 0)) {
            world.creatures().setKinds(List.of(IMP));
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
            final ServerPlayer[] players = new ServerPlayer[1];
            world.post(
                    () -> {
                        players[0] = world.join(account, client);
                        world.setGameMode(players[0], GameMode.SPECTATOR);
                    });
            world.frame();
            TestServerWorld.awaitSpawnChunks(world, players[0]);
            say(world, players[0], "/creature add imp 0 64 0", client);
            final long imp = world.creatures().entities().getFirst();
            frames(world, 10);
            for (int rate : new int[] {WorldClock.NORMAL_RATE, WorldClock.NORMAL_RATE / 2}) {
                say(world, players[0], "/tick rate " + rate, client);
                world.creatures().steer(imp, new Blinking());
                awaitTeleport(world, imp);
                final long worldFrames = world.clock().worldFrames();
                final long commandFrames = world.getFrames();
                awaitTeleport(world, imp);
                assertEquals(
                        IMP.movement().teleportFrames(),
                        world.clock().worldFrames() - worldFrames,
                        "at a rate of " + rate);
                assertEquals(
                        (double) IMP.movement().teleportFrames() * WorldClock.NORMAL_RATE / rate,
                        world.getFrames() - commandFrames,
                        1,
                        "command frames at a rate of " + rate);
            }
        }
    }

    /**
     * Run frames until a creature teleports.
     *
     * @param world The world.
     * @param creature The creature.
     */
    private static void awaitTeleport(ServerWorld world, long creature) {
        final long before = world.creatures().movement(creature).x();
        for (int i = 0; i < 1000; ++i) {
            world.frame();
            if (world.creatures().movement(creature).x() != before) {
                return;
            }
        }
        throw new AssertionError("It never teleported");
    }

    /**
     * Creatures are added, steered by their behavior in world frames, held by a frozen clock, and
     * removed.
     */
    @Test
    void testCreatures() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.emptyWorld(), spawn, 1, 0)) {
            world.creatures().setKinds(List.of(RAT));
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
            TestServerWorld.awaitSpawnChunks(world, owner);

            assertEquals(
                    "There's no creature kind named wolf.",
                    say(world, owner, "/creature add wolf 0 64 0", ownerClient));
            final Matcher added =
                    ADDED.matcher(say(world, owner, "/creature add rat 0 64 0", ownerClient));
            assertTrue(added.matches(), added.toString());
            final long rat = Long.parseLong(added.group(1));
            assertEquals(List.of(rat), world.creatures().entities());
            frames(world, 10);
            final Movement settled = world.creatures().movement(rat);
            assertEquals(Fixed.ONE / 2, settled.x());
            assertEquals(Fixed.ofMeters(64), settled.y(), "stands on the spawn platform");
            assertEquals(
                    rat + " test:rat at 0.50, 64.00, 0.50",
                    say(world, owner, "/creature list", ownerClient));

            final CreatureUpdates first = updates(ownerClient).getFirst();
            assertEquals(List.of(rat), first.getIds());
            assertEquals(
                    "test:rat", first.getKinds().getFirst(), "a new one is sent with its kind");
            ownerClient.sent.clear();
            frames(world, 5);
            assertTrue(updates(ownerClient).isEmpty(), "nothing is sent while it stands still");

            say(world, owner, "/creature do " + rat + " walk forward", ownerClient);
            frames(world, 30);
            final Movement walked = world.creatures().movement(rat);
            assertEquals(-RAT.movement().gait().walkSpeed(), walked.vz(), "at its own speed");
            assertTrue(walked.z() < settled.z() - Fixed.ONE / 2, "walked toward -z");

            say(world, owner, "/tick freeze", ownerClient);
            final Movement frozen = world.creatures().movement(rat);
            frames(world, 10);
            assertEquals(frozen, world.creatures().movement(rat), "a frozen world holds creatures");
            say(world, owner, "/tick unfreeze", ownerClient);
            frames(world, 5);
            assertNotEquals(frozen, world.creatures().movement(rat));

            assertEquals(
                    "There's no creature 99999.",
                    say(world, owner, "/creature do 99999 idle", ownerClient));
            final List<CreatureUpdates> moves = updates(ownerClient);
            assertTrue(moves.size() > 1, "moves are sent while it walks");
            assertEquals("", moves.getLast().getKinds().getFirst(), "a known one comes without");
            assertEquals(
                    "Removed 1 creature.", say(world, owner, "/creature remove all", ownerClient));
            assertTrue(world.creatures().entities().isEmpty());
            assertEquals(List.of(rat), updates(ownerClient).getLast().getGone());
        }
    }
}
