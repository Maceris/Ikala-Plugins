package com.ikalagaming.graphics.vulkan.stages;

import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.graph.TaaMath;
import com.ikalagaming.graphics.scene.MediumRegistry;
import com.ikalagaming.graphics.scene.MediumVolume;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.vulkan.Commands;
import com.ikalagaming.graphics.vulkan.ComputePass;
import com.ikalagaming.graphics.vulkan.FogVolume;
import com.ikalagaming.graphics.vulkan.ParticleMath;
import com.ikalagaming.graphics.vulkan.ParticlePool;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.SharedBuffer;
import com.ikalagaming.graphics.vulkan.VoxelOitMath;
import com.ikalagaming.graphics.vulkan.VulkanState;
import com.ikalagaming.graphics.vulkan.WaterVolume;
import com.ikalagaming.graphics.vulkan.ultra.UltraLighting;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Fills and integrates the fog volume, see {@link FogVolume}, {@code fog_inject.comp} and {@code
 * fog_integrate.comp}. Run by {@link LightRender} once it has written the light stage's inputs,
 * which the injection lights the fog with, before it lights the scene through the fog.
 */
@Slf4j
public class FogRender {

    /** Threads along each side of a workgroup's tiles. */
    private static final int WORKGROUP_SIZE = 8;

    /** How many of the light stage's sets the injection is given, before the fog's own. */
    private static final int LIGHT_SETS = 4;

    /**
     * Where the injection's push constants keep last frame's view from this frame's render space,
     * which takes in the camera's move.
     */
    private static final int INJECT_TO_PREVIOUS_OFFSET = 0;

    /** Where they keep last frame's projection's terms: m00, m11, m20 and m21. */
    private static final int INJECT_PREVIOUS_PROJECTION_OFFSET = 16 * Float.BYTES;

    /** Where they keep the tiles used. */
    private static final int INJECT_TILES_OFFSET =
            INJECT_PREVIOUS_PROJECTION_OFFSET + 4 * Float.BYTES;

    /** Where they keep the drawn area. */
    private static final int INJECT_SCREEN_OFFSET = INJECT_TILES_OFFSET + 2 * Integer.BYTES;

    /** Where they keep this frame's jitter within each froxel, across, down and in depth. */
    private static final int INJECT_JITTER_OFFSET = INJECT_SCREEN_OFFSET + 2 * Float.BYTES;

    /** Where they keep how much of the frames before is kept. */
    private static final int INJECT_HISTORY_OFFSET = INJECT_JITTER_OFFSET + 3 * Float.BYTES;

    /** Where they keep last frame's slices' log scale. */
    private static final int INJECT_PREVIOUS_LOG_SCALE_OFFSET = INJECT_HISTORY_OFFSET + Float.BYTES;

    /** Where they keep the address of this frame's medium volumes, 8 byte aligned. */
    private static final int INJECT_MEDIA_OFFSET =
            (int)
                    ((INJECT_PREVIOUS_LOG_SCALE_OFFSET + Float.BYTES + Long.BYTES - 1L)
                            / Long.BYTES
                            * Long.BYTES);

    /** The injection's push constants. */
    private static final int INJECT_CONSTANTS_SIZE = INJECT_MEDIA_OFFSET + Long.BYTES;

    /** Where Ultra quality's injection keeps the scene's geometry, see {@code RtGeometry}. */
    private static final int TRACED_GEOMETRY_OFFSET = INJECT_CONSTANTS_SIZE;

    /** Ultra quality's injection's push constants. */
    private static final int TRACED_INJECT_CONSTANTS_SIZE =
            TRACED_GEOMETRY_OFFSET + UltraLighting.GEOMETRY_SIZE;

    /** Ultra quality's injection's shader, see {@code ultra/fog_inject_traced.comp}. */
    private static final String TRACED_INJECT_SHADER = "shaders/ultra/fog_inject_traced.comp";

    /**
     * The size of the medium buffer's header, holding how many volumes follow, the particles' and
     * the water's, padded to vec4s, see {@code fog_inject.comp}.
     */
    private static final int MEDIA_HEADER_SIZE = 8 * Integer.BYTES;

    /** Where it holds the water map's address, see {@link WaterVolume}. */
    private static final int MEDIA_WATER_ADDRESS_OFFSET = 4 * Integer.BYTES;

    /** Where the media buffer's header says whether particles were splatted, an int. */
    private static final int MEDIA_PARTICLES_OFFSET = Integer.BYTES;

    /** Where it holds the particles' froxel values' address. */
    private static final int MEDIA_PARTICLE_ADDRESS_OFFSET = 2 * Integer.BYTES;

    /** Where the particles' address is in the froxel push constants. */
    private static final int FROXEL_POOL_OFFSET = 0;

    /** Where the froxel splat's push constants keep the drawn list, after the pool. */
    private static final int FROXEL_DRAWN_OFFSET = Long.BYTES;

    /** Where they keep the control buffer. */
    private static final int FROXEL_CONTROL_OFFSET = 2 * Long.BYTES;

    /** Where they keep the froxel values. */
    private static final int FROXEL_VALUES_OFFSET = 3 * Long.BYTES;

    /** Where they keep the anchor in render space, a vec3 on 16 bytes. */
    private static final int FROXEL_ANCHOR_OFFSET = 4 * Long.BYTES;

    /** Where they keep the slices' log scale. */
    private static final int FROXEL_LOG_SCALE_OFFSET = FROXEL_ANCHOR_OFFSET + 3 * Float.BYTES;

    /** Where they keep the tiles. */
    private static final int FROXEL_TILES_OFFSET = FROXEL_LOG_SCALE_OFFSET + Float.BYTES;

    /** Where they keep the drawn area. */
    private static final int FROXEL_SCREEN_OFFSET = FROXEL_TILES_OFFSET + 2 * Integer.BYTES;

    /** The froxel splat's push constants. */
    private static final int FROXEL_CONSTANTS_SIZE = FROXEL_SCREEN_OFFSET + 2 * Float.BYTES;

    /** Where the particle control buffer keeps the froxel splat's dispatch. */
    private static final int FROXEL_DISPATCH_OFFSET = ParticleMath.CONTROL_COUNTS + Integer.BYTES;

    /**
     * The size of one medium volume in the buffer: seven vec4s, the {@code MediumVolume} struct in
     * {@code media_shapes.glsl}.
     */
    public static final int MEDIUM_SIZE = 7 * 4 * Float.BYTES;

    /** The bytes in a vec4. */
    private static final long VEC4_SIZE = 4 * Float.BYTES;

    /**
     * How long noise drifts before its offset wraps, in seconds, so floats keep their precision.
     */
    private static final double NOISE_PERIOD_SECONDS = 4096;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /**
     * How much of the frames before each froxel keeps, as Frostbite does: about ten frames' worth
     * of jittered samples, which smooths the froxels' steps and shadow edges.
     */
    private static final float HISTORY_WEIGHT = 0.9f;

    /** How far the camera can move in a frame, in meters, before the frames before are dropped. */
    private static final double MAX_CAMERA_MOVE = 10;

    /** Jitter positions before they repeat. */
    private static final int JITTER_SAMPLES = 16;

    /** The Halton bases of the jitter across, down and in depth. */
    private static final int[] JITTER_BASES = {2, 3, 5};

    /** Where the inverse projection matrix is in the integration's push constants. */
    private static final int INTEGRATE_INVERSE_PROJECTION_OFFSET = 0;

    /** Where the integration's tiles go in its push constants, after a matrix. */
    private static final int INTEGRATE_TILES_OFFSET = 16 * Float.BYTES;

    /** Where its drawn area goes. */
    private static final int INTEGRATE_SCREEN_OFFSET = INTEGRATE_TILES_OFFSET + 2 * Integer.BYTES;

    /** Where its slices' log scale goes. */
    private static final int INTEGRATE_LOG_SCALE_OFFSET = INTEGRATE_SCREEN_OFFSET + 2 * Float.BYTES;

    /** The integration's push constants. */
    private static final int INTEGRATE_CONSTANTS_SIZE = INTEGRATE_LOG_SCALE_OFFSET + Float.BYTES;

    /** The injection's shader. */
    @NonNull private final ShaderVulkan injectShader;

    /** The integration's shader. */
    @NonNull private final ShaderVulkan integrateShader;

    /** The volumetric particles' splat's shader. */
    @NonNull private final ShaderVulkan froxelShader;

    /** The volumetric particles' splat. */
    private final ComputePass froxelPass = new ComputePass();

    /** The injection. */
    private final ComputePass injectPass = new ComputePass();

    /**
     * Ultra quality's injection, which traces shadow rays, not made until Ultra is first on; kept
     * from then until cleanup.
     */
    private final ComputePass tracedInjectPass = new ComputePass();

    /** Whether Ultra quality's injection failed to build, so it isn't tried every frame. */
    private boolean tracedInjectFailed;

    /** The light stage's own set's layout, for Ultra quality's injection. */
    private long lightSetLayout;

    /** The integration. */
    private final ComputePass integratePass = new ComputePass();

    /** Last frame's view, projection without jitter, camera, size and view distance. */
    private final Matrix4f previousView = new Matrix4f();

    private final Matrix4f previousProjection = new Matrix4f();
    private final Vector3d previousCamera = new Vector3d();
    private int previousWidth;
    private int previousHeight;
    private double previousViewDistance;

    /** The light stage's sets, then the injection's, as bound each frame; kept. */
    private final long[] boundInjectSets = new long[LIGHT_SETS + 1];

    /** Frames filled, for the jitter. */
    private long frames;

    /**
     * When the noise started drifting, from {@link System#nanoTime()}: shared, so Ultra's rays see
     * media's noise where the fog does.
     */
    private static final long NOISE_START = System.nanoTime();

    /** Each frame in flight's medium volumes, or null before its first. */
    private final SharedBuffer[] mediaBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** The medium volumes, a scratch list. */
    private final List<MediumVolume> media = new ArrayList<>();

    /** Scratch for a medium volume's rotation. */
    private final Quaternionf toLocal = new Quaternionf();

    /**
     * Set up the fog's passes.
     *
     * @param injectShader The injection's compute shader.
     * @param integrateShader The integration's compute shader.
     * @param froxelShader The volumetric particles' splat's compute shader.
     */
    public FogRender(
            @NonNull ShaderVulkan injectShader,
            @NonNull ShaderVulkan integrateShader,
            @NonNull ShaderVulkan froxelShader) {
        this.injectShader = injectShader;
        this.integrateShader = integrateShader;
        this.froxelShader = froxelShader;
    }

    /**
     * Create the pipelines.
     *
     * @param state The Vulkan state.
     * @param lightSetLayout The light stage's own set's layout, the injection's set 0.
     */
    public void initialize(@NonNull VulkanState state, long lightSetLayout) {
        log.debug("Initializing the fog");
        this.lightSetLayout = lightSetLayout;
        createInject(state, injectPass, injectShader, INJECT_CONSTANTS_SIZE);
        integratePass.create(
                state,
                integrateShader,
                INTEGRATE_CONSTANTS_SIZE,
                state.fogVolume.getIntegrateSetLayout());
        froxelPass.create(
                state,
                froxelShader,
                FROXEL_CONSTANTS_SIZE,
                lightSetLayout,
                state.bindlessTextures.getDescriptorSetLayout());
    }

    /**
     * Make Ultra quality's injection the first time it is wanted: its shader compiles then, a hitch
     * on turning Ultra on rather than a cost for every start.
     *
     * @param state The Vulkan state.
     * @return Whether it is ready, false if it failed to build.
     */
    private boolean ensureTracedInject(@NonNull VulkanState state) {
        if (tracedInjectPass.isCreated()) {
            return true;
        }
        if (tracedInjectFailed) {
            return false;
        }
        ShaderVulkan shader = null;
        try {
            shader = ShaderVulkan.bundled(state, TRACED_INJECT_SHADER);
            createInject(state, tracedInjectPass, shader, TRACED_INJECT_CONSTANTS_SIZE);
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not build the traced fog, it keeps the shadow maps alone", e);
            tracedInjectFailed = true;
            return false;
        } finally {
            if (shader != null) {
                shader.free();
            }
        }
    }

    /**
     * Make one of the injections, whose sets are the light stage's, then the fog's.
     *
     * @param state The Vulkan state.
     * @param pass The pass to make.
     * @param shader Its shader.
     * @param constantsSize The size of its push constants.
     */
    private void createInject(
            @NonNull VulkanState state,
            @NonNull ComputePass pass,
            @NonNull ShaderVulkan shader,
            int constantsSize) {
        pass.create(
                state,
                shader,
                constantsSize,
                lightSetLayout,
                state.bindlessTextures.getDescriptorSetLayout(),
                state.occupancy.getSetLayout(),
                state.environment.getSetLayout(),
                state.fogVolume.getInjectSetLayout());
    }

    /**
     * Destroy the pipelines.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        for (int i = 0; i < mediaBuffers.length; ++i) {
            if (mediaBuffers[i] != null) {
                SharedBuffer.free(mediaBuffers[i], state);
                mediaBuffers[i] = null;
            }
        }
        injectPass.destroy(state);
        integratePass.destroy(state);
        froxelPass.destroy(state);
        tracedInjectPass.destroy(state);
    }

    /**
     * Record filling the fog volume and integrating it, ready for fragment shaders to read.
     *
     * @param commandBuffer The frame's command buffer, outside any rendering.
     * @param state The Vulkan state.
     * @param lightSets The light stage's sets 0 to 3, as it binds them this frame.
     * @param width The drawn area's width, in pixels.
     * @param height Its height.
     * @param scene The scene, for its camera and view distance.
     */
    public void record(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            long @NonNull [] lightSets,
            int width,
            int height,
            @NonNull Scene scene) {
        final FogVolume volume = state.fogVolume;
        final double viewDistance = scene.getViewDistance();
        final Matrix4fc invProjection = scene.getProjection().getInverseJitteredProjectionMatrix();
        final Matrix4f view = scene.getCamera().getViewMatrix();
        final Matrix4f projection = scene.getProjection().getProjectionMatrix();
        final Vector3d camera = cameraScratch.set(scene.getCamera().getPosition());
        final Vector3d cameraMove = cameraMoveScratch.set(camera).sub(previousCamera);
        // The frames before only blend in where they hold the same place on the same screen
        final boolean history =
                volume.isHistoryValid()
                        && width == previousWidth
                        && height == previousHeight
                        && cameraMove.length() <= MAX_CAMERA_MOVE;
        final int tilesX = Math.min(FogVolume.tiles(width), volume.getTilesX());
        final int tilesY = Math.min(FogVolume.tiles(height), volume.getTilesY());
        final int groupsX = (tilesX + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE;
        final int groupsY = (tilesY + WORKGROUP_SIZE - 1) / WORKGROUP_SIZE;
        // Volumetric particles, splatted into the froxels for the injection to add
        final ParticlePool pool = state.particlesFor(scene);
        final boolean particles = pool != null && pool.readVolumetricCount() > 0;
        if (particles) {
            splatParticles(
                    commandBuffer,
                    state,
                    pool,
                    lightSets,
                    tilesX,
                    tilesY,
                    width,
                    height,
                    viewDistance,
                    scene);
        }
        // After an earlier frame's integration read the media and its surfaces read the fog,
        // and, for Ultra, its rays wrote the radiance cache the injection reads
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT | VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
        // With Ultra, shadow rays where there are no shadow maps
        final long topLevel =
                state.ultra == null ? 0 : state.ultra.getTopLevel().address(state.frameIndex);
        final boolean traced = topLevel != 0 && ensureTracedInject(state);
        final ComputePass injection = traced ? tracedInjectPass : injectPass;
        injection.bind(commandBuffer);
        System.arraycopy(lightSets, 0, boundInjectSets, 0, lightSets.length);
        boundInjectSets[lightSets.length] = volume.getInjectSet();
        injection.bindSets(commandBuffer, 0, boundInjectSets);
        final ByteBuffer inject = Commands.cleared(KEPT_INJECT);
        // From this frame's render space to last frame's view, where it was when the camera was
        // where it was
        toPreviousScratch
                .set(previousView)
                .translate((float) cameraMove.x, (float) cameraMove.y, (float) cameraMove.z)
                .get(INJECT_TO_PREVIOUS_OFFSET, inject);
        inject.putFloat(INJECT_PREVIOUS_PROJECTION_OFFSET, previousProjection.m00());
        inject.putFloat(INJECT_PREVIOUS_PROJECTION_OFFSET + Float.BYTES, previousProjection.m11());
        inject.putFloat(
                INJECT_PREVIOUS_PROJECTION_OFFSET + 2 * Float.BYTES, previousProjection.m20());
        inject.putFloat(
                INJECT_PREVIOUS_PROJECTION_OFFSET + 3 * Float.BYTES, previousProjection.m21());
        inject.putInt(INJECT_TILES_OFFSET, tilesX)
                .putInt(INJECT_TILES_OFFSET + Integer.BYTES, tilesY);
        inject.putFloat(INJECT_SCREEN_OFFSET, width);
        inject.putFloat(INJECT_SCREEN_OFFSET + Float.BYTES, height);
        final int sample = (int) (frames % JITTER_SAMPLES) + 1;
        for (int axis = 0; axis < JITTER_BASES.length; ++axis) {
            inject.putFloat(
                    INJECT_JITTER_OFFSET + axis * Float.BYTES,
                    (float) (TaaMath.halton(sample, JITTER_BASES[axis]) - 0.5));
        }
        inject.putFloat(INJECT_HISTORY_OFFSET, history ? HISTORY_WEIGHT : 0);
        inject.putFloat(
                INJECT_PREVIOUS_LOG_SCALE_OFFSET,
                VoxelOitMath.logScale(history ? previousViewDistance : viewDistance));
        inject.putLong(
                INJECT_MEDIA_OFFSET,
                writeMedia(
                        state,
                        scene.getMediumRegistry(),
                        camera,
                        viewDistance,
                        particles,
                        waterAddress(state, scene, camera),
                        scene.getPreExposure()));
        if (traced) {
            UltraLighting.putGeometry(
                    state,
                    topLevel,
                    MemoryUtil.memSlice(
                            inject, TRACED_GEOMETRY_OFFSET, UltraLighting.GEOMETRY_SIZE));
        }
        injection.push(
                commandBuffer,
                MemoryUtil.memSlice(
                        inject, 0, traced ? TRACED_INJECT_CONSTANTS_SIZE : INJECT_CONSTANTS_SIZE));
        vkCmdDispatch(commandBuffer, groupsX, groupsY, VoxelOitMath.SLICES);

        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
        integratePass.bind(commandBuffer);
        integratePass.bindSets(commandBuffer, 0, volume.getIntegrateSet());
        final ByteBuffer integrate = Commands.cleared(KEPT_INTEGRATE);
        invProjection.get(INTEGRATE_INVERSE_PROJECTION_OFFSET, integrate);
        integrate.putInt(INTEGRATE_TILES_OFFSET, tilesX);
        integrate.putInt(INTEGRATE_TILES_OFFSET + Integer.BYTES, tilesY);
        integrate.putFloat(INTEGRATE_SCREEN_OFFSET, width);
        integrate.putFloat(INTEGRATE_SCREEN_OFFSET + Float.BYTES, height);
        integrate.putFloat(INTEGRATE_LOG_SCALE_OFFSET, VoxelOitMath.logScale(viewDistance));
        integratePass.push(commandBuffer, integrate);
        vkCmdDispatch(commandBuffer, groupsX, groupsY, 1);

        // The light stage, the sky and the transparent stages read the fog
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
        volume.advance();
        ++frames;
        previousView.set(view);
        previousProjection.set(projection);
        previousCamera.set(camera);
        previousWidth = width;
        previousHeight = height;
        previousViewDistance = viewDistance;
    }

    /**
     * The water map for the volume to fill with the water's medium, see {@link WaterVolume}.
     *
     * @param state The Vulkan state.
     * @param scene The scene, for its water.
     * @param camera The camera's position, in the world.
     * @return Its address, or 0 with the camera out of the water.
     */
    private static long waterAddress(
            @NonNull VulkanState state, @NonNull Scene scene, @NonNull Vector3d camera) {
        if (state.waterVolume == null) {
            return 0;
        }
        state.waterVolume.update(state, scene.getWaterRegistry(), camera);
        return state.waterVolume.fogAddress();
    }

    /**
     * Write this frame's medium volumes, those that reach within the view distance, in render
     * space: for each, its middle and shape, the rotation from the world to its own frame, its half
     * size and edge, its albedo and density, its emission and noise scale, its noise's offset and
     * strength, and its anisotropy.
     *
     * @param state The Vulkan state.
     * @param registry The scene's medium volumes.
     * @param camera The camera's position, in the world.
     * @param viewDistance The view distance.
     * @param particles Whether volumetric particles were splatted into the froxels.
     * @param water The water map's address, see {@link WaterVolume}, or 0 for none.
     * @param preExposure What media's emission is multiplied by, see LightUnits.
     * @return The buffer's device address.
     */
    private long writeMedia(
            @NonNull VulkanState state,
            @NonNull MediumRegistry registry,
            @NonNull Vector3d camera,
            double viewDistance,
            boolean particles,
            long water,
            float preExposure) {
        registry.snapshot(media);
        final long bytes = MEDIA_HEADER_SIZE + (long) media.size() * MEDIUM_SIZE;
        final SharedBuffer buffer =
                SharedBuffer.ensure(
                        mediaBuffers[state.frameIndex],
                        bytes,
                        state,
                        VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        mediaBuffers[state.frameIndex] = buffer;
        final long address = buffer.allocationInfo.pMappedData();
        final double seconds = noiseSeconds();
        int count = 0;
        for (MediumVolume volume : media) {
            if (!reaches(volume, camera, viewDistance)) {
                continue;
            }
            putMedium(
                    address + MEDIA_HEADER_SIZE + (long) count * MEDIUM_SIZE,
                    volume,
                    camera,
                    seconds,
                    preExposure,
                    toLocal);
            ++count;
        }
        MemoryUtil.memPutInt(address, count);
        MemoryUtil.memPutLong(address + MEDIA_WATER_ADDRESS_OFFSET, water);
        MemoryUtil.memPutInt(address + MEDIA_PARTICLES_OFFSET, particles ? 1 : 0);
        MemoryUtil.memPutLong(
                address + MEDIA_PARTICLE_ADDRESS_OFFSET,
                particles ? state.fogVolume.getParticleFroxels().deviceAddress : 0);
        return buffer.deviceAddress;
    }

    /**
     * How far media's noise has drifted, in seconds, wrapping so floats keep their precision.
     *
     * @return The seconds.
     */
    public static double noiseSeconds() {
        return ((System.nanoTime() - NOISE_START) / NANOS_PER_SECOND) % NOISE_PERIOD_SECONDS;
    }

    /**
     * Whether a medium volume has any density within the view distance.
     *
     * @param volume The volume.
     * @param camera The camera's position, in the world.
     * @param viewDistance The view distance.
     * @return True if it counts this frame.
     */
    public static boolean reaches(
            @NonNull MediumVolume volume, @NonNull Vector3d camera, double viewDistance) {
        final double dx = volume.center().x() - camera.x;
        final double dy = volume.center().y() - camera.y;
        final double dz = volume.center().z() - camera.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz) - volume.boundingRadius() <= viewDistance
                && volume.density() > 0;
    }

    /**
     * Write one medium volume as the {@code MediumVolume} struct in {@code media_shapes.glsl}, in
     * render space: its middle and shape, the rotation from the world to its own frame, its half
     * size and edge, its albedo and density, its emission and noise scale, its noise's offset and
     * strength, and its anisotropy.
     *
     * @param at Where to write it, {@link #MEDIUM_SIZE} bytes.
     * @param volume The volume.
     * @param camera The camera's position, in the world.
     * @param seconds How far its noise has drifted, see {@link #noiseSeconds()}.
     * @param preExposure What its emission is multiplied by, see LightUnits.
     * @param toLocal Scratch for its rotation.
     */
    public static void putMedium(
            long at,
            @NonNull MediumVolume volume,
            @NonNull Vector3d camera,
            double seconds,
            float preExposure,
            @NonNull Quaternionf toLocal) {
        final double dx = volume.center().x() - camera.x;
        final double dy = volume.center().y() - camera.y;
        final double dz = volume.center().z() - camera.z;
        volume.rotation().invert(toLocal);
        putVec4(at, (float) dx, (float) dy, (float) dz, volume.shape().ordinal());
        putVec4(at + VEC4_SIZE, toLocal.x, toLocal.y, toLocal.z, toLocal.w);
        putVec4(
                at + 2 * VEC4_SIZE,
                volume.halfSize().x(),
                volume.halfSize().y(),
                volume.halfSize().z(),
                volume.edge());
        putVec4(
                at + 3 * VEC4_SIZE,
                volume.albedo().x(),
                volume.albedo().y(),
                volume.albedo().z(),
                volume.density());
        putVec4(
                at + 4 * VEC4_SIZE,
                volume.emission().x() * preExposure,
                volume.emission().y() * preExposure,
                volume.emission().z() * preExposure,
                volume.noiseScale());
        putVec4(
                at + 5 * VEC4_SIZE,
                (float) (volume.wind().x() * seconds),
                (float) (volume.wind().y() * seconds),
                (float) (volume.wind().z() * seconds),
                volume.noiseStrength());
        putVec4(at + 6 * VEC4_SIZE, volume.anisotropy(), 0, 0, 0);
    }

    /**
     * Write a vec4.
     *
     * @param at Where to write it.
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @param w Its w.
     */
    private static void putVec4(long at, float x, float y, float z, float w) {
        MemoryUtil.memPutFloat(at, x);
        MemoryUtil.memPutFloat(at + Float.BYTES, y);
        MemoryUtil.memPutFloat(at + 2 * Float.BYTES, z);
        MemoryUtil.memPutFloat(at + 3 * Float.BYTES, w);
    }

    /**
     * Splat the volumetric particles into the froxels, see {@code particle_froxel.comp}: the values
     * cleared, then a workgroup per drawn particle, as the particle control buffer counts them.
     *
     * @param commandBuffer The command buffer.
     * @param state The Vulkan state.
     * @param pool The particles.
     * @param lightSets The light stage's sets, whose first two the splat reads.
     * @param tilesX The fog volume's tiles across.
     * @param tilesY Its tiles down.
     * @param width The drawn area's width, in pixels.
     * @param height Its height.
     * @param viewDistance The view distance.
     * @param scene The scene, for the camera.
     */
    private void splatParticles(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull ParticlePool pool,
            long @NonNull [] lightSets,
            int tilesX,
            int tilesY,
            int width,
            int height,
            double viewDistance,
            @NonNull Scene scene) {
        final SharedBuffer froxels = state.fogVolume.getParticleFroxels();
        // After last frame's injection read the values
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT,
                VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
                VK_ACCESS_2_TRANSFER_WRITE_BIT);
        vkCmdFillBuffer(commandBuffer, froxels.buffer, 0, VK_WHOLE_SIZE, 0);
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT,
                VK_ACCESS_2_TRANSFER_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT);
        froxelPass.bind(commandBuffer);
        froxelPass.bindSets(commandBuffer, 0, lightSets[0], lightSets[1]);
        final Vector3d anchor = new Vector3d(pool.getAnchor()).sub(scene.getCamera().getPosition());
        final ByteBuffer constants = Commands.cleared(KEPT_CONSTANTS);
        constants.putLong(FROXEL_POOL_OFFSET, pool.getParticles().deviceAddress);
        constants.putLong(FROXEL_DRAWN_OFFSET, pool.aliveListAddress(pool.getCurrent()));
        constants.putLong(FROXEL_CONTROL_OFFSET, pool.getControl().deviceAddress);
        constants.putLong(FROXEL_VALUES_OFFSET, froxels.deviceAddress);
        constants.putFloat(FROXEL_ANCHOR_OFFSET, (float) anchor.x);
        constants.putFloat(FROXEL_ANCHOR_OFFSET + Float.BYTES, (float) anchor.y);
        constants.putFloat(FROXEL_ANCHOR_OFFSET + 2 * Float.BYTES, (float) anchor.z);
        constants.putFloat(FROXEL_LOG_SCALE_OFFSET, VoxelOitMath.logScale(viewDistance));
        constants.putInt(FROXEL_TILES_OFFSET, tilesX);
        constants.putInt(FROXEL_TILES_OFFSET + Integer.BYTES, tilesY);
        constants.putFloat(FROXEL_SCREEN_OFFSET, width);
        constants.putFloat(FROXEL_SCREEN_OFFSET + Float.BYTES, height);
        froxelPass.push(commandBuffer, constants);
        vkCmdDispatchIndirect(commandBuffer, pool.getControl().buffer, FROXEL_DISPATCH_OFFSET);
        // The injection reads the values
        Commands.memoryBarrier(
                commandBuffer,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT,
                VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                VK_ACCESS_2_SHADER_STORAGE_READ_BIT);
    }

    /**
     * Note a frame without fog: the next frame with fog starts over, rather than blend in fog from
     * however long ago.
     *
     * @param state The Vulkan state.
     */
    public void skip(@NonNull VulkanState state) {
        state.fogVolume.forgetHistory();
    }

    /** Kept for constants: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_CONSTANTS = Commands.keptBuffer(FROXEL_CONSTANTS_SIZE);

    /** Kept for integrate: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_INTEGRATE = Commands.keptBuffer(INTEGRATE_CONSTANTS_SIZE);

    /** Kept for inject: recording copies it, so one buffer serves every frame. */
    private static final ByteBuffer KEPT_INJECT = Commands.keptBuffer(TRACED_INJECT_CONSTANTS_SIZE);

    /** The camera's position this frame, kept. Render thread. */
    private final Vector3d cameraScratch = new Vector3d();

    /** How far the camera moved since last frame, kept. */
    private final Vector3d cameraMoveScratch = new Vector3d();

    /** Scratch for the matrix to last frame's view. */
    private final Matrix4f toPreviousScratch = new Matrix4f();
}
