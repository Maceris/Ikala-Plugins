package com.ikalagaming.factory.server;

import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.SnowCover;
import com.ikalagaming.factory.world.Weather;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Keeps the loaded chunks' snow (see {@link SnowCover}): it sweeps the loaded columns of chunks a
 * few at a time, every upkeep. Each sweep works out snow for chunks that never had it, settling it
 * to its natural depth where it is cold, and clears snow where it can no longer lie, under a new
 * roof or off a broken block. While snow falls, it builds up a store of snowfall; each time the
 * store holds a step, the next sweep raises every snowy position a step, so the snow rises
 * everywhere together in whole steps, as the Snow design doc asks, not position by position. Server
 * thread only.
 */
final class ServerSnow {

    /**
     * How many world ticks of the heaviest snowfall raise the snow a step: 45 s, so snow reaches
     * its natural depth in six minutes of heavy snow.
     */
    static final double TICKS_PER_STEP = 900;

    /** How many columns of chunks each upkeep looks at. */
    static final int COLUMNS_PER_UPKEEP = 8;

    /**
     * Changes the server makes to a chunk's snow.
     *
     * @see ServerWorld
     */
    interface Changes {
        /**
         * Give a chunk new snow levels and tell the players who have it.
         *
         * @param pos The chunk.
         * @param levels Its new levels, in layout order.
         * @param save Whether the chunk must be saved for them: false when its snow only settled,
         *     which loading it again would do the same way.
         */
        void setSnow(@NonNull ChunkPos pos, byte @NonNull [] levels, boolean save);
    }

    /** Every block's shape. */
    private final BlockShapes shapes;

    /** Snowfall stored toward the next step, in ticks of the heaviest snow. */
    private double stored;

    /** Steps owed: each makes one whole sweep raise the snow. */
    private int stepsOwed;

    /** Whether the sweep under way raises the snow. */
    private boolean sweepRises;

    /**
     * A column of chunks to sweep.
     *
     * @param x Its x, in chunks.
     * @param z Its z.
     * @param heights The heights loaded in it when the sweep started.
     */
    private record Column(int x, int z, @NonNull TreeSet<Integer> heights) {}

    /** The columns left in the sweep under way. */
    private final Deque<Column> columns = new ArrayDeque<>();

    /**
     * Snow for a world.
     *
     * @param shapes Every block's shape.
     */
    ServerSnow(@NonNull BlockShapes shapes) {
        this.shapes = shapes;
    }

    /**
     * Store a world tick's snowfall.
     *
     * @param precipitation How hard it falls now, 0 to 1; whether it falls as snow is per place.
     */
    void tick(float precipitation) {
        stored += precipitation;
        if (stored >= TICKS_PER_STEP) {
            stored -= TICKS_PER_STEP;
            ++stepsOwed;
        }
    }

    /**
     * How many steps are owed to the snow, for tests.
     *
     * @return The steps.
     */
    int stepsOwed() {
        return stepsOwed;
    }

    /**
     * Look at the next few columns of loaded chunks, starting a new sweep when the last is done.
     *
     * @param loaded The chunks loaded now.
     * @param lookup A loaded chunk, if it is loaded.
     * @param climates Where snow falls.
     * @param changes Where changes go.
     */
    void upkeep(
            @NonNull Collection<ChunkPos> loaded,
            @NonNull Function<ChunkPos, Optional<Chunk>> lookup,
            Weather.@NonNull Climates climates,
            @NonNull Changes changes) {
        if (columns.isEmpty()) {
            startSweep(loaded);
            if (columns.isEmpty()) {
                return;
            }
        }
        for (int i = 0; i < COLUMNS_PER_UPKEEP && !columns.isEmpty(); ++i) {
            sweepColumn(columns.poll(), lookup, climates, changes);
        }
    }

    /**
     * Queue every column of loaded chunks for a sweep, taking a step if one is owed.
     *
     * @param loaded The chunks loaded now.
     */
    private void startSweep(@NonNull Collection<ChunkPos> loaded) {
        final Map<Long, Column> found = new HashMap<>();
        for (ChunkPos pos : loaded) {
            found.computeIfAbsent(
                            key(pos.x(), pos.z()),
                            key -> new Column(pos.x(), pos.z(), new TreeSet<>()))
                    .heights()
                    .add(pos.y());
        }
        columns.addAll(found.values());
        sweepRises = stepsOwed > 0;
        if (sweepRises) {
            --stepsOwed;
        }
    }

    /**
     * A column's key.
     *
     * @param x The column's x, in chunks.
     * @param z Its z.
     * @return The key.
     */
    private static long key(int x, int z) {
        return ((long) x << Integer.SIZE) | (z & 0xffff_ffffL);
    }

    /**
     * Work out the snow of each run of loaded chunks in a column.
     *
     * @param column The column.
     * @param lookup A loaded chunk, if it is loaded.
     * @param climates Where snow falls.
     * @param changes Where changes go.
     */
    private void sweepColumn(
            @NonNull Column column,
            @NonNull Function<ChunkPos, Optional<Chunk>> lookup,
            Weather.@NonNull Climates climates,
            @NonNull Changes changes) {
        final List<ChunkPos> run = new ArrayList<>();
        final List<Chunk> stack = new ArrayList<>();
        Integer previous = null;
        for (Integer y : column.heights().descendingSet()) {
            if (previous != null && y != previous - 1) {
                sweepStack(run, stack, climates, changes);
                run.clear();
                stack.clear();
            }
            final ChunkPos pos = new ChunkPos(column.x(), y, column.z());
            final Optional<Chunk> chunk = lookup.apply(pos);
            if (chunk.isEmpty()) {
                sweepStack(run, stack, climates, changes);
                run.clear();
                stack.clear();
                previous = null;
                continue;
            }
            run.add(pos);
            stack.add(chunk.get());
            previous = y;
        }
        sweepStack(run, stack, climates, changes);
    }

    /**
     * Work out the snow of one run of chunks, highest first.
     *
     * @param run Their positions.
     * @param stack The chunks.
     * @param climates Where snow falls.
     * @param changes Where changes go.
     */
    private void sweepStack(
            @NonNull List<ChunkPos> run,
            @NonNull List<Chunk> stack,
            Weather.@NonNull Climates climates,
            @NonNull Changes changes) {
        if (stack.isEmpty()) {
            return;
        }
        final boolean[][] lying = SnowCover.lying(shapes, stack);
        for (int i = 0; i < stack.size(); ++i) {
            final Chunk chunk = stack.get(i);
            final boolean settle = SnowCover.canSettle(shapes, stack, i);
            final boolean fresh = !chunk.hasSnowLevels();
            final byte[] levels = SnowCover.updated(chunk, lying[i], climates, settle, sweepRises);
            if (levels != null) {
                // Settling alone isn't saved: loading the chunk again settles it the same way
                changes.setSnow(run.get(i), levels, !(fresh && !sweepRises));
            }
        }
    }
}
