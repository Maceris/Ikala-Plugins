package com.ikalagaming.factory.server;

import com.ikalagaming.factory.save.ChunkStore;
import com.ikalagaming.factory.save.Saves;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkCodec;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.factory.world.gen.SpawnPlatform;
import com.ikalagaming.factory.world.gen.WorldGenerator;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The chunks of a {@link ServerWorld}: loading them as they were saved or generating them, laying
 * their roads once those are routed, and saving the ones that changed.
 */
@Slf4j
final class WorldChunks {

    /** How long a chunk that couldn't be loaded waits before it is tried again: 5 s. */
    static final long CHUNK_RETRY_TICKS = 5L * Server.TICKS_PER_SECOND;

    /** The world. */
    private final ServerWorld world;

    /** Makes the chunks. */
    private final WorldGenerator generator;

    /** Where new players start, which may have a platform. */
    private final SpawnFinder.Spawn spawn;

    /** Held while changing the world's file, which is read, changed and written back whole. */
    private final ReentrantLock worldFileLock;

    /** Chunks loaded or being generated. */
    private final Map<ChunkPos, CompletableFuture<Chunk>> chunks = new ConcurrentHashMap<>();

    /**
     * Chunks that failed to load or generate, with the tick to forget the failure on, so asking
     * again tries again. Tick thread only.
     */
    private final Map<ChunkPos, FailedChunk> failedChunks = new HashMap<>();

    /**
     * A chunk that failed.
     *
     * @param chunk The failed load, which stands in for the chunk until it is tried again.
     * @param retryAt The tick to forget it on.
     */
    private record FailedChunk(CompletableFuture<Chunk> chunk, long retryAt) {}

    /** Generates chunks at low priority, so the client's frames stay smooth. */
    private final ExecutorService generation;

    /**
     * Routes roads in the background at low priority, so a chunk never waits for a long road: it is
     * sent without its roads, which are laid once they are routed.
     */
    private final ExecutorService routing;

    /**
     * Chunks loaded without their roads, with what they had then, until the roads are laid. Their
     * roads are laid only where a block is still what it was.
     */
    private final Map<ChunkPos, Chunk> withoutRoads = new ConcurrentHashMap<>();

    /**
     * Chunks whose roads are routed, waiting to be laid a few at a time: laying a square's roads
     * all at once would send players every change in one frame.
     */
    private final Queue<RoadsToLay> roadsToLay = new ConcurrentLinkedQueue<>();

    /** The most chunks whose roads are laid each time posted work runs. */
    private static final int ROADS_PER_FRAME = 4;

    /**
     * A chunk's roads, routed and waiting to be laid.
     *
     * @param pos The chunk.
     * @param before The chunk as it was made without its roads.
     * @param after The chunk as made with them.
     */
    private record RoadsToLay(ChunkPos pos, Chunk before, Chunk after) {}

    /**
     * Chunks saved with changes before their roads were laid, which get them when next loaded. Read
     * from the world's file when it opens and written back with the chunks.
     */
    private final Set<ChunkPos> roadsPending = ConcurrentHashMap.newKeySet();

    /** Whether {@link #roadsPending} changed since it was last written. */
    private volatile boolean roadsPendingChanged;

    /**
     * Chunks changed since they were generated, which are kept loaded until changes can be saved,
     * since generating them again would lose the changes. Tick thread only.
     */
    private final Set<ChunkPos> edited = new HashSet<>();

    /** Chunks copied since generating, so the generation threads never see a change. */
    private final Set<ChunkPos> owned = new HashSet<>();

    /** The blocks of changed chunks, in the world's regions folder. */
    private final ChunkStore blockStore;

    /** Chunks whose saved blocks couldn't be read, so they are never written over. */
    private final Set<ChunkPos> unreadableBlocks = ConcurrentHashMap.newKeySet();

    /**
     * No chunks yet.
     *
     * @param world The world.
     * @param folder The world's regions folder.
     * @param threads How many threads generate chunks.
     * @param worldFileLock Held while changing the world's file.
     */
    WorldChunks(
            @NonNull ServerWorld world,
            @NonNull Path folder,
            int threads,
            @NonNull ReentrantLock worldFileLock) {
        this.world = world;
        this.worldFileLock = worldFileLock;
        generator = world.getGenerator();
        spawn = world.getSpawn();
        blockStore = new ChunkStore(folder);
        roadsPending.addAll(Saves.readRoadsPending(world.getSaveFolder(), world.getWorldFolder()));
        final AtomicInteger routers = new AtomicInteger();
        routing =
                Executors.newFixedThreadPool(
                        Math.max(1, threads / 2),
                        task -> {
                            final Thread thread =
                                    new Thread(task, "Road routing " + routers.incrementAndGet());
                            thread.setDaemon(true);
                            thread.setPriority(Thread.MIN_PRIORITY);
                            return thread;
                        });
        final AtomicInteger count = new AtomicInteger();
        generation =
                new ThreadPoolExecutor(
                        Math.max(1, threads),
                        Math.max(1, threads),
                        0,
                        TimeUnit.MILLISECONDS,
                        new LinkedBlockingQueue<>(),
                        task -> {
                            Thread thread =
                                    new Thread(task, "World generation " + count.incrementAndGet());
                            thread.setDaemon(true);
                            thread.setPriority(Thread.MIN_PRIORITY);
                            return thread;
                        });
    }

    /**
     * A chunk, generating it if it isn't loaded.
     *
     * @param pos The chunk.
     * @return Completes with the chunk once it is ready: as it was saved if it was ever changed,
     *     else generated. Its saved item entities appear on the tick thread once it is ready.
     */
    CompletableFuture<Chunk> chunk(@NonNull ChunkPos pos) {
        return chunks.computeIfAbsent(
                pos,
                key -> {
                    final CompletableFuture<Chunk> made =
                            CompletableFuture.supplyAsync(() -> generate(key), generation);
                    made.thenRun(
                            () ->
                                    world.post(
                                            () -> {
                                                world.chunkReady(key);
                                                routeRoads(key);
                                            }));
                    made.exceptionally(
                            error -> {
                                world.post(() -> chunkFailed(key, made, error));
                                return null;
                            });
                    return made;
                });
    }

    /**
     * Note a chunk that couldn't be loaded, to try it again later rather than at once, since the
     * players near it would otherwise ask for it every tick. Tick thread only.
     *
     * @param pos The chunk.
     * @param failed The failed load.
     * @param error Why it failed.
     */
    private void chunkFailed(
            @NonNull ChunkPos pos,
            @NonNull CompletableFuture<Chunk> failed,
            @NonNull Throwable error) {
        if (failed.isCancelled() || error.getCause() instanceof CancellationException) {
            // Dropped while it was being made
            return;
        }
        log.warn("Chunk {} couldn't be made", pos, error);
        failedChunks.put(pos, new FailedChunk(failed, world.upkeeps() + CHUNK_RETRY_TICKS));
    }

    /**
     * Whether loading a chunk failed and it isn't time to try again. Tick thread only.
     *
     * @param pos The chunk.
     * @return True if asking for it would only give the failure.
     */
    boolean isFailed(@NonNull ChunkPos pos) {
        final FailedChunk failed = failedChunks.get(pos);
        return failed != null && chunks.get(pos) == failed.chunk();
    }

    /**
     * Forget the chunks whose loading failed long enough ago, so they are loaded again when next
     * asked for. Tick thread only.
     *
     * @param now The current tick.
     */
    void retryFailed(long now) {
        if (failedChunks.isEmpty()) {
            return;
        }
        final Iterator<Map.Entry<ChunkPos, FailedChunk>> each = failedChunks.entrySet().iterator();
        while (each.hasNext()) {
            final Map.Entry<ChunkPos, FailedChunk> entry = each.next();
            if (now >= entry.getValue().retryAt()) {
                chunks.remove(entry.getKey(), entry.getValue().chunk());
                each.remove();
            }
        }
    }

    /**
     * A chunk, only if it is already loaded.
     *
     * @param pos The chunk.
     * @return The chunk, or empty if it isn't loaded or is still being generated.
     */
    Optional<Chunk> loaded(@NonNull ChunkPos pos) {
        return Optional.ofNullable(loadedOrNull(pos));
    }

    /**
     * A chunk as it is now, that the world won't change.
     *
     * @param pos The chunk.
     * @param chunk The loaded chunk.
     * @return The chunk itself if the world never changes it in place, else a copy.
     */
    Chunk snapshot(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        return owned.contains(pos) ? chunk.copy() : chunk;
    }

    /**
     * Load a chunk as it was saved, or generate it, with the spawn platform stamped in if it
     * reaches the chunk. Reads its saved entities for the tick thread to spawn. Generation threads.
     *
     * @param pos The chunk.
     * @return The chunk.
     */
    private Chunk generate(@NonNull ChunkPos pos) {
        world.itemEntities().read(pos);
        final Optional<Chunk> saved = readBlocks(pos);
        if (saved.isPresent()) {
            if (roadsPending.contains(pos)) {
                // Saved before its roads were laid: lay them where it still is as it was made
                withoutRoads.put(pos, withPlatform(pos, generator.generateWithoutRoads(pos)));
            }
            return saved.get();
        }
        if (generator.roadsReady(pos)) {
            return withPlatform(pos, generator.generate(pos));
        }
        // Routing its roads could take minutes, so it comes without them and they follow. The world
        // copies a chunk before changing it, so this stays as it was made
        final Chunk chunk = withPlatform(pos, generator.generateWithoutRoads(pos));
        withoutRoads.put(pos, chunk);
        return chunk;
    }

    /**
     * A generated chunk with the spawn platform stamped in, if it reaches the chunk.
     *
     * @param pos The chunk.
     * @param chunk The chunk as generated, which is changed.
     * @return The chunk.
     */
    private Chunk withPlatform(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        if (spawn.platform() && SpawnPlatform.touches(pos, spawn)) {
            final Block floor = generator.getWorldType().defaultBlock();
            SpawnPlatform.stamp(chunk, pos, spawn, floor);
        }
        return chunk;
    }

    /**
     * Route the roads of a chunk loaded without them, in the background, and lay them once they are
     * routed. Tick thread only.
     *
     * @param pos The chunk.
     */
    private void routeRoads(@NonNull ChunkPos pos) {
        final Chunk before = withoutRoads.get(pos);
        if (before == null) {
            return;
        }
        generator
                .prepareRoads(pos, routing)
                .thenApplyAsync(done -> withPlatform(pos, generator.generate(pos)), generation)
                .whenComplete(
                        (after, failure) -> {
                            if (failure != null) {
                                final Throwable cause =
                                        failure instanceof CompletionException wrapped
                                                        && wrapped.getCause() != null
                                                ? wrapped.getCause()
                                                : failure;
                                // Stopped when the world closed: nothing to lay
                                if (!(cause instanceof CancellationException
                                        || cause instanceof RejectedExecutionException)) {
                                    log.warn("Couldn't lay the roads of chunk {}", pos, cause);
                                }
                                return;
                            }
                            roadsToLay.add(new RoadsToLay(pos, before, after));
                        });
    }

    /** Lay the roads of the next few chunks whose roads are routed. Tick thread only. */
    void layWaitingRoads() {
        for (int i = 0; i < ROADS_PER_FRAME; ++i) {
            final RoadsToLay next = roadsToLay.poll();
            if (next == null) {
                return;
            }
            layRoads(next.pos(), next.before(), next.after());
        }
    }

    /**
     * Lay a chunk's roads, now they are routed: every block the roads change is changed, where the
     * chunk still has what it had without them, so nothing anyone built or broke is undone. A chunk
     * nobody changed is then as if generated with its roads, so it isn't saved, while one that was
     * saved without them is saved again. Tick thread only.
     *
     * @param pos The chunk.
     * @param before The chunk as it was made without its roads.
     * @param after The chunk as made with them.
     */
    private void layRoads(@NonNull ChunkPos pos, @NonNull Chunk before, @NonNull Chunk after) {
        if (!withoutRoads.remove(pos, before) || loaded(pos).isEmpty()) {
            return;
        }
        // One saved before its roads came was changed too: its save has no roads, and is what loads
        final boolean changed = edited.contains(pos) || roadsPending.contains(pos);
        final int size = World.CHUNK_SIZE;
        for (int y = 0; y < size; ++y) {
            for (int z = 0; z < size; ++z) {
                for (int x = 0; x < size; ++x) {
                    final Block was = before.getBlock(x, y, z);
                    final Block road = after.getBlock(x, y, z);
                    if (!road.equals(was)) {
                        final int wx = (int) (pos.blockX() + x);
                        final int wy = (int) (pos.blockY() + y);
                        final int wz = (int) (pos.blockZ() + z);
                        if (was.equals(world.loadedBlock(wx, wy, wz))) {
                            world.put(wx, wy, wz, road);
                        }
                    }
                }
            }
        }
        if (!changed) {
            edited.remove(pos);
        }
        if (roadsPending.remove(pos)) {
            roadsPendingChanged = true;
        }
    }

    /**
     * A chunk's saved blocks. A chunk whose save can't be read is generated instead, and never
     * saved over, so what is on disk isn't lost.
     *
     * @param pos The chunk.
     * @return The chunk, or empty if it was never saved.
     */
    private Optional<Chunk> readBlocks(@NonNull ChunkPos pos) {
        try {
            return blockStore.read(pos).map(ChunkCodec::decode);
        } catch (IOException | RuntimeException e) {
            unreadableBlocks.add(pos);
            log.error(
                    "Couldn't read saved chunk {}, generating it instead; it won't be saved",
                    pos,
                    e);
            return Optional.empty();
        }
    }

    /**
     * Save a chunk's blocks if they changed since it was last saved. Tick thread only.
     *
     * @param pos The chunk.
     */
    void saveBlocks(@NonNull ChunkPos pos) {
        if (!edited.remove(pos) || unreadableBlocks.contains(pos)) {
            return;
        }
        loaded(pos).ifPresent(chunk -> blockStore.write(pos, ChunkCodec.encode(chunk)));
        if (withoutRoads.containsKey(pos) && roadsPending.add(pos)) {
            roadsPendingChanged = true;
        }
    }

    /**
     * A chunk, only if it is already loaded, like {@link #loaded}.
     *
     * @param pos The chunk.
     * @return The chunk, or null if it isn't loaded or is still being generated.
     */
    Chunk loadedOrNull(@NonNull ChunkPos pos) {
        final CompletableFuture<Chunk> chunk = chunks.get(pos);
        return chunk == null || !chunk.isDone() || chunk.isCompletedExceptionally()
                ? null
                : chunk.join();
    }

    /**
     * Every chunk loaded or being generated.
     *
     * @return Where they are; a view.
     */
    Set<ChunkPos> positions() {
        return chunks.keySet();
    }

    /**
     * A loaded chunk to change a block of in place, which is then saved. Tick thread only.
     *
     * @param pos The chunk.
     * @param loaded The chunk as loaded.
     * @return The chunk to change: a copy the first time.
     */
    Chunk toEdit(@NonNull ChunkPos pos, @NonNull Chunk loaded) {
        Chunk chunk = loaded;
        if (owned.add(pos)) {
            // The generation thread that made it may still be encoding it, so change a copy
            chunk = chunk.copy();
            chunks.put(pos, CompletableFuture.completedFuture(chunk));
        }
        edited.add(pos);
        return chunk;
    }

    /**
     * Replace a loaded chunk. Tick thread only.
     *
     * @param pos The chunk.
     * @param chunk Its replacement, which nothing else changes.
     * @param save Whether it must be saved for it.
     */
    void replace(@NonNull ChunkPos pos, @NonNull Chunk chunk, boolean save) {
        chunks.put(pos, CompletableFuture.completedFuture(chunk));
        owned.add(pos);
        if (save) {
            edited.add(pos);
        }
    }

    /**
     * Drop a chunk that is loaded or being generated, once saved with {@link #saveBlocks}. Tick
     * thread only.
     *
     * @param pos The chunk.
     */
    void drop(@NonNull ChunkPos pos) {
        withoutRoads.remove(pos);
        chunks.remove(pos).cancel(false);
        edited.remove(pos);
        owned.remove(pos);
    }

    /** Save every changed chunk. Writing happens in the background. Tick thread only. */
    void saveAll() {
        for (ChunkPos pos : List.copyOf(edited)) {
            saveBlocks(pos);
        }
        if (roadsPendingChanged) {
            roadsPendingChanged = false;
            worldFileLock.lock();
            try {
                Saves.writeRoadsPending(
                        world.getSaveFolder(), world.getWorldFolder(), List.copyOf(roadsPending));
            } catch (IOException e) {
                roadsPendingChanged = true;
                log.warn("Couldn't record the chunks waiting for their roads", e);
            } finally {
                worldFileLock.unlock();
            }
        }
        blockStore.retryFailed();
    }

    /** Stop loading, generating and routing. */
    void stop() {
        generation.shutdownNow();
        // Routing stops at its next check; nothing waits for it, since nothing it makes is saved
        routing.shutdownNow();
        try {
            if (!generation.awaitTermination(ServerWorld.CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn(
                        "World generation threads didn't stop within {} s",
                        ServerWorld.CLOSE_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Finish writing and forget every chunk. Once {@link #stop}ped and saved. */
    void close() {
        blockStore.close();
        chunks.clear();
    }
}
