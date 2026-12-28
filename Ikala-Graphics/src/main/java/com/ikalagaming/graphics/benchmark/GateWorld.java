package com.ikalagaming.graphics.benchmark;

import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.LightHandle;
import com.ikalagaming.graphics.LodHandle;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.SectionHandle;
import com.ikalagaming.graphics.Sections;
import com.ikalagaming.graphics.SurfaceLayer;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.bake.SectionBaker;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.lod.LodStore;
import com.ikalagaming.graphics.scene.LightUnits;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.lights.LightRegistry;
import com.ikalagaming.util.IntArrayList;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;

/**
 * What a {@link GateBenchmark} run puts in the renderer for its world: the block meshes, the
 * sections composed from them, the torches, the textured test meshes, and the live level of detail
 * world drawn from the sections. Sections and torches are made on the builder and the stream's
 * worker as well as the render thread; once the world is released, whatever a worker makes after is
 * removed again at once.
 */
@Slf4j
final class GateWorld {

    /** The color of the torches scattered over the world: a warm white. */
    private static final Vector3f TORCH_COLOR = new Vector3f(1, 0.85f, 0.6f);

    /** How bright each torch is, which with the default range reaches 10 m. */
    private static final float TORCH_INTENSITY = LightUnits.physical(1);

    /** How high above the ground each torch is, in meters. */
    private static final double TORCH_HEIGHT = 1.5;

    /** How many torches each side of the middle the hut wall's rows hold. */
    private static final int WALL_ROW = 1;

    /**
     * Where the hut wall's inside row stands, east of the hut's middle block's corner, in meters.
     */
    private static final double WALL_INSIDE = 1.5;

    /** Where the hut wall's outside row stands, east of the hut's middle block's corner. */
    private static final double WALL_OUTSIDE = 3.5;

    /** How far the walking torch goes each way along the wall from its middle, in meters. */
    private static final double MOVING_REACH = 6;

    /** How far west of the hut's middle the running torch's line is, in meters. */
    private static final double RUN_OUT = 5;

    /** How bright the running torch is: a lantern, brighter than the torches, to light more. */
    private static final float RUN_INTENSITY = LightUnits.physical(4);

    /** How high the running torch is carried, in meters. */
    private static final double RUN_HEIGHT = 1.2;

    /** Where the running torch starts along z, south of the hut's middle, in meters. */
    private static final double RUN_BEFORE = 8;

    /** How far the running torch goes before it starts again, in meters. */
    private static final double RUN_LENGTH = 24;

    /** The time each frame steps the running torch by, in seconds, so runs repeat exactly. */
    public static final double RUN_STEP = 1.0 / 60;

    /** How many tree cells out from the origin to look for a hut for the hut torch. */
    static final int HUT_SEARCH_CELLS = 8;

    /** Whether the torches cast shadows, from the startup property. */
    private static final boolean LIGHT_SHADOWS =
            Boolean.getBoolean(GateBenchmark.PROPERTY + ".lightShadows");

    /**
     * Whether runs place textured test meshes on the terrain (see {@link TestMeshes}), from the
     * startup property.
     */
    private static final boolean TEXTURED_MESHES =
            Boolean.getBoolean(GateBenchmark.PROPERTY + ".textured");

    /** How far apart the textured test meshes stand, in blocks. */
    private static final int TEST_MESH_SPACING = 24;

    /**
     * The block meshes' data, made once and kept, so their materials are added to the cache only
     * once. Removing a material renumbers the ones after it, which would break indices already on
     * the GPU, so they stay. Render thread only.
     */
    @Nullable private static MeshData[] blockMeshes;

    /**
     * A section's placements as composed: the terrain's, then any textured test meshes.
     *
     * @param meshes Each placement's mesh.
     * @param packedPositions Each placement's cell.
     * @param faceMasks The faces each placement's neighbors hide.
     */
    private record Composed(
            MeshHandle @NonNull [] meshes,
            int @NonNull [] packedPositions,
            byte @NonNull [] faceMasks) {
        /**
         * How many placements there are.
         *
         * @return The count.
         */
        int count() {
            return meshes.length;
        }
    }

    /** The context everything is made under. */
    private final GraphicsContext graphics;

    /** The run's options. */
    private final GateOptions options;

    /**
     * The snow the {@code .surface} option lays on the world, or null for none.
     *
     * @return The surfaces.
     */
    @Getter private final @Nullable GateSurfaces surfaces;

    /** The world sections are composed from, for their surfaces, once composing starts. */
    private volatile SyntheticTerrain surfaceWorld;

    /** The view distance, in sections. */
    private final int radius;

    /** How many torches to scatter over the world. */
    private final int torches;

    /** The block meshes, by block id. */
    private final MeshHandle[] meshes = new MeshHandle[SyntheticTerrain.BLOCK_TYPES];

    /** The textured test mesh, or null if this run has none. */
    @Nullable private MeshHandle testMesh;

    /**
     * Each section's cells with a textured test mesh, packed as {@link SectionBaker#pack} packs
     * them; empty without test meshes. Set before any section is composed, then only read.
     */
    private volatile Map<LodStore.SectionPos, IntArrayList> testCells = Map.of();

    /** Guards {@link #sections}, {@link #sectionAt} and {@link #lights}, which workers add to. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The sections composed. */
    private final Set<SectionHandle> sections = new LinkedHashSet<>();

    /** Each composed section by position, to rebake after a dig. */
    private final Map<LodStore.SectionPos, SectionHandle> sectionAt = new HashMap<>();

    /** The torches. */
    private final List<LightHandle> lights = new ArrayList<>();

    /** The torch that walks along the hut wall, or null. Guarded by the lock. */
    private LightHandle movingTorch;

    /** Where the walking torch starts, the middle of its walk. Guarded by the lock. */
    private final Vector3d movingFrom = new Vector3d();

    /** How many seconds the walking torch takes there and back. Guarded by the lock. */
    private double movingPeriod;

    /** When the walking torch first moved, from {@link System#nanoTime()}, 0 before. */
    private long movingStart;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /** Where the walking torch is this frame, kept. Render thread. */
    private final Vector3d movingAt = new Vector3d();

    /** The torch carried at a run past the hut, or null. Guarded by the lock. */
    private LightHandle runTorch;

    /** Where the running torch starts. Guarded by the lock. */
    private final Vector3d runFrom = new Vector3d();

    /** How fast the torch runs, in meters a second. Guarded by the lock. */
    private double runSpeed;

    /** How many frames the torch has run. Render thread. */
    private long runFrames;

    /**
     * The frame the running torch is held at, from {@code .runTorchStill}, or -1 to run. Held, it
     * stands where it would be on that frame, for a settled picture to compare a moving one with.
     */
    private long runStill = -1;

    /** Where the running torch is this frame, kept. Render thread. */
    private final Vector3d runAt = new Vector3d();

    /** The live level of detail world, while there is one. Render thread. */
    @Nullable private LodHandle lodWorld;

    /**
     * Whether the world has been released. Set by the render thread, and read by workers that make
     * sections or lights, which release what they make once it is set.
     */
    private volatile boolean released;

    /**
     * Set up a run's world.
     *
     * @param graphics The context everything is made under.
     * @param options The run's options.
     * @param radius The view distance, in sections.
     * @param torches How many torches to scatter over the world.
     */
    GateWorld(
            @NonNull GraphicsContext graphics,
            @NonNull GateOptions options,
            int radius,
            int torches) {
        this.graphics = graphics;
        this.options = options;
        this.radius = radius;
        this.torches = torches;
        surfaces = GateSurfaces.fromOptions(options);
    }

    /**
     * Register the block meshes, and the textured test mesh if runs place them, and make the live
     * level of detail world if the run draws with one. Render thread.
     *
     * @param scene The scene, whose material cache takes the materials.
     * @param lod Whether the world's opaque blocks are drawn by live level of detail.
     * @return The block sources, by block id, for laying out the world.
     */
    BakeSource[] register(@NonNull Scene scene, boolean lod) {
        if (blockMeshes == null) {
            final BlockMeshes.Textured blocks = BlockMeshes.textured(graphics.textures());
            blockMeshes = blocks.meshes();
            blocks.materials().forEach(scene.getMaterialCache()::addMaterial);
        }
        // Its layers name the snow's material, which needs an index of its own
        if (surfaces != null) {
            scene.getMaterialCache().addMaterial(surfaces.material());
        }
        final BakeSource[] sources = new BakeSource[blockMeshes.length];
        for (int block = 1; block < blockMeshes.length; ++block) {
            meshes[block] =
                    graphics.meshes()
                            .registerBakeable(
                                    blockMeshes[block], BlockMeshes.BOX_MIN, BlockMeshes.BOX_MAX);
            sources[block] = graphics.meshes().faceInfo(meshes[block]);
        }
        if (TEXTURED_MESHES && testMesh == null) {
            testMesh = registerTestMesh(scene);
        }
        scene.getMaterialCache().setDirty(true);
        if (lod) {
            lodWorld = graphics.lods().fromSections();
            final String pixels = options.get("lodPx");
            if (pixels != null) {
                graphics.lods().setThreshold(lodWorld, Double.parseDouble(pixels));
            }
        }
        return sources;
    }

    /**
     * Compose every section laid out with something in it, then those with only a textured test
     * mesh. On the builder.
     *
     * @param terrain The world.
     * @param layout The sections laid out.
     * @param building Whether the run is still building, asked before each section.
     * @return False if the run stopped building before every section was composed.
     */
    boolean composeAll(
            @NonNull SyntheticTerrain terrain,
            GateScene.@NonNull Layout layout,
            @NonNull BooleanSupplier building) {
        if (testMesh != null) {
            testCells = testCells(terrain);
        }
        surfaceWorld = terrain;
        final Set<LodStore.SectionPos> composed = new HashSet<>();
        for (GateScene.Section section : layout.sections()) {
            if (!building.getAsBoolean()) {
                return false;
            }
            final LodStore.SectionPos position =
                    new LodStore.SectionPos(section.x(), section.y(), section.z());
            compose(position, section.placements());
            composed.add(position);
        }
        // Test meshes standing in sections with nothing else
        for (LodStore.SectionPos position : testCells.keySet()) {
            if (!composed.contains(position)) {
                compose(
                        position,
                        new SyntheticTerrain.Placements(0, new byte[0], new int[0], new byte[0]));
            }
        }
        return true;
    }

    /**
     * Compose a section for the first time, with any textured test meshes in it, unless it has
     * nothing at all. On any thread.
     *
     * @param position The section.
     * @param placements The terrain's placements in it.
     * @return Its handle, or null if it has nothing or the world was released.
     */
    @Nullable SectionHandle compose(
            LodStore.@NonNull SectionPos position,
            SyntheticTerrain.@NonNull Placements placements) {
        final Composed placed = withTestMeshes(position, placements);
        if (placed.count() == 0) {
            return null;
        }
        final SectionHandle handle = request(position, placed).submit();
        final boolean late;
        lock.lock();
        try {
            // Released meanwhile: the release took what was kept, so this one goes here
            late = released;
            if (!late) {
                sections.add(handle);
                sectionAt.put(position, handle);
            }
        } finally {
            lock.unlock();
        }
        if (late) {
            graphics.sections().remove(handle);
            return null;
        }
        return handle;
    }

    /**
     * Bake again every section with snow, as after it built up. Render thread.
     *
     * @return How many sections.
     */
    int rebakeSurfaces() {
        final SyntheticTerrain world = surfaceWorld;
        if (surfaces == null || world == null) {
            return 0;
        }
        final List<LodStore.SectionPos> positions;
        lock.lock();
        try {
            positions = new ArrayList<>(sectionAt.keySet());
        } finally {
            lock.unlock();
        }
        int count = 0;
        for (LodStore.SectionPos position : positions) {
            if (surfaces.layer(world, position) != null && rebake(world, position) != null) {
                ++count;
            }
        }
        return count;
    }

    /**
     * Bake a section again from the edited world, or compose it if it had nothing before. Render
     * thread.
     *
     * @param world The world.
     * @param position The section.
     * @return Its handle, or null if it has nothing and never had.
     */
    @Nullable SectionHandle rebake(@NonNull SyntheticTerrain world, LodStore.@NonNull SectionPos position) {
        final Composed placed =
                withTestMeshes(
                        position, world.placements(position.x(), position.y(), position.z()));
        final int count = placed.count();
        final var request = request(position, placed);
        lock.lock();
        try {
            if (released) {
                // Nothing made now would be released
                return null;
            }
            final SectionHandle handle = sectionAt.get(position);
            if (handle != null) {
                graphics.sections().rebake(handle, request);
                return handle;
            }
            if (count == 0) {
                return null;
            }
            final SectionHandle added = request.submit();
            sections.add(added);
            sectionAt.put(position, added);
            return added;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether a section is composed.
     *
     * @param position The section.
     * @return True if it is.
     */
    boolean isComposed(LodStore.@NonNull SectionPos position) {
        lock.lock();
        try {
            return sectionAt.containsKey(position);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove the section composed at a position, if there is one. On the stream's worker.
     *
     * @param position The section.
     * @return True if there was one.
     */
    boolean remove(LodStore.@NonNull SectionPos position) {
        final SectionHandle handle;
        lock.lock();
        try {
            handle = sectionAt.remove(position);
            if (handle != null) {
                sections.remove(handle);
            }
        } finally {
            lock.unlock();
        }
        if (handle != null) {
            graphics.sections().remove(handle);
        }
        return handle != null;
    }

    /**
     * How many sections are composed.
     *
     * @return The count.
     */
    int sectionCount() {
        lock.lock();
        try {
            return sections.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * A section's request to compose or bake again.
     *
     * @param position The section.
     * @param placed Its placements.
     * @return The request.
     */
    private Sections.Request request(
            LodStore.@NonNull SectionPos position, @NonNull Composed placed) {
        final int size = SyntheticTerrain.SECTION;
        final int count = placed.count();
        final Sections.Request request =
                graphics.sections()
                        .compose(
                                new Vector3d(
                                        position.x() * size,
                                        position.y() * size,
                                        position.z() * size))
                        .placements(
                                placed.meshes(),
                                placed.packedPositions(),
                                new byte[count],
                                placed.faceMasks(),
                                new short[count]);
        final SyntheticTerrain world = surfaceWorld;
        if (surfaces != null && world != null) {
            final SurfaceLayer layer = surfaces.layer(world, position);
            if (layer != null) {
                request.surfaces(layer);
            }
        }
        return request;
    }

    /**
     * A section's placements: the terrain's, then the textured test meshes standing in it.
     *
     * @param position The section.
     * @param placements The terrain's placements in it.
     * @return Everything placed in it.
     */
    private Composed withTestMeshes(
            LodStore.@NonNull SectionPos position,
            SyntheticTerrain.@NonNull Placements placements) {
        final IntArrayList extra = testCells.get(position);
        final int terrain = placements.count();
        final int count = terrain + (extra == null ? 0 : extra.size());
        final MeshHandle[] placed = new MeshHandle[count];
        final int[] packed = Arrays.copyOf(placements.packedPositions(), count);
        final byte[] faceMasks = Arrays.copyOf(placements.faceMasks(), count);
        for (int i = 0; i < terrain; ++i) {
            placed[i] = meshes[placements.blocks()[i]];
        }
        for (int i = terrain; i < count; ++i) {
            placed[i] = testMesh;
            packed[i] = extra.getInt(i - terrain);
        }
        return new Composed(placed, packed, faceMasks);
    }

    /**
     * Load the textured test mesh's texture and material, and register the mesh for baking.
     *
     * @param scene The scene, whose material cache takes the material.
     * @return The mesh.
     */
    private MeshHandle registerTestMesh(@NonNull Scene scene) {
        final byte[] pixels = TestMeshes.checkerPixels();
        final ByteBuffer buffer = MemoryUtil.memAlloc(pixels.length);
        final TextureHandle texture;
        try {
            buffer.put(pixels).flip();
            texture =
                    graphics.textures()
                            .load(
                                    buffer,
                                    Format.R8G8B8A8_SRGB,
                                    TestMeshes.TEXTURE_SIZE,
                                    TestMeshes.TEXTURE_SIZE);
        } finally {
            MemoryUtil.memFree(buffer);
        }
        final Material material = TestMeshes.material();
        material.setTexture(texture);
        scene.getMaterialCache().addMaterial(material);
        return graphics.meshes()
                .registerBakeable(
                        TestMeshes.torus(material), BlockMeshes.BOX_MIN, BlockMeshes.BOX_MAX);
    }

    /**
     * Where the textured test meshes stand: on top of whatever is highest in their columns, tree
     * tops included, so they show above the canopy, on a grid {@link #TEST_MESH_SPACING} blocks
     * apart, within the run's radius.
     *
     * @param terrain The terrain.
     * @return Each section's cells with a test mesh.
     */
    private Map<LodStore.SectionPos, IntArrayList> testCells(@NonNull SyntheticTerrain terrain) {
        final Map<LodStore.SectionPos, IntArrayList> cells = new HashMap<>();
        final int size = SyntheticTerrain.SECTION;
        final int reach = radius * size;
        int count = 0;
        for (int x = -reach; x <= reach; x += TEST_MESH_SPACING) {
            for (int z = -reach; z <= reach; z += TEST_MESH_SPACING) {
                final int top = terrain.top(x, z);
                if ((long) x * x + (long) z * z > (long) reach * reach || top < terrain.minY()) {
                    continue;
                }
                final int y = top + 1;
                final LodStore.SectionPos position =
                        new LodStore.SectionPos(
                                Math.floorDiv(x, size),
                                Math.floorDiv(y, size),
                                Math.floorDiv(z, size));
                cells.computeIfAbsent(position, key -> new IntArrayList())
                        .add(
                                SectionBaker.pack(
                                        Math.floorMod(x, size),
                                        Math.floorMod(y, size),
                                        Math.floorMod(z, size)));
                ++count;
            }
        }
        log.info("Gate benchmark placed {} textured test meshes", count);
        return cells;
    }

    /**
     * Scatter torches over the ground within the view distance, the same ones every run, after the
     * hut torch if the {@code .hutTorch} option asks for one. On the builder.
     *
     * @param terrain The world.
     * @param building Whether the run is still building, asked before each torch.
     */
    void placeLights(@NonNull SyntheticTerrain terrain, @NonNull BooleanSupplier building) {
        final String hutTorch = options.get("hutTorch");
        if (hutTorch != null && !"false".equalsIgnoreCase(hutTorch)) {
            placeHutTorch(terrain, hutTorch);
        }
        final int[] leakHut = GateLeakTest.hut(options, terrain);
        if (leakHut != null) {
            final Vector3d wall = GateLeakTest.wallTorch(leakHut);
            final Vector3d roof = GateLeakTest.roofTorch(leakHut);
            keepLight(graphics.lights().point(wall, TORCH_COLOR, TORCH_INTENSITY));
            keepLight(graphics.lights().point(roof, TORCH_COLOR, TORCH_INTENSITY));
            log.info(
                    "Gate benchmark leak test torches at ({}, {}, {}) and ({}, {}, {})",
                    wall.x,
                    wall.y,
                    wall.z,
                    roof.x,
                    roof.y,
                    roof.z);
        }
        if (GateThinWalls.isOn(options)) {
            for (Vector3d torch : GateThinWalls.torches()) {
                keepLight(graphics.lights().point(torch, TORCH_COLOR, TORCH_INTENSITY));
            }
        }
        final String hutWall = options.get("hutWall");
        if (hutWall != null && !"false".equalsIgnoreCase(hutWall)) {
            placeHutWall(terrain, hutWall);
        }
        final String run = options.get("runTorch");
        if (run != null) {
            placeRunTorch(terrain, Double.parseDouble(run.trim()));
        }
        // Their own random numbers, so the torches stand where they always have
        final boolean randomColors = "random".equalsIgnoreCase(options.get("lightColors"));
        final SplittableRandom colors = new SplittableRandom(GateBenchmark.SEED + 1);
        final String grid = options.get("torchGrid");
        if (grid != null) {
            placeTorchGrid(terrain, building, Integer.parseInt(grid.trim()), randomColors, colors);
        }
        final SplittableRandom random = new SplittableRandom(GateBenchmark.SEED);
        final double reach = (double) radius * SyntheticTerrain.SECTION;
        for (int i = 0; i < torches && building.getAsBoolean(); ++i) {
            // Evenly over the disc, so the far edge isn't sparser than the middle
            final double distance = reach * Math.sqrt(random.nextDouble());
            final double angle = 2 * Math.PI * random.nextDouble();
            final int x = (int) Math.floor(distance * Math.cos(angle));
            final int z = (int) Math.floor(distance * Math.sin(angle));
            int y = terrain.maxY();
            while (y > terrain.minY() && terrain.block(x, y, z) == SyntheticTerrain.AIR) {
                --y;
            }
            final LightHandle light =
                    graphics.lights()
                            .point(
                                    new Vector3d(x + 0.5, y + 1 + TORCH_HEIGHT, z + 0.5),
                                    randomColors ? randomColor(colors) : TORCH_COLOR,
                                    TORCH_INTENSITY);
            if (LIGHT_SHADOWS) {
                graphics.lights().setCastsShadows(light, true);
            }
            if (i == 0) {
                log.info(
                        "Gate benchmark first torch at ({}, {}, {})",
                        x + 0.5,
                        y + 1 + TORCH_HEIGHT,
                        z + 0.5);
            }
            keepLight(light);
        }
    }

    /**
     * The clear hut nearest the column an option names, warning if there is none.
     *
     * @param terrain The world.
     * @param where {@code true} for the origin, or the column as {@code x,z}.
     * @param what What the hut is for, for the warnings.
     * @return The hut, or null if there is none or the option isn't valid.
     */
    private static @Nullable int[] hutAt(
            @NonNull SyntheticTerrain terrain, @NonNull String where, @NonNull String what) {
        int x = 0;
        int z = 0;
        if (!Boolean.parseBoolean(where)) {
            final String[] parts = where.split(",");
            if (parts.length != 2) {
                log.warn("The benchmark {} must be true or x,z, not {}", what, where);
                return null;
            }
            x = Integer.parseInt(parts[0].trim());
            z = Integer.parseInt(parts[1].trim());
        }
        final int[] hut = terrain.hutNear(x, z, HUT_SEARCH_CELLS);
        if (hut == null) {
            log.warn("Gate benchmark found no hut for the {}", what);
        }
        return hut;
    }

    /**
     * Put a torch in the middle of the clear hut nearest a column, to see whether light gets
     * through its walls. On the builder.
     *
     * @param terrain The world.
     * @param where {@code true} for the origin, or the column as {@code x,z}.
     */
    private void placeHutTorch(@NonNull SyntheticTerrain terrain, @NonNull String where) {
        final int[] hut = hutAt(terrain, where, "hut torch");
        if (hut == null) {
            return;
        }
        final Vector3d at = new Vector3d(hut[0] + 0.5, hut[1] + TORCH_HEIGHT, hut[2] + 0.5);
        final LightHandle light = graphics.lights().point(at, TORCH_COLOR, TORCH_INTENSITY);
        log.info("Gate benchmark hut torch at ({}, {}, {})", at.x, at.y, at.z);
        keepLight(light);
    }

    /**
     * A torch over every so many columns of the world, from the {@code .torchGrid=spacing} option,
     * 1 for every column, out to the run's radius, up to the most lights a scene can hold. On the
     * builder.
     *
     * @param terrain The world.
     * @param building Whether the run is still building, asked before each torch.
     * @param spacing How many blocks apart the torches stand.
     * @param randomColors Whether each takes a random color, rather than the torch color.
     * @param colors The random numbers for the colors.
     */
    private void placeTorchGrid(
            @NonNull SyntheticTerrain terrain,
            @NonNull BooleanSupplier building,
            int spacing,
            boolean randomColors,
            @NonNull SplittableRandom colors) {
        final int step = Math.max(1, spacing);
        final int reach = radius * SyntheticTerrain.SECTION;
        int placed = 0;
        for (int x = -reach; x < reach && building.getAsBoolean(); x += step) {
            for (int z = -reach; z < reach; z += step) {
                if ((long) x * x + (long) z * z > (long) reach * reach
                        || placed >= LightRegistry.MAX_LIGHTS - GRID_LIGHTS_SPARE) {
                    continue;
                }
                final int y = terrain.top(x, z);
                keepLight(
                        graphics.lights()
                                .point(
                                        new Vector3d(x + 0.5, y + 1 + TORCH_HEIGHT, z + 0.5),
                                        randomColors ? randomColor(colors) : TORCH_COLOR,
                                        TORCH_INTENSITY));
                ++placed;
            }
        }
        log.info("Gate benchmark placed {} torches {} blocks apart", placed, step);
    }

    /**
     * A bright color of a random hue.
     *
     * @param random The random numbers.
     * @return The color.
     */
    private static Vector3f randomColor(@NonNull SplittableRandom random) {
        final double hue = random.nextDouble() * HUE_SECTORS;
        final int sector = (int) hue;
        final float rising = (float) (hue - sector);
        final float low = 1 - RANDOM_SATURATION;
        final float up = low + (1 - low) * rising;
        final float down = 1 - (1 - low) * rising;
        return switch (sector) {
            case 0 -> new Vector3f(1, up, low);
            case 1 -> new Vector3f(down, 1, low);
            case 2 -> new Vector3f(low, 1, up);
            case 3 -> new Vector3f(low, down, 1);
            case 4 -> new Vector3f(up, low, 1);
            default -> new Vector3f(1, low, down);
        };
    }

    /** The sectors of the color wheel a random hue falls in. */
    private static final int HUE_SECTORS = 6;

    /** How saturated random colors are, from 0 to 1. */
    private static final float RANDOM_SATURATION = 0.8f;

    /** How many lights the torch grid leaves room for, for the run's other lights. */
    private static final int GRID_LIGHTS_SPARE = 1024;

    /**
     * A test of light through walls, from the {@code .hutWall} option: at the hut nearest the
     * column, a row of torches inside along its east wall and another just outside it, and, with
     * {@code .movingTorch=seconds}, a torch outside the west wall that walks along it and back over
     * that many seconds. On the builder.
     *
     * @param terrain The world.
     * @param where {@code true} for the origin, or the column as {@code x,z}.
     */
    private void placeHutWall(@NonNull SyntheticTerrain terrain, @NonNull String where) {
        final int[] hut = hutAt(terrain, where, "hut wall");
        if (hut == null) {
            return;
        }
        final double y = hut[1] + TORCH_HEIGHT;
        for (int i = -WALL_ROW; i <= WALL_ROW; ++i) {
            final double along = hut[2] + 0.5 + i;
            keepLight(
                    graphics.lights()
                            .point(
                                    new Vector3d(hut[0] + WALL_INSIDE, y, along),
                                    TORCH_COLOR,
                                    TORCH_INTENSITY));
            keepLight(
                    graphics.lights()
                            .point(
                                    new Vector3d(hut[0] + WALL_OUTSIDE, y, along),
                                    TORCH_COLOR,
                                    TORCH_INTENSITY));
        }
        log.info("Gate benchmark hut wall at ({}, {}, {})", hut[0] + 0.5, hut[1], hut[2] + 0.5);
        final String moving = options.get("movingTorch");
        if (moving == null) {
            return;
        }
        final Vector3d start = new Vector3d(hut[0] + 1 - WALL_OUTSIDE, y, hut[2] + 0.5);
        final LightHandle light = graphics.lights().point(start, TORCH_COLOR, TORCH_INTENSITY);
        keepLight(light);
        lock.lock();
        try {
            movingTorch = light;
            movingFrom.set(start);
            movingPeriod = Double.parseDouble(moving.trim());
        } finally {
            lock.unlock();
        }
    }

    /**
     * A torch without a shadow map carried at a run past the hut nearest the origin, from the
     * {@code .runTorch=speed} option: along z, west of the hut, from south of it to well past it,
     * then back to the start. Its occupancy rays sweep the hut's shadow over the ground and walls,
     * for the visibility filter's moving shadows. It moves a fixed step a frame while measuring, so
     * two runs show it in the same places on the same frames; {@code .runTorchStill=frame} holds it
     * where it is on that frame instead. On the builder.
     *
     * @param terrain The world.
     * @param speed How fast it runs, in meters a second.
     */
    private void placeRunTorch(@NonNull SyntheticTerrain terrain, double speed) {
        final int[] hut = terrain.hutNear(0, 0, HUT_SEARCH_CELLS);
        if (hut == null) {
            log.warn("Gate benchmark found no hut for the running torch");
            return;
        }
        final Vector3d start =
                new Vector3d(
                        hut[0] + 0.5 - RUN_OUT, hut[1] + RUN_HEIGHT, hut[2] + 0.5 - RUN_BEFORE);
        final LightHandle light = graphics.lights().point(start, TORCH_COLOR, RUN_INTENSITY);
        keepLight(light);
        final String still = options.get("runTorchStill");
        lock.lock();
        try {
            runTorch = light;
            runFrom.set(start);
            runSpeed = speed;
            runStill = still == null ? -1 : Long.parseLong(still.trim());
        } finally {
            lock.unlock();
        }
        log.info(
                "Gate benchmark running torch from ({}, {}, {}) at {} m/s",
                start.x,
                start.y,
                start.z,
                speed);
    }

    /**
     * Move the running torch, if there is one, a frame's step along its line. Render thread.
     *
     * @param running Whether it runs this frame; it waits at its start until measuring.
     */
    void stepRunTorch(boolean running) {
        final LightHandle light;
        final double speed;
        final long still;
        lock.lock();
        try {
            light = runTorch;
            speed = runSpeed;
            still = runStill;
            runAt.set(runFrom);
        } finally {
            lock.unlock();
        }
        if (light == null) {
            return;
        }
        if (still >= 0) {
            runFrames = still;
        } else if (running) {
            ++runFrames;
        }
        runAt.z += speed * RUN_STEP * runFrames % RUN_LENGTH;
        graphics.lights().move(light, runAt);
    }

    /** Move the walking torch, if there is one, to where it is now. Render thread. */
    void stepTorch() {
        final LightHandle light;
        final double period;
        lock.lock();
        try {
            light = movingTorch;
            period = movingPeriod;
            if (light != null) {
                movingAt.set(movingFrom);
            }
        } finally {
            lock.unlock();
        }
        if (light == null || period <= 0) {
            return;
        }
        // Back and forth along the wall, past both its ends
        final long now = System.nanoTime();
        if (movingStart == 0) {
            movingStart = now;
        }
        final double phase = (now - movingStart) / NANOS_PER_SECOND / period % 1.0;
        final double offset = (phase < 0.5 ? phase * 4 - 1 : 3 - phase * 4) * MOVING_REACH;
        movingAt.z += offset;
        graphics.lights().move(light, movingAt);
    }

    /**
     * Keep a torch to remove with the world, or remove it now if the world was released while it
     * was being placed. On a worker.
     *
     * @param light The torch.
     */
    private void keepLight(@NonNull LightHandle light) {
        final boolean late;
        lock.lock();
        try {
            late = released;
            if (!late) {
                lights.add(light);
            }
        } finally {
            lock.unlock();
        }
        if (late) {
            graphics.lights().remove(light);
        }
    }

    /**
     * How many torches the run placed.
     *
     * @return The count.
     */
    int torchCount() {
        lock.lock();
        try {
            return lights.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * The live level of detail world.
     *
     * @return The world, or null if the run draws without one or it was released.
     */
    @Nullable LodHandle lodWorld() {
        return lodWorld;
    }

    /**
     * Whether the world has been released.
     *
     * @return True once {@link #markReleased} was called.
     */
    boolean isReleased() {
        return released;
    }

    /**
     * Mark the world released, so workers remove whatever they make from now on themselves. The
     * first thing a release does, before stopping anything that makes sections.
     */
    void markReleased() {
        released = true;
    }

    /** Remove every section, torch and mesh made, and the level of detail world. Render thread. */
    void release() {
        lock.lock();
        try {
            for (SectionHandle section : sections) {
                graphics.sections().remove(section);
            }
            sections.clear();
            sectionAt.clear();
            for (LightHandle light : lights) {
                graphics.lights().remove(light);
            }
            lights.clear();
        } finally {
            lock.unlock();
        }
        for (MeshHandle mesh : meshes) {
            graphics.meshes().release(mesh);
        }
        if (lodWorld != null) {
            graphics.lods().remove(lodWorld);
            lodWorld = null;
        }
    }
}
