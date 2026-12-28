package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.ThreadStops;
import com.ikalagaming.graphics.scene.Observer;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.WaterBody;
import com.ikalagaming.graphics.scene.WaterRegistry;
import com.ikalagaming.graphics.scene.WaterTile;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.FrustumPlanes;
import com.ikalagaming.graphics.vulkan.PerFrameData;
import com.ikalagaming.graphics.vulkan.PipelineManagerVulkan;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.SceneTarget;
import com.ikalagaming.graphics.vulkan.ShaderBindings;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.TextureInfoVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;
import com.ikalagaming.graphics.vulkan.WaterMath;
import com.ikalagaming.graphics.vulkan.WaterMesh;
import com.ikalagaming.graphics.vulkan.WaterNeighbors;
import com.ikalagaming.graphics.vulkan.WaterVolume;
import com.ikalagaming.graphics.vulkan.WaveGrid;
import com.ikalagaming.graphics.vulkan.WaveMath;
import com.ikalagaming.graphics.vulkan.WaveletMath;
import com.ikalagaming.graphics.vulkan.ultra.UltraLighting;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Draws the scene's water tiles over the lit scene and the sky, before the transparency passes, so
 * glass, particles and volume bricks in front of the water blend over it. The scene's color and
 * depth are copied first, for the shader to see what lies behind the surface through it; the water
 * writes its own depth, so what is under it stays under it. The surfaces are built on the CPU from
 * the tiles whenever they change, on a thread of their own, the last tiles drawn until the new ones
 * are built, and copied into each frame in flight's buffers; each frame the tiles' places relative
 * to the camera and their optics are written to a small list. See {@code water.frag}.
 *
 * <p>Water in wind has waves, see {@link WaveMath}: tiles whose bodies share a wind share a wave
 * climate, up to {@link #MAX_CLIMATES}. Each frame a compute pass fills each climate's profiles
 * from its waves' phases at this time, which the surface then sums over directions.
 */
@Slf4j
public class WaterRender implements RenderStage {

    /** A calm surface's roughness, until waves set it. */
    private static final float CALM_ROUGHNESS = 0.02f;

    /** The most wave climates drawn at once; tiles in further winds are drawn still. */
    public static final int MAX_CLIMATES = 4;

    /** The profiles' pass that fills the long profiles, see {@code water_waves.comp}. */
    private static final int WAVES_LONG_PASS = 1;

    /** The profiles' pass that fills the swells' profiles. */
    private static final int WAVES_SWELL_PASS = 2;

    /**
     * The long profiles' room, then the swells' as much again, ahead of the short ones: one for
     * each depth and direction of each climate, the winds' and the ripples', see {@code
     * WAVE_LONG_REGION} in {@code water.glsl}.
     */
    private static final long LONG_PROFILES_BYTES =
            2L
                    * (MAX_CLIMATES + 1)
                    * WaveMath.DEPTHS
                    * WaveMath.DIRECTIONS
                    * WaveMath.LONG_PROFILE_SAMPLES
                    * ShaderBindings.Water.PROFILE_SAMPLE_SIZE;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /** What the ripples' phases and directions' offsets are picked from. */
    private static final long RIPPLE_SEED = 0x9195_1E5L;

    /** What the climates' waves' phases and directions' offsets are picked from. */
    private static final long WAVE_SEED = 0x5EA5_1DE5L;

    /**
     * A wind the tiles' waves come from, and the swell with it.
     *
     * @param speed Its speed, in meters a second.
     * @param direction The way it blows, in radians.
     * @param fetch How far it has blown over the water, in meters.
     * @param swell The swell, or {@link WaterBody.Swell#NONE}.
     */
    private record Wind(float speed, float direction, float fetch, WaterBody.Swell swell) {}

    /**
     * A wave climate: a wind's waves, its directions' amplitudes and random offsets along their
     * profiles, so the directions don't line up, and the slope variance each layer leaves out.
     *
     * @param waves The waves each profile sums.
     * @param amplitudes Each direction's amplitude.
     * @param offsets Each direction's random offset, in meters.
     * @param missingVariance Each layer's left out slope variance.
     * @param atDepths The waves at each of {@link WaveMath#DEPTH_LEVELS}, deep water's first.
     * @param levels Which depth's profiles each depth reads, see {@link WaveMath#levelsUsed}: the
     *     wind's or the swell's, whichever needs its own.
     * @param foamJacobian Where its waves break into foam, see {@link WaveMath#foamJacobian}.
     * @param swellAmplitudes Each direction's share of the swell, see {@link
     *     WaveMath#swellAmplitudes}.
     * @param swellAtDepths The swell's waves at each depth, none for no swell.
     */
    private record Climate(
            WaveMath.Waves waves,
            double[] amplitudes,
            double[] offsets,
            double[] missingVariance,
            WaveMath.Waves[] atDepths,
            int[] levels,
            double foamJacobian,
            double[] swellAmplitudes,
            WaveMath.Waves[] swellAtDepths) {

        /**
         * Work a wind's climate out, with its swell.
         *
         * @param wind The wind.
         * @param seed What picks its phases and offsets.
         * @return The climate.
         */
        static Climate of(@NonNull Wind wind, long seed) {
            final WaterBody.Swell swell = wind.swell();
            return of(
                    WaveMath.sample(wind.speed(), wind.fetch(), seed),
                    WaveMath.directionAmplitudes(wind.direction()),
                    seed,
                    wind.speed(),
                    WaveMath.sampleSwell(swell.height(), swell.period(), seed),
                    WaveMath.swellAmplitudes(swell.direction(), swell.spread()));
        }

        /**
         * Work a climate without swell out from its waves.
         *
         * @param waves The waves.
         * @param amplitudes Each direction's amplitude.
         * @param seed What picks its directions' offsets.
         * @param windSpeed The wind that raised them, in meters a second, for their whitecaps; 0
         *     for none.
         * @return The climate.
         */
        static Climate of(
                @NonNull WaveMath.Waves waves, double[] amplitudes, long seed, double windSpeed) {
            return of(
                    waves,
                    amplitudes,
                    seed,
                    windSpeed,
                    WaveMath.sampleSwell(0, 0, seed),
                    new double[WaveMath.DIRECTIONS]);
        }

        /**
         * Work a climate out from its waves and its swell's.
         *
         * @param waves The waves.
         * @param amplitudes Each direction's amplitude.
         * @param seed What picks its directions' offsets.
         * @param windSpeed The wind that raised them, in meters a second, for their whitecaps; 0
         *     for none.
         * @param swell The swell's waves, none for no swell.
         * @param swellAmplitudes Each direction's share of the swell.
         * @return The climate.
         */
        static Climate of(
                @NonNull WaveMath.Waves waves,
                double[] amplitudes,
                long seed,
                double windSpeed,
                @NonNull WaveMath.Waves swell,
                double[] swellAmplitudes) {
            final double[] offsets = new double[WaveMath.DIRECTIONS];
            for (int b = 0; b < offsets.length; ++b) {
                offsets[b] =
                        WaveMath.LONG_PROFILE_LENGTH * WaveMath.unitHash(seed + WaveMath.WAVES, b);
            }
            final double[] missing = new double[WaveMath.LAYERS];
            for (int layer = 0; layer < missing.length; ++layer) {
                missing[layer] = WaveMath.missingSlopeVariance(waves, layer);
            }
            final WaveMath.Waves[] atDepths = new WaveMath.Waves[WaveMath.DEPTHS];
            final WaveMath.Waves[] swellAtDepths = new WaveMath.Waves[WaveMath.DEPTHS];
            for (int level = 0; level < atDepths.length; ++level) {
                atDepths[level] = WaveMath.atDepth(waves, WaveMath.DEPTH_LEVELS[level]);
                swellAtDepths[level] = WaveMath.atDepth(swell, WaveMath.DEPTH_LEVELS[level]);
            }
            final int[] levels = WaveMath.levelsUsed(atDepths);
            final int[] swellLevels = WaveMath.levelsUsed(swellAtDepths);
            for (int level = 0; level < levels.length; ++level) {
                levels[level] = Math.max(levels[level], swellLevels[level]);
            }
            return new Climate(
                    waves,
                    amplitudes,
                    offsets,
                    missing,
                    atDepths,
                    levels,
                    WaveMath.foamJacobian(waves, windSpeed),
                    swellAmplitudes,
                    swellAtDepths);
        }
    }

    /** The shader. */
    @NonNull private final ShaderVulkan shader;

    /** The shader that fills the wave profiles. */
    @NonNull private final ShaderVulkan wavesShader;

    /** The waves pass's pipeline layout and pipeline, VK_NULL_HANDLE until set up. */
    private long wavesLayout = VK_NULL_HANDLE;

    private long wavesPipeline = VK_NULL_HANDLE;

    /** Each frame in flight's climates, waves and profiles, or null before its first waves. */
    private final SharedBuffer[] climateBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    private final SharedBuffer[] sampleBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    private final SharedBuffer[] profileBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** The winds the tiles' climates come from, by climate. */
    private final List<Wind> winds = new ArrayList<>();

    /**
     * The climates, in step with {@link #winds}, then the ripples' last, whose amplitudes come from
     * the wave grid.
     */
    private final List<Climate> climates = new ArrayList<>();

    /** The ripples disturbances start, as a climate. */
    private final Climate ripples;

    /** The wave amplitude grid around the camera. */
    @NonNull private final WaveGrid grid;

    /** This frame's disturbances, a scratch list. */
    private final List<WaterRegistry.Disturbance> disturbances = new ArrayList<>();

    /** This frame's wave paints, reused. */
    private final List<WaterRegistry.WavePaint> paints = new ArrayList<>();

    /** Each tile's climate, in step with {@link #tiles}, -1 for still water. */
    private final List<Integer> tileClimates = new ArrayList<>();

    /** When the stage first drew water, for the waves' time, or 0 before. */
    private long startNanos;

    /** Whether running out of climates was logged, so it is logged once. */
    private boolean climatesFullLogged;

    /** The scene stage, for its matrices' set. */
    @NonNull private final SceneRender sceneRender;

    /** The light stage, for its inputs' set. */
    @NonNull private final LightRender lightRender;

    /** The pipeline layout, VK_NULL_HANDLE until set up. */
    private long pipelineLayout = VK_NULL_HANDLE;

    /**
     * The surface's pipelines, and the gate's, the surface's depth alone, by variant: {@link
     * #VARIANT_SWELL} and {@link #VARIANT_WIND_BLEND} compile code in that only some scenes need,
     * VK_NULL_HANDLE until set up. Compiled in but unused, the swell's code cost the surface about
     * 5% and the winds' blend about 20%.
     */
    private final long[] pipelines = new long[VARIANTS];

    /**
     * Ultra quality's pipelines, which trace what the surface mirrors, by variant; VK_NULL_HANDLE
     * until Ultra is first on, then kept until cleanup.
     */
    private final long[] tracedPipelines = new long[VARIANTS];

    /** Whether Ultra quality's pipelines failed to build, so they aren't tried every frame. */
    private boolean tracedFailed;

    /** Ultra quality's surface shaders. */
    private static final String TRACED_VERTEX_SHADER = "shaders/water.vert";

    private static final String TRACED_FRAGMENT_SHADER = "shaders/ultra/water_traced.frag";

    private final long[] gatePipelines = new long[VARIANTS];

    /** A variant's bit: a climate drawn has a swell. */
    private static final int VARIANT_SWELL = 1;

    /** A variant's bit: tiles drawn blend their waves with a neighbor's different wind. */
    private static final int VARIANT_WIND_BLEND = 2;

    /** How many variants there are. */
    private static final int VARIANTS = 4;

    /** Whether any of the climates drawn has a swell. */
    private boolean swellDrawn;

    /** Whether any tile drawn blends its waves with a neighbor's different wind. */
    private boolean windBlendDrawn;

    /**
     * The specialization constants that compile the swell's code in, and the winds' blend's, see
     * {@code water.glsl}.
     */
    private static final int SWELL_CONSTANT_ID = 0;

    private static final int WIND_BLEND_CONSTANT_ID = 1;

    /** The frame number {@link #prepare} last got ready, and what it worked out for it. */
    private long preparedFrame = -1;

    private int preparedWidth;
    private int preparedHeight;
    private double preparedSeconds;
    private float preparedPixelAngle;
    private final Vector3d preparedCamera = new Vector3d();

    /**
     * How many of each frame in flight's indices are the surfaces', drawn first; the sides' come
     * after, drawn over a copy of the scene with the surfaces, so water shows through them, then
     * the open tiles' coarser levels.
     */
    private final int[] surfaceIndexCounts = new int[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** How many of each frame in flight's indices are the sides', after the surfaces'. */
    private final int[] sideIndexCounts = new int[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /**
     * Each frame in flight's draws of the tiles' surfaces, one a tile the observer may see, at its
     * level of detail, or null before its first water.
     */
    private final SharedBuffer[] drawBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** How many draws each frame in flight's draw buffer holds. */
    private final int[] drawCounts = new int[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** Each drawn tile's lowest and highest surface, in the world, for culling. */
    private float[] tileHeights = new float[0];

    /** The observer's projection times view, and its frustum's planes in render space. */
    private final Matrix4f projectionView = new Matrix4f();

    private final float[] planes = new float[FrustumPlanes.FLOATS];

    /** Scratch for culling a tile: its box's middle and half its size, in render space. */
    private final Vector3f boxCenter = new Vector3f();

    private final Vector3f boxExtents = new Vector3f();

    /**
     * How far waves may move the surface from its rest, in meters, which culling allows for: a
     * gale's crests and the choppy waves' sideways push.
     */
    private static final float WAVE_REACH = 16;

    /**
     * How far from the observer a tile's cells are drawn in full, in meters: past it, each doubling
     * of the distance doubles the cells' size, on open tiles, see {@link WaterMesh#LEVELS}.
     */
    private static final double FULL_DETAIL_DISTANCE = 96;

    /** Each frame in flight's surface vertices, or null before its first water. */
    private final SharedBuffer[] vertexBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** Which version of the tiles each frame's vertices hold, -1 for none. */
    private final long[] vertexVersions = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** Each frame in flight's surface indices, or null before its first water. */
    private final SharedBuffer[] indexBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** How many indices each frame's buffer holds. */
    private final int[] indexCounts = new int[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** Each frame in flight's tile list, or null before its first water. */
    private final SharedBuffer[] tileBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** The tiles, as of {@link #version}. */
    private final List<WaterTile> tiles = new ArrayList<>();

    /** Each tile's optics, in step with {@link #tiles}. */
    private final List<WaterMath.Optics> optics = new ArrayList<>();

    /** The tiles across each drawn tile's edges, see {@link WaterNeighbors#find}. */
    private int[] neighbors = new int[0];

    /** The drawn tiles' blend flags, see {@link Built#blends}. */
    private int[] blends = new int[0];

    /** A tile's flag: its optics blend with its neighbors'. */
    private static final int BLEND_OPTICS = 1;

    /** A tile's flag: its waves blend with its neighbors', their winds differing. */
    private static final int BLEND_WAVES = 2;

    /** The version of the tiles drawn, -1 for none. */
    private long version = -1;

    /**
     * The tiles' version last taken from the registry to build, -1 for none, which may be newer
     * than {@link #version} while it builds.
     */
    private long seenVersion = -1;

    /** A scratch list the registry's tiles are copied into. */
    private final List<WaterTile> seenTiles = new ArrayList<>();

    /** The drawn tiles' surfaces and sides, built once for every frame in flight. */
    private WaterMesh.Mesh mesh;

    /** What each one meter cell of the drawn tiles holds, for the wave grid. */
    private WaterMesh.CellData cellData = WaterMesh.CellData.EMPTY;

    /**
     * Builds the tiles' surfaces and cell data, used again for every version so streamed lakes
     * don't allocate a new set of large arrays each time. Used on the water mesh thread, one build
     * at a time; given back what is replaced on the render thread.
     */
    private final WaterMesh meshBuilder = new WaterMesh();

    /** The build of the newest tiles under way, or null. Render thread. */
    private CompletableFuture<Built> building;

    /**
     * Builds the tiles' meshes and cell data off the render thread, so tiles coming and going, as
     * in a world streamed around the camera, don't stall frames; made on first use.
     */
    private ExecutorService builder;

    /**
     * The tiles' climates: each tile's, -1 for still water, and the winds they come from.
     *
     * @param tileClimates Each tile's climate.
     * @param winds The winds, by climate.
     * @param overflowed Whether more winds were found than {@link #MAX_CLIMATES}.
     */
    private record Climates(
            @NonNull List<Integer> tileClimates, @NonNull List<Wind> winds, boolean overflowed) {}

    /**
     * A version of the tiles, built and ready to draw.
     *
     * @param version The tiles' version.
     * @param tiles The tiles.
     * @param climates Their climates.
     * @param mesh Their surfaces and sides.
     * @param cells What each one meter cell they cover holds.
     * @param neighbors The tiles across each one's edges, see {@link WaterNeighbors#find}.
     * @param blends Each one's blend flags: {@link #BLEND_OPTICS} if its optics blend with its
     *     neighbors', {@link #BLEND_WAVES} if its waves do, see {@link WaterNeighbors#blends}.
     */
    private record Built(
            long version,
            @NonNull List<WaterTile> tiles,
            @NonNull Climates climates,
            WaterMesh.@NonNull Mesh mesh,
            WaterMesh.@NonNull CellData cells,
            int @NonNull [] neighbors,
            int @NonNull [] blends) {}

    /**
     * Set up the stage.
     *
     * @param shader The water shader.
     * @param wavesShader The compute shader that fills the wave profiles.
     * @param waveletsShader The compute shader that steps the wave amplitude grid.
     * @param sceneRender The scene stage, whose matrices' set the shader reads.
     * @param lightRender The light stage, whose inputs' set the shader reads.
     */
    public WaterRender(
            @NonNull ShaderVulkan shader,
            @NonNull ShaderVulkan wavesShader,
            @NonNull ShaderVulkan waveletsShader,
            @NonNull SceneRender sceneRender,
            @NonNull LightRender lightRender) {
        this.shader = shader;
        this.wavesShader = wavesShader;
        grid = new WaveGrid(waveletsShader);
        final double[] everyWay = new double[WaveMath.DIRECTIONS];
        Arrays.fill(everyWay, 1);
        ripples = Climate.of(WaveletMath.ripples(RIPPLE_SEED), everyWay, RIPPLE_SEED, 0);
        climates.add(ripples);
        this.sceneRender = sceneRender;
        this.lightRender = lightRender;
        Arrays.fill(vertexVersions, -1);
    }

    @Override
    public void initialize(@NonNull VulkanState state) {
        log.debug("Initializing water render");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);
            VkPushConstantRange.Buffer ranges = VkPushConstantRange.calloc(1, stack);
            ranges.get(0)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(pushSize(state));
            final long[] setLayouts = {
                lightRender.getDescriptorSetLayout(),
                state.bindlessTextures.getDescriptorSetLayout(),
                sceneRender.getDescriptorSetLayout(),
                state.environment.getSetLayout(),
                state.fogVolume.getReadSetLayout()
            };
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical,
                            VkPipelineLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pSetLayouts(stack.longs(setLayouts))
                                    .pPushConstantRanges(ranges),
                            null,
                            longOutput));
            pipelineLayout = longOutput.get(0);
            for (int variant = 0; variant < VARIANTS; ++variant) {
                pipelines[variant] = createPipeline(state, stack, shader, false, variant);
                gatePipelines[variant] = createPipeline(state, stack, shader, true, variant);
            }

            VkPushConstantRange.Buffer wavesRanges = VkPushConstantRange.calloc(1, stack);
            wavesRanges
                    .get(0)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT)
                    .offset(0)
                    .size(ShaderBindings.Water.WAVES_CONSTANTS_SIZE);
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical,
                            VkPipelineLayoutCreateInfo.calloc(stack)
                                    .sType$Default()
                                    .pPushConstantRanges(wavesRanges),
                            null,
                            longOutput));
            wavesLayout = longOutput.get(0);
            VkComputePipelineCreateInfo.Buffer infos = VkComputePipelineCreateInfo.calloc(1, stack);
            infos.get(0).sType$Default().stage(wavesShader.shaderStages.get(0)).layout(wavesLayout);
            checkError(
                    vkCreateComputePipelines(
                            state.device.logical, VK_NULL_HANDLE, infos, null, longOutput));
            wavesPipeline = longOutput.get(0);
        }
        grid.initialize(state);
    }

    @Override
    public void cleanup(@NonNull VulkanState state) {
        // The mesh builder ends before anything it could hand over is freed
        if (builder != null) {
            ThreadStops.stop(builder, ThreadStops.STOP_WAIT, "water mesh builder");
            builder = null;
        }
        for (SharedBuffer[] buffers :
                new SharedBuffer[][] {
                    vertexBuffers,
                    indexBuffers,
                    drawBuffers,
                    tileBuffers,
                    climateBuffers,
                    sampleBuffers,
                    profileBuffers
                }) {
            for (int i = 0; i < buffers.length; ++i) {
                if (buffers[i] != null) {
                    SharedBuffer.free(buffers[i], state);
                    buffers[i] = null;
                }
            }
        }
        Arrays.fill(vertexVersions, -1);
        building = null;
        seenVersion = version;
        for (int variant = 0; variant < VARIANTS; ++variant) {
            vkDestroyPipeline(state.device.logical, pipelines[variant], null);
            pipelines[variant] = VK_NULL_HANDLE;
            vkDestroyPipeline(state.device.logical, gatePipelines[variant], null);
            gatePipelines[variant] = VK_NULL_HANDLE;
            vkDestroyPipeline(state.device.logical, tracedPipelines[variant], null);
            tracedPipelines[variant] = VK_NULL_HANDLE;
        }
        vkDestroyPipelineLayout(state.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
        grid.cleanup(state);
        vkDestroyPipeline(state.device.logical, wavesPipeline, null);
        wavesPipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(state.device.logical, wavesLayout, null);
        wavesLayout = VK_NULL_HANDLE;
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final int frame = state.frameIndex;
        final PerFrameData frameData = state.perFrameData[frame];
        if (preparedFrame != state.frameNumber) {
            return;
        }
        final int width = preparedWidth;
        final int height = preparedHeight;
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[frame];
        final TextureInfoVulkan color = frameData.sceneColor;
        final TextureInfoVulkan depth = frameData.gBuffer.depth();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // What lies behind the water is drawn: the gate opens for what is in front of it
            clearGate(commandBuffer, frameData, width, height, stack);
            copyBehind(commandBuffer, frameData, width, height, false, stack);

            // By address, as the struct wrappers would be made every frame
            final long colorAttachment =
                    Commands.renderingAttachment(
                            stack,
                            color.view,
                            VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                            VK_ATTACHMENT_LOAD_OP_LOAD,
                            VK_ATTACHMENT_STORE_OP_STORE);
            final long depthAttachment =
                    Commands.renderingAttachment(
                            stack,
                            depth.view,
                            VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL,
                            VK_ATTACHMENT_LOAD_OP_LOAD,
                            VK_ATTACHMENT_STORE_OP_STORE);
            Commands.beginRendering(
                    commandBuffer, stack, width, height, colorAttachment, depthAttachment);
            TranslucentRender.setViewport(commandBuffer, width, height, stack);
            bindSurface(commandBuffer, state, frameData, pipelines[variant()], stack);
            // The surfaces: from above, water only ever has its own water under it
            drawSurfaces(commandBuffer, frame);
            vkCmdEndRendering(commandBuffer);
            final int sides = sideIndexCounts[frame];
            if (sides > 0) {
                // The sides: over a copy of the scene with the surfaces drawn, so a side shows the
                // water behind it, the sea, a pool below, as well as the ground and the sky
                copyBehind(commandBuffer, frameData, width, height, true, stack);
                Commands.beginRendering(
                        commandBuffer, stack, width, height, colorAttachment, depthAttachment);
                TranslucentRender.setViewport(commandBuffer, width, height, stack);
                bindSurface(commandBuffer, state, frameData, pipelines[variant()], stack);
                vkCmdDrawIndexed(commandBuffer, sides, 1, surfaceIndexCounts[frame], 0, 0);
                vkCmdEndRendering(commandBuffer);
            }

            // Read only again, as the transparency passes and filters expect it
            Commands.imageBarrier(
                    commandBuffer,
                    depth.texture,
                    VK_IMAGE_ASPECT_DEPTH_BIT,
                    VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                            | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                    VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                            | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT
                            | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                            | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT
                            | VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        }
    }

    /**
     * Get the frame ready to draw the water: its tiles, vertices, climates and waves, and the wave
     * grid's step. Records the profiles' fill and the step.
     *
     * @param scene The scene.
     * @param sceneTarget What the scene is drawn into.
     * @param state The Vulkan state.
     * @param renderConfig What is drawn.
     * @return Whether there is water to draw.
     */
    private boolean prepare(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        if (scene == null || renderConfig == null || !renderConfig.world()) {
            return false;
        }
        final long now = scene.getWaterRegistry().snapshotIfChanged(seenVersion, seenTiles);
        if (now != seenVersion && building == null) {
            seenVersion = now;
            final List<WaterTile> snapshot = List.copyOf(seenTiles);
            if (builder == null) {
                builder =
                        ThreadStops.track(
                                Executors.newSingleThreadExecutor(
                                        runnable -> {
                                            final Thread thread =
                                                    new Thread(runnable, "Water mesh");
                                            thread.setDaemon(true);
                                            return thread;
                                        }));
            }
            building = CompletableFuture.supplyAsync(() -> build(now, snapshot), builder);
        }
        // The first tiles are waited for, so water shows from the first frame; later ones are
        // swapped in once built, the last ones drawn meanwhile
        if (building != null && (building.isDone() || mesh == null)) {
            final CompletableFuture<Built> done = building;
            building = null;
            try {
                apply(done.join());
            } catch (CompletionException e) {
                log.error("Building the water's surfaces failed", e.getCause());
            }
        }
        if (tiles.isEmpty()) {
            return false;
        }
        final int frame = state.frameIndex;
        if (vertexVersions[frame] != version) {
            writeVertices(state, frame);
            vertexVersions[frame] = version;
        }
        final int width = Math.min(sceneTarget.width(), state.realSize.width());
        final int height = Math.min(sceneTarget.height(), state.realSize.height());
        if (indexCounts[frame] == 0 || width <= 0 || height <= 0) {
            return false;
        }
        final long nanos = System.nanoTime();
        if (startNanos == 0) {
            startNanos = nanos;
        }
        final double seconds = (nanos - startNanos) / NANOS_PER_SECOND;
        writeTiles(state, frame, scene);
        writeClimates(state, frame, scene.getCamera().getPosition(), seconds);
        final float pixelAngle =
                2 / (Math.abs(scene.getProjection().getProjectionMatrix().m11()) * height);

        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[frame];
        scene.getWaterRegistry().takeDisturbances(WaveletMath.MAX_DISTURBANCES, disturbances);
        scene.getWaterRegistry().takePaints(WaveletMath.MAX_PAINTS, paints);
        final Vector3dc camera = scene.getCamera().getPosition();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // The profiles first: the grid's step reads them for where crests break
            fillProfiles(commandBuffer, frame, stack);
            grid.step(
                    commandBuffer,
                    state,
                    frame,
                    camera,
                    version,
                    cellDataSupplier,
                    disturbances,
                    climateBuffers[frame].deviceAddress,
                    paints,
                    profileBuffers[frame].deviceAddress,
                    state.particlePool,
                    stack);
        }
        preparedFrame = state.frameNumber;
        preparedWidth = width;
        preparedHeight = height;
        preparedSeconds = seconds;
        preparedPixelAngle = pixelAngle;
        preparedCamera.set(camera);
        return true;
    }

    /**
     * How big the surface's push constants are: with room for Ultra quality's geometry on devices
     * that can trace rays, which all allow that much.
     *
     * @param state The Vulkan state.
     * @return The size in bytes.
     */
    private static int pushSize(@NonNull VulkanState state) {
        return state.device.physical != null && state.device.physical.rayTracing
                ? ShaderBindings.Water.TRACED_PUSH_CONSTANTS_SIZE
                : ShaderBindings.Water.PUSH_CONSTANTS_SIZE;
    }

    /**
     * Make Ultra quality's pipelines the first time they are wanted: their shaders compile then, a
     * hitch on turning Ultra on rather than a cost for every start.
     *
     * @param state The Vulkan state.
     * @param stack The stack to allocate on.
     * @return Whether they are ready, false if they failed to build.
     */
    private boolean ensureTraced(@NonNull VulkanState state, @NonNull MemoryStack stack) {
        if (tracedPipelines[0] != VK_NULL_HANDLE) {
            return true;
        }
        if (tracedFailed) {
            return false;
        }
        ShaderVulkan traced = null;
        try {
            traced =
                    new ShaderVulkan(
                            List.of(
                                    new ShaderVulkan.ShaderModuleData(
                                            TRACED_VERTEX_SHADER,
                                            ShaderVulkan.Type.VERTEX,
                                            ShaderVulkan.Location.BUNDLED),
                                    new ShaderVulkan.ShaderModuleData(
                                            TRACED_FRAGMENT_SHADER,
                                            ShaderVulkan.Type.FRAGMENT,
                                            ShaderVulkan.Location.BUNDLED)),
                            state);
            for (int variant = 0; variant < VARIANTS; ++variant) {
                tracedPipelines[variant] = createPipeline(state, stack, traced, false, variant);
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not build the traced water, it reflects the sky map alone", e);
            tracedFailed = true;
            for (int variant = 0; variant < VARIANTS; ++variant) {
                vkDestroyPipeline(state.device.logical, tracedPipelines[variant], null);
                tracedPipelines[variant] = VK_NULL_HANDLE;
            }
            return false;
        } finally {
            if (traced != null) {
                traced.free();
            }
        }
    }

    /**
     * The push constants the surface's shaders share, for this frame.
     *
     * @param state The Vulkan state.
     * @param frameData The frame's images.
     * @param topLevel This frame's top level structure for Ultra quality's reflections, 0 for none.
     * @return The constants.
     */
    private ByteBuffer constants(
            @NonNull VulkanState state, @NonNull PerFrameData frameData, long topLevel) {
        final int frame = state.frameIndex;
        final ByteBuffer constants = Commands.cleared(KEPT_CONSTANTS_2);
        constants.putLong(
                ShaderBindings.Water.PUSH_CONSTANT_TILES_OFFSET, tileBuffers[frame].deviceAddress);
        constants.putLong(
                ShaderBindings.Water.PUSH_CONSTANT_CLIMATES_OFFSET,
                climateBuffers[frame].deviceAddress);
        constants.putLong(
                ShaderBindings.Water.PUSH_CONSTANT_PROFILES_OFFSET,
                profileBuffers[frame].deviceAddress);
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_PIXEL_ANGLE_OFFSET, preparedPixelAngle);
        constants.putLong(ShaderBindings.Water.PUSH_CONSTANT_GRID_OFFSET, grid.currentAddress());
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_GRID_CORNER_OFFSET,
                (float) (grid.getCornerX() * WaveletMath.CELL_SIZE - preparedCamera.x()));
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_GRID_CORNER_OFFSET + Float.BYTES,
                (float) (grid.getCornerZ() * WaveletMath.CELL_SIZE - preparedCamera.z()));
        constants.putInt(ShaderBindings.Water.PUSH_CONSTANT_GRID_CELL_OFFSET, grid.getCornerX());
        constants.putInt(
                ShaderBindings.Water.PUSH_CONSTANT_GRID_CELL_OFFSET + Integer.BYTES,
                grid.getCornerZ());
        constants.putInt(
                ShaderBindings.Water.PUSH_CONSTANT_RIPPLE_CLIMATE_OFFSET, climates.size() - 1);
        constants.putInt(ShaderBindings.Water.PUSH_CONSTANT_GRID_ON_OFFSET, 1);
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_WAVE_TIME_OFFSET,
                (float) (preparedSeconds % WaveMath.FLOW_CYCLE));
        constants.putInt(ShaderBindings.Water.PUSH_CONSTANT_FRAME_OFFSET, (int) state.frameNumber);
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_SHEET_TIME_OFFSET,
                (float) (preparedSeconds % WaveMath.SHEET_TIME_PERIOD));
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_CAMERA_WRAP_OFFSET,
                (float)
                        (preparedCamera.x()
                                - WaveMath.PATTERN_WRAP
                                        * Math.floor(preparedCamera.x() / WaveMath.PATTERN_WRAP)));
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_CAMERA_WRAP_OFFSET + Float.BYTES,
                (float)
                        (preparedCamera.z()
                                - WaveMath.PATTERN_WRAP
                                        * Math.floor(preparedCamera.z() / WaveMath.PATTERN_WRAP)));
        constants.putInt(
                ShaderBindings.Water.PUSH_CONSTANT_UNDER_WATER_OFFSET,
                WaterVolume.isUnderWater(tiles, preparedCamera) ? 1 : 0);
        constants.putFloat(ShaderBindings.Water.PUSH_CONSTANT_SCREEN_SIZE_OFFSET, preparedWidth);
        constants.putFloat(
                ShaderBindings.Water.PUSH_CONSTANT_SCREEN_SIZE_OFFSET + Float.BYTES,
                preparedHeight);
        constants.putInt(
                ShaderBindings.Water.PUSH_CONSTANT_BEHIND_COLOR_OFFSET,
                frameData.waterBehindColor.bindlessIndex);
        constants.putInt(
                ShaderBindings.Water.PUSH_CONSTANT_BEHIND_DEPTH_OFFSET,
                frameData.waterBehindDepth.bindlessIndex);
        constants.putFloat(ShaderBindings.Water.PUSH_CONSTANT_ROUGHNESS_OFFSET, CALM_ROUGHNESS);
        if (topLevel != 0) {
            UltraLighting.putGeometry(
                    state,
                    topLevel,
                    MemoryUtil.memSlice(
                            constants,
                            ShaderBindings.Water.TRACED_GEOMETRY_OFFSET,
                            UltraLighting.GEOMETRY_SIZE));
            constants.putInt(
                    ShaderBindings.Water.TRACED_LIGHT_ROOT_OFFSET,
                    state.perFrameData[state.frameIndex].lightTreeRoot);
        }
        return MemoryUtil.memSlice(constants, 0, pushSize(state));
    }

    /**
     * Bind what the surface's pipelines read: their sets and constants, vertices and indices.
     *
     * @param commandBuffer The command buffer.
     * @param state The Vulkan state.
     * @param frameData The frame's images.
     * @param layerPipeline The pipeline.
     * @param stack The stack to allocate on.
     */
    private void bindSurface(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull PerFrameData frameData,
            long layerPipeline,
            @NonNull MemoryStack stack) {
        final int frame = state.frameIndex;
        // With Ultra, the pipeline that traces what the surface mirrors, for the colored draws;
        // the gate draws depth alone
        final long topLevel =
                state.ultra == null || layerPipeline != pipelines[variant()]
                        ? 0
                        : state.ultra.getTopLevel().address(state.frameIndex);
        final boolean traced = topLevel != 0 && ensureTraced(state, stack);
        vkCmdBindPipeline(
                commandBuffer,
                VK_PIPELINE_BIND_POINT_GRAPHICS,
                traced ? tracedPipelines[variant()] : layerPipeline);
        KEPT_SETS[0] = lightRender.getDescriptorSet(frame);
        KEPT_SETS[1] = state.bindlessTextures.getDescriptorSet();
        KEPT_SETS[2] = sceneRender.getDescriptorSet(frame);
        KEPT_SETS[3] = state.environment.getSet();
        KEPT_SETS[4] = state.fogVolume.getReadSet();
        Commands.bindDescriptorSets(
                commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0, KEPT_SETS);
        vkCmdPushConstants(
                commandBuffer,
                pipelineLayout,
                VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT,
                0,
                constants(state, frameData, traced ? topLevel : 0));
        Commands.bindVertexBuffer(commandBuffer, 0, vertexBuffers[frame].buffer, 0);
        vkCmdBindIndexBuffer(commandBuffer, indexBuffers[frame].buffer, 0, VK_INDEX_TYPE_UINT32);
    }

    /**
     * Draw the gate, see {@link PerFrameData#waterGate}: the water's depth when there is water,
     * else 0, then read only for the transparent stages.
     *
     * @param scene The scene.
     * @param sceneTarget What the scene is drawn into.
     * @param state The Vulkan state.
     * @param renderConfig What is drawn.
     */
    private void drawGate(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState state,
            RenderConfig renderConfig) {
        final PerFrameData frameData = state.perFrameData[state.frameIndex];
        final boolean water = prepare(scene, sceneTarget, state, renderConfig);
        frameData.waterGated = water;
        final int width =
                water ? preparedWidth : Math.min(sceneTarget.width(), state.realSize.width());
        final int height =
                water ? preparedHeight : Math.min(sceneTarget.height(), state.realSize.height());
        final VkCommandBuffer commandBuffer = state.commandBuffersGraphics[state.frameIndex];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            gateBarrier(commandBuffer, frameData, true, stack);
            VkRenderingAttachmentInfo depthAttachment =
                    VkRenderingAttachmentInfo.calloc(stack)
                            .sType$Default()
                            .imageView(frameData.waterGate.view)
                            .imageLayout(VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL)
                            .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                            .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            depthAttachment.clearValue().depthStencil().depth(water ? 1 : 0);
            vkCmdBeginRendering(
                    commandBuffer,
                    Commands.renderArea(
                                    VkRenderingInfo.calloc(stack).sType$Default(),
                                    Math.max(width, 1),
                                    Math.max(height, 1))
                            .layerCount(1)
                            .pDepthAttachment(depthAttachment));
            if (water) {
                TranslucentRender.setViewport(commandBuffer, width, height, stack);
                bindSurface(commandBuffer, state, frameData, gatePipelines[variant()], stack);
                final int frame = state.frameIndex;
                drawSurfaces(commandBuffer, frame);
                if (sideIndexCounts[frame] > 0) {
                    vkCmdDrawIndexed(
                            commandBuffer,
                            sideIndexCounts[frame],
                            1,
                            surfaceIndexCounts[frame],
                            0,
                            0);
                }
            }
            vkCmdEndRendering(commandBuffer);
            gateBarrier(commandBuffer, frameData, false, stack);
        }
    }

    /**
     * Clear the gate to 0, so the transparent stages draw everything in front of the water.
     *
     * @param commandBuffer The command buffer.
     * @param frameData The frame's images.
     * @param width The drawn width, in pixels.
     * @param height The drawn height.
     * @param stack The stack to allocate on.
     */
    private static void clearGate(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull PerFrameData frameData,
            int width,
            int height,
            @NonNull MemoryStack stack) {
        gateBarrier(commandBuffer, frameData, true, stack);
        VkRenderingAttachmentInfo depthAttachment =
                VkRenderingAttachmentInfo.calloc(stack)
                        .sType$Default()
                        .imageView(frameData.waterGate.view)
                        .imageLayout(VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL)
                        .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        depthAttachment.clearValue().depthStencil().depth(0);
        vkCmdBeginRendering(
                commandBuffer,
                Commands.renderArea(VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                        .layerCount(1)
                        .pDepthAttachment(depthAttachment));
        vkCmdEndRendering(commandBuffer);
        gateBarrier(commandBuffer, frameData, false, stack);
    }

    /**
     * Move the gate between being drawn and being read by the transparent stages.
     *
     * @param commandBuffer The command buffer.
     * @param frameData The frame's images.
     * @param toDraw Whether it is about to be drawn, rather than read.
     * @param stack The stack to allocate on.
     */
    private static void gateBarrier(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull PerFrameData frameData,
            boolean toDraw,
            @NonNull MemoryStack stack) {
        final long tests =
                VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT;
        final long attachment =
                VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT
                        | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT;
        final long barrier = Commands.imageBarriers(stack, 1);
        if (toDraw) {
            // Whatever it held before: last frame's, or what the transparent stages read
            SceneRender.imageBarrier(
                    Commands.barrierAt(barrier, 0),
                    frameData.waterGate.texture,
                    VK_IMAGE_ASPECT_DEPTH_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    tests,
                    attachment,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL);
        } else {
            SceneRender.imageBarrier(
                    Commands.barrierAt(barrier, 0),
                    frameData.waterGate.texture,
                    VK_IMAGE_ASPECT_DEPTH_BIT,
                    tests,
                    VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        }
        Commands.pipelineImageBarriers(commandBuffer, barrier, 1, stack);
    }

    /**
     * The stage that draws the water's depth into the gate, see {@link PerFrameData#waterGate},
     * before the transparent stages draw what lies behind the water: it gets the frame ready for
     * the water stage too.
     *
     * @return The stage.
     */
    public RenderStage getGate() {
        return gate;
    }

    /** See {@link #getGate}. */
    private final RenderStage gate =
            new RenderStage() {
                @Override
                public void render(
                        Scene scene,
                        @NonNull SceneTarget sceneTarget,
                        @NonNull VulkanState state,
                        RenderConfig renderConfig) {
                    drawGate(scene, sceneTarget, state, renderConfig);
                }

                @Override
                public String name() {
                    return "WaterGate";
                }
            };

    /**
     * Build a version of the tiles: their climates, surfaces and cell data. On the water mesh
     * thread.
     *
     * @param version The tiles' version.
     * @param list The tiles.
     * @return The build.
     */
    private Built build(long version, @NonNull List<WaterTile> list) {
        final Climates found = findClimates(list);
        final int[] neighbors = WaterNeighbors.find(list);
        return new Built(
                version,
                list,
                found,
                meshBuilder.mesh(list),
                meshBuilder.cellData(list, found.tileClimates()),
                neighbors,
                blendFlags(list, neighbors, found.tileClimates()));
    }

    /**
     * Draw a built version of the tiles from now on. Render thread.
     *
     * @param built The build.
     */
    private void apply(@NonNull Built built) {
        version = built.version();
        tiles.clear();
        tiles.addAll(built.tiles());
        optics.clear();
        for (WaterTile tile : tiles) {
            optics.add(WaterMath.optics(tile.body()));
        }
        neighbors = built.neighbors();
        tileHeights = new float[2 * tiles.size()];
        for (int i = 0; i < tiles.size(); ++i) {
            final WaterTile tile = tiles.get(i);
            float low = Float.POSITIVE_INFINITY;
            float high = Float.NEGATIVE_INFINITY;
            for (float height : tile.heights()) {
                low = Math.min(low, height);
                high = Math.max(high, height);
            }
            tileHeights[2 * i] = (float) tile.origin().y() + low;
            tileHeights[2 * i + 1] = (float) tile.origin().y() + high;
        }
        blends = built.blends();
        windBlendDrawn = false;
        for (int flags : blends) {
            windBlendDrawn |= (flags & BLEND_WAVES) != 0;
        }
        // What was drawn goes back to be filled by the next build: nothing reads it after this
        if (mesh != null) {
            meshBuilder.recycle(mesh);
        }
        meshBuilder.recycle(cellData);
        mesh = built.mesh();
        cellData = built.cells();
        useClimates(built.climates());
    }

    /**
     * Each tile's level of detail this frame, by its distance from the observer: full detail within
     * {@link #FULL_DETAIL_DISTANCE}, one level coarser for each doubling past it, as far as the
     * tile has levels.
     *
     * @param from The observer's world position.
     * @return Each tile's level.
     */
    private int[] pickLevels(@NonNull Vector3dc from) {
        // Kept while the tiles are the same, as this runs every frame
        int[] tileLevels = tileLevelScratch;
        if (tileLevels.length != tiles.size()) {
            tileLevels = new int[tiles.size()];
            tileLevelScratch = tileLevels;
        }
        final int[] meshLevels = mesh.levels();
        for (int i = 0; i < tiles.size(); ++i) {
            final WaterTile tile = tiles.get(i);
            final double lowX = tile.origin().x();
            final double lowZ = tile.origin().z();
            final double dx =
                    Math.max(
                            0,
                            Math.max(
                                    lowX - from.x(),
                                    from.x() - (lowX + tile.cellsX() * (double) tile.cellSize())));
            final double dy =
                    Math.max(
                            0,
                            Math.max(
                                    tileHeights[2 * i] - from.y(),
                                    from.y() - tileHeights[2 * i + 1]));
            final double dz =
                    Math.max(
                            0,
                            Math.max(
                                    lowZ - from.z(),
                                    from.z() - (lowZ + tile.cellsZ() * (double) tile.cellSize())));
            final double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            int level = 0;
            if (distance >= FULL_DETAIL_DISTANCE) {
                level =
                        Math.min(
                                WaterMesh.LEVELS - 1,
                                1
                                        + (int)
                                                Math.floor(
                                                        Math.log(distance / FULL_DETAIL_DISTANCE)
                                                                / Math.log(2)));
            }
            while (level > 0 && meshLevels[(i * WaterMesh.LEVELS + level) * 2 + 1] == 0) {
                --level;
            }
            tileLevels[i] = level;
        }
        return tileLevels;
    }

    /**
     * Write this frame's draws of the tiles' surfaces: one a tile whose box, grown by how far waves
     * move the surface, the observer's frustum touches, at its level of detail.
     *
     * @param state The Vulkan state.
     * @param frame The frame in flight.
     * @param camera The camera's world position, render space's origin.
     * @param tileLevels Each tile's level, see {@link #pickLevels}.
     */
    private void writeDraws(
            @NonNull VulkanState state,
            int frame,
            @NonNull Vector3dc camera,
            int @NonNull [] tileLevels) {
        final long bytes = Math.max(1L, tiles.size()) * ShaderBindings.Water.DRAW_INDEXED_SIZE;
        if (drawBuffers[frame] == null) {
            drawBuffers[frame] =
                    SharedBuffer.allocate(bytes, state, VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT);
        }
        drawBuffers[frame].ensureCapacity(bytes, state);
        final long address = drawBuffers[frame].allocationInfo.pMappedData();
        final int[] meshLevels = mesh.levels();
        int draws = 0;
        for (int i = 0; i < tiles.size(); ++i) {
            final WaterTile tile = tiles.get(i);
            final float halfX = tile.cellsX() * tile.cellSize() / 2;
            final float halfZ = tile.cellsZ() * tile.cellSize() / 2;
            final float low = tileHeights[2 * i];
            final float high = tileHeights[2 * i + 1];
            boxCenter.set(
                    (float) (tile.origin().x() - camera.x()) + halfX,
                    (float) ((low + high) / 2.0 - camera.y()),
                    (float) (tile.origin().z() - camera.z()) + halfZ);
            boxExtents.set(halfX + WAVE_REACH, (high - low) / 2 + WAVE_REACH, halfZ + WAVE_REACH);
            final int at = (i * WaterMesh.LEVELS + tileLevels[i]) * 2;
            if (meshLevels[at + 1] == 0
                    || !FrustumPlanes.boxInside(planes, boxCenter, boxExtents)) {
                continue;
            }
            final long draw = address + (long) draws * ShaderBindings.Water.DRAW_INDEXED_SIZE;
            MemoryUtil.memPutInt(draw, meshLevels[at + 1]);
            MemoryUtil.memPutInt(draw + Integer.BYTES, 1);
            MemoryUtil.memPutInt(draw + 2L * Integer.BYTES, meshLevels[at]);
            MemoryUtil.memPutInt(draw + 3L * Integer.BYTES, 0);
            MemoryUtil.memPutInt(draw + 4L * Integer.BYTES, 0);
            ++draws;
        }
        drawCounts[frame] = draws;
    }

    /**
     * Draw this frame's tiles' surfaces, see {@link #writeDraws}, with the surface's pipeline and
     * buffers bound.
     *
     * @param commandBuffer The command buffer.
     * @param frame The frame in flight.
     */
    private void drawSurfaces(@NonNull VkCommandBuffer commandBuffer, int frame) {
        if (drawCounts[frame] > 0) {
            vkCmdDrawIndexedIndirect(
                    commandBuffer,
                    drawBuffers[frame].buffer,
                    0,
                    drawCounts[frame],
                    ShaderBindings.Water.DRAW_INDEXED_SIZE);
        }
    }

    /**
     * Which pipeline variant this frame's climates and tiles need.
     *
     * @return The variant, see {@link #pipelines}.
     */
    private int variant() {
        return (swellDrawn ? VARIANT_SWELL : 0) | (windBlendDrawn ? VARIANT_WIND_BLEND : 0);
    }

    /**
     * Each tile's blend flags: whether different water lies beside it, and a different wind.
     *
     * @param list The tiles.
     * @param neighbors Their neighbors, see {@link WaterNeighbors#find}.
     * @param tileClimates Each one's climate, -1 for still water.
     * @return The flags, {@link #BLEND_OPTICS} and {@link #BLEND_WAVES}.
     */
    private static int[] blendFlags(
            @NonNull List<WaterTile> list,
            int @NonNull [] neighbors,
            @NonNull List<Integer> tileClimates) {
        final boolean[] optics = WaterNeighbors.blends(list, neighbors);
        final boolean[] waves =
                WaterNeighbors.blends(
                        neighbors, (a, b) -> tileClimates.get(a).equals(tileClimates.get(b)));
        final int[] flags = new int[list.size()];
        for (int i = 0; i < flags.length; ++i) {
            flags[i] = (optics[i] ? BLEND_OPTICS : 0) | (waves[i] ? BLEND_WAVES : 0);
        }
        return flags;
    }

    /**
     * Find the winds the tiles' waves come from, one climate each, and which each tile has. Still
     * water has none, and past {@link #MAX_CLIMATES} winds tiles are drawn still.
     *
     * @param list The tiles.
     * @return The climates.
     */
    private static Climates findClimates(@NonNull List<WaterTile> list) {
        final List<Wind> found = new ArrayList<>();
        final List<Integer> each = new ArrayList<>(list.size());
        boolean overflowed = false;
        for (WaterTile tile : list) {
            if (!tile.body().hasWaves()) {
                each.add(-1);
                continue;
            }
            final Wind wind =
                    new Wind(
                            tile.body().windSpeed(),
                            tile.body().windDirection(),
                            tile.body().fetch(),
                            tile.body().swell());
            int index = found.indexOf(wind);
            if (index < 0 && found.size() < MAX_CLIMATES) {
                found.add(wind);
                index = found.size() - 1;
            } else if (index < 0) {
                overflowed = true;
            }
            each.add(index);
        }
        return new Climates(each, found, overflowed);
    }

    /**
     * Use the drawn tiles' climates, making the winds' climates again if the winds changed.
     *
     * @param found The climates.
     */
    private void useClimates(@NonNull Climates found) {
        if (found.overflowed() && !climatesFullLogged) {
            climatesFullLogged = true;
            log.warn("More than {} winds over water; the rest is drawn still", MAX_CLIMATES);
        }
        tileClimates.clear();
        tileClimates.addAll(found.tileClimates());
        if (!found.winds().equals(winds)) {
            winds.clear();
            winds.addAll(found.winds());
            climates.clear();
            for (int i = 0; i < winds.size(); ++i) {
                climates.add(Climate.of(winds.get(i), WAVE_SEED + i * (long) WaveMath.WAVES));
            }
            climates.add(ripples);
            swellDrawn = false;
            for (Climate climate : climates) {
                swellDrawn |= climate.swellAtDepths()[0].wavenumbers().length > 0;
            }
        }
    }

    /**
     * Write this frame's climates and their waves' phases now: each direction's amplitude and where
     * the camera stands along its profile, worked out in doubles so it stays precise far out.
     *
     * @param state The Vulkan state.
     * @param frame The frame in flight.
     * @param camera The camera's position.
     * @param seconds The waves' time.
     */
    private void writeClimates(
            @NonNull VulkanState state, int frame, @NonNull Vector3dc camera, double seconds) {
        final int count = Math.max(1, climates.size());
        climateBuffers[frame] =
                ensure(
                        state,
                        climateBuffers[frame],
                        (long) count * ShaderBindings.Water.CLIMATE_SIZE,
                        false);
        sampleBuffers[frame] =
                ensure(
                        state,
                        sampleBuffers[frame],
                        (long) count
                                * WaveMath.DEPTHS
                                * WaveMath.WAVES
                                * ShaderBindings.Water.WAVE_SAMPLE_SIZE,
                        false);
        profileBuffers[frame] =
                ensure(
                        state,
                        profileBuffers[frame],
                        LONG_PROFILES_BYTES
                                + (long) count
                                        * WaveMath.DEPTHS
                                        * WaveMath.DIRECTIONS
                                        * WaveMath.LAYERS
                                        * WaveMath.PROFILE_SAMPLES
                                        * ShaderBindings.Water.PROFILE_SAMPLE_SIZE,
                        true);
        final long climateAddress = climateBuffers[frame].allocationInfo.pMappedData();
        final long sampleAddress = sampleBuffers[frame].allocationInfo.pMappedData();
        MemoryUtil.memSet(
                sampleAddress,
                0,
                (long) count
                        * WaveMath.DEPTHS
                        * WaveMath.WAVES
                        * ShaderBindings.Water.WAVE_SAMPLE_SIZE);
        for (int c = 0; c < climates.size(); ++c) {
            final Climate climate = climates.get(c);
            final long at = climateAddress + (long) c * ShaderBindings.Water.CLIMATE_SIZE;
            for (int b = 0; b < WaveMath.DIRECTIONS; ++b) {
                final double angle = 2 * Math.PI * b / WaveMath.DIRECTIONS;
                final double along =
                        camera.x() * Math.cos(angle)
                                + camera.z() * Math.sin(angle)
                                + climate.offsets()[b];
                // Kept to the long profiles' length, a whole number of the short ones'
                final double wrapped =
                        along
                                - WaveMath.LONG_PROFILE_LENGTH
                                        * Math.floor(along / WaveMath.LONG_PROFILE_LENGTH);
                MemoryUtil.memPutFloat(
                        at + ShaderBindings.Water.CLIMATE_AMPLITUDES + (long) b * Float.BYTES,
                        (float) climate.amplitudes()[b]);
                MemoryUtil.memPutFloat(
                        at + ShaderBindings.Water.CLIMATE_OFFSETS + (long) b * Float.BYTES,
                        (float) wrapped);
                MemoryUtil.memPutFloat(
                        at + ShaderBindings.Water.CLIMATE_SWELL + (long) b * Float.BYTES,
                        (float) climate.swellAmplitudes()[b]);
            }
            for (int layer = 0; layer < WaveMath.LAYERS; ++layer) {
                MemoryUtil.memPutFloat(
                        at
                                + ShaderBindings.Water.CLIMATE_MISSING_VARIANCE
                                + (long) layer * Float.BYTES,
                        (float) climate.missingVariance()[layer]);
            }
            double peak = 0;
            for (double amplitude : climate.amplitudes()) {
                peak = Math.max(peak, amplitude);
            }
            MemoryUtil.memPutFloat(at + ShaderBindings.Water.CLIMATE_PEAK, (float) peak);
            MemoryUtil.memPutFloat(
                    at + ShaderBindings.Water.CLIMATE_FOAM_JACOBIAN,
                    (float) climate.foamJacobian());
            MemoryUtil.memPutFloat(
                    at + ShaderBindings.Water.CLIMATE_JACOBIAN_VARIANCE,
                    (float) WaveMath.jacobianVariance(climate.waves(), 0));
            MemoryUtil.memPutFloat(
                    at + ShaderBindings.Water.CLIMATE_JACOBIAN_VARIANCE + Float.BYTES,
                    (float)
                            WaveMath.jacobianVariance(
                                    climate.waves(), WaveMath.LAYER_CUTOFFS[WaveMath.LAYERS - 1]));
            MemoryUtil.memPutInt(
                    at + ShaderBindings.Water.CLIMATE_HAS_SWELL,
                    climate.swellAtDepths()[0].wavenumbers().length > 0 ? 1 : 0);
            for (int level = 0; level < WaveMath.DEPTHS; ++level) {
                MemoryUtil.memPutInt(
                        at + ShaderBindings.Water.CLIMATE_LEVELS + (long) level * Integer.BYTES,
                        climate.levels()[level]);
                if (climate.levels()[level] != level) {
                    continue;
                }
                final long depthClimate =
                        sampleAddress
                                + ((long) c * WaveMath.DEPTHS + level)
                                        * WaveMath.WAVES
                                        * ShaderBindings.Water.WAVE_SAMPLE_SIZE;
                final WaveMath.Waves waves = climate.atDepths()[level];
                for (int i = 0; i < waves.wavenumbers().length; ++i) {
                    writeWave(depthClimate, waves.slot(i), waves, i, seconds);
                }
                final WaveMath.Waves swell = climate.swellAtDepths()[level];
                for (int i = 0; i < swell.wavenumbers().length; ++i) {
                    writeWave(depthClimate, WaveMath.SWELL_SLOT + i, swell, i, seconds);
                }
            }
        }
    }

    /**
     * Write one wave's sample for the profiles' pass: its wavenumber, amplitude, phase now and
     * wavelength.
     *
     * @param depthClimate Where a climate's depth's samples start.
     * @param slot Its place among them.
     * @param waves Its waves.
     * @param index Which of them.
     * @param seconds The waves' time.
     */
    private static void writeWave(
            long depthClimate, int slot, @NonNull WaveMath.Waves waves, int index, double seconds) {
        final long sample = depthClimate + (long) slot * ShaderBindings.Water.WAVE_SAMPLE_SIZE;
        final double k = waves.wavenumbers()[index];
        MemoryUtil.memPutFloat(sample, (float) k);
        MemoryUtil.memPutFloat(sample + Float.BYTES, (float) waves.amplitudes()[index]);
        MemoryUtil.memPutFloat(
                sample + 2 * Float.BYTES, (float) WaveMath.phaseAt(waves, index, seconds));
        MemoryUtil.memPutFloat(sample + 3 * Float.BYTES, (float) (2 * Math.PI / k));
    }

    /**
     * Fill this frame's climates' profiles, for the surface to read.
     *
     * @param commandBuffer The command buffer.
     * @param frame The frame in flight.
     * @param stack The stack to allocate on.
     */
    private void fillProfiles(
            @NonNull VkCommandBuffer commandBuffer, int frame, @NonNull MemoryStack stack) {
        if (climates.isEmpty()) {
            return;
        }
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, wavesPipeline);
        final ByteBuffer constants = Commands.cleared(KEPT_CONSTANTS);
        constants.putLong(
                ShaderBindings.Water.WAVES_SAMPLES_OFFSET, sampleBuffers[frame].deviceAddress);
        constants.putLong(
                ShaderBindings.Water.WAVES_PROFILES_OFFSET, profileBuffers[frame].deviceAddress);
        constants.putLong(
                ShaderBindings.Water.WAVES_CLIMATES_OFFSET, climateBuffers[frame].deviceAddress);
        constants.putInt(ShaderBindings.Water.WAVES_COUNT_OFFSET, WaveMath.WAVES);
        // The long profiles, the swells' if any climate has one, then the short ones
        final int lastPass = swellDrawn ? WAVES_SWELL_PASS : WAVES_LONG_PASS;
        for (int pass = WAVES_LONG_PASS; pass <= lastPass; ++pass) {
            constants.putInt(ShaderBindings.Water.WAVES_LONG_OFFSET, pass);
            vkCmdPushConstants(
                    commandBuffer, wavesLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
            vkCmdDispatch(
                    commandBuffer,
                    WaveMath.LONG_PROFILE_SAMPLES / WaveMath.WORKGROUP_SIZE,
                    climates.size() * WaveMath.DEPTHS * WaveMath.DIRECTIONS,
                    1);
        }
        constants.putInt(ShaderBindings.Water.WAVES_LONG_OFFSET, 0);
        vkCmdPushConstants(commandBuffer, wavesLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, constants);
        vkCmdDispatch(
                commandBuffer,
                WaveMath.PROFILE_SAMPLES / WaveMath.WORKGROUP_SIZE,
                climates.size() * WaveMath.DEPTHS * WaveMath.DIRECTIONS,
                1);
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT
                        | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                        | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
    }

    /**
     * A buffer of at least a size, made or grown as needed, in the same kind of memory. What it
     * held is lost when it grows.
     *
     * @param state The Vulkan state.
     * @param buffer The buffer so far, or null.
     * @param bytes The size needed.
     * @param deviceLocal Whether only the GPU uses it.
     * @return The buffer.
     */
    private static SharedBuffer ensure(
            @NonNull VulkanState state, SharedBuffer buffer, long bytes, boolean deviceLocal) {
        if (buffer == null) {
            return deviceLocal
                    ? SharedBuffer.allocateDeviceLocal(
                            bytes, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT)
                    : SharedBuffer.allocate(bytes, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        }
        if (!deviceLocal) {
            buffer.ensureCapacity(bytes, state);
            return buffer;
        }
        return bytes <= buffer.allocationInfo.size()
                ? buffer
                : grownDeviceLocal(state, buffer, bytes);
    }

    /**
     * Replace a buffer only the GPU uses with a bigger one, a power of two in size so it settles
     * quickly. Growing it as a shared buffer would move it to memory the CPU can map, which is
     * slower for the GPU.
     *
     * @param state The Vulkan state.
     * @param buffer The buffer, freed once frames in flight are done with it.
     * @param bytes The size needed.
     * @return The new buffer.
     */
    private static SharedBuffer grownDeviceLocal(
            @NonNull VulkanState state, @NonNull SharedBuffer buffer, long bytes) {
        state.deferFree(() -> SharedBuffer.free(buffer, state));
        return SharedBuffer.allocateDeviceLocal(
                Long.highestOneBit(bytes - 1) << 1, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
    }

    /**
     * Copy the scene's color and depth, as the light and skybox stages left them, for the water to
     * see through, and leave the scene's color ready to draw on and its depth to write.
     *
     * @param commandBuffer The command buffer.
     * @param frameData This frame's data.
     * @param width The width drawn, in pixels.
     * @param height The height drawn, in pixels.
     * @param depthWritten Whether the water has just written the depth, as an attachment, rather
     *     than it being read only.
     * @param stack The stack to allocate on.
     */
    private static void copyBehind(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull PerFrameData frameData,
            int width,
            int height,
            boolean depthWritten,
            @NonNull MemoryStack stack) {
        final TextureInfoVulkan color = frameData.sceneColor;
        final TextureInfoVulkan depth = frameData.gBuffer.depth();
        final TextureInfoVulkan behindColor = frameData.waterBehindColor;
        final TextureInfoVulkan behindDepth = frameData.waterBehindDepth;
        final long before = Commands.imageBarriers(stack, 4);
        SceneRender.imageBarrier(
                Commands.barrierAt(before, 0),
                color.texture,
                VK_IMAGE_ASPECT_COLOR_BIT,
                VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COPY_BIT,
                VK_ACCESS_2_TRANSFER_READ_BIT,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        SceneRender.imageBarrier(
                Commands.barrierAt(before, 1),
                depth.texture,
                VK_IMAGE_ASPECT_DEPTH_BIT,
                VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT
                        | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                depthWritten ? VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT : VK_ACCESS_2_NONE,
                VK_PIPELINE_STAGE_2_COPY_BIT,
                VK_ACCESS_2_TRANSFER_READ_BIT,
                depthWritten
                        ? VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL
                        : VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        for (int i = 0; i < 2; ++i) {
            SceneRender.imageBarrier(
                    Commands.barrierAt(before, 2 + i),
                    i == 0 ? behindColor.texture : behindDepth.texture,
                    i == 0 ? VK_IMAGE_ASPECT_COLOR_BIT : VK_IMAGE_ASPECT_DEPTH_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        }
        Commands.pipelineImageBarriers(commandBuffer, before, 4, stack);

        for (int i = 0; i < 2; ++i) {
            final int aspect = i == 0 ? VK_IMAGE_ASPECT_COLOR_BIT : VK_IMAGE_ASPECT_DEPTH_BIT;
            // By address, as the usual lambdas capture the aspect and make views each frame
            final long region = stack.ncalloc(VkImageCopy.ALIGNOF, 1, VkImageCopy.SIZEOF);
            org.lwjgl.vulkan.VkImageSubresourceLayers.naspectMask(
                    region + VkImageCopy.SRCSUBRESOURCE, aspect);
            org.lwjgl.vulkan.VkImageSubresourceLayers.nlayerCount(
                    region + VkImageCopy.SRCSUBRESOURCE, 1);
            org.lwjgl.vulkan.VkImageSubresourceLayers.naspectMask(
                    region + VkImageCopy.DSTSUBRESOURCE, aspect);
            org.lwjgl.vulkan.VkImageSubresourceLayers.nlayerCount(
                    region + VkImageCopy.DSTSUBRESOURCE, 1);
            org.lwjgl.vulkan.VkExtent3D.nwidth(region + VkImageCopy.EXTENT, width);
            org.lwjgl.vulkan.VkExtent3D.nheight(region + VkImageCopy.EXTENT, height);
            org.lwjgl.vulkan.VkExtent3D.ndepth(region + VkImageCopy.EXTENT, 1);
            nvkCmdCopyImage(
                    commandBuffer,
                    i == 0 ? color.texture : depth.texture,
                    VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                    i == 0 ? behindColor.texture : behindDepth.texture,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    1,
                    region);
        }

        final long after = Commands.imageBarriers(stack, 4);
        SceneRender.imageBarrier(
                Commands.barrierAt(after, 0),
                color.texture,
                VK_IMAGE_ASPECT_COLOR_BIT,
                VK_PIPELINE_STAGE_2_COPY_BIT,
                VK_ACCESS_2_NONE,
                VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        SceneRender.imageBarrier(
                Commands.barrierAt(after, 1),
                depth.texture,
                VK_IMAGE_ASPECT_DEPTH_BIT,
                VK_PIPELINE_STAGE_2_COPY_BIT,
                VK_ACCESS_2_NONE,
                VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT
                        | VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL);
        for (int i = 0; i < 2; ++i) {
            SceneRender.imageBarrier(
                    Commands.barrierAt(after, 2 + i),
                    i == 0 ? behindColor.texture : behindDepth.texture,
                    i == 0 ? VK_IMAGE_ASPECT_COLOR_BIT : VK_IMAGE_ASPECT_DEPTH_BIT,
                    VK_PIPELINE_STAGE_2_COPY_BIT,
                    VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
        }
        Commands.pipelineImageBarriers(commandBuffer, after, 4, stack);
    }

    /**
     * Copy the drawn tiles' surfaces into this frame's buffers: two triangles for each cell that
     * holds water, each corner at its height, relative to its tile's corner, built once for every
     * frame in flight, see {@link #build}.
     *
     * @param state The Vulkan state.
     * @param frame The frame in flight.
     */
    private void writeVertices(@NonNull VulkanState state, int frame) {
        indexCounts[frame] = mesh.indexCount();
        surfaceIndexCounts[frame] = mesh.surfaceIndexCount();
        sideIndexCounts[frame] = mesh.sideIndexCount();
        if (mesh.indexCount() == 0) {
            return;
        }
        final long bytes = (long) mesh.count() * ShaderBindings.Water.VERTEX_SIZE;
        SharedBuffer buffer = vertexBuffers[frame];
        if (buffer == null) {
            buffer = SharedBuffer.allocate(bytes, state, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
            vertexBuffers[frame] = buffer;
        }
        buffer.ensureCapacity(bytes, state);
        MemoryUtil.memFloatBuffer(
                        buffer.allocationInfo.pMappedData(), mesh.count() * WaterMesh.VERTEX_FLOATS)
                .put(mesh.vertices(), 0, mesh.count() * WaterMesh.VERTEX_FLOATS);
        final long indexBytes = (long) mesh.indexCount() * Integer.BYTES;
        SharedBuffer indices = indexBuffers[frame];
        if (indices == null) {
            indices = SharedBuffer.allocate(indexBytes, state, VK_BUFFER_USAGE_INDEX_BUFFER_BIT);
            indexBuffers[frame] = indices;
        }
        indices.ensureCapacity(indexBytes, state);
        MemoryUtil.memIntBuffer(indices.allocationInfo.pMappedData(), mesh.indexCount())
                .put(mesh.indices(), 0, mesh.indexCount());
    }

    /**
     * Write this frame's tile list: each tile's corner relative to the camera, and its optics.
     *
     * @param state The Vulkan state.
     * @param frame The frame in flight.
     * @param scene The scene, whose camera the tiles are placed relative to and whose observer
     *     culls them and picks their levels of detail.
     */
    private void writeTiles(@NonNull VulkanState state, int frame, @NonNull Scene scene) {
        final Vector3dc camera = scene.getCamera().getPosition();
        final Observer observer = scene.getObserver();
        observer.getProjectionMatrix().mul(observer.getViewMatrix(), projectionView);
        FrustumPlanes.extract(projectionView, observer.getPosition(), camera, planes);
        final int[] tileLevels = pickLevels(observer.getPosition());
        writeDraws(state, frame, camera, tileLevels);
        final long bytes = (long) tiles.size() * ShaderBindings.Water.TILE_SIZE;
        SharedBuffer buffer = tileBuffers[frame];
        if (buffer == null) {
            buffer = SharedBuffer.allocate(bytes, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
            tileBuffers[frame] = buffer;
        }
        buffer.ensureCapacity(bytes, state);
        final long address = buffer.allocationInfo.pMappedData();
        for (int index = 0; index < tiles.size(); ++index) {
            final long at = address + (long) index * ShaderBindings.Water.TILE_SIZE;
            final Vector3dc origin = tiles.get(index).origin();
            MemoryUtil.memPutFloat(at, (float) (origin.x() - camera.x()));
            MemoryUtil.memPutFloat(at + Float.BYTES, (float) (origin.y() - camera.y()));
            MemoryUtil.memPutFloat(at + 2 * Float.BYTES, (float) (origin.z() - camera.z()));
            MemoryUtil.memPutFloat(at + 3 * Float.BYTES, tileClimates.get(index));
            final WaterTile tile = tiles.get(index);
            MemoryUtil.memPutFloat(
                    at + ShaderBindings.Water.TILE_WIDTH_X, tile.cellsX() * tile.cellSize());
            MemoryUtil.memPutFloat(
                    at + ShaderBindings.Water.TILE_WIDTH_Z, tile.cellsZ() * tile.cellSize());
            for (int edge = 0; edge < WaterNeighbors.EDGES; ++edge) {
                MemoryUtil.memPutInt(
                        at + ShaderBindings.Water.TILE_NEIGHBORS + (long) edge * Integer.BYTES,
                        neighbors[index * WaterNeighbors.EDGES + edge]);
            }
            MemoryUtil.memPutFloat(at + ShaderBindings.Water.TILE_BLENDS, blends[index]);
            MemoryUtil.memPutFloat(at + ShaderBindings.Water.TILE_LEVEL, tileLevels[index]);
            MemoryUtil.memPutFloat(at + ShaderBindings.Water.TILE_CELL_SIZE, tile.cellSize());
            final WaterMath.Optics tileOptics = optics.get(index);
            for (int channel = 0; channel < WaterMath.CHANNELS; ++channel) {
                final long offset = (long) channel * Float.BYTES;
                MemoryUtil.memPutFloat(
                        at + ShaderBindings.Water.TILE_ABSORPTION + offset,
                        (float) tileOptics.absorption()[channel]);
                MemoryUtil.memPutFloat(
                        at + ShaderBindings.Water.TILE_SCATTERING + offset,
                        (float) tileOptics.scattering()[channel]);
                MemoryUtil.memPutFloat(
                        at + ShaderBindings.Water.TILE_BACKSCATTERING + offset,
                        (float) tileOptics.backscattering()[channel]);
            }
        }
    }

    /**
     * Create the pipeline: water cells as triangles, both sides, depth tested and written, drawn
     * over the scene's color.
     *
     * @param state The Vulkan state.
     * @param stack The stack to allocate on.
     * @param shader The shaders, {@link #shader} or Ultra quality's.
     * @param depthOnly Whether for the gate: the vertex shader alone, writing only depth.
     * @param variant Which code to compile in, {@link #VARIANT_SWELL} and {@link
     *     #VARIANT_WIND_BLEND}.
     * @return The VkPipeline.
     */
    private long createPipeline(
            @NonNull VulkanState state,
            @NonNull MemoryStack stack,
            @NonNull ShaderVulkan shader,
            boolean depthOnly,
            int variant) {
        int count = 0;
        for (int i = 0; i < shader.shaderModules.length; ++i) {
            if (!depthOnly || shader.shaderStages.get(i).stage() == VK_SHADER_STAGE_VERTEX_BIT) {
                ++count;
            }
        }
        VkPipelineShaderStageCreateInfo.Buffer stages =
                VkPipelineShaderStageCreateInfo.calloc(count, stack);
        int added = 0;
        for (int i = 0; i < shader.shaderModules.length; ++i) {
            if (!depthOnly || shader.shaderStages.get(i).stage() == VK_SHADER_STAGE_VERTEX_BIT) {
                stages.get(added++).set(shader.shaderStages.get(i));
            }
        }
        VkSpecializationMapEntry.Buffer entries = VkSpecializationMapEntry.calloc(2, stack);
        entries.get(0).constantID(SWELL_CONSTANT_ID).offset(0).size(Integer.BYTES);
        entries.get(1).constantID(WIND_BLEND_CONSTANT_ID).offset(Integer.BYTES).size(Integer.BYTES);
        final ByteBuffer data = stack.malloc(2 * Integer.BYTES);
        data.putInt(0, (variant & VARIANT_SWELL) != 0 ? 1 : 0);
        data.putInt(Integer.BYTES, (variant & VARIANT_WIND_BLEND) != 0 ? 1 : 0);
        VkSpecializationInfo specialization =
                VkSpecializationInfo.calloc(stack).pMapEntries(entries).pData(data);
        for (int i = 0; i < count; ++i) {
            stages.get(i).pSpecializationInfo(specialization);
        }
        VkVertexInputBindingDescription.Buffer bindings =
                VkVertexInputBindingDescription.calloc(1, stack);
        bindings.get(0)
                .binding(0)
                .stride(ShaderBindings.Water.VERTEX_SIZE)
                .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
        VkVertexInputAttributeDescription.Buffer attributes =
                VkVertexInputAttributeDescription.calloc(6, stack);
        attributes
                .get(4)
                .binding(0)
                .location(4)
                .format(VK_FORMAT_R32G32_SFLOAT)
                .offset(WaterMesh.FLOW_FLOAT * Float.BYTES);
        attributes
                .get(5)
                .binding(0)
                .location(5)
                .format(VK_FORMAT_R32_SFLOAT)
                .offset(WaterMesh.DEPTH_FLOAT * Float.BYTES);
        attributes
                .get(2)
                .binding(0)
                .location(2)
                .format(VK_FORMAT_R32_SFLOAT)
                .offset(WaterMesh.CALM_FLOAT * Float.BYTES);
        attributes
                .get(3)
                .binding(0)
                .location(3)
                .format(VK_FORMAT_R32G32_SFLOAT)
                .offset(WaterMesh.NORMAL_FLOAT * Float.BYTES);
        attributes.get(0).binding(0).location(0).format(VK_FORMAT_R32G32B32_SFLOAT).offset(0);
        attributes.get(1).binding(0).location(1).format(VK_FORMAT_R32_UINT).offset(3 * Float.BYTES);
        VkPipelineColorBlendAttachmentState.Buffer blend =
                VkPipelineColorBlendAttachmentState.calloc(1, stack);
        blend.get(0)
                .blendEnable(false)
                .colorWriteMask(
                        VK_COLOR_COMPONENT_R_BIT
                                | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT
                                | VK_COLOR_COMPONENT_A_BIT);
        VkGraphicsPipelineCreateInfo.Buffer infos = VkGraphicsPipelineCreateInfo.calloc(1, stack);
        infos.get(0)
                .sType$Default()
                .pNext(
                        VkPipelineRenderingCreateInfo.calloc(stack)
                                .sType$Default()
                                .pColorAttachmentFormats(
                                        depthOnly
                                                ? null
                                                : stack.ints(
                                                        PipelineManagerVulkan.SCENE_COLOR_FORMAT))
                                .depthAttachmentFormat(PipelineManagerVulkan.DEPTH_FORMAT))
                .stageCount(count)
                .pStages(stages)
                .pVertexInputState(
                        VkPipelineVertexInputStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .pVertexBindingDescriptions(bindings)
                                .pVertexAttributeDescriptions(attributes))
                .pInputAssemblyState(
                        VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST))
                .pViewportState(
                        VkPipelineViewportStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .viewportCount(1)
                                .scissorCount(1))
                .pRasterizationState(
                        VkPipelineRasterizationStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .polygonMode(VK_POLYGON_MODE_FILL)
                                .cullMode(VK_CULL_MODE_NONE)
                                .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                                .lineWidth(1.0f))
                .pMultisampleState(
                        VkPipelineMultisampleStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT))
                .pDepthStencilState(
                        VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .depthTestEnable(true)
                                .depthWriteEnable(true)
                                .depthCompareOp(VK_COMPARE_OP_LESS))
                .pColorBlendState(
                        VkPipelineColorBlendStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .pAttachments(depthOnly ? null : blend))
                .pDynamicState(
                        VkPipelineDynamicStateCreateInfo.calloc(stack)
                                .sType$Default()
                                .pDynamicStates(
                                        stack.ints(
                                                VK_DYNAMIC_STATE_VIEWPORT,
                                                VK_DYNAMIC_STATE_SCISSOR)))
                .layout(pipelineLayout)
                .renderPass(VK_NULL_HANDLE);
        LongBuffer longOutput = stack.callocLong(1);
        checkError(
                vkCreateGraphicsPipelines(
                        state.device.logical, VK_NULL_HANDLE, infos, null, longOutput));
        return longOutput.get(0);
    }

    /** Kept descriptor sets, filled each frame; only read while recording. */
    private static final long[] KEPT_SETS = new long[5];

    /** Kept for constants: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_CONSTANTS =
            Commands.keptBuffer(ShaderBindings.Water.WAVES_CONSTANTS_SIZE);

    /** Kept for constants: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_CONSTANTS_2 =
            Commands.keptBuffer(ShaderBindings.Water.TRACED_PUSH_CONSTANTS_SIZE);

    /** Each tile's level this frame, kept. Render thread. */
    private int[] tileLevelScratch = new int[0];

    /** Hands the wave grid the water's cells, kept rather than made each frame. */
    private final java.util.function.Supplier<WaterMesh.CellData> cellDataSupplier = () -> cellData;
}
