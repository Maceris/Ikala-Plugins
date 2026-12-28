package com.ikalagaming.factory.render;

import com.ikalagaming.factory.client.ClientWorld;
import com.ikalagaming.factory.render.looks.BlockLooks;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.LodHandle;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.SectionHandle;
import com.ikalagaming.graphics.Sections;
import com.ikalagaming.graphics.SurfaceLayer;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.Model;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Draws the chunks the client has, as Graphics sections. Chunks are turned into sections on a
 * worker thread; when one arrives next to chunks already drawn, they are redone too, since faces
 * that showed toward the missing chunk may now be hidden.
 *
 * <p>The sections feed a live level of detail world, which draws their opaque blocks: it is rebuilt
 * in the background as chunks come, change and go, and a chunk just edited near the camera draws
 * its own blocks until the level of detail catches up. {@value #LIVE_LOD_PROPERTY}{@code =false}
 * has every section draw itself instead, for comparing.
 *
 * <p>The listener methods are called on the main thread; everything else happens on the worker.
 */
@Slf4j
public final class WorldRenderer implements ClientWorld.Listener, AutoCloseable {

    /** The six face neighbors of a chunk, as offsets. */
    private static final int[][] NEIGHBORS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    /** The bit {@link #changes} sets when anything changed, after one for each neighbor. */
    static final int CHANGED = 1 << NEIGHBORS.length;

    /** How long {@link #close()} waits for the worker to stop. */
    private static final long CLOSE_WAIT_SECONDS = 5;

    /** The system property that turns the live level of detail off when false. */
    public static final String LIVE_LOD_PROPERTY = "lotomation.liveLod";

    /** How much each build moves the smoothed build time. */
    private static final double BUILD_SMOOTHING = 0.05;

    /** The plugin's graphics. */
    private final GraphicsContext graphics;

    /** Each block's mesh. Main thread only. */
    private final BlockMeshes blockMeshes;

    /** Item icons drawn from blocks' looks. */
    private final ItemIcons icons;

    /** The block states, for each block's form and orientation. */
    private final StateTable states;

    /** Every block's shape, for where snow lies. */
    private final BlockShapes shapes;

    /**
     * How each block in each state is drawn, which the worker reads; filled on the main thread
     * first. Air and fluids have none.
     */
    private final Map<Block, BlockMeshes.Drawn> drawn = new ConcurrentHashMap<>();

    /** The chunks being drawn, which the worker reads. */
    private final Map<ChunkPos, Chunk> chunks = new ConcurrentHashMap<>();

    /** Each chunk's section. Worker only. */
    private final Map<ChunkPos, SectionHandle> sections = new ConcurrentHashMap<>();

    /** Chunks waiting to be redone, so each is queued once. */
    private final Set<ChunkPos> queued = ConcurrentHashMap.newKeySet();

    /** Whether each block, by name, is a fluid. */
    private final Map<String, Boolean> fluids = new ConcurrentHashMap<>();

    /** How many times a chunk has been drawn. */
    private final AtomicLong built = new AtomicLong();

    /** How long drawing a chunk took lately, smoothed, in milliseconds. */
    private volatile double buildMillis;

    /** The live level of detail world the sections feed, or null if they draw themselves. */
    private final LodHandle liveLod;

    /** Turns chunks into sections, one at a time, in the order they arrive. */
    private final ExecutorService worker =
            Executors.newSingleThreadExecutor(
                    task -> {
                        Thread thread = new Thread(task, "World sections");
                        thread.setDaemon(true);
                        return thread;
                    });

    /**
     * A renderer.
     *
     * @param graphics The plugin's graphics.
     * @param states The block states, which say how each block is shaped and turned.
     */
    public WorldRenderer(@NonNull GraphicsContext graphics, @NonNull StateTable states) {
        this.graphics = graphics;
        this.states = states;
        shapes = BlockShapes.of(states);
        blockMeshes = new BlockMeshes(graphics);
        icons = new ItemIcons(graphics, blockMeshes);
        liveLod = startLiveLod(graphics);
    }

    /**
     * Have the plugin's sections feed a live level of detail world, unless {@value
     * #LIVE_LOD_PROPERTY} is false.
     *
     * @param graphics The plugin's graphics.
     * @return The world, or null if the sections draw themselves.
     */
    private static LodHandle startLiveLod(@NonNull GraphicsContext graphics) {
        if (!Boolean.parseBoolean(System.getProperty(LIVE_LOD_PROPERTY, "true"))) {
            log.info("Live level of detail is off; every chunk draws its own blocks");
            return null;
        }
        try {
            return graphics.lods().fromSections();
        } catch (IllegalStateException e) {
            log.warn("No live level of detail, so every chunk draws its own blocks", e);
            return null;
        }
    }

    @Override
    public void chunkAdded(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        for (Block block : chunk.paletteBlocks()) {
            // Air and fluids have no mesh, so ChunkSections leaves them out and shows the faces
            // beside them; fluids are drawn by the water system
            if (!World.AIR_NAME.equals(block.getName())
                    && !drawn.containsKey(block)
                    && !isFluid(block.getName())) {
                drawn.put(block, blockMeshes.drawn(block, states));
            }
        }
        final Chunk before = chunks.put(pos, chunk);
        final int changes = before == null ? -1 : changes(before, chunk);
        if ((changes & CHANGED) == 0) {
            // Such as the server agreeing with what was predicted
            return;
        }
        queue(pos);
        for (int i = 0; i < NEIGHBORS.length; ++i) {
            if ((changes & 1 << i) == 0) {
                continue;
            }
            final int[] offset = NEIGHBORS[i];
            final ChunkPos neighbor =
                    new ChunkPos(pos.x() + offset[0], pos.y() + offset[1], pos.z() + offset[2]);
            if (chunks.containsKey(neighbor)) {
                queue(neighbor);
            }
        }
    }

    /**
     * What must be drawn again when a chunk changes: itself if any block or snow in it changed, and
     * the neighbors whose hidden faces and snow edges look at a layer that did.
     *
     * @param before The chunk as it was.
     * @param after The chunk now.
     * @return {@link #CHANGED} if anything changed, with a bit for each of {@link #NEIGHBORS} that
     *     touches a change; 0 if nothing did.
     */
    static int changes(@NonNull Chunk before, @NonNull Chunk after) {
        final int last = World.CHUNK_SIZE - 1;
        int changes = 0;
        for (int y = 0; y <= last; ++y) {
            for (int z = 0; z <= last; ++z) {
                for (int x = 0; x <= last; ++x) {
                    if (before.getSnow(x, y, z) == after.getSnow(x, y, z)
                            && before.getBlock(x, y, z).equals(after.getBlock(x, y, z))) {
                        continue;
                    }
                    changes |= CHANGED;
                    for (int i = 0; i < NEIGHBORS.length; ++i) {
                        final int[] side = NEIGHBORS[i];
                        final int out = side[0] * x + side[1] * y + side[2] * z;
                        // The far layer on the positive sides, the first on the negative ones
                        if (out == (side[0] + side[1] + side[2] > 0 ? last : 0)) {
                            changes |= 1 << i;
                        }
                    }
                }
            }
        }
        return changes;
    }

    @Override
    public void chunkRemoved(@NonNull ChunkPos pos) {
        chunks.remove(pos);
        queue(pos);
    }

    /**
     * The blocks' looks. Main thread only.
     *
     * @return The looks.
     */
    public BlockLooks looks() {
        return blockMeshes.looks();
    }

    /**
     * The material lying snow is drawn with. Any thread.
     *
     * @return The material, in the scene's material cache.
     */
    public Material snowMaterial() {
        return blockMeshes.fillMaterial(SnowSurfaces.SNOW_LOOK);
    }

    /**
     * Whether a block is a fluid, drawn by the water system rather than as a block.
     *
     * @param block The block's name.
     * @return True for fluids.
     */
    public boolean isFluid(@NonNull String block) {
        return fluids.computeIfAbsent(block, blockMeshes::isFluid);
    }

    /**
     * The model an item lying in the world is drawn with.
     *
     * @param item The item's full name.
     * @return The model; see {@link BlockMeshes#itemModel}.
     */
    public Model itemModel(@NonNull String item) {
        return blockMeshes.itemModel(item);
    }

    /**
     * An item's icon for slots. Render thread.
     *
     * @param item The item's full name.
     * @return The icon; see {@link ItemIcons#icon}.
     */
    public TextureHandle icon(@NonNull String item) {
        return icons.icon(item);
    }

    /**
     * How many chunks have a section.
     *
     * @return The count.
     */
    public int sectionCount() {
        return sections.size();
    }

    /**
     * How many chunks wait to be drawn again.
     *
     * @return The count.
     */
    public int queuedCount() {
        return queued.size();
    }

    /**
     * How many times a chunk has been drawn, since the renderer started.
     *
     * @return The count.
     */
    public long builtCount() {
        return built.get();
    }

    /**
     * How long drawing a chunk took lately, smoothed.
     *
     * @return The time, in milliseconds.
     */
    public double buildMillis() {
        return buildMillis;
    }

    /**
     * Redo a chunk's section on the worker, once however often it is asked for before then.
     *
     * @param pos The chunk.
     */
    private void queue(@NonNull ChunkPos pos) {
        // Closed: the world is being left, so there is nothing left to draw it in
        if (worker.isShutdown()) {
            return;
        }
        if (queued.add(pos)) {
            worker.execute(
                    () -> {
                        queued.remove(pos);
                        final long start = System.nanoTime();
                        try {
                            compose(pos);
                            built.incrementAndGet();
                            buildMillis +=
                                    ((System.nanoTime() - start) / 1e6 - buildMillis)
                                            * BUILD_SMOOTHING;
                        } catch (RuntimeException e) {
                            log.warn("Chunk {} couldn't be drawn", pos, e);
                        }
                    });
        }
    }

    /**
     * Make a chunk's section from its blocks and its neighbors, replacing any it had, or remove its
     * section if the chunk is gone or has nothing to draw. Worker only.
     *
     * @param pos The chunk.
     */
    private void compose(@NonNull ChunkPos pos) {
        final Chunk chunk = chunks.get(pos);
        final ChunkSections.Placed placed =
                chunk == null ? null : ChunkSections.place(chunks::get, drawn::get, pos, chunk);
        SectionHandle old;
        if (placed == null) {
            old = sections.remove(pos);
        } else {
            final int count = placed.blocks().length;
            final MeshHandle[] handles = new MeshHandle[count];
            for (int i = 0; i < count; ++i) {
                handles[i] = placed.blocks()[i].mesh();
            }
            final Sections.Request request =
                    graphics.sections()
                            .compose(new Vector3d(pos.blockX(), pos.blockY(), pos.blockZ()))
                            .placements(
                                    handles,
                                    placed.packed(),
                                    placed.rotations(),
                                    placed.faceMasks(),
                                    new short[count]);
            final SurfaceLayer snow =
                    SnowSurfaces.layer(
                            chunks::get,
                            shapes,
                            pos,
                            blockMeshes.fillMaterial(SnowSurfaces.SNOW_LOOK));
            if (snow != null) {
                request.surfaces(snow);
            }
            final SectionHandle existing = sections.get(pos);
            if (existing != null && graphics.sections().isValid(existing)) {
                // Baked again in place, drawn as it was until the new bake is in, so the level of
                // detail sees one section there whose bakes come in order
                graphics.sections().rebake(existing, request);
                old = null;
            } else {
                old = sections.put(pos, request.submit());
            }
        }
        // After the new one is in, so the chunk never shows a gap
        if (old != null && !graphics.isClosed()) {
            graphics.sections().remove(old);
        }
    }

    @Override
    public void close() {
        worker.shutdownNow();
        try {
            if (!worker.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("The world section thread didn't stop within {} s", CLOSE_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!graphics.isClosed()) {
            sections.values().forEach(graphics.sections()::remove);
            if (liveLod != null) {
                graphics.lods().remove(liveLod);
            }
        }
        sections.clear();
        chunks.clear();
        drawn.clear();
        icons.close();
        blockMeshes.close();
    }
}
