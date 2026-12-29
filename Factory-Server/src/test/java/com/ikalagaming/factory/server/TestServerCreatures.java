package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.server.ServerFixtures.Member;
import com.ikalagaming.factory.server.ServerFixtures.Session;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.WorldClock;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import lombok.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tests for creatures in a world on the server, and the command that adds and steers them. */
@ExtendWith(ServerFixtures.PermissionNodes.class)
class TestServerCreatures {
    /** Where the world would save; worlds here never write to it. */
    @TempDir Path saveFolder;

    /** A small creature that walks at 2 m/s. */
    private static final CreatureKind RAT =
            new CreatureKind(
                    "test:rat",
                    new MovementProfile("test:critter", SizeClass.SMALL, 2, 3, 0.5, 1, 2, 4, 500),
                    Meters.body(0.4, 0.3, 0.2),
                    0x806040);

    /** What adding a creature replies, with its number. */
    private static final Pattern ADDED = Pattern.compile("Added test:rat (\\d+) at .*");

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
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(Map.of()))) {
            final ServerWorld world = session.world;
            world.creatures().setKinds(List.of(IMP));
            final Member owner = session.joinHoveringOwner().awaitSpawnChunks();
            owner.say("/creature add imp 0 64 0");
            final long imp = world.creatures().entities().getFirst();
            session.frames(10);
            for (int rate : new int[] {WorldClock.NORMAL_RATE, WorldClock.NORMAL_RATE / 2}) {
                owner.say("/tick rate " + rate);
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
        try (Session session = Session.onPlatform(saveFolder, BlockShapes.of(Map.of()))) {
            final ServerWorld world = session.world;
            world.creatures().setKinds(List.of(RAT));
            final Member owner = session.joinHoveringOwner().awaitSpawnChunks();

            assertEquals(
                    "There's no creature kind named wolf.", owner.say("/creature add wolf 0 64 0"));
            final Matcher added = ADDED.matcher(owner.say("/creature add rat 0 64 0"));
            assertTrue(added.matches(), added.toString());
            final long rat = Long.parseLong(added.group(1));
            assertEquals(List.of(rat), world.creatures().entities());
            session.frames(10);
            final Movement settled = world.creatures().movement(rat);
            assertEquals(Fixed.ONE / 2, settled.x());
            assertEquals(Fixed.ofMeters(64), settled.y(), "stands on the spawn platform");
            assertEquals(rat + " test:rat at 0.50, 64.00, 0.50", owner.say("/creature list"));

            final CreatureUpdates first = owner.client().all(CreatureUpdates.class).getFirst();
            assertEquals(List.of(rat), first.getIds());
            assertEquals(
                    "test:rat", first.getKinds().getFirst(), "a new one is sent with its kind");
            owner.client().sent.clear();
            session.frames(5);
            assertTrue(
                    owner.client().all(CreatureUpdates.class).isEmpty(),
                    "nothing is sent while it stands still");

            owner.say("/creature do " + rat + " walk forward");
            session.frames(30);
            final Movement walked = world.creatures().movement(rat);
            assertEquals(-RAT.movement().gait().walkSpeed(), walked.vz(), "at its own speed");
            assertTrue(walked.z() < settled.z() - Fixed.ONE / 2, "walked toward -z");

            owner.say("/tick freeze");
            final Movement frozen = world.creatures().movement(rat);
            session.frames(10);
            assertEquals(frozen, world.creatures().movement(rat), "a frozen world holds creatures");
            owner.say("/tick unfreeze");
            session.frames(5);
            assertNotEquals(frozen, world.creatures().movement(rat));

            assertEquals("There's no creature 99999.", owner.say("/creature do 99999 idle"));
            final List<CreatureUpdates> moves = owner.client().all(CreatureUpdates.class);
            assertTrue(moves.size() > 1, "moves are sent while it walks");
            assertEquals("", moves.getLast().getKinds().getFirst(), "a known one comes without");
            assertEquals("Removed 1 creature.", owner.say("/creature remove all"));
            assertTrue(world.creatures().entities().isEmpty());
            assertEquals(
                    List.of(rat), owner.client().all(CreatureUpdates.class).getLast().getGone());
        }
    }
}
