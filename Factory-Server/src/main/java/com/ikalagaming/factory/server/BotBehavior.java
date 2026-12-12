package com.ikalagaming.factory.server;

import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;

import lombok.NonNull;

import java.util.List;
import java.util.function.Function;

/**
 * What a fake player does: each frame it makes the bot's input, buttons and where it looks, as a
 * player's keys and mouse would. Behaviors never move a bot themselves, so bots follow the same
 * rules as players. Tick thread only.
 *
 * @author Ches Burks
 */
@FunctionalInterface
public interface BotBehavior {

    /** How fast a bot walking a circle goes, in meters per second, as walking does. */
    double WALK_SPEED = 4.3;

    /** How near a following bot stays, in meters. */
    double FOLLOW_DISTANCE = 2.5;

    /** How far behind a following bot starts to sprint, in meters. */
    double SPRINT_DISTANCE = 8;

    /**
     * The input for a frame.
     *
     * @param frame The frame.
     * @param self The bot's movement before it.
     * @param players Each player's movement by name, or null if there is no such player.
     * @return The input.
     */
    PlayerInput input(
            long frame, @NonNull Movement self, @NonNull Function<String, Movement> players);

    /**
     * Where it wants to teleport after the input it just gave, for creatures that teleport.
     *
     * @return The teleport, or null for none.
     */
    default TeleportRequest teleport() {
        return null;
    }

    /**
     * Stand still, looking where it looks.
     *
     * @return The behavior.
     */
    static BotBehavior idle() {
        return (frame, self, players) -> new PlayerInput(0, self.yaw(), self.pitch());
    }

    /**
     * Hold movement buttons, looking where it looks.
     *
     * @param buttons The buttons, such as {@link PlayerInput#FORWARD}.
     * @return The behavior.
     */
    static BotBehavior hold(int buttons) {
        return (frame, self, players) -> new PlayerInput(buttons, self.yaw(), self.pitch());
    }

    /**
     * Walk forward while turning left, around a circle.
     *
     * @param radius The circle's radius, in meters.
     * @return The behavior.
     * @throws IllegalArgumentException If the radius isn't positive.
     */
    static BotBehavior circle(double radius) {
        if (radius <= 0) {
            throw new IllegalArgumentException("A circle needs a radius above 0");
        }
        final double turnsPerFrame =
                WALK_SPEED * Frames.FRAME_MILLIS / 1000.0 / (2 * Math.PI * radius);
        final int turn = Math.max(1, (int) Math.round(turnsPerFrame * Angle.TURN));
        return (frame, self, players) ->
                new PlayerInput(PlayerInput.FORWARD, Angle.wrap((long) self.yaw() - turn), 0);
    }

    /**
     * Walk toward a player, stopping near them, and sprint when far behind.
     *
     * @param name The player's name.
     * @return The behavior.
     */
    static BotBehavior follow(@NonNull String name) {
        return (frame, self, players) -> {
            final Movement target = players.apply(name);
            if (target == null) {
                return new PlayerInput(0, self.yaw(), self.pitch());
            }
            final double dx = (double) (target.x() - self.x()) / Fixed.ONE;
            final double dz = (double) (target.z() - self.z()) / Fixed.ONE;
            final double distance = Math.hypot(dx, dz);
            if (distance < FOLLOW_DISTANCE) {
                return new PlayerInput(0, self.yaw(), 0);
            }
            return new PlayerInput(
                    distance > SPRINT_DISTANCE
                            ? PlayerInput.FORWARD | PlayerInput.SPRINT
                            : PlayerInput.FORWARD,
                    yawToward(dx, dz),
                    0);
        };
    }

    /**
     * Play recorded inputs from the start, over and over.
     *
     * @param inputs The inputs, one a frame.
     * @return The behavior.
     * @throws IllegalArgumentException If there are none.
     */
    static BotBehavior replay(@NonNull List<PlayerInput> inputs) {
        if (inputs.isEmpty()) {
            throw new IllegalArgumentException("Nothing was recorded");
        }
        final List<PlayerInput> copy = List.copyOf(inputs);
        final long[] next = {0};
        return (frame, self, players) -> copy.get((int) (next[0]++ % copy.size()));
    }

    /**
     * The yaw that faces along a direction: forward at a yaw is (sin, -cos) of it in x and z.
     *
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @return The yaw.
     */
    static int yawToward(double dx, double dz) {
        final double radians = Math.atan2(dx, -dz);
        return Angle.wrap(Math.round(radians / (2 * Math.PI) * Angle.TURN));
    }
}
