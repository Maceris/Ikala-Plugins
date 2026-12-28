package com.ikalagaming.factory.save;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeBinarySerialization;
import com.ikalagaming.factory.world.ChunkPos;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One folder of region files, such as a world's {@code regions/} or {@code entities/}, holding a
 * KVT node per chunk. Writes go to a background thread in the order they were made; reads see
 * writes that haven't reached the disk yet. Safe to use from any thread.
 *
 * @author Ches Burks
 */
@Slf4j
public final class ChunkStore implements AutoCloseable {
    /** The folder of a world's block chunks. */
    public static final String REGIONS_FOLDER = "regions";

    /** The folder of a world's entity chunks. */
    public static final String ENTITIES_FOLDER = "entities";

    /** How many region files are kept open at once. */
    public static final int OPEN_REGIONS = 32;

    /** How long closing waits for writes to finish, in seconds. */
    public static final int CLOSE_WAIT_SECONDS = 30;

    /** What a pending write that removes a chunk holds. */
    private static final Optional<Node> REMOVED = Optional.empty();

    /** The folder. */
    @Getter private final Path folder;

    /** Writes not yet on disk, newest per chunk. Empty means the chunk is removed. */
    private final Map<ChunkPos, Optional<Node>> pending = new ConcurrentHashMap<>();

    /** Chunks whose newest write failed, to try again. All are in {@link #pending}. */
    private final Set<ChunkPos> failed = ConcurrentHashMap.newKeySet();

    /** Guards the region files. */
    private final ReentrantLock lock = new ReentrantLock();

    /** Open region files, least recently used first. Guarded by {@link #lock}. */
    private final LinkedHashMap<ChunkPos, RegionFile> regions =
            new LinkedHashMap<>(OPEN_REGIONS, 0.75f, true);

    /** Writes chunks, one at a time. */
    private final ExecutorService writer;

    /**
     * A store over a folder, which is only made once something is written.
     *
     * @param folder The folder of region files.
     */
    public ChunkStore(@NonNull Path folder) {
        this.folder = folder;
        writer =
                Executors.newSingleThreadExecutor(
                        task -> {
                            final Thread thread =
                                    new Thread(task, "Chunk saving " + folder.getFileName());
                            thread.setDaemon(true);
                            return thread;
                        });
    }

    /**
     * The region a chunk is in, as a position of regions.
     *
     * @param pos The chunk.
     * @return The region's coordinates.
     */
    public static ChunkPos region(@NonNull ChunkPos pos) {
        return new ChunkPos(
                pos.x() >> RegionFile.SHIFT,
                pos.y() >> RegionFile.SHIFT,
                pos.z() >> RegionFile.SHIFT);
    }

    /**
     * Read a chunk's node.
     *
     * @param pos The chunk.
     * @return The node, or empty if the chunk isn't stored.
     * @throws IOException If its record is broken.
     */
    public Optional<Node> read(@NonNull ChunkPos pos) throws IOException {
        final Optional<Node> waiting = pending.get(pos);
        if (waiting != null) {
            return waiting;
        }
        final Optional<byte[]> data;
        lock.lock();
        try {
            final RegionFile region = regionIfExists(pos);
            data = region == null ? Optional.empty() : region.read(pos);
        } finally {
            lock.unlock();
        }
        if (data.isEmpty()) {
            return Optional.empty();
        }
        final Optional<Node> node =
                TreeBinarySerialization.read(new ByteArrayInputStream(data.get()));
        if (node.isEmpty()) {
            throw new IOException("Chunk " + pos + " in " + folder + " isn't a KVT node");
        }
        return node;
    }

    /**
     * Store a chunk's node. The node must not change afterwards.
     *
     * @param pos The chunk.
     * @param node What it holds.
     */
    public void write(@NonNull ChunkPos pos, @NonNull Node node) {
        queue(pos, Optional.of(node));
    }

    /**
     * Remove a chunk, so it reads as not stored.
     *
     * @param pos The chunk.
     */
    public void remove(@NonNull ChunkPos pos) {
        queue(pos, REMOVED);
    }

    /**
     * Wait for every write made so far to reach the disk.
     *
     * @throws InterruptedException If interrupted while waiting.
     */
    public void flush() throws InterruptedException {
        try {
            writer.submit(() -> {}).get();
        } catch (ExecutionException e) {
            log.warn("Flushing {} failed", folder, e);
        } catch (RejectedExecutionException e) {
            // Closed, so everything was written
        }
    }

    /**
     * How many writes haven't reached the disk.
     *
     * @return The count of chunks waiting.
     */
    public int pendingCount() {
        return pending.size();
    }

    /**
     * Try the writes that failed again, as after the disk was full. Call it now and then, as when
     * saving the world.
     */
    public void retryFailed() {
        for (ChunkPos pos : List.copyOf(failed)) {
            if (failed.remove(pos)) {
                enqueue(pos);
            }
        }
    }

    /** Finish the writes, trying failed ones once more, and close the files. */
    @Override
    public void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("Chunks in {} weren't all saved within {} s", folder, CLOSE_WAIT_SECONDS);
            } else {
                for (ChunkPos pos : List.copyOf(failed)) {
                    flushOne(pos);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        lock.lock();
        try {
            for (RegionFile region : regions.values()) {
                try {
                    region.close();
                } catch (IOException e) {
                    log.warn("Could not close {}", region.getFile(), e);
                }
            }
            regions.clear();
        } finally {
            lock.unlock();
        }
        if (!pending.isEmpty()) {
            log.error("{} chunks in {} weren't saved", pending.size(), folder);
        }
    }

    /**
     * Note a write and have the writer do it.
     *
     * @param pos The chunk.
     * @param node What it holds, or empty to remove it.
     */
    private void queue(ChunkPos pos, Optional<Node> node) {
        pending.put(pos, node);
        enqueue(pos);
    }

    /**
     * Have the writer write a chunk's newest pending node.
     *
     * @param pos The chunk.
     */
    private void enqueue(ChunkPos pos) {
        try {
            writer.execute(() -> flushOne(pos));
        } catch (RejectedExecutionException e) {
            log.warn("Chunk {} in {} wasn't saved: the store is closed", pos, folder);
        }
    }

    /**
     * Write a chunk's newest pending node. Writer thread only.
     *
     * @param pos The chunk.
     */
    private void flushOne(ChunkPos pos) {
        final Optional<Node> node = pending.get(pos);
        if (node == null) {
            // A later write of the same chunk already went out
            return;
        }
        try {
            byte[] compressed = null;
            if (node.isPresent()) {
                final ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (!TreeBinarySerialization.write(node.get(), out)) {
                    throw new IOException("Could not encode chunk " + pos);
                }
                // Before taking the lock, which loading chunks needs
                compressed = RegionFile.compress(out.toByteArray());
            }
            lock.lock();
            try {
                if (compressed != null) {
                    regionFile(pos)
                            .writeCompressed(pos, compressed, System.currentTimeMillis() / 1000, 0);
                } else {
                    final RegionFile region = regionIfExists(pos);
                    if (region != null) {
                        region.remove(pos);
                    }
                }
            } finally {
                lock.unlock();
            }
            pending.remove(pos, node);
            failed.remove(pos);
        } catch (IOException | RuntimeException e) {
            // Left pending, so the game keeps seeing what it wrote and it can be tried again
            failed.add(pos);
            log.error("Could not save chunk {} in {}", pos, folder, e);
        }
    }

    /**
     * The region file holding a chunk, opening it. Guarded by {@link #lock}.
     *
     * @param pos The chunk.
     * @return The region.
     * @throws IOException If it exists but can't be read.
     */
    private RegionFile regionFile(ChunkPos pos) throws IOException {
        final ChunkPos key = region(pos);
        RegionFile region = regions.get(key);
        if (region != null && region.isLost()) {
            // An interrupted read closes the file, so read its header again
            regions.remove(key);
            region = null;
        }
        if (region == null) {
            region = new RegionFile(folder, key.x(), key.y(), key.z());
            regions.put(key, region);
            if (regions.size() > OPEN_REGIONS) {
                final var eldest = regions.entrySet().iterator().next();
                regions.remove(eldest.getKey());
                eldest.getValue().close();
            }
        }
        return region;
    }

    /**
     * The region file holding a chunk, if it is open or its file exists. Guarded by {@link #lock}.
     *
     * @param pos The chunk.
     * @return The region, or null.
     * @throws IOException If it exists but can't be read.
     */
    private RegionFile regionIfExists(ChunkPos pos) throws IOException {
        final ChunkPos key = region(pos);
        if (regions.containsKey(key)
                || Files.exists(folder.resolve(RegionFile.name(key.x(), key.y(), key.z())))) {
            return regionFile(pos);
        }
        return null;
    }
}
