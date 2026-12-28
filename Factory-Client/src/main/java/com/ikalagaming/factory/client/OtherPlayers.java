package com.ikalagaming.factory.client;

import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The other players the server says are near, kept as entities in a world of their own for drawing:
 * each with a {@link Movement} placed a little in the past, between the two states the server sent
 * around that time, and an {@link Appearance} once the server sent how they look. They are never
 * simulated here. Main thread only.
 *
 * <p>The time drawn trails the newest state by {@link #DELAY_FRAMES}, measured against the client's
 * own frames so it moves smoothly even when states arrive in bunches. A player new to the client,
 * or one who moved too far in one step to have walked it, is placed rather than slid.
 *
 * @author Ches Burks
 */
public final class OtherPlayers {

    /** How many frames behind the newest state players are drawn. */
    static final double DELAY_FRAMES = 2;

    /** How many states each player keeps to draw between. */
    static final int SAMPLES = 16;

    /** How far a player may move between two states, in meters, before being placed, not slid. */
    static final double SNAP_METERS = 4;

    /** How quickly the measured lead of the client's frames over the server's follows changes. */
    private static final double LEAD_SMOOTHING = 0.05;

    /** How far the measured lead may be from a new measure before it is taken whole. */
    private static final double LEAD_RESET_FRAMES = 8;

    /** One player's recent states, oldest first, in a ring. */
    private static final class Remote {
        /** Their entity in {@link #world}. */
        final long local;

        /** Each kept state's frame. */
        final long[] frames = new long[SAMPLES];

        /** Each kept state. */
        final Movement[] movements = new Movement[SAMPLES];

        /** How many states are kept. */
        int count;

        /** Where the oldest is. */
        int start;

        /**
         * A player not seen in any state yet.
         *
         * @param local Their entity in the drawing world.
         */
        Remote(long local) {
            this.local = local;
        }

        /**
         * Keep a state, dropping the oldest when full. States must come in frame order.
         *
         * @param frame Its frame.
         * @param movement Their movement.
         */
        void add(long frame, Movement movement) {
            final int at;
            if (count < SAMPLES) {
                at = (start + count) % SAMPLES;
                ++count;
            } else {
                at = start;
                start = (start + 1) % SAMPLES;
            }
            frames[at] = frame;
            movements[at] = movement;
        }

        /**
         * The kept state at an index.
         *
         * @param index From 0, the oldest.
         * @return Its slot in the ring.
         */
        int slot(int index) {
            return (start + index) % SAMPLES;
        }
    }

    /**
     * The players, as entities to draw.
     *
     * @return The world.
     */
    @Getter private final World world = new World();

    /** The players, by their entity on the server. */
    private final Map<Long, Remote> remotes = new HashMap<>();

    /** The looks the server sent for players not here yet, by their entity on the server. */
    private final Map<Long, Appearance> looks = new HashMap<>();

    /** The newest state's frame; -1 for none. */
    private long newest = -1;

    /** How many frames the client's are ahead of the server's states, smoothed; NaN before any. */
    private double lead = Double.NaN;

    /** The frame last drawn, so drawing never goes back in time. */
    private double drawn = Double.NEGATIVE_INFINITY;

    /** The player's own entity on the server; -1 before joining. */
    private long self = -1;

    /** The player's own entity in {@link #world}, or -1 before it is placed. */
    private long selfLocal = -1;

    /**
     * Name the player's own entity, whose look is kept apart from the others'.
     *
     * @param entity Their entity on the server.
     */
    public void setSelf(long entity) {
        self = entity;
    }

    /**
     * How the player looks, as the server last said.
     *
     * @return The look, or null if the server hasn't said yet.
     */
    public Appearance ownLook() {
        return self < 0 ? null : looks.get(self);
    }

    /**
     * Take the other players from a state. States older than the newest are ignored, as they can
     * arrive out of order; players missing from the newest are gone.
     *
     * @param frame The state's frame.
     * @param others The players near.
     * @param clientFrame The client's frame when it arrived, to measure how far ahead it runs.
     */
    public void onState(long frame, @NonNull List<PlayerState.Other> others, long clientFrame) {
        if (frame <= newest) {
            return;
        }
        newest = frame;
        final double measured = (double) clientFrame - frame;
        if (Double.isNaN(lead) || Math.abs(measured - lead) > LEAD_RESET_FRAMES) {
            lead = measured;
        } else {
            lead += (measured - lead) * LEAD_SMOOTHING;
        }
        final Set<Long> present = new HashSet<>();
        for (PlayerState.Other other : others) {
            present.add(other.entity());
            Remote remote = remotes.get(other.entity());
            if (remote == null) {
                remote = new Remote(world.create());
                remotes.put(other.entity(), remote);
                world.set(PlayerSimulation.MOVEMENT, remote.local, other.movement());
                final Appearance look = looks.get(other.entity());
                if (look != null) {
                    world.set(Appearance.COMPONENT, remote.local, look);
                }
            }
            remote.add(frame, other.movement());
        }
        final Iterator<Map.Entry<Long, Remote>> each = remotes.entrySet().iterator();
        while (each.hasNext()) {
            final Map.Entry<Long, Remote> entry = each.next();
            if (!present.contains(entry.getKey())) {
                world.destroy(entry.getValue().local);
                looks.remove(entry.getKey());
                each.remove();
            }
        }
    }

    /**
     * Take how a player looks.
     *
     * @param entity Their entity on the server.
     * @param appearance How they look.
     */
    public void onLook(long entity, @NonNull Appearance appearance) {
        looks.put(entity, appearance);
        if (entity == self && selfLocal >= 0) {
            world.set(Appearance.COMPONENT, selfLocal, appearance);
        }
        final Remote remote = remotes.get(entity);
        if (remote != null) {
            world.set(Appearance.COMPONENT, remote.local, appearance);
        }
    }

    /**
     * Place every player where they were a little in the past.
     *
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     */
    public void update(double clientFrame) {
        if (Double.isNaN(lead)) {
            return;
        }
        final double at = Math.max(drawn, clientFrame - lead - DELAY_FRAMES);
        drawn = at;
        for (Remote remote : remotes.values()) {
            world.set(PlayerSimulation.MOVEMENT, remote.local, movementAt(remote, at));
        }
    }

    /**
     * Place the player themself in the world, to be drawn with the others: where the camera is, not
     * in the past like them. Their look is the one the server last sent for them.
     *
     * @param movement Their movement as the camera sees it.
     * @return Their entity in {@link #getWorld()}.
     */
    public long placeSelf(@NonNull Movement movement) {
        if (selfLocal < 0) {
            selfLocal = world.create();
            final Appearance look = ownLook();
            if (look != null) {
                world.set(Appearance.COMPONENT, selfLocal, look);
            }
        }
        world.set(PlayerSimulation.MOVEMENT, selfLocal, movement);
        return selfLocal;
    }

    /**
     * Another player's entity in {@link #getWorld()}.
     *
     * @param index Which, in the order they joined (by entity), as {@link #drawn} lists them.
     * @return The entity, or -1 if there's no such player.
     */
    public long drawnEntity(int index) {
        final List<Long> entities = remotes.keySet().stream().sorted().toList();
        return index >= 0 && index < entities.size() ? remotes.get(entities.get(index)).local : -1;
    }

    /**
     * The player's own entity in {@link #getWorld()}.
     *
     * @return It, or -1 before it is placed.
     */
    public long selfEntity() {
        return selfLocal;
    }

    /**
     * How many players are near.
     *
     * @return The count.
     */
    public int count() {
        return remotes.size();
    }

    /**
     * Where another player is drawn, as the last {@link #update} placed them.
     *
     * @param entity Their entity on the server.
     * @return Their movement, or null if they aren't near.
     */
    public Movement drawnMovement(long entity) {
        final Remote remote = remotes.get(entity);
        return remote == null ? null : world.get(PlayerSimulation.MOVEMENT, remote.local);
    }

    /**
     * Where any player is drawn: another as {@link #drawnMovement}, or the player themself.
     *
     * @param entity Their entity on the server.
     * @param own The player's own movement as drawn.
     * @return Their movement, or null if they aren't near.
     */
    public Movement drawnMovement(long entity, Movement own) {
        return entity == self ? own : drawnMovement(entity);
    }

    /**
     * Where each player is drawn, as the last {@link #update} placed them.
     *
     * @return Their movements, in the order they joined (by entity).
     */
    public List<Movement> drawn() {
        final List<Movement> movements = new ArrayList<>();
        remotes.keySet().stream()
                .sorted()
                .forEach(
                        entity ->
                                movements.add(
                                        world.get(
                                                PlayerSimulation.MOVEMENT,
                                                remotes.get(entity).local)));
        return movements;
    }

    /**
     * A player's movement at a time, between the kept states around it; the oldest before them and
     * the newest after.
     *
     * @param remote The player.
     * @param frame The time, in frames.
     * @return The movement.
     */
    static Movement movementAt(Remote remote, double frame) {
        final int last = remote.slot(remote.count - 1);
        if (frame >= remote.frames[last]) {
            return remote.movements[last];
        }
        for (int i = remote.count - 2; i >= 0; --i) {
            final int before = remote.slot(i);
            if (remote.frames[before] <= frame) {
                final int after = remote.slot(i + 1);
                final double t =
                        (frame - remote.frames[before])
                                / (remote.frames[after] - remote.frames[before]);
                return between(remote.movements[before], remote.movements[after], t);
            }
        }
        return remote.movements[remote.slot(0)];
    }

    /**
     * A movement part way from one to the next: position, speed and look slid, the turn the short
     * way round, and the mode and footing of the nearer one. Too far apart to have moved between,
     * the later one.
     *
     * @param a The earlier movement.
     * @param b The later movement.
     * @param t How far from a to b, 0 to 1.
     * @return The movement.
     */
    public static Movement between(@NonNull Movement a, @NonNull Movement b, double t) {
        final double dx = (double) (b.x() - a.x()) / Fixed.ONE;
        final double dy = (double) (b.y() - a.y()) / Fixed.ONE;
        final double dz = (double) (b.z() - a.z()) / Fixed.ONE;
        if (dx * dx + dy * dy + dz * dz > SNAP_METERS * SNAP_METERS) {
            return b;
        }
        final Movement near = t < 0.5 ? a : b;
        int turn = (b.yaw() - a.yaw()) % Angle.TURN;
        if (turn > Angle.HALF) {
            turn -= Angle.TURN;
        } else if (turn < -Angle.HALF) {
            turn += Angle.TURN;
        }
        final int yaw = Math.floorMod(a.yaw() + (int) Math.round(turn * t), Angle.TURN);
        return new Movement(
                near.mode(),
                lerp(a.x(), b.x(), t),
                lerp(a.y(), b.y(), t),
                lerp(a.z(), b.z(), t),
                lerp(a.vx(), b.vx(), t),
                lerp(a.vy(), b.vy(), t),
                lerp(a.vz(), b.vz(), t),
                yaw,
                (int) lerp(a.pitch(), b.pitch(), t),
                near.onGround());
    }

    /**
     * A number part way between two.
     *
     * @param a The first.
     * @param b The second.
     * @param t How far, 0 to 1.
     * @return The number, rounded.
     */
    private static long lerp(long a, long b, double t) {
        return a + Math.round((b - a) * t);
    }

    /** Forget every player, as when leaving the game. */
    public void clear() {
        for (Remote remote : remotes.values()) {
            world.destroy(remote.local);
        }
        remotes.clear();
        if (selfLocal >= 0) {
            world.destroy(selfLocal);
            selfLocal = -1;
        }
        looks.clear();
        newest = -1;
        lead = Double.NaN;
        drawn = Double.NEGATIVE_INFINITY;
    }
}
