package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.server.ServerFixtures.Member;
import com.ikalagaming.factory.server.ServerFixtures.Session;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

/** Tests for fake players and the commands that steer them. */
@ExtendWith(ServerFixtures.PermissionNodes.class)
class TestBots {
    /** Where the world would save; worlds here never write to it. */
    @TempDir Path saveFolder;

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
    void testBots() {
        try (Session session = Session.inAir(saveFolder)) {
            final ServerWorld world = session.world;
            final Member owner = session.joinHoveringOwner();

            assertEquals("Added Alpha.", owner.say("/bot add Alpha"));
            assertEquals(1, world.playerCount(), "bots don't count as people");
            final ServerPlayer alpha = world.playerNamed("Alpha");
            assertTrue(alpha.isBot());
            final double[] start = place(alpha);
            // The owner stands at the middle of the spawn block, facing -z
            assertEquals(0.5, start[0], 1e-3);
            assertEquals(-1.5, start[1], 1e-3, "in front of the owner");
            final PlayerState state = owner.client().newest(PlayerState.class);
            assertEquals(alpha.getEntity(), state.getOthers().getFirst().entity());
            assertEquals(Angle.HALF, state.getOthers().getFirst().movement().yaw());

            owner.say("/bot do Alpha walk forward");
            session.frames(30);
            final double[] walked = place(alpha);
            assertTrue(walked[1] > start[1] + 2, "walked toward +z, facing the owner");

            owner.say("/bot equip Alpha head test:item/helmet");
            assertEquals(
                    "test:item/helmet",
                    session.ask(() -> world.appearance(alpha).equipment().get("head")));

            owner.say("/bot do Alpha follow");
            session.frames(300);
            final double[] followed = place(alpha);
            assertTrue(
                    Math.hypot(followed[0] - 0.5, followed[1] - 0.5)
                            < BotBehavior.FOLLOW_DISTANCE + 1,
                    () -> "came back near the owner: " + followed[0] + ", " + followed[1]);

            owner.say("/bot record still");
            session.frames(9);
            assertEquals("Recorded 10 frames.", owner.say("/bot record stop"));
            assertEquals("Alpha will replay still.", owner.say("/bot do Alpha replay still"));
            assertEquals(
                    "There's no recording named nothing.",
                    owner.say("/bot do Alpha replay nothing"));
            assertEquals("There's no bot named Owner.", owner.say("/bot do Owner idle"));
            assertTrue(owner.say("/bot do Alpha dance").startsWith("Usage"));

            owner.say("/bot add Beta");
            assertEquals("Bots: Alpha, Beta", owner.say("/bot list"));
            assertEquals("Removed 2 bots.", owner.say("/bot remove all"));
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
