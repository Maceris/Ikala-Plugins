package com.ikalagaming.graphics.benchmark;

import static org.lwjgl.util.vma.Vma.vmaBuildStatsString;
import static org.lwjgl.util.vma.Vma.vmaCalculateStatistics;
import static org.lwjgl.util.vma.Vma.vmaFreeStatsString;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.GraphicsPlugin;
import com.ikalagaming.graphics.GraphicsSettings;
import com.ikalagaming.graphics.LodHandle;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.ThreadStops;
import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.graph.SunShadowCache;
import com.ikalagaming.graphics.scene.Clouds;
import com.ikalagaming.graphics.scene.LightUnits;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.lights.AmbientLight;
import com.ikalagaming.graphics.scene.lights.DirectionalLight;
import com.ikalagaming.graphics.vulkan.FrameTimings;
import com.ikalagaming.graphics.vulkan.VulkanInstance;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaTotalStatistics;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;
import javax.annotation.Nullable;

/**
 * The phase 2 gate: whether view distance 12 runs without LOD. It builds a {@link SyntheticTerrain}
 * world out to a radius, bakes every section with something in it, waits for it all to be on the
 * GPU, then turns the camera once around while recording how long each frame takes on the GPU and
 * CPU. The gate passes if the GPU's 95th percentile frame is within {@link
 * GateReport#GPU_BUDGET_MS}.
 *
 * <p>Run it from the Graphics Debug window, or at startup with {@code -Dikala.benchmark=TERRAIN}
 * (and {@code -Dikala.benchmark.radius=12}, and {@code -Dikala.benchmark.lights=1000} to scatter
 * torches over it), which closes the app when done unless {@code -Dikala.benchmark.keep=true} keeps
 * the world to look around in. Results are logged and shown in Graphics Debug. Everything it made
 * is released when it finishes or is stopped, unless it was asked to keep the world, which then
 * stays to look around in until {@link #removeWorld()}.
 *
 * <p>Driven from the render thread once per frame through {@link #update(Scene)}; starting and
 * stopping are safe from the render thread.
 */
@Slf4j
public final class GateBenchmark {

    /** The world's seed, fixed so every run measures the same world. */
    public static final long SEED = 20261010L;

    /** The name of the thread laying out the world. */
    private static final String BUILDER_NAME = "Gate benchmark builder";

    /**
     * How long the camera takes to turn once around, in seconds, unless the {@code .seconds}
     * property says, for a longer walk through the world while measuring.
     */
    public static final double TURN_SECONDS = 10;

    /** How many frames to let settle once everything is resident, before measuring. */
    public static final int SETTLE_FRAMES = 60;

    /**
     * How many frames past {@link #SETTLE_FRAMES} to wait at most for Ultra's rays to see the level
     * of detail drawn, as building their structures costs time on the GPU.
     */
    private static final int RAY_SETTLE_FRAMES = 6000;

    /** The sun's color. */
    private static final Vector3f SUN_COLOR = new Vector3f(1, 1, 1);

    /** The way the sun's light travels: down at about 60 degrees, from one side. */
    private static final Vector3f SUN_DIRECTION = new Vector3f(0.3f, -0.85f, 0.4f).normalize();

    /** How far below level the camera looks while turning, in radians. */
    public static final float PITCH = 0.35f;

    /** The property that starts a run at startup. */
    public static final String PROPERTY = "ikala.benchmark";

    /**
     * After {@link #PROPERTY}, the startup property naming a ready-made run to start, by its id in
     * {@link GatePresets}, when no recipe is named.
     */
    public static final String PRESET_SUFFIX = ".preset";

    /** Where a run is. */
    public enum Phase {
        /** Laying out the world and composing its sections, on a worker. */
        BUILDING,
        /** Waiting for every section to be baked and uploaded. */
        BAKING,
        /** Letting the first frames with everything settle. */
        SETTLING,
        /** Turning the camera and recording. */
        MEASURING,
        /** Checking the level of detail's cut for cracks, for the gate. */
        CHECKING,
        /** Digging near the camera and timing the edits, for the gate. */
        EDITING,
        /** Finished, with results. */
        DONE,
        /** Stopped or failed. */
        STOPPED
    }

    /** Frames everything must stay loaded in a row before the world counts as ready. */
    private static final int READY_FRAMES = 10;

    /** The run in progress, or the last one. Render thread only. */
    @Nullable private static GateBenchmark current;

    /** Whether the startup property has been looked at. */
    private static boolean checkedProperty;

    /** Whether the run was started by the startup property, so the app closes when it ends. */
    private static boolean unattended;

    /** The world. */
    private final SyntheticTerrain.Recipe recipe;

    /** The view distance, in sections. */
    private final int radius;

    /** How many torches to scatter over the world. */
    private final int lightCount;

    /** The scene's view distance before the run set its own. */
    private double previousViewDistance = Double.NaN;

    /** The quality before the run set its own, or null if it kept it. */
    private GraphicsSettings.Quality previousQuality;

    /** The context everything is made under. */
    private final GraphicsContext graphics;

    /** The measured frames' timings. */
    private final GateFrameRecorder recorder =
            new GateFrameRecorder(() -> this.phase == Phase.MEASURING);

    /** The scene options set for the run, which come before the startup properties. */
    private final GateOptions options = new GateOptions();

    /** Places to look from, its preset's and those the run finds. */
    private final GateViews views = new GateViews();

    /** The run's fog, smoke, particle effects and weather. */
    private final GateEffects effects;

    /** The run's sea, fountain, lakes and test water. */
    private final GateWater water;

    /** The prints the stampTest option presses into the world's surfaces. */
    private final GateStamps stamps;

    /** The boxes the movers option moves about, to look for ghosting. */
    private final GateMovers movers;

    /** The tori the shadingTest option places, to look at materials on curved surfaces. */
    private final GateShading shading;

    /** The snow building up a step, from the snowRise option. */
    private final GateSnowRise snowRise;

    /** The run's sections, torches and meshes, and its live level of detail world. */
    private final GateWorld gateWorld;

    /** Keeps the world composed around the camera, with the {@code .stream} option. */
    private final GateStream stream;

    /** The run's digs, from the debug window, the startup property and the gate. */
    private final GateDigs digs;

    /** The run's level of detail bookkeeping and the level of detail gate. */
    private final LodGate lodGate;

    /** Guards moving the run on from building, which the builder and a stop race to do. */
    private final ReentrantLock phaseLock = new ReentrantLock();

    /** Where the run is. */
    private volatile Phase phase = Phase.BUILDING;

    /** Whether the world's opaque blocks are drawn by live level of detail. */
    private final boolean lod;

    /** Whether the run also checks the level of detail gate: cracks, edits and the cache. */
    private final boolean gate;

    /** When everything was first seen loaded in the current run of frames, or 0. */
    private long readySince;

    /** Frames in a row everything has been loaded. */
    private int readyFrames;

    /** The world being drawn, once laid out, for digging. */
    @Nullable private volatile SyntheticTerrain terrain;

    /** Digs a second when they are made on their own from the startup property, by default. */
    private static final double PROPERTY_DIG_RATE = 2;

    /** Texels in a million. */
    private static final double TEXELS_PER_MEGA = 1e6;

    /** The load, once laid out. */
    private volatile GateScene.LoadStats load;

    /** Where the camera turns. */
    private volatile Vector3d cameraPosition;

    /**
     * How far down the camera looks while a test scene holds it still, see {@link GateLeakTest} and
     * {@link GateThinWalls}, or NaN while it turns.
     */
    private volatile float fixedPitch = Float.NaN;

    /** Which way the camera looks while a test scene holds it still, in radians of yaw. */
    private volatile double fixedHeading;

    /** The thin walls scene, if the run has one, to open and close its doors. */
    private volatile GateThinWalls thinWalls;

    /** How bright the benchmark's sun is. */
    private static final float SUN_INTENSITY = LightUnits.physical(3);

    /** How bright the benchmark's ambient light is. */
    private static final float AMBIENT_INTENSITY = LightUnits.physical(0.25f);

    /** How bright the ambient light is at night, from the startup property. */
    private static final float NIGHT_AMBIENT_INTENSITY = LightUnits.physical(0.01f);

    /** How fast the camera walks along x while it turns, in meters a second, 0 to stand still. */
    private double walkSpeed;

    /**
     * Where the walk goes instead of along x, from the {@code .walkPath} option: x and z offsets
     * from the start, in meters, each pair a waypoint, standing at the last; or null. Turning back
     * crosses sections that streamed out and in again, and standing lets them settle.
     */
    private double[] walkPath;

    /** How far above the ground a walking camera keeps, in blocks. */
    private static final double WALK_CLEARANCE = 6;

    /** What the sun shadow cache had done when measuring started. */
    @Nullable private SunShadowCache.Stats shadowCacheAtStart;

    /** How long laying out and composing took. */
    private volatile long buildMilliseconds;

    /** When composing finished, from {@link System#nanoTime()}. */
    private long composedAt;

    /** How long baking took. */
    private long bakeMilliseconds;

    /** Frames left to settle. */
    private int settleLeft = SETTLE_FRAMES;

    /** When measuring started, from {@link System#nanoTime()}. */
    private long measureStart;

    /** What went wrong, if building failed. */
    @Nullable private volatile String failure;

    /** The results, once done. */
    @Nullable private volatile GateReport.Results results;

    /** Whether to leave the world in place when the run finishes. */
    private final boolean keepWorld;

    /** The thread laying out and composing the world, or null once it was waited for. */
    @Nullable private Thread builder;

    /** The scene's lights before the run set its own, put back when the world is released. */
    @Nullable private DirectionalLight previousSun;

    /** The scene's ambient light before the run set its own. */
    @Nullable private AmbientLight previousAmbient;

    /** The physical sky before the run, or null for the skybox. */
    @Nullable private PhysicalSky previousPhysicalSky;

    /** The scene's clouds before the run, put back after it. */
    @Nullable private Clouds previousClouds;

    /** Whether the exposure adapted before the run. */
    private boolean previousAutoExposure;

    /** The scene's exposure value before the run, put back after it. */
    private float previousExposureValue;

    /** Whether the fog was drawn before the run. */
    private boolean previousFog;

    /** Values in each waypoint of the {@code .walkPath} option: x and z. */
    private static final int WALK_POINT_VALUES = 2;

    /**
     * Set up a run.
     *
     * @param recipe The world.
     * @param radius The view distance, in sections.
     * @param lightCount How many torches to scatter over the world.
     * @param keepWorld Whether to leave the world in place when the run finishes.
     * @param lod Whether the world's opaque blocks are drawn by live level of detail.
     * @param gate Whether to check the level of detail gate too, which draws with it.
     */
    private GateBenchmark(
            SyntheticTerrain.@NonNull Recipe recipe,
            int radius,
            int lightCount,
            boolean keepWorld,
            boolean lod,
            boolean gate) {
        this.recipe = recipe;
        this.radius = radius;
        this.lightCount = lightCount;
        this.keepWorld = keepWorld;
        this.lod = lod || gate;
        this.gate = gate;
        this.graphics = GraphicsManager.forPlugin(GraphicsPlugin.PLUGIN_NAME);
        this.effects = new GateEffects(graphics, options, () -> terrain);
        this.water = new GateWater(graphics, options, radius);
        this.gateWorld = new GateWorld(graphics, options, radius, lightCount);
        this.stamps = new GateStamps(graphics, options, gateWorld::getSurfaces);
        this.movers = new GateMovers(graphics);
        this.shading = new GateShading(graphics);
        this.snowRise = new GateSnowRise(graphics, options, gateWorld);
        this.digs = new GateDigs(gateWorld, () -> terrain);
        this.stream = new GateStream(graphics, gateWorld, water, radius);
        this.lodGate = new LodGate(graphics, gateWorld, digs, () -> terrain, radius);
    }

    /**
     * Start a run, stopping any in progress and removing a kept world. Render thread only.
     *
     * @param recipe The world.
     * @param radius The view distance, in sections.
     * @param lights How many torches to scatter over the world, to measure many lights.
     * @param keepWorld Whether to leave the world in place when the run finishes, to look around in
     *     with the camera, the debug views and a frozen observer.
     */
    public static void start(
            SyntheticTerrain.@NonNull Recipe recipe, int radius, int lights, boolean keepWorld) {
        start(recipe, radius, lights, keepWorld, false);
    }

    /**
     * Start a run, stopping any in progress and removing a kept world. Render thread only.
     *
     * @param recipe The world.
     * @param radius The view distance, in sections.
     * @param lights How many torches to scatter over the world, to measure many lights.
     * @param keepWorld Whether to leave the world in place when the run finishes, to look around in
     *     with the camera, the debug views and a frozen observer.
     * @param lod Whether the world's opaque blocks are drawn by live level of detail, built from
     *     its sections, rather than by the sections.
     */
    public static void start(
            SyntheticTerrain.@NonNull Recipe recipe,
            int radius,
            int lights,
            boolean keepWorld,
            boolean lod) {
        start(recipe, radius, lights, keepWorld, lod, false);
    }

    /**
     * Start a run, stopping any in progress and removing a kept world. Render thread only.
     *
     * @param recipe The world.
     * @param radius The view distance, in sections.
     * @param lights How many torches to scatter over the world, to measure many lights.
     * @param keepWorld Whether to leave the world in place when the run finishes, to look around in
     *     with the camera, the debug views and a frozen observer.
     * @param lod Whether the world's opaque blocks are drawn by live level of detail, built from
     *     its sections, rather than by the sections.
     * @param gate Whether to check the level of detail gate after the turn: the cut for cracks at
     *     several headings, then edits near the camera, with the cache's work while loading. Draws
     *     with level of detail.
     */
    public static void start(
            SyntheticTerrain.@NonNull Recipe recipe,
            int radius,
            int lights,
            boolean keepWorld,
            boolean lod,
            boolean gate) {
        stop();
        removeWorld();
        current = new GateBenchmark(recipe, radius, Math.max(0, lights), keepWorld, lod, gate);
        current.begin();
    }

    /**
     * Start a ready-made run, keeping its world to look around in, stopping any in progress and
     * removing a kept world. Render thread only.
     *
     * @param preset The run.
     */
    public static void start(GatePresets.@NonNull Preset preset) {
        start(preset, true);
    }

    /**
     * Start a ready-made run, stopping any in progress and removing a kept world. Render thread
     * only.
     *
     * @param preset The run.
     * @param keepWorld Whether to leave the world in place when the run finishes, to look around
     *     in.
     */
    public static void start(GatePresets.@NonNull Preset preset, boolean keepWorld) {
        stop();
        removeWorld();
        current =
                new GateBenchmark(
                        preset.recipe(), preset.radius(), 0, keepWorld, preset.lod(), false);
        current.options.putAll(preset.options());
        current.views.addAll(preset.views());
        current.useQuality();
        current.begin();
    }

    /**
     * Draw at the quality the startup property or else the run's options name, if any, remembering
     * the one before to put back when the world goes. The property comes first so a ready-made run
     * can be compared at another quality. A device that can't ray trace draws Ultra runs at High.
     */
    private void useQuality() {
        final String property = System.getProperty(PROPERTY + "." + GateOptions.QUALITY);
        final String quality = property != null ? property : options.get(GateOptions.QUALITY);
        if (quality == null) {
            return;
        }
        final GraphicsSettings.Quality chosen =
                GraphicsSettings.Quality.valueOf(quality.trim().toUpperCase(Locale.ROOT));
        final GraphicsSettings.Quality before = GraphicsManager.getRequestedQuality();
        if (chosen != before) {
            previousQuality = before;
            GraphicsManager.setQuality(chosen);
        }
    }

    /**
     * The ready-made run with an id.
     *
     * @param id The id.
     * @return The run.
     * @throws IllegalArgumentException If there is none with that id.
     */
    static GatePresets.Preset preset(@NonNull String id) {
        for (GatePresets.Preset preset : GatePresets.PRESETS) {
            if (preset.id().equals(id.trim())) {
                return preset;
            }
        }
        throw new IllegalArgumentException("No benchmark preset " + id);
    }

    /**
     * Start a run with scene options, stopping any in progress and removing a kept world. Render
     * thread only.
     *
     * @param recipe The world.
     * @param radius The view distance, in sections.
     * @param lights How many torches to scatter over the world.
     * @param keepWorld Whether to leave the world in place when the run finishes.
     * @param lod Whether the world's opaque blocks are drawn by live level of detail.
     * @param gate Whether to check the level of detail gate after the turn.
     * @param sceneOptions The scene's options, like {@code loop} or {@code wind}, which come before
     *     the startup properties.
     */
    public static void start(
            SyntheticTerrain.@NonNull Recipe recipe,
            int radius,
            int lights,
            boolean keepWorld,
            boolean lod,
            boolean gate,
            @NonNull Map<String, String> sceneOptions) {
        stop();
        removeWorld();
        current = new GateBenchmark(recipe, radius, Math.max(0, lights), keepWorld, lod, gate);
        current.options.putAll(sceneOptions);
        current.begin();
    }

    /** Remove the world a finished run kept. Render thread only. */
    public static void removeWorld() {
        if (current != null && current.isWorldKept()) {
            current.release();
            log.info("Gate benchmark world removed");
        }
    }

    /**
     * Whether a finished run left its world in place.
     *
     * @return True until it is removed.
     */
    public boolean isWorldKept() {
        return keepWorld && phase == Phase.DONE && !gateWorld.isReleased();
    }

    /**
     * Stop the run in progress, releasing what it made. A builder still laying out the world is
     * stopped and waited for first, so it doesn't add sections after they are released. Render
     * thread only.
     */
    public static void stop() {
        if (current != null && current.phase != Phase.DONE && current.phase != Phase.STOPPED) {
            current.halt();
            current.release();
            log.info("Gate benchmark stopped");
        }
    }

    /**
     * Mark the run stopped, so its builder moves it on no further, and wait a little for the
     * builder to end. One that outlasts the wait releases whatever it makes afterward itself, see
     * {@link GateWorld#markReleased}. Render thread only.
     */
    private void halt() {
        phaseLock.lock();
        try {
            phase = Phase.STOPPED;
        } finally {
            phaseLock.unlock();
        }
        ThreadStops.join(builder, ThreadStops.STOP_WAIT, BUILDER_NAME);
        builder = null;
    }

    /**
     * The run in progress or the last one.
     *
     * @return The run, or null if there hasn't been one.
     */
    @Nullable public static GateBenchmark getCurrent() {
        return current;
    }

    /**
     * Where the run is.
     *
     * @return The phase.
     */
    public Phase getPhase() {
        return phase;
    }

    /**
     * The places to look from in the run's world, for the debug window.
     *
     * @return The views.
     */
    public GateViews views() {
        return views;
    }

    /**
     * The run's fog, smoke, particle effects and weather, for the debug window.
     *
     * @return The effects.
     */
    public GateEffects effects() {
        return effects;
    }

    /**
     * The run's water, for the debug window.
     *
     * @return The water.
     */
    public GateWater water() {
        return water;
    }

    /**
     * The run's digs, for the debug window.
     *
     * @return The digs.
     */
    public GateDigs digs() {
        return digs;
    }

    /**
     * What the run found.
     *
     * @return The results, or null until it is done.
     */
    @Nullable public GateReport.Results getResults() {
        return results;
    }

    /**
     * Say how the run is going, for the debug window.
     *
     * @return A line of status.
     */
    public String status() {
        final GateScene.LoadStats currentLoad = load;
        return switch (phase) {
            case BUILDING -> "Laying out and composing " + recipe + " at radius " + radius;
            case BAKING -> {
                final var stats = renderer().getState().sections.getStats();
                yield String.format(
                        "Baking: %,d of %,d sections drawn, %,d on the workers",
                        stats.resident(),
                        currentLoad == null ? 0 : currentLoad.contentSections(),
                        stats.baking());
            }
            case SETTLING -> "Settling";
            case MEASURING ->
                    String.format(
                            "Measuring: %.0f%% around",
                            100
                                    * Math.min(
                                            1,
                                            (System.nanoTime() - measureStart)
                                                    / 1e9
                                                    / options.measureSeconds()));
            case CHECKING -> lodGate.checkStatus();
            case EDITING ->
                    String.format(
                            "Editing: %d of %d edits made", digs.count(), GateReport.GATE_DIGS);
            case DONE -> "Done";
            case STOPPED -> failure == null ? "Stopped" : "Failed: " + failure;
        };
    }

    /**
     * Advance the run in progress, and start one if the startup property asks. Render thread only,
     * once per frame before rendering.
     *
     * @param scene The scene.
     */
    public static void update(@NonNull Scene scene) {
        if (!checkedProperty) {
            checkedProperty = true;
            final String recipe = System.getProperty(PROPERTY);
            final String presetId = System.getProperty(PROPERTY + PRESET_SUFFIX);
            if (presetId != null && recipe == null) {
                final boolean keep = Boolean.getBoolean(PROPERTY + ".keep");
                unattended = !keep;
                GraphicsManager.getUiManager().setSurfacesHidden(true);
                GateOptions.applyStartupSettings(scene);
                start(preset(presetId), keep);
            } else if (recipe != null) {
                final boolean keep = Boolean.getBoolean(PROPERTY + ".keep");
                // Close the app when done, unless the world stays to look around in, which plugin
                // menus would cover
                unattended = !keep;
                // Saved frames show the scene, not the menus over it
                if (keep
                        || System.getProperty(PROPERTY + ".shot") != null
                        || System.getProperty(PROPERTY + ".shotEnd") != null) {
                    GraphicsManager.getUiManager().setSurfacesHidden(true);
                }
                // The renderer's settings and debug views; before starting, which opens the
                // level of detail cache and makes the live world
                GateOptions.applyStartupSettings(scene);
                start(
                        SyntheticTerrain.Recipe.valueOf(recipe.trim().toUpperCase(Locale.ROOT)),
                        Integer.getInteger(PROPERTY + ".radius", 12),
                        Integer.getInteger(PROPERTY + ".lights", 0),
                        keep,
                        Boolean.getBoolean(PROPERTY + ".lod"),
                        Boolean.getBoolean(PROPERTY + ".gate"));
                current.walkSpeed = Double.parseDouble(System.getProperty(PROPERTY + ".walk", "0"));
                current.walkPath = parseWalkPath(System.getProperty(PROPERTY + ".walkPath"));
                // Fewer crack checks, for runs that only need some: the first so many views, and
                // whether the cut over the edits is checked; the edits are made and timed anyway
                current.lodGate.setCrackSpots(
                        Integer.getInteger(PROPERTY + ".cracks", LodGate.CHECK_SPOT_COUNT));
                final String editCracks = System.getProperty(PROPERTY + ".editCracks");
                if (editCracks != null) {
                    current.lodGate.setEditCracks(Boolean.parseBoolean(editCracks));
                }
                current.digs.digPit(
                        Integer.getInteger(PROPERTY + ".digs", 0),
                        Double.parseDouble(
                                System.getProperty(
                                        PROPERTY + ".digRate", String.valueOf(PROPERTY_DIG_RATE))));
            }
        }
        if (current != null) {
            current.step(scene);
            final Phase phase = current.getPhase();
            // A shot still waiting for its frame keeps the window open
            if (unattended
                    && (phase == Phase.DONE || phase == Phase.STOPPED)
                    && !current.shotPending()) {
                unattended = false;
                log.info("Gate benchmark finished, closing");
                GraphicsManager.getMainWindow().requestClose();
            }
        }
    }

    /** Register the blocks, then lay out and compose the world on a worker. */
    private void begin() {
        log.info("Gate benchmark: {} at radius {} with {} lights", recipe, radius, lightCount);
        final BakeSource[] sources = gateWorld.register(GraphicsManager.getScene(), lod);
        builder = ThreadStops.thread(BUILDER_NAME, () -> build(sources));
        builder.start();
    }

    /**
     * Lay out the world and compose every section with something in it. On a worker.
     *
     * @param sources The block sources, by block id.
     */
    private void build(@NonNull BakeSource @NonNull [] sources) {
        try {
            final long start = System.nanoTime();
            final SyntheticTerrain terrain = new SyntheticTerrain(recipe, SEED, sources);
            terrain.setFountain(options.get("fountain") != null);
            terrain.setGlassTest(options.get("glassTest") != null);
            GateStamps.addRoof(options, terrain);
            GateLeakTest.addRoof(options, terrain);
            thinWalls = GateThinWalls.lay(options, terrain);
            GateRoom.lay(options, terrain);
            terrain.setWaterTiles(terrain.hasLakes());
            this.terrain = terrain;
            water.layOutLakes(terrain);
            final GateScene.Layout layout = GateScene.build(terrain, radius);
            if (!gateWorld.composeAll(terrain, layout, this::isBuilding)) {
                return;
            }
            gateWorld.placeLights(terrain, this::isBuilding);
            load = layout.load();
            final int[] leakHut = GateLeakTest.hut(options, terrain);
            final boolean turnAt = options.get("turnAt") != null;
            if (leakHut != null && !turnAt) {
                cameraPosition = GateLeakTest.camera(leakHut);
                fixedHeading = GateLeakTest.HEADING;
                fixedPitch = GateLeakTest.PITCH;
            } else if (thinWalls != null && !turnAt) {
                cameraPosition = GateThinWalls.camera();
                fixedHeading = GateThinWalls.HEADING;
                fixedPitch = GateThinWalls.PITCH;
            } else {
                cameraPosition = options.turnPosition(terrain);
                fixedPitch = Float.NaN;
            }
            // .pitch and .heading, in degrees, hold the camera still looking that way
            final String pitch = options.get("pitch");
            final String heading = options.get("heading");
            if (pitch != null || heading != null) {
                fixedPitch =
                        pitch != null
                                ? (float) Math.toRadians(Double.parseDouble(pitch.trim()))
                                : Float.isNaN(fixedPitch) ? PITCH : fixedPitch;
                fixedHeading =
                        heading != null
                                ? Math.toRadians(Double.parseDouble(heading.trim()))
                                : fixedHeading;
            }
            buildMilliseconds = (System.nanoTime() - start) / 1_000_000;
            log.info(
                    "Gate benchmark laid out {} sections with content of {} in the sphere in {} ms",
                    load.contentSections(),
                    load.sectionsInSphere(),
                    buildMilliseconds);
            moveOn(Phase.BAKING, null);
        } catch (RuntimeException e) {
            if (moveOn(Phase.STOPPED, e.getMessage())) {
                log.error("Gate benchmark failed to build", e);
            }
        }
    }

    /**
     * Move a run the builder finished on, unless it was stopped meanwhile. On the builder.
     *
     * @param next The phase it goes to.
     * @param failed What went wrong, or null if nothing did.
     * @return True if it moved on, false if it was stopped already.
     */
    private boolean moveOn(@NonNull Phase next, @Nullable String failed) {
        phaseLock.lock();
        try {
            if (phase != Phase.BUILDING) {
                return false;
            }
            if (failed != null) {
                failure = failed;
            }
            phase = next;
            return true;
        } finally {
            phaseLock.unlock();
        }
    }

    /**
     * Advance one frame.
     *
     * @param scene The scene.
     */
    private void step(@NonNull Scene scene) {
        if (!gateWorld.isReleased()) {
            water.step();
            effects.step();
            stamps.step();
            movers.step();
            snowRise.step(phase.compareTo(Phase.SETTLING) >= 0);
            gateWorld.stepTorch();
            gateWorld.stepRunTorch(phase == Phase.MEASURING);
            final GateThinWalls walls = thinWalls;
            if (walls != null) {
                walls.step(options, gateWorld);
            }
            stream.step(scene, phase == Phase.MEASURING);
        }
        switch (phase) {
            case BAKING -> {
                if (composedAt == 0) {
                    composedAt = System.nanoTime();
                    showWorld(scene);
                }
                placeCamera(scene, 0);
                final var stats = renderer().getState().sections.getStats();
                if (stats.failed() > 0) {
                    failure = stats.failed() + " sections didn't fit in the baked geometry buffers";
                    log.error("Gate benchmark failed: {}", failure);
                    phase = Phase.STOPPED;
                    release();
                    return;
                }
                // Every section the run made has a bake drawn; the counts save asking each one
                final int made = gateWorld.sectionCount();
                final boolean allResident = stats.resident() >= made;
                // With level of detail, also until it shows every section's bake with every cell
                // built and loaded
                final boolean lodCaughtUp = !lod || lodGate.isSettled();
                if (!allResident || stats.baking() != 0 || !lodCaughtUp) {
                    readyFrames = 0;
                    readySince = 0;
                } else if (readyFrames++ == 0) {
                    readySince = System.nanoTime();
                }
                if (readyFrames >= READY_FRAMES) {
                    bakeMilliseconds = (readySince - composedAt) / 1_000_000;
                    load = load.withTriangles(stats.triangles());
                    log.info(
                            "Gate benchmark: {} triangles resident after {} ms",
                            stats.triangles(),
                            bakeMilliseconds);
                    lodGate.recordLoad(lod);
                    phase = Phase.SETTLING;
                    final SyntheticTerrain world = terrain;
                    if (options.flag("stream") && world != null) {
                        stream.start(world);
                    }
                }
            }
            case SETTLING -> {
                placeCamera(scene, 0);
                if (--settleLeft <= 0 && raysSettled()) {
                    phase = Phase.MEASURING;
                    measureStart = System.nanoTime();
                    shadowCacheAtStart = renderer().getState().sunShadows.stats();
                    renderer().getState().frameTimings.setListener(recorder::record);
                    saveShot();
                }
            }
            case MEASURING -> {
                saveSequenceShot(measuredFrames++);
                final double seconds = (System.nanoTime() - measureStart) / 1e9;
                switchQualityHalfway(seconds);
                placeCamera(scene, seconds / options.measureSeconds(), seconds);
                lodGate.logResidency(seconds);
                if (seconds >= options.measureSeconds()) {
                    renderer().getState().frameTimings.setListener(null);
                    if (gate && lodWorld() != null) {
                        follow(lodGate.start(System.nanoTime()));
                    } else {
                        finish();
                    }
                }
            }
            case CHECKING -> {
                final Vector3d at = lodGate.checkPlace();
                if (at != null) {
                    scene.getCamera().setPosition(at.x, at.y, at.z);
                    scene.getCamera().setRotation(PITCH, 0);
                }
                follow(lodGate.stepCheck());
            }
            case EDITING -> follow(lodGate.stepEdits());
            case DONE -> {
                views.placeOnce(scene, options.get("view"));
                digs.update();
                // The world stays until the frame the end shot asked for is saved
                if (!keepWorld && !shotPending()) {
                    release();
                }
            }
                // A builder that failed stops the run itself, leaving what it made to release here;
                // once released, nothing more to do
            case STOPPED -> release();
            default -> {
                // Nothing to do while building
            }
        }
    }

    /**
     * Swap in a pipeline that draws the world, and light it with a low sun so the shadow cascades
     * are fitted the way they would be outdoors. The scene's own lights come back when the world is
     * released.
     *
     * @param scene The scene.
     */
    private void showWorld(@NonNull Scene scene) {
        scene.getDebugVisualizers().setWireframe(options.flag("wireframe"));
        GraphicsManager.swapPipeline(RenderConfig.WORLD);
        previousSun = scene.getSceneLights().getDirLight();
        previousAmbient = scene.getSceneLights().getAmbientLight();
        previousViewDistance = scene.getViewDistance();
        scene.setViewDistance((double) radius * SyntheticTerrain.SECTION);
        // At night only the torches light the world, to look at their shadows
        final boolean night = options.flag("night");
        scene.getSceneLights()
                .setDirLight(
                        new DirectionalLight(SUN_COLOR, sunDirection(), night ? 0 : SUN_INTENSITY));
        scene.getSceneLights()
                .setAmbientLight(
                        new AmbientLight(
                                new Vector3f(1, 1, 1),
                                night ? NIGHT_AMBIENT_INTENSITY : AMBIENT_INTENSITY));
        // The physical sky in place of the gray skybox, from the startup property
        previousPhysicalSky = scene.getPhysicalSky();
        if (options.flag(GateOptions.PHYSICAL_SKY)) {
            scene.setPhysicalSky(new PhysicalSky());
        }
        previousClouds = scene.getClouds();
        final String clouds = options.get(GateOptions.CLOUDS);
        if (clouds != null) {
            scene.setClouds(GateOptions.parseClouds(clouds));
        }
        previousAutoExposure = scene.isAutoExposure();
        scene.setAutoExposure(options.flag("autoExposure"));
        // A fixed exposure value, so runs compared pixel by pixel aren't off by adaptation
        previousExposureValue = scene.getExposureValue();
        final String exposure = options.get("exposure");
        if (exposure != null) {
            scene.setExposureValue(Float.parseFloat(exposure.trim()));
        }
        previousFog = scene.getFog().isActive();
        effects.placeFog(scene.getFog());
        effects.placeTestMedia();
        effects.placeTestParticles();
        final Vector3d moversAt = options.point("movers");
        if (moversAt != null) {
            movers.place(scene, moversAt);
        }
        final Vector3d shadingAt = options.point("shadingTest");
        if (shadingAt != null) {
            shading.place(scene, shadingAt);
        }
        final SyntheticTerrain world = terrain;
        if (world != null) {
            water.place(world);
            effects.placeGlassTestSmoke(world);
            views.find(world, water.lakeSpot());
        }
        water.placeGrid();
    }

    /**
     * The way the sun's light travels: {@link #SUN_DIRECTION}, or from the same side at the height
     * the startup property gives, in degrees above the horizon, to look at the sky at dawn or dusk.
     *
     * @return The direction.
     */
    private Vector3f sunDirection() {
        final String up = options.get("sunUp");
        if (up == null) {
            return new Vector3f(SUN_DIRECTION);
        }
        final double elevation = Math.toRadians(Double.parseDouble(up));
        final Vector3f side = new Vector3f(SUN_DIRECTION.x, 0, SUN_DIRECTION.z).normalize();
        return side.mul((float) Math.cos(elevation)).add(0, (float) -Math.sin(elevation), 0);
    }

    /**
     * Put the camera where it turns, facing part of the way around.
     *
     * @param scene The scene.
     * @param turns How far around, from 0 to 1.
     */
    private void placeCamera(@NonNull Scene scene, double turns) {
        placeCamera(scene, turns, 0);
    }

    /**
     * Put the camera where it turns, walked along x or {@link #walkPath} for a while if it walks,
     * facing part of the way around.
     *
     * @param scene The scene.
     * @param turns How far around, from 0 to 1.
     * @param seconds How long it has walked.
     */
    private void placeCamera(@NonNull Scene scene, double turns, double seconds) {
        // Kept, as the camera is placed every frame
        final Vector3d position = placeScratch.set(cameraPosition);
        final SyntheticTerrain world = terrain;
        if (walkSpeed > 0 && world != null) {
            if (walkPath == null) {
                position.x += walkSpeed * seconds;
            } else {
                final double[] offset = walkOffset(walkPath, walkSpeed * seconds);
                position.x += offset[0];
                position.z += offset[1];
            }
            final int x = (int) Math.floor(position.x);
            final int z = (int) Math.floor(position.z);
            final int ground = world.top(x, z) + 1;
            position.y = Math.max(position.y, ground + WALK_CLEARANCE);
            if (seconds > 0) {
                stamps.walk(position.x, position.z, ground);
            }
        }
        scene.getCamera().setPosition(position.x, position.y, position.z);
        // The .still option keeps facing one way, for measuring a camera at rest; the leak test
        // looks at its wall from inside the hut
        if (!Float.isNaN(fixedPitch)) {
            scene.getCamera().setRotation(fixedPitch, (float) fixedHeading);
            return;
        }
        final double facing = options.flag("still") ? 0 : Math.min(1, turns);
        scene.getCamera().setRotation(PITCH, (float) (2 * Math.PI * facing));
    }

    /** Where the camera goes this frame, kept. Render thread. */
    private final Vector3d placeScratch = new Vector3d();

    /**
     * Read the {@code .walkPath} option: x,z waypoints separated by semicolons.
     *
     * @param value The option, or null.
     * @return The offsets, x and z for each waypoint, or null if not given or not valid.
     */
    static double[] parseWalkPath(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        final String[] points = value.split(";");
        final double[] path = new double[points.length * WALK_POINT_VALUES];
        for (int i = 0; i < points.length; ++i) {
            final String[] parts = points[i].split(",");
            try {
                if (parts.length != WALK_POINT_VALUES) {
                    throw new NumberFormatException(points[i]);
                }
                path[WALK_POINT_VALUES * i] = Double.parseDouble(parts[0].trim());
                path[WALK_POINT_VALUES * i + 1] = Double.parseDouble(parts[1].trim());
            } catch (NumberFormatException e) {
                log.warn("The benchmark's walkPath must be x,z;x,z;..., not {}", value);
                return null;
            }
        }
        return path;
    }

    /**
     * How far along a walk path the camera is, from the start through each waypoint in turn,
     * stopping at the last.
     *
     * @param path The waypoints' x and z offsets.
     * @param distance How far it has walked, in meters.
     * @return Its x and z offset from the start.
     */
    static double[] walkOffset(double @NonNull [] path, double distance) {
        double x = 0;
        double z = 0;
        double left = distance;
        for (int i = 0; i + 1 < path.length; i += WALK_POINT_VALUES) {
            final double dx = path[i] - x;
            final double dz = path[i + 1] - z;
            final double length = Math.sqrt(dx * dx + dz * dz);
            if (left < length) {
                return new double[] {x + dx * left / length, z + dz * left / length};
            }
            left -= length;
            x = path[i];
            z = path[i + 1];
        }
        return new double[] {x, z};
    }

    /** Bytes in a mebibyte. */
    private static final double BYTES_PER_MIB = 1024.0 * 1024.0;

    /** Log what the run holds in GPU and CPU memory, by owner. */
    private void logMemory() {
        final var state = renderer().getState();
        final var arena = state.bakedGeometry;
        final var live = lodWorld() == null ? null : graphics.lods().liveStats(lodWorld());
        long vmaBlocks;
        long vmaAllocations;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VmaTotalStatistics totals = VmaTotalStatistics.calloc(stack);
            vmaCalculateStatistics(state.vmaAllocator, totals);
            vmaBlocks = totals.total().statistics().blockBytes();
            vmaAllocations = totals.total().statistics().allocationBytes();
            // Every allocation, as VMA's JSON, for finding where the memory goes
            final String dump = options.get("gpuMemoryDump");
            if (dump != null) {
                final PointerBuffer text = stack.mallocPointer(1);
                vmaBuildStatsString(state.vmaAllocator, text, true);
                try {
                    Files.writeString(Path.of(dump), MemoryUtil.memUTF8(text.get(0)));
                } catch (IOException e) {
                    log.warn("Couldn't write the GPU memory dump to {}", dump, e);
                }
                vmaFreeStatsString(state.vmaAllocator, MemoryUtil.memByteBufferNT1(text.get(0)));
            }
        }
        // What is left on the heap once everything unreachable is gone
        System.gc();
        final Runtime runtime = Runtime.getRuntime();
        final long heapUsed = runtime.totalMemory() - runtime.freeMemory();
        log.info(
                "Gate benchmark memory, GPU: {} MiB in {} MiB of device memory blocks; level of"
                        + " detail {} MiB, baked geometry {} MiB used of {} MiB, brick atlas {}"
                        + " MiB",
                mib(vmaAllocations),
                mib(vmaBlocks),
                live == null ? "0" : mib(live.loadedBytes()),
                mib(arena.usedBytes()),
                mib(arena.capacityBytes()),
                mib(renderer().getState().volumeBricks.atlasBytes()));
        log.info(
                "Gate benchmark memory, CPU: {} MiB of heap used of {} MiB (max {} MiB); section"
                        + " bake requests {} MiB, level of detail store {} MiB",
                mib(heapUsed),
                mib(runtime.totalMemory()),
                mib(runtime.maxMemory()),
                mib(state.sections.requestBytes()),
                mib(state.sections.lodHeldBytes()));
    }

    /**
     * Bytes as mebibytes, to one decimal place.
     *
     * @param bytes The bytes.
     * @return The text.
     */
    private static String mib(long bytes) {
        return String.format("%.1f", bytes / BYTES_PER_MIB);
    }

    /**
     * Move the run on as the level of detail gate says.
     *
     * @param next What the gate says to do next.
     */
    private void follow(LodGate.@NonNull Next next) {
        switch (next) {
            case CHECK -> phase = Phase.CHECKING;
            case EDIT -> phase = Phase.EDITING;
            case FINISH -> finish();
            case WAIT -> {
                // Still checking or editing
            }
        }
    }

    /**
     * Save the frame measuring starts on to the PNG the {@code .shot} option names, if it names
     * one, for looking at a run without the window in front.
     */
    private void saveShot() {
        saveShot("shot");
    }

    /** How many frames have been measured so far. */
    private long measuredFrames;

    /** Whether the {@code .switchQuality} option has switched the quality yet this run. */
    private boolean switchedQuality;

    /**
     * Switch to the quality the {@code .switchQuality} option names halfway through measuring, to
     * test switching while drawing, as turning Ultra off.
     *
     * @param seconds How long measuring has gone on.
     */
    private void switchQualityHalfway(double seconds) {
        final String quality = options.get("switchQuality");
        if (quality == null || switchedQuality || seconds < options.measureSeconds() / 2) {
            return;
        }
        switchedQuality = true;
        log.info("Gate benchmark switching quality to {}", quality.trim());
        GraphicsManager.setQuality(
                GraphicsSettings.Quality.valueOf(quality.trim().toUpperCase(Locale.ROOT)));
    }

    /**
     * Save a frame of the sequence the {@code .sequence=folder,every,count} option asks for: every
     * so many measured frames, up to a count, as {@code seq_000.png} and on in that folder. With
     * {@code .runTorch}, the same frame numbers show the torch in the same places from run to run.
     *
     * @param frame The measured frame, from 0.
     */
    private void saveSequenceShot(long frame) {
        final String sequence = options.get("sequence");
        if (sequence == null) {
            return;
        }
        final String[] parts = sequence.split(",");
        if (parts.length != 3) {
            if (frame == 0) {
                log.warn("The benchmark sequence must be folder,every,count, not {}", sequence);
            }
            return;
        }
        final long every = Long.parseLong(parts[1].trim());
        final long count = Long.parseLong(parts[2].trim());
        if (every <= 0 || frame % every != 0 || frame / every >= count) {
            return;
        }
        final Path path =
                Path.of(parts[0].trim()).resolve(String.format("seq_%03d.png", frame / every));
        pendingShot = renderer().saveFrame(path);
        pendingShot.whenComplete(
                (saved, failure) -> {
                    if (failure != null) {
                        log.warn(
                                "Gate benchmark couldn't save a sequence shot to {}",
                                path,
                                failure);
                    }
                });
    }

    /** The last shot asked for, until it is written, or null. */
    private CompletableFuture<Path> pendingShot;

    /**
     * Whether a shot is still waiting for its frame.
     *
     * @return True if one is.
     */
    private boolean shotPending() {
        return pendingShot != null && !pendingShot.isDone();
    }

    /**
     * Save the next frame drawn to the PNG an option names, if it names one.
     *
     * @param option The option: {@code shot} for the frame measuring starts on, {@code shotEnd} for
     *     the first once it stops, the camera still where the turn left it.
     */
    private void saveShot(@NonNull String option) {
        final String shot = options.get(option);
        if (shot == null) {
            return;
        }
        pendingShot = renderer().saveFrame(Path.of(shot.trim()));
        pendingShot.whenComplete(
                (path, failure) -> {
                    if (failure != null) {
                        log.warn("Gate benchmark couldn't save its shot to {}", shot, failure);
                    } else {
                        log.info("Gate benchmark saved its shot to {}", path);
                    }
                });
    }

    /** Work out the results, report them, and release everything. */
    private void finish() {
        saveShot("shotEnd");
        final String deformShot = options.get("deformShot");
        if (deformShot != null && renderer().getState().deformation != null) {
            renderer()
                    .getState()
                    .deformation
                    .dump(renderer().getState(), Path.of(deformShot.trim()));
        }
        final var bricks = renderer().getState().volumeBricks;
        if (bricks != null) {
            log.info(
                    "Gate benchmark volumes at {} m: {} bricks ({} of sections, {} at level 1, {}"
                            + " at level 2; {} queued, {} without a slot), {} drawn, {} MiB atlas,"
                            + " {} section triangles placed",
                    GraphicsManager.getSettings().volumeDistance,
                    bricks.brickCount(),
                    bricks.brickCount(0),
                    bricks.brickCount(1),
                    bricks.brickCount(2),
                    bricks.queuedCount(),
                    bricks.withoutSlotCount(),
                    bricks.drawCount(renderer().getState().frameIndex),
                    bricks.atlasBytes() / BYTES_PER_MIB,
                    renderer().getState().sections.getPlacedTriangles());
        }
        final int[] checks = renderer().getState().sections.getCheckCounts();
        log.info("Gate benchmark section checks: {} last frame, {} queued", checks[0], checks[1]);
        log.info(
                "Gate benchmark placed {} water tiles ({} following the {} water body, {} lakes),"
                        + " {} media, {} emitters, weather {}, {} views, {} torches",
                water.tileCount(),
                water.followingCount(),
                water.getWaterBody(),
                water.lakeCount(),
                effects.mediaCount(),
                effects.emitterCount(),
                effects.getWeather(),
                views.size(),
                gateWorld.torchCount());
        lodGate.logLevels();
        logMemory();
        stream.logTotals();
        final var points = renderer().getState().pointShadows;
        if (points != null && points.getCastingLights() > 0) {
            log.info(
                    "Gate benchmark point shadows: {} of {} shadow-casting lights in {} maps, {}"
                            + " faces drawn",
                    points.getShadowedLights(),
                    points.getCastingLights(),
                    points.getMapCount(),
                    points.getFaceRedraws());
        }
        final SunShadowCache.Stats start = shadowCacheAtStart;
        if (start != null) {
            final SunShadowCache.Stats end = renderer().getState().sunShadows.stats();
            log.info(
                    "Gate benchmark sun shadow cache while measuring: {} whole cascades, {} parts"
                            + " and {} shifted along, {} M texels, over {} frames, walking {} m/s",
                    end.fullRedraws() - start.fullRedraws(),
                    end.partRedraws() - start.partRedraws(),
                    end.scrolls() - start.scrolls(),
                    String.format(
                            "%.1f",
                            (end.texelsRedrawn() - start.texelsRedrawn()) / TEXELS_PER_MEGA),
                    recorder.frames(),
                    walkSpeed);
        }
        final List<FrameTimings.Timing> timings = recorder.timings();
        final FrameTimings.Timing gpu = timings.isEmpty() ? null : timings.getFirst();
        final boolean passed =
                gpu != null
                        && FrameTimings.GPU_TOTAL.equals(gpu.name())
                        && gpu.p95() <= GateReport.GPU_BUDGET_MS;
        results =
                new GateReport.Results(
                        recipe,
                        radius,
                        lightCount,
                        load,
                        buildMilliseconds,
                        bakeMilliseconds,
                        recorder.frames(),
                        timings,
                        passed,
                        GraphicsManager.getSceneWindow().getWidth(),
                        GraphicsManager.getSceneWindow().getHeight(),
                        gate ? lodGate.results() : null);
        phase = Phase.DONE;
        final String report = GateReport.report(results);
        log.info("Gate benchmark results:\n{}", report);
        if (keepWorld) {
            log.info("Gate benchmark keeping its world; the camera is free again");
        } else if (!shotPending()) {
            release();
        }
    }

    /** Release every section and mesh the run made, once, and put the scene's lights back. */
    private void release() {
        if (gateWorld.isReleased()) {
            return;
        }
        gateWorld.markReleased();
        // Before the sections go, so the worker doesn't add more
        stream.stop();
        final Scene scene = GraphicsManager.getScene();
        if (scene != null && previousSun != null) {
            scene.getSceneLights().setDirLight(previousSun);
            scene.getSceneLights().setAmbientLight(previousAmbient);
            scene.setPhysicalSky(previousPhysicalSky);
            scene.setClouds(previousClouds);
            scene.setAutoExposure(previousAutoExposure);
            scene.setExposureValue(previousExposureValue);
            scene.getFog().setActive(previousFog);
        }
        movers.release(scene);
        shading.release(scene);
        effects.release();
        water.release();
        if (scene != null && !Double.isNaN(previousViewDistance)) {
            scene.setViewDistance(previousViewDistance);
        }
        if (previousQuality != null) {
            GraphicsManager.setQuality(previousQuality);
            previousQuality = null;
        }
        gateWorld.release();
        digs.clear();
    }

    /**
     * The live level of detail world.
     *
     * @return The world, or null if the run draws without one or it was released.
     */
    @Nullable private LodHandle lodWorld() {
        return gateWorld.lodWorld();
    }

    /**
     * Whether the run is still laying out and composing the world. On the builder.
     *
     * @return True until it moves on or is stopped.
     */
    private boolean isBuilding() {
        return phase == Phase.BUILDING;
    }

    /**
     * Whether Ultra's rays see what is drawn, if Ultra is on, else true; logs and gives up waiting
     * after {@link #RAY_SETTLE_FRAMES}. Render thread only, while settling.
     *
     * @return True if measuring may start.
     */
    private boolean raysSettled() {
        final var state = renderer().getState();
        if (state.ultra == null || state.ultra.isSettled(state)) {
            return true;
        }
        if (settleLeft < -RAY_SETTLE_FRAMES) {
            log.warn("Gate benchmark measuring before rays see all the level of detail");
            return true;
        }
        return false;
    }

    /**
     * The running renderer.
     *
     * @return The renderer.
     */
    private static VulkanInstance renderer() {
        return GraphicsManager.getRenderInstance();
    }
}
