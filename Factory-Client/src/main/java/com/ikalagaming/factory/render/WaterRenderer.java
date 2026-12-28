package com.ikalagaming.factory.render;

import com.ikalagaming.factory.client.ClientWorld;
import com.ikalagaming.factory.render.looks.WaterLooks;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.WaterHandle;
import com.ikalagaming.graphics.scene.WaterBody;
import com.ikalagaming.graphics.scene.WaterTile;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Draws the client's water with Graphics' water: as the chunks a square of the world holds change,
 * it builds that square's tiles again on its own thread, a moment later so a burst of chunks
 * rebuilds it once. Water blocks themselves get no mesh; see {@link WorldRenderer}. See the Water
 * design doc.
 */
@Slf4j
public final class WaterRenderer implements ClientWorld.Listener, AutoCloseable {

    /** How long a changed square waits before it is built, so streaming chunks batch up. */
    static final long REBUILD_DELAY_MILLIS = 250;

    /** The least change of wind speed that updates the water, in meters a second. */
    static final float SEA_SPEED_STEP = 0.5f;

    /** The least turn of the wind that updates the water, in radians: about 3 degrees. */
    static final float SEA_TURN_STEP = 0.05f;

    /** The least change of swell height that updates the water, in meters. */
    static final float SEA_SWELL_STEP = 0.25f;

    /** How long closing waits for a build to finish. */
    private static final long CLOSE_WAIT_SECONDS = 5;

    /** The plugin's graphics. */
    private final GraphicsContext graphics;

    /** Whether a block, by name, is water. */
    private final Predicate<String> isWater;

    /** What water holds in each biome. */
    private final WaterLooks looks;

    /** The chunks, by position. */
    private final Map<ChunkPos, Chunk> chunks = new ConcurrentHashMap<>();

    /** Each square's tiles in the scene. */
    private final Map<WaterTiles.Square, List<WaterHandle>> tiles = new ConcurrentHashMap<>();

    /** Each tile in the scene as built, before the sea state, to update when the sea changes. */
    private final Map<WaterHandle, WaterTile> built = new ConcurrentHashMap<>();

    /** The sea state now, set from the weather. */
    private volatile Sea sea = Sea.CALM;

    /** Whether an update of every tile to a new sea state is queued. */
    private final java.util.concurrent.atomic.AtomicBoolean seaQueued =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * The sea state the weather sets, the same over the whole world: the wind over water, and on
     * the open sea, the swell a storm raises.
     *
     * @param windSpeed The wind's speed 10 m up, in meters a second.
     * @param windDirection The way it blows, in radians from +x toward +z.
     * @param swellHeight The swell's significant height on the open sea, in meters, 0 for none.
     * @param swellPeriod The swell's peak period, in seconds.
     */
    public record Sea(float windSpeed, float windDirection, float swellHeight, float swellPeriod) {

        /** A moderate breeze and no swell, as before there was weather. */
        public static final Sea CALM =
                new Sea(WaterLooks.WIND_SPEED, WaterLooks.WIND_DIRECTION, 0, SWELL_PERIOD);

        /**
         * A body of water in this sea: its wind, keeping its fetch, and the swell on the open sea
         * only, since lakes and rivers are sheltered from it.
         *
         * @param body The body as its look says.
         * @return The body in this sea.
         */
        public WaterBody apply(@NonNull WaterBody body) {
            final WaterBody blown = body.withWind(windSpeed, windDirection, body.fetch());
            if (swellHeight <= 0 || Float.isFinite(body.fetch())) {
                return blown.withSwell(WaterBody.Swell.NONE);
            }
            return blown.withSwell(
                    new WaterBody.Swell(swellHeight, swellPeriod, windDirection, SWELL_SPREAD));
        }
    }

    /** A swell's period when there is none. */
    static final float SWELL_PERIOD = 12;

    /** How widely a storm's swell spreads around the wind, in radians. */
    static final float SWELL_SPREAD = 0.3f;

    /** Squares waiting to be built. */
    private final Set<WaterTiles.Square> queued = ConcurrentHashMap.newKeySet();

    /** Builds squares. */
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(
                    task -> {
                        final Thread thread = new Thread(task, "World water");
                        thread.setDaemon(true);
                        return thread;
                    });

    /**
     * A water renderer.
     *
     * @param graphics The plugin's graphics.
     * @param isWater Whether a block, by name, is water.
     * @param looks What water holds in each biome.
     */
    public WaterRenderer(
            @NonNull GraphicsContext graphics,
            @NonNull Predicate<String> isWater,
            @NonNull WaterLooks looks) {
        this.graphics = graphics;
        this.isWater = isWater;
        this.looks = looks;
    }

    @Override
    public void chunkAdded(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        final Chunk before = chunks.put(pos, chunk);
        if (before == null || WaterTiles.changed(before, chunk, isWater)) {
            queue(WaterTiles.Square.of(pos));
        }
    }

    @Override
    public void chunkRemoved(@NonNull ChunkPos pos) {
        chunks.remove(pos);
        queue(WaterTiles.Square.of(pos));
    }

    /**
     * How many water tiles are in the scene.
     *
     * @return The count.
     */
    public int tileCount() {
        return tiles.values().stream().mapToInt(List::size).sum();
    }

    /**
     * Build a square again soon.
     *
     * @param square The square.
     */
    private void queue(@NonNull WaterTiles.Square square) {
        if (queued.add(square)) {
            worker.schedule(
                    () -> {
                        queued.remove(square);
                        try {
                            rebuild(square);
                        } catch (RuntimeException e) {
                            log.warn("The water of square {} couldn't be built", square, e);
                        }
                    },
                    REBUILD_DELAY_MILLIS,
                    TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Build a square's tiles and swap them in for its old ones.
     *
     * @param square The square.
     */
    private void rebuild(@NonNull WaterTiles.Square square) {
        if (graphics.isClosed()) {
            return;
        }
        final List<WaterTile> made =
                WaterTiles.build(
                        square, chunks::get, chunkHeights(square), isWater, looks::bodyFor);
        final Sea now = sea;
        final List<WaterHandle> handles = new ArrayList<>(made.size());
        for (WaterTile tile : made) {
            final WaterHandle handle = graphics.water().add(tile.withBody(now.apply(tile.body())));
            if (handle != null) {
                handles.add(handle);
                built.put(handle, tile);
            }
        }
        // After the new ones are in, so the water never blinks out
        final List<WaterHandle> old =
                handles.isEmpty() ? tiles.remove(square) : tiles.put(square, handles);
        if (old != null) {
            old.forEach(this::removeTile);
        }
    }

    /**
     * Take a tile out of the scene.
     *
     * @param handle The tile.
     */
    private void removeTile(@NonNull WaterHandle handle) {
        built.remove(handle);
        graphics.water().remove(handle);
    }

    /**
     * Change the sea state, updating every tile on the water thread. Small changes are left until
     * they add up, since each update makes the renderer work out its waves again.
     *
     * @param next The new sea state.
     */
    public void setSea(@NonNull Sea next) {
        final Sea now = sea;
        final double turned =
                Math.abs(
                        Math.IEEEremainder(
                                next.windDirection() - now.windDirection(), 2 * Math.PI));
        if (Math.abs(next.windSpeed() - now.windSpeed()) < SEA_SPEED_STEP
                && turned < SEA_TURN_STEP
                && Math.abs(next.swellHeight() - now.swellHeight()) < SEA_SWELL_STEP) {
            return;
        }
        sea = next;
        if (worker.isShutdown() || !seaQueued.compareAndSet(false, true)) {
            return;
        }
        worker.execute(
                () -> {
                    seaQueued.set(false);
                    if (graphics.isClosed()) {
                        return;
                    }
                    final Sea applied = sea;
                    built.forEach(
                            (handle, tile) ->
                                    graphics.water()
                                            .update(
                                                    handle,
                                                    tile.withBody(applied.apply(tile.body()))));
                });
    }

    /**
     * The sea state now.
     *
     * @return The state.
     */
    public Sea getSea() {
        return sea;
    }

    /**
     * The chunk heights loaded in a square's columns.
     *
     * @param square The square.
     * @return The heights, lowest first.
     */
    private int[] chunkHeights(@NonNull WaterTiles.Square square) {
        final TreeSet<Integer> heights = new TreeSet<>();
        for (ChunkPos pos : chunks.keySet()) {
            if (WaterTiles.Square.of(pos).equals(square)) {
                heights.add(pos.y());
            }
        }
        return heights.stream().mapToInt(Integer::intValue).toArray();
    }

    @Override
    public void close() {
        worker.shutdownNow();
        try {
            if (!worker.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("The water thread didn't stop in {} s", CLOSE_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!graphics.isClosed()) {
            tiles.values().forEach(list -> list.forEach(graphics.water()::remove));
        }
        tiles.clear();
        built.clear();
        chunks.clear();
    }
}
