package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Member;
import com.ikalagaming.factory.server.ServerFixtures.Session;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.world.gen.WorldGenerator;
import com.ikalagaming.factory.world.gen.WorldType;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Tests for {@code /tp}. */
@ExtendWith(ServerFixtures.PermissionNodes.class)
class TestTeleport {
    /** Where the world would save; worlds here never write to it. */
    @TempDir Path saveFolder;

    /** How close places must be, in meters. */
    private static final double CLOSE = 1e-3;

    /**
     * Where a player is after the last frame.
     *
     * @param player The player.
     * @return Their x, y and z in meters.
     */
    private static double[] place(ServerPlayer player) {
        return new double[] {player.getX(), player.getY(), player.getZ()};
    }

    /** Players are sent to places and to each other, with permission checked. */
    @Test
    void testTeleport() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinHoveringOwner();
            final Member bob =
                    session.joinHovering(session.register("Bob", Accounts.Role.PLAYER, false));

            // Whole numbers are a cell's middle across and its bottom up
            assertEquals("You went to 10.50, 70.00, -4.50.", owner.say("/tp 10 70 -5"));
            assertArrayEquals(new double[] {10.5, 70, -4.5}, place(owner.player()), CLOSE);
            final PlayerState sent = owner.client().newest(PlayerState.class);
            assertEquals(Math.round(10.5 * Fixed.ONE), sent.movement().x(), "the client is told");

            // ~ is relative to where the player is, decimals are exact
            owner.say("/tp ~1 ~ ~-2.25");
            assertArrayEquals(new double[] {11.5, 70, -6.75}, place(owner.player()), CLOSE);
            owner.say("/tp 3.25 64.5 0.75");
            assertArrayEquals(new double[] {3.25, 64.5, 0.75}, place(owner.player()), CLOSE);

            // Players need permission
            assertEquals("You don't have permission to do that.", bob.say("/tp 0 0 0"));

            // Sending a player to a player, and to a place
            assertEquals("Sent Bob to Owner.", owner.say("/tp bob owner"));
            assertArrayEquals(place(owner.player()), place(bob.player()), CLOSE);
            assertEquals("Owner sent you to Owner.", bob.heard());
            owner.say("/tp Bob 1 2 3");
            assertArrayEquals(new double[] {1.5, 2, 3.5}, place(bob.player()), CLOSE);
            assertEquals("You went to Bob.", owner.say("/tp Bob"));
            assertArrayEquals(place(bob.player()), place(owner.player()), CLOSE);

            // An operator who isn't the owner may send others too, as the admin node gives
            owner.say("/op bob");
            assertEquals("Sent Owner to 0.50, 64.00, 0.50.", bob.say("/tp Owner 0 64 0"));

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
                final String answer = owner.say(bad);
                assertTrue(
                        answer.startsWith("Usage") || answer.endsWith("isn't playing."),
                        bad + ": " + answer);
            }
            assertEquals("Nobody isn't playing.", owner.say("/tp Nobody"));
        }
    }

    /** Teleporting keeps the way a player looks. */
    @Test
    void testKeepsLook() {
        try (Session session = Session.inAir(saveFolder)) {
            final Member owner = session.joinHoveringOwner();
            // A bot put in front of the owner faces them
            owner.say("/bot add Alpha");
            final ServerPlayer alpha = session.world.playerNamed("Alpha");
            owner.say("/tp Alpha 5 64 5");
            assertArrayEquals(new double[] {5.5, 64, 5.5}, place(alpha), CLOSE);
            final PlayerState state = owner.client().newest(PlayerState.class);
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
    void testBorder() {
        try (Session session = Session.inAir(saveFolder, borderedWorld())) {
            final Member owner = session.joinHoveringOwner();
            owner.say("/tp 100 64 -100");
            assertArrayEquals(new double[] {100.5, 64, -99.5}, place(owner.player()), CLOSE);
            assertEquals("That's outside the world border.", owner.say("/tp 101 64 0"));
            assertEquals("That's outside the world border.", owner.say("/tp ~ ~ ~-1"));
            assertArrayEquals(new double[] {100.5, 64, -99.5}, place(owner.player()), CLOSE);
        }
    }
}
