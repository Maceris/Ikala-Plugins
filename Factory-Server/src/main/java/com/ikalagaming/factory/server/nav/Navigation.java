package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.server.ServerWorld;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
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
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Supplier;

/**
 * Keeps a {@link NavChunk} for every loaded chunk whose 26 neighbors are loaded too, built on
 * worker threads from copies of the chunks, and rebuilt when blocks change near it. A chunk at the
 * edge of the loaded area has none, so a path never reaches into unloaded chunks.
 *
 * <p>The listener methods run on the tick thread; {@link #chunk} can be called from any thread. A
 * build finishes on the tick thread, and is kept only if no newer build of the chunk was started
 * and the chunk can still have one.
 *
 * <p>Each level 1 box an edit could change is stamped with the edit's {@link #version()}, so a
 * creature knows its path crosses a change ({@link #changedAhead}) before walking into it. Workers
 * it made itself run nav chunk builds first, then searches in order of priority.
 */
@Slf4j
public final class Navigation implements ServerWorld.ChunkListener {

    /** How long {@link #close()} waits for the workers to stop. */
    private static final long CLOSE_WAIT_SECONDS = 5;

    /** How many chunks a build reads: the chunk and its 26 neighbors. */
    private static final int NEIGHBORHOOD = 27;

    /** The cells tried, by height from the one asked for, when a goal cell isn't a place. */
    private static final int[] GOAL_NUDGE = {0, -1, 1, -2};

    /** The priority of nav chunk builds: before any search. */
    private static final long BUILD_PRIORITY = Long.MIN_VALUE;

    /** The priority of a search when none is given. */
    public static final long DEFAULT_PRIORITY = 0;

    /** How many stamps are kept before they are forgotten, and older paths all count as stale. */
    private static final int MAX_STAMPS = 1 << 16;

    /** A task with a priority, run lowest first by the workers this makes, oldest first on ties. */
    private record Ranked(long priority, long order, Runnable task)
            implements Runnable, Comparable<Ranked> {

        @Override
        public void run() {
            task.run();
        }

        @Override
        public int compareTo(Ranked other) {
            final int byPriority = Long.compare(priority, other.priority);
            return byPriority != 0 ? byPriority : Long.compare(order, other.order);
        }
    }

    /** Orders tasks given the same priority. */
    private final AtomicLong taskOrder = new AtomicLong();

    /** Counts edits and loads, so a path can tell what changed since it was found. */
    private final AtomicLong edits = new AtomicLong();

    /** The last edit to each level 1 box an edit could change, by packed box. */
    private final Map<Long, Long> boxStamps = new ConcurrentHashMap<>();

    /** The last time each chunk's nav chunk was added or dropped. */
    private final Map<ChunkPos, Long> chunkStamps = new ConcurrentHashMap<>();

    /** Paths found before this version count as stale everywhere: their stamps were forgotten. */
    private volatile long forgotten;

    /** The places creatures are about to enter. */
    private final Crowd crowd = new Crowd();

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

    /**
     * The version of the newest build started for each chunk and not finished. Tick thread only.
     */
    private final Map<ChunkPos, Long> building = new HashMap<>();

    /**
     * The changed blocks each chunk's next finished build takes in, for the hierarchies to mark
     * what they changed. Tick thread only.
     */
    private final Map<ChunkPos, List<int[]>> editedCells = new HashMap<>();

    /** The last version given out. Tick thread only. */
    private long lastVersion;

    /** The finished summaries. */
    private final Map<ChunkPos, NavChunk> built = new ConcurrentHashMap<>();

    /** How many nav chunks each box at level 3 and above holds; empty boxes aren't here. */
    private final Map<GroupRef, Integer> occupancy = new ConcurrentHashMap<>();

    /** Each size class's hierarchy, made when a profile of the class first needs it. */
    private final Map<SizeClass, Hierarchy> hierarchies = new ConcurrentHashMap<>();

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
                        new PriorityBlockingQueue<>(),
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
     * A size class's hierarchy, serving a profile: links made for a reach that covers the
     * profile's, and places joined only by moves it makes. When a profile reaches further than the
     * class's hierarchy has links for, or less far than it joins places with, it is replaced by one
     * serving every profile so far, and its groups are built again as searches need them.
     *
     * @param profile A profile of the class.
     * @return The hierarchy.
     */
    public Hierarchy hierarchy(@NonNull MovementProfile profile) {
        final Reach reach = Reach.of(profile);
        return hierarchies.compute(
                profile.size(),
                (size, known) -> {
                    if (known != null && known.serves(reach)) {
                        return known;
                    }
                    final Reach wider = known == null ? reach : known.reach().max(reach);
                    final Reach common = known == null ? reach : known.common().min(reach);
                    return new Hierarchy(
                            size, wider, common, Hierarchy.DEFAULT_TOP, built::get, this::occupied);
                });
    }

    /**
     * The groups a profile searches over, or null for one that never leaves a fluid, such as a
     * fish: the groups assume every profile of the class walks on land, so it searches at level 0
     * only.
     *
     * @param profile How the body moves.
     * @return The hierarchy, or null.
     */
    private Hierarchy levels(MovementProfile profile) {
        return profile.leavesFluid() ? hierarchy(profile) : null;
    }

    /**
     * Whether a profile can get from a place to another, searching over groups on this thread.
     * Unknown for one that never leaves a fluid.
     *
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goal The packed goal place.
     * @return The answer.
     */
    public Hierarchy.Answer reachable(@NonNull MovementProfile profile, long start, long goal) {
        if (!profile.leavesFluid()) {
            return Hierarchy.Answer.UNKNOWN;
        }
        return hierarchy(profile)
                .reachable(Reach.of(profile), start, goal, Hierarchy.DEFAULT_LIMIT);
    }

    /**
     * The places creatures are about to enter.
     *
     * @return The crowd.
     */
    public Crowd crowd() {
        return crowd;
    }

    /**
     * How many edits and loads have reached the nav data: a path found after reading this knows of
     * all of them.
     *
     * @return The version.
     */
    public long version() {
        return edits.get();
    }

    /**
     * Whether anything a path still has ahead changed since a version: the places its moves start
     * from, every cell a long straight walk crosses, and where it ends.
     *
     * @param version The version read before the path was asked for.
     * @param moves The path's moves.
     * @param from The first move still to make.
     * @return True if a change may have touched it.
     */
    public boolean changedAhead(long version, @NonNull List<Move> moves, int from) {
        if (edits.get() == version && version >= forgotten) {
            return false;
        }
        for (int i = Math.max(1, from); i < moves.size(); ++i) {
            final Move start = moves.get(i - 1);
            final Move move = moves.get(i);
            final int dx = move.x() - start.x();
            final int dz = move.z() - start.z();
            final int steps = Math.max(1, Math.max(Math.abs(dx), Math.abs(dz)));
            for (int k = 0; k < steps; ++k) {
                final int x = start.x() + Math.round((float) dx * k / steps);
                final int z = start.z() + Math.round((float) dz * k / steps);
                if (changedSince(version, x, start.y(), z)) {
                    return true;
                }
            }
        }
        final Move last = moves.getLast();
        return changedSince(version, last.x(), last.y(), last.z());
    }

    /**
     * Whether a place may have changed since a version.
     *
     * @param version The version.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return True if it may have.
     */
    private boolean changedSince(long version, int x, int y, int z) {
        final Long box = boxStamps.get(Hierarchy.boxOf(x, y, z));
        if (box != null && box > version) {
            return true;
        }
        final Long chunk = chunkStamps.get(ChunkPos.containing(x, y, z));
        if (chunk != null && chunk > version) {
            return true;
        }
        // Read after the stamps, so stamps forgotten meanwhile still count
        return version < forgotten;
    }

    /**
     * Stamp a chunk and its neighbors as changed, when a nav chunk is added or dropped. Tick thread
     * only.
     *
     * @param pos The chunk.
     * @param stamp The version.
     */
    private void stampAround(ChunkPos pos, long stamp) {
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    chunkStamps.put(offset(pos, dx, dy, dz), stamp);
                }
            }
        }
        forgetIfFull();
    }

    /**
     * Stamp the level 1 boxes around changed blocks: the ones holding them, and the ones holding a
     * leaf or a body that could reach into them. Tick thread only.
     *
     * @param cells The changed blocks, as x, y and z.
     * @param stamp The version.
     */
    private void stampNear(List<int[]> cells, long stamp) {
        for (int[] cell : cells) {
            for (int dy = -ChunkGroups.BOX; dy <= ChunkGroups.BOX; dy += ChunkGroups.BOX) {
                for (int dz = -ChunkGroups.BOX; dz <= ChunkGroups.BOX; dz += ChunkGroups.BOX) {
                    for (int dx = -ChunkGroups.BOX; dx <= ChunkGroups.BOX; dx += ChunkGroups.BOX) {
                        boxStamps.put(
                                Hierarchy.boxOf(cell[0] + dx, cell[1] + dy, cell[2] + dz), stamp);
                    }
                }
            }
        }
    }

    /** Forget every stamp once there are too many, so they don't pile up. Tick thread only. */
    private void forgetIfFull() {
        if (boxStamps.size() + chunkStamps.size() > MAX_STAMPS) {
            forgotten = edits.get();
            boxStamps.clear();
            chunkStamps.clear();
        }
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
     * @return The path, the first piece of a long one ({@link NavPath#onTheWay()}), or one to the
     *     reachable place nearest the goal, or an empty one if the body isn't at a place.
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
        final OptionalLong start = view.placeAt(profile.size(), NavView.leaves(profile), x, y, z);
        if (start.isEmpty()) {
            return NavPath.none();
        }
        return PathSmoother.smooth(
                view,
                profile,
                LevelSearch.next(
                        levels(profile),
                        view,
                        profile,
                        start.getAsLong(),
                        nudge(view, profile, goalX, goalY, goalZ),
                        LevelSearch.NEAR,
                        limit));
    }

    /**
     * Search for a path on this thread, from where a body's feet are to the cheapest of several
     * goal cells, such as the nearest of a few beds. Goals that can't be reached are left out.
     *
     * @param profile How the body moves.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @param goals The packed goal cells, at least one ({@link NavView#pack}).
     * @param limit The most places to expand.
     * @return The path to a goal, the first piece of a long one ({@link NavPath#onTheWay()}), or
     *     one to the reachable place nearest a goal, or an empty one if the body isn't at a place.
     */
    public NavPath search(
            @NonNull MovementProfile profile,
            long x,
            long y,
            long z,
            long @NonNull [] goals,
            int limit) {
        return search(profile, x, y, z, goals, limit, PathSearch.Penalty.NONE);
    }

    /**
     * Search for a path on this thread to the cheapest of several goal cells, with a penalty for
     * entering some places, such as the ones other creatures are about to enter ({@link
     * Crowd#penaltyFor}). See {@link #search(MovementProfile, long, long, long, long[], int)}.
     *
     * @param profile How the body moves.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @param goals The packed goal cells, at least one ({@link NavView#pack}).
     * @param limit The most places to expand.
     * @param penalty What entering a place adds, in level 0 searches.
     * @return The path, as the other search gives it.
     */
    public NavPath search(
            @NonNull MovementProfile profile,
            long x,
            long y,
            long z,
            long @NonNull [] goals,
            int limit,
            PathSearch.@NonNull Penalty penalty) {
        if (goals.length == 0) {
            throw new IllegalArgumentException("No goals");
        }
        final NavView view = view();
        final OptionalLong start = view.placeAt(profile.size(), NavView.leaves(profile), x, y, z);
        if (start.isEmpty()) {
            return NavPath.none();
        }
        final long[] places = new long[goals.length];
        for (int i = 0; i < goals.length; ++i) {
            places[i] =
                    nudge(
                            view,
                            profile,
                            NavView.unpackX(goals[i]),
                            NavView.unpackY(goals[i]),
                            NavView.unpackZ(goals[i]));
        }
        return PathSmoother.smooth(
                view,
                profile,
                LevelSearch.next(
                        levels(profile),
                        view,
                        profile,
                        start.getAsLong(),
                        places,
                        LevelSearch.NEAR,
                        limit,
                        penalty));
    }

    /**
     * The place fewest moves from where a body's feet are that is wanted, within a box around it,
     * without a path: see {@link Flood}.
     *
     * @param profile How the body moves.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @param wanted Whether a packed place is one being looked for.
     * @param radius How far the box reaches along each axis, in blocks.
     * @return The packed place, or empty if there is none, or the body isn't at a place.
     */
    public OptionalLong nearest(
            @NonNull MovementProfile profile,
            long x,
            long y,
            long z,
            @NonNull LongPredicate wanted,
            int radius) {
        final NavView view = view();
        final OptionalLong start = view.placeAt(profile.size(), NavView.leaves(profile), x, y, z);
        if (start.isEmpty()) {
            return OptionalLong.empty();
        }
        return Flood.nearest(view, profile, start.getAsLong(), wanted, radius, Flood.DEFAULT_LIMIT);
    }

    /**
     * The place for a goal cell: the cell itself if a body fits there, else for a flier the air
     * leaf the cell is in, else the nearest cell under or over it that fits, else the cell itself.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The packed place.
     */
    private static long nudge(NavView view, MovementProfile profile, int x, int y, int z) {
        final int leaves = NavView.leaves(profile);
        if (leaves != 0 && !view.fits(profile.size(), x, y, z)) {
            // A flier's goal in the air, or a swimmer's in the water, is the leaf it is in
            final long leaf = view.leaf(profile.size(), leaves, x, y, z);
            if (leaf >= 0) {
                return leaf;
            }
        }
        for (int dy : GOAL_NUDGE) {
            if (view.fits(profile.size(), x, y + dy, z)) {
                return NavView.pack(x, y + dy, z);
            }
        }
        return NavView.pack(x, y, z);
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
        return findPath(profile, x, y, z, goalX, goalY, goalZ, 0, DEFAULT_PRIORITY);
    }

    /**
     * Search for a path on a worker thread, steering around the places other creatures are about to
     * enter. See {@link #search}.
     *
     * @param profile How the body moves.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @param goalX The goal cell's x.
     * @param goalY The goal cell's y.
     * @param goalZ The goal cell's z.
     * @param owner Who asks, as it claims places in the {@link #crowd()}; 0 for nobody.
     * @param priority When to run it among other searches, lowest first, such as the squared
     *     distance to the nearest player.
     * @return The path, when the search is done.
     */
    public CompletableFuture<NavPath> findPath(
            @NonNull MovementProfile profile,
            long x,
            long y,
            long z,
            int goalX,
            int goalY,
            int goalZ,
            int owner,
            long priority) {
        return onWorker(
                priority,
                () ->
                        search(
                                profile,
                                x,
                                y,
                                z,
                                new long[] {NavView.pack(goalX, goalY, goalZ)},
                                PathSearch.DEFAULT_LIMIT,
                                crowd.penaltyFor(owner)),
                "The path to " + goalX + " " + goalY + " " + goalZ + " couldn't be found");
    }

    /**
     * Mend a path on a worker thread: a short search from where the body is to a point of the path
     * from a move on ({@link PathRepair#mend}).
     *
     * @param profile How the body moves.
     * @param x The feet's x, in {@link Fixed} units.
     * @param y The feet's y, in units.
     * @param z The feet's z, in units.
     * @param path The path.
     * @param from The first move whose end may be rejoined.
     * @param owner Who asks, as it claims places in the {@link #crowd()}; 0 for nobody.
     * @param priority When to run it among other searches, lowest first.
     * @return The mended path, or an empty one if it couldn't be mended.
     */
    public CompletableFuture<NavPath> mend(
            @NonNull MovementProfile profile,
            long x,
            long y,
            long z,
            @NonNull NavPath path,
            int from,
            int owner,
            long priority) {
        return onWorker(
                priority,
                () -> {
                    final NavView view = view();
                    final OptionalLong at =
                            view.placeAt(profile.size(), NavView.leaves(profile), x, y, z);
                    if (at.isEmpty()) {
                        return NavPath.none();
                    }
                    return PathSmoother.smooth(
                            view,
                            profile,
                            PathRepair.mend(
                                    view,
                                    profile,
                                    at.getAsLong(),
                                    path,
                                    from,
                                    crowd.penaltyFor(owner)));
                },
                "A path couldn't be mended");
    }

    /**
     * Run a search on a worker thread.
     *
     * @param priority When to run it, lowest first.
     * @param search The search.
     * @param failure What to log if it throws.
     * @return The path, or an empty one if the search threw or navigation is closing.
     */
    private CompletableFuture<NavPath> onWorker(
            long priority, Supplier<NavPath> search, String failure) {
        try {
            return CompletableFuture.supplyAsync(
                    () -> {
                        try {
                            return search.get();
                        } catch (RuntimeException e) {
                            log.warn(failure, e);
                            return NavPath.none();
                        }
                    },
                    task -> execute(priority, task));
        } catch (RejectedExecutionException e) {
            // Closing
            return CompletableFuture.completedFuture(NavPath.none());
        }
    }

    /**
     * Hand a task to the workers with a priority.
     *
     * @param priority When to run it, lowest first.
     * @param task The task.
     * @throws RejectedExecutionException If the workers are closing.
     */
    private void execute(long priority, Runnable task) {
        workers.execute(new Ranked(priority, taskOrder.incrementAndGet(), task));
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
                    editedCells.remove(near);
                    if (built.remove(near) != null) {
                        count(near, -1);
                        stampAround(near, edits.incrementAndGet());
                    }
                    for (Hierarchy hierarchy : hierarchies.values()) {
                        hierarchy.changed(near);
                    }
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
            final Set<ChunkPos> around = new LinkedHashSet<>();
            dirtyAround(cell[0], cell[1], cell[2], around);
            for (ChunkPos pos : around) {
                if (built.containsKey(pos)) {
                    editedCells.computeIfAbsent(pos, key -> new ArrayList<>()).add(cell.clone());
                }
            }
            dirty.addAll(around);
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
            execute(BUILD_PRIORITY, build);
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
            final boolean replaced = built.put(summary.pos(), summary) != null;
            final List<int[]> cells = editedCells.remove(summary.pos());
            if (!replaced) {
                count(summary.pos(), 1);
            }
            final long stamp = edits.incrementAndGet();
            final boolean nearEdits = replaced && cells != null;
            for (Hierarchy hierarchy : hierarchies.values()) {
                // A rebuild after edits changes only what is near them; anything else, everything
                if (nearEdits) {
                    hierarchy.edited(cells, box -> boxStamps.put(box, stamp));
                } else {
                    hierarchy.changed(summary.pos());
                }
            }
            if (nearEdits) {
                if (hierarchies.isEmpty()) {
                    // Nothing that walks has searched, but what only swims keeps to its paths too
                    stampNear(cells, stamp);
                }
                forgetIfFull();
            } else {
                stampAround(summary.pos(), stamp);
            }
        }
    }

    /**
     * Count a nav chunk in or out of the boxes above it. Tick thread only.
     *
     * @param pos The chunk.
     * @param by 1 when it is added, -1 when it is dropped.
     */
    private void count(ChunkPos pos, int by) {
        for (int level = GroupRef.CHUNK_LEVEL + 1; level <= Hierarchy.DEFAULT_TOP; ++level) {
            final int shift = level - GroupRef.CHUNK_LEVEL;
            occupancy.merge(
                    new GroupRef(level, pos.x() >> shift, pos.y() >> shift, pos.z() >> shift, 0),
                    by,
                    (a, b) -> a + b == 0 ? null : a + b);
        }
    }

    /**
     * Whether a box at level 3 or above holds any nav chunk.
     *
     * @param box Group 0 in the box.
     * @return True if it does.
     */
    private boolean occupied(GroupRef box) {
        return occupancy.containsKey(box);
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
