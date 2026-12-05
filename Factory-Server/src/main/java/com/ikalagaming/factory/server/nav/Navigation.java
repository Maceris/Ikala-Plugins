package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.server.ServerWorld;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Keeps a {@link NavChunk} for every loaded chunk whose 26 neighbors are loaded too, built on
 * worker threads from copies of the chunks, and rebuilt when blocks change near it. A chunk at the
 * edge of the loaded area has none, so a path never reaches into unloaded chunks.
 *
 * <p>The listener methods run on the tick thread; {@link #chunk} can be called from any thread. A
 * build finishes on the tick thread, and is kept only if no newer build of the chunk was started
 * and the chunk can still have one.
 */
@Slf4j
public final class Navigation implements ServerWorld.ChunkListener {

    /** How long {@link #close()} waits for the workers to stop. */
    private static final long CLOSE_WAIT_SECONDS = 5;

    /** How many chunks a build reads: the chunk and its 26 neighbors. */
    private static final int NEIGHBORHOOD = 27;

    /** The cells tried, by height from the one asked for, when a goal cell isn't a place. */
    private static final int[] GOAL_NUDGE = {0, -1, 1, -2};

    /** Each block's cell. */
    private final NavBlocks blocks;

    /** Runs builds. */
    private final Executor workers;

    /** The pool behind {@link #workers}, when this made it, to shut down on close. */
    private final ExecutorService ownPool;

    /** Runs a task on the tick thread. */
    private final Consumer<Runnable> tickThread;

    /** The loaded chunks as they are now, never changed once here. Tick thread only. */
    private final Map<ChunkPos, Chunk> chunks = new HashMap<>();

    /** The version of the newest build started for each chunk and not finished. Tick thread only. */
    private final Map<ChunkPos, Long> building = new HashMap<>();

    /** The last version given out. Tick thread only. */
    private long lastVersion;

    /** The finished summaries. */
    private final Map<ChunkPos, NavChunk> built = new ConcurrentHashMap<>();

    /**
     * Navigation on given workers.
     *
     * @param blocks Each block's cell.
     * @param workers Runs builds.
     * @param tickThread Runs a task on the tick thread.
     */
    public Navigation(
            @NonNull NavBlocks blocks,
            @NonNull Executor workers,
            @NonNull Consumer<Runnable> tickThread) {
        this(blocks, workers, null, tickThread);
    }

    /**
     * Navigation.
     *
     * @param blocks Each block's cell.
     * @param workers Runs builds.
     * @param ownPool The pool behind the workers if this owns it, or null.
     * @param tickThread Runs a task on the tick thread.
     */
    private Navigation(
            NavBlocks blocks,
            Executor workers,
            ExecutorService ownPool,
            Consumer<Runnable> tickThread) {
        this.blocks = blocks;
        this.workers = workers;
        this.ownPool = ownPool;
        this.tickThread = tickThread;
    }

    /**
     * Navigation with its own low-priority worker threads, stopped when it closes.
     *
     * @param blocks Each block's cell.
     * @param threads How many worker threads.
     * @param tickThread Runs a task on the tick thread.
     * @return The navigation.
     */
    public static Navigation withThreads(
            @NonNull NavBlocks blocks, int threads, @NonNull Consumer<Runnable> tickThread) {
        final AtomicInteger count = new AtomicInteger();
        final ExecutorService pool =
                new ThreadPoolExecutor(
                        Math.max(1, threads),
                        Math.max(1, threads),
                        0,
                        TimeUnit.MILLISECONDS,
                        new LinkedBlockingQueue<>(),
                        task -> {
                            final Thread thread =
                                    new Thread(task, "Navigation " + count.incrementAndGet());
                            thread.setDaemon(true);
                            thread.setPriority(Thread.MIN_PRIORITY);
                            return thread;
                        });
        return new Navigation(blocks, pool, pool, tickThread);
    }

    /**
     * A chunk's summary, if it has one.
     *
     * @param pos The chunk.
     * @return The newest finished summary, or empty if the chunk or a neighbor isn't loaded, or its
     *     first build hasn't finished.
     */
    public Optional<NavChunk> chunk(@NonNull ChunkPos pos) {
        return Optional.ofNullable(built.get(pos));
    }

    /**
     * A view of the summaries finished so far, for one search on one thread.
     *
     * @return The view.
     */
    public NavView view() {
        return new NavView(built::get);
    }

    /**
     * Search for a path on this thread, from where a body's feet are to the place nearest a cell.
     *
     * @param profile How the body moves.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @param goalX The goal cell's x.
     * @param goalY The goal cell's y.
     * @param goalZ The goal cell's z.
     * @param limit The most places to expand.
     * @return The path, or one to the reachable place nearest the goal, or an empty one if the
     *     body isn't at a place.
     */
    public NavPath search(
            @NonNull MovementProfile profile,
            long x,
            long y,
            long z,
            int goalX,
            int goalY,
            int goalZ,
            int limit) {
        final NavView view = view();
        final OptionalLong start = view.placeAt(profile.size(), x, y, z);
        if (start.isEmpty()) {
            return NavPath.none();
        }
        // A goal cell that isn't a place: the one under or over it that is, else the cell itself
        long goal = NavView.pack(goalX, goalY, goalZ);
        for (int dy : GOAL_NUDGE) {
            if (view.fits(profile.size(), goalX, goalY + dy, goalZ)) {
                goal = NavView.pack(goalX, goalY + dy, goalZ);
                break;
            }
        }
        return PathSearch.search(view, profile, start.getAsLong(), goal, limit);
    }

    /**
     * Search for a path on a worker thread. See {@link #search}.
     *
     * @param profile How the body moves.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @param goalX The goal cell's x.
     * @param goalY The goal cell's y.
     * @param goalZ The goal cell's z.
     * @return The path, when the search is done.
     */
    public CompletableFuture<NavPath> findPath(
            @NonNull MovementProfile profile,
            long x,
            long y,
            long z,
            int goalX,
            int goalY,
            int goalZ) {
        try {
            return CompletableFuture.supplyAsync(
                    () -> {
                        try {
                            return search(
                                    profile,
                                    x,
                                    y,
                                    z,
                                    goalX,
                                    goalY,
                                    goalZ,
                                    PathSearch.DEFAULT_LIMIT);
                        } catch (RuntimeException e) {
                            log.warn(
                                    "The path to {} {} {} couldn't be found",
                                    goalX,
                                    goalY,
                                    goalZ,
                                    e);
                            return NavPath.none();
                        }
                    },
                    workers);
        } catch (RejectedExecutionException e) {
            // Closing
            return CompletableFuture.completedFuture(NavPath.none());
        }
    }

    /**
     * How many chunks have a summary.
     *
     * @return The count.
     */
    public int builtCount() {
        return built.size();
    }

    /**
     * How many builds have started and not finished. Tick thread only.
     *
     * @return The count.
     */
    public int buildingCount() {
        return building.size();
    }

    @Override
    public void chunkLoaded(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        chunks.put(pos, chunk);
        // The chunk, and any neighbor this was the last one missing for
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final ChunkPos near = offset(pos, dx, dy, dz);
                    if (!built.containsKey(near)) {
                        buildIfReady(near);
                    }
                }
            }
        }
    }

    @Override
    public void chunkUnloaded(@NonNull ChunkPos pos) {
        if (chunks.remove(pos) == null) {
            return;
        }
        // The chunk and its neighbors can't have summaries now
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final ChunkPos near = offset(pos, dx, dy, dz);
                    building.remove(near);
                    built.remove(near);
                }
            }
        }
    }

    @Override
    public void blocksChanged(@NonNull Map<ChunkPos, Chunk> changed, @NonNull List<int[]> cells) {
        changed.forEach(
                (pos, chunk) -> {
                    if (chunks.containsKey(pos)) {
                        chunks.put(pos, chunk);
                    }
                });
        final Set<ChunkPos> dirty = new LinkedHashSet<>();
        for (int[] cell : cells) {
            dirtyAround(cell[0], cell[1], cell[2], dirty);
        }
        for (ChunkPos pos : dirty) {
            buildIfReady(pos);
        }
    }

    /**
     * Add the chunks holding every place whose summary looks at a cell.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @param dirty Where to add them.
     */
    static void dirtyAround(int x, int y, int z, @NonNull Set<ChunkPos> dirty) {
        // A place reads cells from REACH_LOW below it to REACH_HIGH above it along x and z, and
        // from the one under it to REACH_UP above it
        final int minX = Math.floorDiv(x - NavBuilder.REACH_HIGH, World.CHUNK_SIZE);
        final int maxX = Math.floorDiv(x + NavBuilder.REACH_LOW, World.CHUNK_SIZE);
        final int minY = Math.floorDiv(y - NavBuilder.REACH_UP, World.CHUNK_SIZE);
        final int maxY = Math.floorDiv(y + NavBuilder.REACH_DOWN, World.CHUNK_SIZE);
        final int minZ = Math.floorDiv(z - NavBuilder.REACH_HIGH, World.CHUNK_SIZE);
        final int maxZ = Math.floorDiv(z + NavBuilder.REACH_LOW, World.CHUNK_SIZE);
        for (int cy = minY; cy <= maxY; ++cy) {
            for (int cz = minZ; cz <= maxZ; ++cz) {
                for (int cx = minX; cx <= maxX; ++cx) {
                    dirty.add(new ChunkPos(cx, cy, cz));
                }
            }
        }
    }

    /**
     * Start a build of a chunk if it and its neighbors are loaded.
     *
     * @param pos The chunk.
     */
    private void buildIfReady(ChunkPos pos) {
        final Chunk[] near = new Chunk[NEIGHBORHOOD];
        int slot = 0;
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final Chunk chunk = chunks.get(offset(pos, dx, dy, dz));
                    if (chunk == null) {
                        return;
                    }
                    near[slot++] = chunk;
                }
            }
        }
        final long version = ++lastVersion;
        building.put(pos, version);
        final Runnable build =
                () -> {
                    final NavChunk summary;
                    try {
                        summary =
                                NavBuilder.build(
                                        pos,
                                        version,
                                        other -> {
                                            final int dx = other.x() - pos.x();
                                            final int dy = other.y() - pos.y();
                                            final int dz = other.z() - pos.z();
                                            return near[dx + 1 + 3 * (dz + 1 + 3 * (dy + 1))];
                                        },
                                        blocks);
                    } catch (RuntimeException e) {
                        log.warn("The nav chunk {} couldn't be built", pos, e);
                        tickThread.accept(() -> building.remove(pos, version));
                        return;
                    }
                    tickThread.accept(() -> finish(summary));
                };
        try {
            workers.execute(build);
        } catch (RejectedExecutionException e) {
            // Closing
            building.remove(pos, version);
        }
    }

    /**
     * Keep a finished build if it is the newest one started for its chunk. Tick thread only.
     *
     * @param summary The build.
     */
    private void finish(NavChunk summary) {
        if (building.remove(summary.pos(), summary.version())) {
            built.put(summary.pos(), summary);
        }
    }

    /**
     * A chunk next to another.
     *
     * @param pos The chunk.
     * @param dx How far along x.
     * @param dy How far along y.
     * @param dz How far along z.
     * @return The neighbor.
     */
    private static ChunkPos offset(ChunkPos pos, int dx, int dy, int dz) {
        return new ChunkPos(pos.x() + dx, pos.y() + dy, pos.z() + dz);
    }

    @Override
    public void close() {
        if (ownPool == null) {
            return;
        }
        ownPool.shutdownNow();
        try {
            if (!ownPool.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("Navigation threads didn't stop within {} s", CLOSE_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
