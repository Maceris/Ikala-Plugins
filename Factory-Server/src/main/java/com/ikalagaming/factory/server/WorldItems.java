package com.ikalagaming.factory.server;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.save.ChunkStore;
import com.ikalagaming.factory.save.EntityChunks;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.ItemEntities;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.ChunkPos;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The item entities of a {@link ServerWorld}: dropping, throwing and picking them up, telling
 * players about them, and saving them with the chunks they are in.
 */
@Slf4j
final class WorldItems {

    /** Every item entity. */
    private static final Query ITEM_ENTITIES =
            Query.of(ItemEntities.ITEM, ItemEntities.BODY, ItemEntities.TIMES);

    /** The world. */
    private final ServerWorld world;

    /** What the world simulates, item entities among it. */
    private final World sim;

    /** Item entities by the chunk they are in, in the world's entities folder. */
    private final ChunkStore store;

    /** Saved entity chunks read by generation threads, to be spawned on the tick thread. */
    private final Map<ChunkPos, Node> saved = new ConcurrentHashMap<>();

    /**
     * Chunks whose saved entities were spawned, so their item entities are saved with them. Tick
     * thread only.
     */
    private final Set<ChunkPos> ready = new HashSet<>();

    /** Chunks with a saved entity chunk, so emptying them removes it. Tick thread only. */
    private final Set<ChunkPos> recorded = new HashSet<>();

    /** Chunks whose saved entities couldn't be read, so they are never written over. */
    private final Set<ChunkPos> unreadable = ConcurrentHashMap.newKeySet();

    /**
     * No item entities yet.
     *
     * @param world The world.
     * @param sim What it simulates.
     * @param folder The world's entities folder.
     */
    WorldItems(@NonNull ServerWorld world, @NonNull World sim, @NonNull Path folder) {
        this.world = world;
        this.sim = sim;
        store = new ChunkStore(folder);
    }

    /**
     * Drop a broken block's item where it was, tossed a little. Tick thread only.
     *
     * @param item The item's full name.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     */
    void drop(@NonNull String item, int x, int y, int z) {
        ItemEntities.spawn(
                sim,
                new ItemEntities.Item(item, 1),
                ((long) x << Fixed.SHIFT) + Fixed.ONE / 2,
                ((long) y << Fixed.SHIFT) + Fixed.ONE / 2 - ItemEntities.HALF_SIZE,
                ((long) z << Fixed.SHIFT) + Fixed.ONE / 2,
                0,
                0,
                0,
                world.clock().worldFrames(),
                ItemEntities.DROP_PICKUP_FRAMES,
                ItemEntities.DROP_SALT);
    }

    /**
     * Throw the item in a player's selected hotbar slot: one, or every one with {@link
     * PlayerInput#DROP_ALL}. Survival players throw only what they hold; creative players with none
     * throw one anyway. Spectators throw nothing. Tick thread only.
     *
     * @param player The player.
     * @param input Their input for the frame.
     */
    void throwFrom(@NonNull ServerPlayer player, @NonNull PlayerInput input) {
        final GameMode mode = world.gameMode(player);
        final String item = player.hotbars.get(input.slot());
        if (mode == GameMode.SPECTATOR || item == null || !world.items().contains(item)) {
            return;
        }
        final long held = player.inventory.count(item);
        long count = input.held(PlayerInput.DROP_ALL) ? held : Math.min(1, held);
        count = player.inventory.take(item, count);
        if (count == 0) {
            if (mode != GameMode.CREATIVE) {
                return;
            }
            count = 1;
        }
        final long[] start =
                ItemEntities.thrown(sim.get(PlayerSimulation.MOVEMENT, player.getEntity()));
        ItemEntities.spawn(
                sim,
                new ItemEntities.Item(item, count),
                start[0],
                start[1],
                start[2],
                start[3],
                start[4],
                start[5],
                world.clock().worldFrames(),
                ItemEntities.THROW_PICKUP_FRAMES,
                ItemEntities.THROW_SALT);
    }

    /**
     * Give players the item entities in their reach that can be picked up: as much of each as their
     * inventory takes, leaving the rest. Spectators pick up nothing. Tick thread only.
     *
     * @param players The players.
     * @return Each item entity picked up whole, and the player entity that took it.
     */
    Map<Long, Long> pickUp(@NonNull Collection<ServerPlayer> players) {
        final Map<Long, Long> taken = new HashMap<>();
        final long worldFrame = world.clock().worldFrames();
        for (ServerPlayer player : players) {
            if (player.isBot() || world.gameMode(player) == GameMode.SPECTATOR) {
                continue;
            }
            final Movement movement = sim.get(PlayerSimulation.MOVEMENT, player.getEntity());
            sim.each(
                    ITEM_ENTITIES,
                    entity -> {
                        final ItemEntities.Times times = sim.get(ItemEntities.TIMES, entity);
                        final ItemEntities.Body body = sim.get(ItemEntities.BODY, entity);
                        if (worldFrame < times.pickupFrame()
                                || !ItemEntities.inPickupReach(movement, body)) {
                            return;
                        }
                        final ItemEntities.Item item = sim.get(ItemEntities.ITEM, entity);
                        final long added = player.inventory.add(item.item(), item.count());
                        if (added == item.count()) {
                            sim.destroy(entity);
                            taken.put(entity, player.getEntity());
                        } else if (added > 0) {
                            sim.set(
                                    ItemEntities.ITEM,
                                    entity,
                                    new ItemEntities.Item(item.item(), item.count() - added));
                        }
                    });
        }
        return taken;
    }

    /**
     * An item entity, for telling players about it.
     *
     * @param entity The entity.
     * @param body Where it is.
     * @param item What it holds.
     * @param chunk Which of the chunks holding items it is in, as an index.
     */
    record Lying(long entity, ItemEntities.Body body, ItemEntities.Item item, int chunk) {}

    /**
     * Every item entity, gathered once a frame for all the players.
     *
     * @param items The item entities.
     * @param chunks The chunks they are in, by index.
     */
    record LyingItems(List<Lying> items, List<ChunkPos> chunks) {}

    /**
     * Gather the item entities to tell players about. Tick thread only.
     *
     * @return They.
     */
    LyingItems lying() {
        final List<Lying> items = new ArrayList<>();
        final Map<ChunkPos, Integer> indexes = new HashMap<>();
        final List<ChunkPos> inChunks = new ArrayList<>();
        sim.each(
                ITEM_ENTITIES,
                entity -> {
                    final ItemEntities.Body body = sim.get(ItemEntities.BODY, entity);
                    final ChunkPos pos = chunkOf(body);
                    Integer index = indexes.get(pos);
                    if (index == null) {
                        index = inChunks.size();
                        indexes.put(pos, index);
                        inChunks.add(pos);
                    }
                    items.add(new Lying(entity, body, sim.get(ItemEntities.ITEM, entity), index));
                });
        return new LyingItems(items, inChunks);
    }

    /**
     * Tell a player about the item entities in chunks they have that appeared, moved, changed count
     * or went since they were last told. Tick thread only.
     *
     * @param player The player.
     * @param frame The command frame.
     * @param lying Every item entity.
     * @param taken Item entities picked up this frame, and who took them.
     */
    static void send(ServerPlayer player, long frame, LyingItems lying, Map<Long, Long> taken) {
        final boolean[] sent = new boolean[lying.chunks().size()];
        for (int i = 0; i < sent.length; ++i) {
            sent[i] = player.sent.contains(lying.chunks().get(i));
        }
        final ItemUpdates updates = new ItemUpdates(frame);
        for (Lying item : lying.items()) {
            if (!sent[item.chunk()]) {
                continue;
            }
            final ItemEntities.Body body = item.body();
            final long count = item.item().count();
            final ServerPlayer.Known known = player.knownItems.get(item.entity());
            if (known != null) {
                known.frame = frame;
                if (known.isAt(body.x(), body.y(), body.z(), count)) {
                    continue;
                }
            }
            updates.update(
                    item.entity(),
                    known == null ? item.item().item() : "",
                    count,
                    body.x(),
                    body.y(),
                    body.z());
            player.knownItems.put(
                    item.entity(),
                    new ServerPlayer.Known(frame, body.x(), body.y(), body.z(), count));
        }
        final var known = player.knownItems.entrySet().iterator();
        while (known.hasNext()) {
            final var entry = known.next();
            if (entry.getValue().frame != frame) {
                known.remove();
                updates.remove(
                        entry.getKey(), taken.getOrDefault(entry.getKey(), ItemUpdates.NOBODY));
            }
        }
        if (!updates.isEmpty()) {
            player.getConnection().send(updates);
        }
    }

    /**
     * The chunk an item entity is in.
     *
     * @param body Where it is.
     * @return The chunk.
     */
    private static ChunkPos chunkOf(ItemEntities.Body body) {
        return ChunkPos.containing(
                Fixed.block(body.x()), Fixed.block(body.y()), Fixed.block(body.z()));
    }

    /**
     * Read a chunk's saved entities for {@link #spawnSaved(ChunkPos)}.
     *
     * @param pos The chunk.
     */
    void read(@NonNull ChunkPos pos) {
        try {
            store.read(pos).ifPresentOrElse(node -> saved.put(pos, node), () -> saved.remove(pos));
        } catch (IOException | RuntimeException e) {
            unreadable.add(pos);
            log.error("Couldn't read the saved entities of chunk {}; they won't be saved", pos, e);
        }
    }

    /**
     * Spawn a chunk's saved entities once it is loaded, if they weren't already. Tick thread only.
     *
     * @param pos The chunk.
     */
    void spawnSaved(@NonNull ChunkPos pos) {
        if (world.loadedChunk(pos).isEmpty() || !ready.add(pos)) {
            return;
        }
        final Node node = saved.remove(pos);
        if (node == null) {
            return;
        }
        recorded.add(pos);
        try {
            EntityChunks.load(sim, node, world.clock().worldFrames());
        } catch (IllegalArgumentException e) {
            unreadable.add(pos);
            log.error("Couldn't load the saved entities of chunk {}; they won't be saved", pos, e);
        }
    }

    /**
     * Save the item entities in a chunk, replacing what was saved for it. Tick thread only.
     *
     * @param pos The chunk.
     * @param items Every item entity in it.
     */
    private void save(@NonNull ChunkPos pos, @NonNull List<Long> items) {
        if (unreadable.contains(pos)) {
            return;
        }
        if (items.isEmpty()) {
            if (recorded.remove(pos)) {
                store.remove(pos);
            }
            return;
        }
        final long frame = world.clock().worldFrames();
        final List<Node> nodes = new ArrayList<>(items.size());
        for (long item : items) {
            nodes.add(EntityChunks.item(sim, item, frame));
        }
        store.write(pos, EntityChunks.chunk(nodes));
        recorded.add(pos);
    }

    /**
     * Every item entity's item. Tick thread only.
     *
     * @return The items, in no order.
     */
    List<ItemEntities.Item> items() {
        final List<ItemEntities.Item> result = new ArrayList<>();
        sim.each(ITEM_ENTITIES, entity -> result.add(sim.get(ItemEntities.ITEM, entity)));
        return result;
    }

    /**
     * Whether a chunk's saved entities were spawned. Tick thread only.
     *
     * @param pos The chunk.
     * @return True once they were, until it unloads.
     */
    boolean isReady(@NonNull ChunkPos pos) {
        return ready.contains(pos);
    }

    /**
     * Every item entity, by the chunk it is in.
     *
     * @return The item entities by chunk.
     */
    Map<ChunkPos, List<Long>> byChunk() {
        final Map<ChunkPos, List<Long>> result = new HashMap<>();
        sim.each(
                ITEM_ENTITIES,
                entity -> {
                    final ItemEntities.Body body = sim.get(ItemEntities.BODY, entity);
                    result.computeIfAbsent(chunkOf(body), key -> new ArrayList<>()).add(entity);
                });
        return result;
    }

    /**
     * Save item entities waiting in chunks whose saved entities were never loaded, as items that
     * flew out of the loaded world, adding them to what those chunks have saved. Only when the
     * world closes, since loading the chunk later spawns its saved items alongside the waiting
     * ones.
     */
    void saveWaiting() {
        final long frame = world.clock().worldFrames();
        for (Map.Entry<ChunkPos, List<Long>> entry : byChunk().entrySet()) {
            final ChunkPos pos = entry.getKey();
            if (ready.contains(pos)) {
                continue;
            }
            if (unreadable.contains(pos)) {
                log.warn("Dropped {} items in chunk {}", entry.getValue().size(), pos);
                continue;
            }
            try {
                final List<Node> nodes = new ArrayList<>();
                final Optional<Node> before = store.read(pos);
                if (before.isPresent()
                        && before.get().hasChild(EntityChunks.KEY_ENTITIES)
                        && before.get().get(EntityChunks.KEY_ENTITIES) instanceof List<?> old) {
                    for (Object node : old) {
                        if (node instanceof Node entity) {
                            nodes.add(entity);
                        }
                    }
                }
                for (long item : entry.getValue()) {
                    nodes.add(EntityChunks.item(sim, item, frame));
                }
                store.write(pos, EntityChunks.chunk(nodes));
            } catch (IOException e) {
                log.warn("Dropped {} items in chunk {}", entry.getValue().size(), pos, e);
            }
        }
    }

    /**
     * Save a chunk's item entities and take them out of the world, as it unloads. Tick thread only.
     *
     * @param pos The chunk.
     * @param items The item entities in each chunk.
     */
    void unload(@NonNull ChunkPos pos, @NonNull Map<ChunkPos, List<Long>> items) {
        if (ready.remove(pos)) {
            final List<Long> here = items.getOrDefault(pos, List.of());
            save(pos, here);
            here.forEach(sim::destroy);
        }
    }

    /**
     * Save the item entities of every chunk whose saved entities were loaded. Writing happens in
     * the background. Tick thread only.
     */
    void saveAll() {
        final Map<ChunkPos, List<Long>> items = byChunk();
        for (ChunkPos pos : ready) {
            save(pos, items.getOrDefault(pos, List.of()));
        }
        store.retryFailed();
    }

    /** Finish writing. Once the tick thread stopped. */
    void close() {
        store.close();
    }
}
