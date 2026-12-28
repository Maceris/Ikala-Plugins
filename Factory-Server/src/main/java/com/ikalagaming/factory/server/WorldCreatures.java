package com.ikalagaming.factory.server;

import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Creature;
import com.ikalagaming.factory.sim.Creatures;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Placing;

import lombok.NonNull;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The creatures of a {@link ServerWorld}: what they are, what each does, and telling players about
 * them. Tick thread only, except where noted.
 */
public final class WorldCreatures {

    /** The world. */
    private final ServerWorld world;

    /** What the world simulates, creatures among it. */
    private final World sim;

    /** The loaded blocks, as creatures move through them; unloaded chunks are solid. */
    private final BlockView worldBlocks;

    /** The creature kinds, by full name. */
    private volatile Map<String, CreatureKind> kinds = Map.of();

    /** Each creature's behavior, by entity, in the order they were added. Tick thread only. */
    private final Map<Long, BotBehavior> behaviors = new LinkedHashMap<>();

    /** The frame each creature last used a door in, by entity. Tick thread only. */
    private final Map<Long, Long> uses = new HashMap<>();

    /** The first world frame each creature that has teleported can teleport again. */
    private final Map<Long, Long> teleports = new HashMap<>();

    /**
     * No creatures yet.
     *
     * @param world The world.
     * @param sim What it simulates.
     * @param worldBlocks Its loaded blocks; unloaded chunks are solid.
     */
    WorldCreatures(@NonNull ServerWorld world, @NonNull World sim, @NonNull BlockView worldBlocks) {
        this.world = world;
        this.sim = sim;
        this.worldBlocks = worldBlocks;
    }

    /**
     * Use these creature kinds, replacing any from before. Tick thread, or before the world runs.
     *
     * @param kinds The kinds.
     */
    public void setKinds(@NonNull Collection<CreatureKind> kinds) {
        final Map<String, CreatureKind> byName = new LinkedHashMap<>();
        for (CreatureKind kind : kinds) {
            byName.put(kind.name(), kind);
        }
        this.kinds = Map.copyOf(byName);
    }

    /**
     * A creature kind by its full name, or by its name without the namespace when only one kind has
     * it.
     *
     * @param name The name as typed.
     * @return The kind, or empty if there is no such kind or more than one.
     */
    public Optional<CreatureKind> kindNamed(@NonNull String name) {
        final String wanted = name.strip().toLowerCase(java.util.Locale.ROOT);
        final CreatureKind exact = kinds.get(wanted);
        if (exact != null) {
            return Optional.of(exact);
        }
        if (wanted.contains(":")) {
            return Optional.empty();
        }
        final List<CreatureKind> matches =
                kinds.values().stream()
                        .filter(
                                kind ->
                                        kind.name()
                                                .substring(kind.name().indexOf(':') + 1)
                                                .equals(wanted))
                        .toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    /**
     * Add a creature, standing still. It steps in world frames, with its inputs from its behavior,
     * idle to start with, and is never saved. Tick thread only.
     *
     * @param kind Its kind.
     * @param x The x of its feet, in meters.
     * @param y The y of its feet, in meters.
     * @param z The z of its feet, in meters.
     * @param yaw Which way it faces.
     * @return Its entity.
     */
    public long add(@NonNull CreatureKind kind, double x, double y, double z, int yaw) {
        final long entity = sim.create();
        sim.set(
                Creatures.CREATURE,
                entity,
                new Creature(kind.name(), kind.body(), kind.movement().gait()));
        sim.set(
                PlayerSimulation.MOVEMENT,
                entity,
                new Movement(
                        MoveMode.WALKING,
                        Math.round(x * Fixed.ONE),
                        Math.round(y * Fixed.ONE),
                        Math.round(z * Fixed.ONE),
                        0,
                        0,
                        0,
                        Angle.wrap(yaw),
                        0,
                        false));
        sim.set(PlayerSimulation.INPUT, entity, new PlayerInput(0, Angle.wrap(yaw), 0));
        behaviors.put(entity, BotBehavior.idle());
        return entity;
    }

    /**
     * Remove a creature. Tick thread only.
     *
     * @param entity Its entity.
     * @return Whether there was such a creature.
     */
    public boolean remove(long entity) {
        if (behaviors.remove(entity) == null) {
            return false;
        }
        uses.remove(entity);
        teleports.remove(entity);
        sim.destroy(entity);
        return true;
    }

    /**
     * The behaviors. Tick thread only.
     *
     * @return Their entities, in the order they were added.
     */
    public List<Long> entities() {
        return List.copyOf(behaviors.keySet());
    }

    /**
     * Give a creature something to do. Tick thread only.
     *
     * @param entity Its entity.
     * @param behavior What it does, making its input each world frame.
     * @return Whether there was such a creature.
     */
    public boolean steer(long entity, @NonNull BotBehavior behavior) {
        if (!behaviors.containsKey(entity)) {
            return false;
        }
        behaviors.put(entity, behavior);
        return true;
    }

    /**
     * What a creature is doing. Tick thread only.
     *
     * @param entity Its entity.
     * @return Its behavior, or null if there is no such creature.
     */
    public BotBehavior behavior(long entity) {
        return behaviors.get(entity);
    }

    /**
     * A creature's kind, body and gait. Tick thread only.
     *
     * @param entity Its entity.
     * @return The creature, or null if there is no such creature.
     */
    public Creature get(long entity) {
        return behaviors.containsKey(entity) ? sim.get(Creatures.CREATURE, entity) : null;
    }

    /**
     * Where a creature is and how it moves. Tick thread only.
     *
     * @param entity Its entity.
     * @return Its movement, or null if there is no such creature.
     */
    public Movement movement(long entity) {
        return behaviors.containsKey(entity) ? sim.get(PlayerSimulation.MOVEMENT, entity) : null;
    }

    /**
     * Give each creature where the world is simulated its input from its behavior, then step them
     * all. Part of a world frame. Tick thread only.
     *
     * @param worldFrame The world frame. Teleports recover by these, which run faster or slower
     *     with the world, while behaviors think by the command frames.
     */
    void step(long worldFrame) {
        final long frame = world.getFrames();
        for (Map.Entry<Long, BotBehavior> entry : behaviors.entrySet()) {
            final long entity = entry.getKey();
            final Movement movement = sim.get(PlayerSimulation.MOVEMENT, entity);
            if (!world.simulatedAt(
                    Fixed.block(movement.x()),
                    Fixed.block(movement.y()),
                    Fixed.block(movement.z()))) {
                continue;
            }
            sim.set(
                    PlayerSimulation.INPUT,
                    entity,
                    entry.getValue().input(frame, movement, world::movementOf).sanitized());
            final TeleportRequest teleport = entry.getValue().teleport();
            if (teleport != null) {
                teleport(entity, teleport, worldFrame);
            }
        }
        Creatures.step(sim, worldBlocks, world::simulatedAt);
        for (long entity : behaviors.keySet()) {
            if (sim.get(PlayerSimulation.INPUT, entity).held(PlayerInput.PLACE)) {
                useDoor(entity, frame);
            }
        }
    }

    /**
     * Teleport a creature where its behavior asked, if its kind teleports that far, its last
     * teleport is long enough ago, and its body fits there. The target may be up to a block further
     * than its teleport, since a creature doesn't stand exactly in the middle of its cell. Tick
     * thread only.
     *
     * @param entity The creature.
     * @param teleport Where to.
     * @param frame The world frame.
     */
    private void teleport(long entity, TeleportRequest teleport, long frame) {
        final Long ready = teleports.get(entity);
        if (ready != null && frame < ready) {
            return;
        }
        final Creature creature = sim.get(Creatures.CREATURE, entity);
        final CreatureKind kind = kinds.get(creature.kind());
        if (kind == null || !kind.movement().specials().teleports()) {
            return;
        }
        final Movement before = sim.get(PlayerSimulation.MOVEMENT, entity);
        final double dx = (double) (teleport.x() - before.x()) / Fixed.ONE;
        final double dy = (double) (teleport.y() - before.y()) / Fixed.ONE;
        final double dz = (double) (teleport.z() - before.z()) / Fixed.ONE;
        if (Math.sqrt(dx * dx + dy * dy + dz * dz) > kind.movement().specials().teleport() + 1) {
            return;
        }
        final Movement after =
                PlayerSimulation.teleport(
                        before,
                        teleport.x(),
                        teleport.y(),
                        teleport.z(),
                        worldBlocks,
                        creature.body(),
                        creature.gait());
        if (after == null) {
            return;
        }
        sim.set(PlayerSimulation.MOVEMENT, entity, after);
        teleports.put(entity, frame + kind.movement().teleportFrames());
    }

    /**
     * Open or close the door a creature aims at with its own eyes, as a player in survival would,
     * if its kind opens doors. Creatures only use doors: they don't place blocks or use items. Not
     * more often than {@link Placing#REPEAT_FRAMES}. Tick thread only.
     *
     * @param entity The creature.
     * @param frame The world frame.
     */
    private void useDoor(long entity, long frame) {
        final Long last = uses.get(entity);
        if (last != null && frame - last < Placing.REPEAT_FRAMES) {
            return;
        }
        final Creature creature = sim.get(Creatures.CREATURE, entity);
        final CreatureKind kind = kinds.get(creature.kind());
        if (kind == null || !kind.movement().opensDoors()) {
            return;
        }
        uses.put(entity, frame);
        final Aim.Hit hit =
                Aim.from(
                        worldBlocks,
                        sim.get(PlayerSimulation.MOVEMENT, entity),
                        creature.body().eyeHeight(),
                        Aim.reach(GameMode.SURVIVAL));
        if (hit == null) {
            return;
        }
        final Block block = world.loadedBlock(hit.x(), hit.y(), hit.z());
        if (world.doors().isDoor(block)) {
            world.toggleDoor(hit.x(), hit.y(), hit.z());
        }
    }

    /**
     * Send a player what changed among the creatures in chunks they have, if anything did: those
     * new to them with their kind, those that moved or turned, and those gone. Tick thread only.
     *
     * @param player The player.
     * @param frame The frame just run.
     */
    void send(@NonNull ServerPlayer player, long frame) {
        final CreatureUpdates updates = new CreatureUpdates(frame);
        for (long entity : behaviors.keySet()) {
            final Movement movement = sim.get(PlayerSimulation.MOVEMENT, entity);
            final ChunkPos pos =
                    ChunkPos.containing(
                            (int) Fixed.block(movement.x()),
                            (int) Fixed.block(movement.y()),
                            (int) Fixed.block(movement.z()));
            if (!player.sent.contains(pos)) {
                continue;
            }
            final ServerPlayer.Known known = player.knownCreatures.get(entity);
            if (known != null) {
                known.frame = frame;
                if (known.isAt(movement.x(), movement.y(), movement.z(), movement.yaw())) {
                    continue;
                }
            }
            updates.update(
                    entity,
                    known == null ? sim.get(Creatures.CREATURE, entity).kind() : "",
                    movement.x(),
                    movement.y(),
                    movement.z(),
                    movement.yaw());
            player.knownCreatures.put(
                    entity,
                    new ServerPlayer.Known(
                            frame, movement.x(), movement.y(), movement.z(), movement.yaw()));
        }
        final var known = player.knownCreatures.entrySet().iterator();
        while (known.hasNext()) {
            final var entry = known.next();
            if (entry.getValue().frame != frame) {
                known.remove();
                updates.remove(entry.getKey());
            }
        }
        if (!updates.isEmpty()) {
            player.getConnection().send(updates);
        }
    }
}
