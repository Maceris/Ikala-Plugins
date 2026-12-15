package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.*;
import com.ikalagaming.graphics.graph.CascadeShadowSplit;
import com.ikalagaming.graphics.graph.SkyOcclusion;
import com.ikalagaming.graphics.graph.SunShadowCache;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.FontAtlas;
import com.ikalagaming.graphics.vulkan.stages.*;
import com.ikalagaming.random.BlueNoise;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.*;

@Slf4j
public class PipelineManagerVulkan {

    /** The size of a 4x4 model matrix ({@value}). */
    public static final int MODEL_MATRIX_SIZE = 4 * 4;

    /** How many texels a side the blue noise tile has, see {@link VulkanState#blueNoise}. */
    private static final int BLUE_NOISE_SIZE = 64;

    /** The blue noise tile's seed: fixed, so every run's noise is the same. */
    private static final long BLUE_NOISE_SEED = 0x1CA1A;

    /** The largest R16_UNORM value. */
    private static final double UNORM16_MAX = 65_535;

    /**
     * Format of the base color, normal, and tangent textures in the g-buffer: half floats, which
     * keep linear base colors from banding in the dark, as 8 bits would, and hold the normal's and
     * tangent's signs and the negative "no override" flag in the normal's fourth channel. Full
     * floats took twice the memory for precision the light stage can't show.
     */
    public static final int GBUFFER_COLOR_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /** Format of the material index texture in the g-buffer. */
    public static final int GBUFFER_MATERIAL_FORMAT = VK_FORMAT_R32_UINT;

    /** Format of the emission and occlusion texture in the g-buffer. Emission can pass 1. */
    public static final int GBUFFER_EMISSION_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /**
     * The g-buffer's motion texture format, see {@link GBuffer#MOTION}. Half floats keep small
     * motions precise; the fourth channel is spare, since three channel formats aren't attachments
     * everywhere.
     */
    public static final int GBUFFER_MOTION_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /** Format of the g-buffer depth and the shadow maps. Supported everywhere for both uses. */
    public static final int DEPTH_FORMAT = VK_FORMAT_D32_SFLOAT;

    /**
     * The format of the cascades' translucent maps of moments, four 32-bit floats, as the moments
     * need their precision, see {@code translucent_shadow.glsl}.
     */
    public static final int TRANSLUCENT_MOMENTS_FORMAT = VK_FORMAT_R32G32B32A32_SFLOAT;

    /** The format of their absorbance: red, green, blue and the average, as half floats. */
    public static final int TRANSLUCENT_ABSORBANCE_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /**
     * Format of the images we render the lit scene, filters, and GUI into. Not sRGB, since the
     * OpenGL backend doesn't convert to sRGB either and we want the same output.
     */
    public static final int SCREEN_FORMAT = VK_FORMAT_R8G8B8A8_UNORM;

    /**
     * The format of the scene color: linear light, which can go past 1 before tone mapping, at half
     * float precision.
     */
    public static final int SCENE_COLOR_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /**
     * The format the transparent layers' weighted colors add up in. Full floats, since lit colors
     * past 1 times weights up to a few thousand would overflow half floats in a few layers.
     */
    public static final int OIT_ACCUM_FORMAT = VK_FORMAT_R32G32B32A32_SFLOAT;

    /**
     * The format the transparent layers' extinction adds up in: red all of it, green only the
     * translucent surfaces', which have no history of their own for TAA to follow, unlike volume
     * bricks, which stand in for blocks that don't move.
     */
    public static final int OIT_EXTINCTION_FORMAT = VK_FORMAT_R16G16_SFLOAT;

    /**
     * The format contact ambient occlusion is kept in: how much is open, 0 to 1, and 1 where
     * something moving is within its reach, for temporal anti-aliasing.
     */
    public static final int CONTACT_AO_FORMAT = VK_FORMAT_R8G8_UNORM;

    /** The format of the clouds over the sky, see {@link PerFrameData#clouds}. */
    public static final int CLOUDS_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /** The format of the clouds' shadow map, see {@link PerFrameData#cloudShadow}. */
    public static final int CLOUD_SHADOW_FORMAT = VK_FORMAT_R16_SFLOAT;

    /**
     * The format the light stage hands sampled light to the visibility filter in: the sampled
     * lights' unshadowed light (rgb) and the noisy share of it that gets through (a).
     */
    public static final int VISIBILITY_INPUT_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /**
     * The format the visibility filter's history is kept in: the share's mean and mean square, how
     * many frames it holds, and the sampled light's luminance.
     */
    public static final int VISIBILITY_HISTORY_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;

    /** The format the visibility filter's spatial passes work in: the share and its variance. */
    public static final int VISIBILITY_FILTER_FORMAT = VK_FORMAT_R16G16_SFLOAT;

    /** The format of why the visibility filter's history started over, for its history view. */
    public static final int VISIBILITY_REASON_FORMAT = VK_FORMAT_R8_UNORM;

    /** The texture we store the font atlas on. */
    private TextureHandle fontAtlas;

    /** A mesh for rendering onto. */
    private QuadMesh quadMesh;

    /** The map from config value to the associated renderer. */
    private final Map<RenderConfig, PipelineVulkan> renderers;

    /** Model used for rendering the skybox. */
    private SkyboxModel skybox;

    /**
     * The cascade shadow maps. These are shared between frames like in OpenGL, barriers keep a
     * frame from writing them while an earlier one reads them.
     */
    private TextureInfoVulkan[] shadowMaps;

    /**
     * The cascades' maps of what moves, for the cached cascades, null for the others. Shared
     * between frames like the shadow maps.
     */
    private TextureInfoVulkan[] dynamicShadowMaps;

    /** The cascades' translucent maps, see {@link PerFrameData#cascadeTranslucentMoments}. */
    private TextureInfoVulkan[] translucentMoments;

    private TextureInfoVulkan[] translucentAbsorbance;

    /** The copy cached cascades' maps are shifted along from. */
    private TextureInfoVulkan scrollCopy;

    /** The sky occlusion map, shared between frames like the shadow maps. */
    private TextureInfoVulkan skyMap;

    /** The point light shadow atlases, of what doesn't move and of what moves. */
    private TextureInfoVulkan pointAtlas;

    /** The point light shadow atlas of what moves. */
    private TextureInfoVulkan pointDynamicAtlas;

    private final AnimationRender stageAnimationRender;
    private final FilterRender stageFilterRender;

    private final DebugRender stageDebugRender;
    private final GuiRender stageGuiRender;
    private final LightRender stageLightRender;

    /** Sorts the lights into clusters for the light stage. */
    private final LightCull stageLightCull;

    /** Works out the light the sky gives when it changes, for the light stage. */
    private final EnvironmentUpdate stageEnvironmentUpdate;

    /** Turns the scene color into the image shown. */
    private final ToneMap stageToneMap;

    /** Blends each frame into the history of the ones before. */
    private final Taa stageTaa;

    /** Draws translucent geometry into the transparency targets. */
    private final TranslucentRender stageTranslucentRender;

    /** Composites the transparency targets over the scene color. */
    private final OitResolve stageOitResolve;

    /** Contact ambient occlusion, before the light stage. */
    private final ContactAo stageContactAo;

    /** The clouds over the sky and their shadow, before the light stage. */
    private final CloudRender stageCloudRender;

    /**
     * Smooths the sampled lights' share that gets through and adds it back, after the light stage.
     */
    private final VisibilityFilter stageVisibilityFilter;

    /** Adds translucent surfaces' extinction into the transparency volume. */
    private final OitSplat stageOitSplat;

    /** Moves and spawns the particles, which the transparency passes draw. */
    private final ParticleUpdate stageParticleUpdate;

    /** Integrates the transparency volume into the weights the transparent stage reads. */
    private final OitIntegrate stageOitIntegrate;

    /** Writes the depth past which no transparent layer shows, for the transparent stage. */
    private final OitCullDepth stageOitCullDepth;

    /** Keeps the volume bricks up to date and lists the ones to draw. */
    private final VolumeUpload stageVolumeUpload;

    /** Bakes level of detail clusters' appearance into their tiles. */
    private final LodBake stageLodBake;

    /** Writes the depth of the volume bricks' solid faces. */
    private final VolumeDepth stageVolumeDepth;

    /** Adds the volume bricks' extinction into the transparency volume. */
    private final VolumeSplat stageVolumeSplat;

    /** Ray marches the volume bricks into the transparency targets. */
    private final VolumeColor stageVolumeColor;

    private final InstanceDrawUpdate stageInstanceDrawUpdate;
    private final InstanceTransform stageInstanceTransform;

    /** Keeps the occupancy volume up to date. */
    private final OccupancyVoxelize stageOccupancyVoxelize;

    /** Keeps the prints pressed into soft surfaces. */
    private final DeformUpdate stageDeformUpdate;

    private final InstanceCull stageInstanceCull;
    private final InstanceCull stageInstanceCullLate;

    /** Picks and culls the level of detail cut before anything draws. */
    private final LodCull stageLodCull;

    /** Culls the level of detail cut against the depth pyramid. */
    private final LodCull stageLodCullLate;

    private final DepthPyramidBuild stageDepthPyramidBuild;
    private final SceneRender stageSceneRender;
    private final ShadowRender stageShadowRender;
    private final SkyboxRender stageSkyboxRender;

    /** Draws water tiles over the lit scene and the sky. */
    private final WaterRender stageWaterRender;

    /** The transparent stages, for what lies behind the water and then for what is in front. */
    private final TransparencyChain transparencyBehindWater;

    private final TransparencyChain transparency;

    /** The transparent stages for preview scenes, without the world's volume bricks. */
    private final TransparencyChain previewTransparency;

    private final SwapchainPresent stageSwapchainPresent;

    /** The Vulkan state, for what the stage lists depend on, such as whether Ultra is on. */
    private final VulkanState vulkanState;

    private final LongBuffer longOutput = MemoryUtil.memAllocLong(1);
    private final PointerBuffer pointerOutput = MemoryUtil.memAllocPointer(1);

    public PipelineManagerVulkan(
            int width, int height, @NonNull ShaderMap shaders, @NonNull VulkanState state) {

        log.trace("Initializing pipeline manager");

        vulkanState = state;
        renderers = new HashMap<>();
        createShadowMaps(state);
        log.trace("Created shadow maps");
        createShaderData(width, height, state);
        log.trace("Created shader data");
        createGuiFont();
        log.trace("Created GUI font");
        createBlueNoise(state);
        log.trace("Created blue noise");
        skybox = new SkyboxModel(state);
        quadMesh = QuadMesh.getInstance(state);

        stageInstanceDrawUpdate = new InstanceDrawUpdate();
        stageInstanceDrawUpdate.initialize(state);
        stageOccupancyVoxelize =
                new OccupancyVoxelize(
                        shaders.getShader(RenderStage.Type.OCCUPANCY_CLEAR),
                        shaders.getShader(RenderStage.Type.OCCUPANCY_VOXELIZE),
                        shaders.getShader(RenderStage.Type.OCCUPANCY_BRICKS));
        stageOccupancyVoxelize.initialize(state);
        stageDeformUpdate = new DeformUpdate(shaders.getShader(RenderStage.Type.DEFORM));
        stageDeformUpdate.initialize(state);
        stageInstanceTransform =
                new InstanceTransform(shaders.getShader(RenderStage.Type.INSTANCES));
        stageInstanceTransform.initialize(state);
        stageInstanceCull =
                new InstanceCull(
                        shaders.getShader(RenderStage.Type.CULL), ShaderBindings.Cull.PHASE_EARLY);
        stageInstanceCull.initialize(state);
        stageInstanceCullLate =
                new InstanceCull(
                        shaders.getShader(RenderStage.Type.CULL), ShaderBindings.Cull.PHASE_LATE);
        stageInstanceCullLate.initialize(state);
        stageLodCull =
                new LodCull(
                        shaders.getShader(RenderStage.Type.LOD_CULL),
                        ShaderBindings.Cull.PHASE_EARLY);
        stageLodCull.initialize(state);
        stageLodCullLate =
                new LodCull(
                        shaders.getShader(RenderStage.Type.LOD_CULL),
                        ShaderBindings.Cull.PHASE_LATE);
        stageLodCullLate.initialize(state);
        stageDepthPyramidBuild =
                new DepthPyramidBuild(shaders.getShader(RenderStage.Type.DEPTH_PYRAMID));
        stageDepthPyramidBuild.initialize(state);
        stageSceneRender =
                new SceneRender(
                        shaders.getShader(RenderStage.Type.SCENE),
                        shaders.getShader(RenderStage.Type.SCENE_BAKED),
                        shaders.getShader(RenderStage.Type.SCENE_LOD),
                        shaders.getShader(RenderStage.Type.SCENE_VOLUME),
                        shaders.getShader(RenderStage.Type.SCENE_SKINNED),
                        shaders.getShader(RenderStage.Type.SCENE_SURFACE_PATCH));
        stageSceneRender.initialize(state);
        stageGuiRender = new GuiRender(shaders.getShader(RenderStage.Type.GUI), fontAtlas);
        stageGuiRender.initialize(state);
        stageSkyboxRender = new SkyboxRender(shaders.getShader(RenderStage.Type.SKYBOX), skybox);
        stageSkyboxRender.initialize(state);
        stageShadowRender =
                new ShadowRender(
                        shaders.getShader(RenderStage.Type.SHADOW_BAKED),
                        shaders.getShader(RenderStage.Type.SHADOW_LOD),
                        shaders.getShader(RenderStage.Type.SHADOW_LOD_CUTOUT),
                        shaders.getShader(RenderStage.Type.SHADOW_VOLUME),
                        shaders.getShader(RenderStage.Type.SHADOW_BRICK),
                        shaders.getShader(RenderStage.Type.SHADOW_CUTOUT),
                        shaders.getShader(RenderStage.Type.SHADOW_BAKED_CUTOUT),
                        shaders.getShader(RenderStage.Type.POINT_SHADOW),
                        shaders.getShader(RenderStage.Type.POINT_SHADOW_BAKED),
                        shaders.getShader(RenderStage.Type.SHADOW_SCROLL),
                        shaders.getShader(RenderStage.Type.SHADOW_SKINNED),
                        shaders.getShader(RenderStage.Type.TRANSLUCENT_SHADOW),
                        shaders.getShader(RenderStage.Type.TRANSLUCENT_SHADOW_BAKED),
                        shaders.getShader(RenderStage.Type.TRANSLUCENT_SHADOW_BRICK),
                        shaders.getShader(RenderStage.Type.SMOKE_SHADOW),
                        shaders.getShader(RenderStage.Type.SHADOW_SURFACE_PATCH));
        stageShadowRender.initialize(state);
        stageLightCull = new LightCull(shaders.getShader(RenderStage.Type.LIGHT_CULL));
        stageLightCull.initialize(state);
        stageEnvironmentUpdate =
                new EnvironmentUpdate(
                        shaders.getShader(RenderStage.Type.ENVIRONMENT),
                        shaders.getShader(RenderStage.Type.ATMOSPHERE),
                        shaders.getShader(RenderStage.Type.CLOUD_NOISE));
        stageEnvironmentUpdate.initialize(state);
        state.tableScatter =
                new TableScatter(state, shaders.getShader(RenderStage.Type.TABLE_SCATTER));
        stageLightRender =
                new LightRender(
                        shaders.getShader(RenderStage.Type.LIGHT),
                        quadMesh,
                        new FogRender(
                                shaders.getShader(RenderStage.Type.FOG_INJECT),
                                shaders.getShader(RenderStage.Type.FOG_INTEGRATE),
                                shaders.getShader(RenderStage.Type.PARTICLE_FROXEL)),
                        new ParticleLight(shaders.getShader(RenderStage.Type.PARTICLE_LIGHT)));
        stageLightRender.initialize(state);
        stageToneMap =
                new ToneMap(
                        shaders.getShader(RenderStage.Type.TONEMAP),
                        shaders.getShader(RenderStage.Type.AUTO_EXPOSURE),
                        shaders.getShader(RenderStage.Type.BLOOM),
                        quadMesh);
        stageToneMap.initialize(state);
        stageTaa = new Taa(shaders.getShader(RenderStage.Type.TAA), quadMesh);
        stageTaa.initialize(state);
        stageTranslucentRender =
                new TranslucentRender(
                        shaders.getShader(RenderStage.Type.TRANSLUCENT),
                        shaders.getShader(RenderStage.Type.TRANSLUCENT_BAKED),
                        stageSceneRender,
                        stageLightRender,
                        new ParticleDraw(shaders.getShader(RenderStage.Type.PARTICLE), true));
        stageTranslucentRender.initialize(state);
        stageWaterRender =
                new WaterRender(
                        shaders.getShader(RenderStage.Type.WATER),
                        shaders.getShader(RenderStage.Type.WATER_WAVES),
                        shaders.getShader(RenderStage.Type.WATER_WAVELETS),
                        stageSceneRender,
                        stageLightRender);
        stageWaterRender.initialize(state);
        stageOitSplat =
                new OitSplat(
                        shaders.getShader(RenderStage.Type.OIT_SPLAT),
                        shaders.getShader(RenderStage.Type.OIT_SPLAT_BAKED),
                        stageSceneRender,
                        stageLightRender,
                        new ParticleDraw(
                                shaders.getShader(RenderStage.Type.PARTICLE_SPLAT), false));
        stageOitSplat.initialize(state);
        stageParticleUpdate =
                new ParticleUpdate(
                        shaders.getShader(RenderStage.Type.PARTICLE_CONTROL),
                        shaders.getShader(RenderStage.Type.PARTICLE_SIMULATE),
                        shaders.getShader(RenderStage.Type.PARTICLE_SPLASH),
                        shaders.getShader(RenderStage.Type.PARTICLE_EMIT));
        stageParticleUpdate.initialize(state);
        stageOitIntegrate = new OitIntegrate(shaders.getShader(RenderStage.Type.OIT_INTEGRATE));
        stageOitIntegrate.initialize(state);
        stageOitCullDepth =
                new OitCullDepth(shaders.getShader(RenderStage.Type.OIT_CULL_DEPTH), quadMesh);
        stageOitCullDepth.initialize(state);
        stageVolumeUpload = new VolumeUpload(shaders.getShader(RenderStage.Type.VOLUME_UPLOAD));
        stageVolumeUpload.initialize(state);
        stageLodBake = new LodBake(shaders.getShader(RenderStage.Type.LOD_BAKE));
        stageLodBake.initialize(state);
        stageVolumeDepth =
                new VolumeDepth(
                        shaders.getShader(RenderStage.Type.VOLUME_DEPTH),
                        stageSceneRender,
                        stageLightRender);
        stageVolumeDepth.initialize(state);
        stageVolumeSplat =
                new VolumeSplat(
                        shaders.getShader(RenderStage.Type.VOLUME_SPLAT),
                        stageSceneRender,
                        stageLightRender);
        stageVolumeSplat.initialize(state);
        stageVolumeColor =
                new VolumeColor(
                        shaders.getShader(RenderStage.Type.VOLUME_COLOR),
                        stageSceneRender,
                        stageLightRender);
        stageVolumeColor.initialize(state);
        stageOitResolve = new OitResolve(shaders.getShader(RenderStage.Type.OIT_RESOLVE), quadMesh);
        stageOitResolve.initialize(state);
        stageContactAo = new ContactAo(shaders.getShader(RenderStage.Type.CONTACT_AO), quadMesh);
        stageContactAo.initialize(state);
        stageCloudRender =
                new CloudRender(
                        shaders.getShader(RenderStage.Type.CLOUDS),
                        shaders.getShader(RenderStage.Type.CLOUD_SHADOW),
                        quadMesh);
        stageCloudRender.initialize(state);
        stageVisibilityFilter =
                new VisibilityFilter(
                        shaders.getShader(RenderStage.Type.VISIBILITY_TEMPORAL),
                        shaders.getShader(RenderStage.Type.VISIBILITY_ATROUS),
                        quadMesh);
        stageVisibilityFilter.initialize(state);
        final List<RenderStage> chain =
                List.of(
                        stageOitSplat,
                        stageVolumeSplat,
                        stageOitIntegrate,
                        stageOitCullDepth,
                        stageTranslucentRender,
                        stageVolumeColor,
                        stageOitResolve);
        transparencyBehindWater = new TransparencyChain(chain, true);
        transparency = new TransparencyChain(chain, false);
        // Previews have no volume bricks: those are the world's distant blocks
        previewTransparency =
                new TransparencyChain(
                        List.of(
                                stageOitSplat,
                                stageOitIntegrate,
                                stageOitCullDepth,
                                stageTranslucentRender,
                                stageOitResolve),
                        false);
        stageAnimationRender = new AnimationRender(shaders.getShader(RenderStage.Type.ANIMATION));
        stageAnimationRender.initialize(state);
        Map<FilterView, ShaderVulkan> filterShaders = new EnumMap<>(FilterView.class);
        for (FilterView view : FilterView.values()) {
            filterShaders.put(view, shaders.getShader(view.getShaderType()));
        }
        stageFilterRender = new FilterRender(filterShaders, quadMesh);
        stageFilterRender.initialize(state);
        stageDebugRender =
                new DebugRender(
                        shaders.getShader(RenderStage.Type.DEBUG),
                        shaders.getShader(RenderStage.Type.DEBUG_NORMALS));
        stageDebugRender.initialize(state);
        stageSwapchainPresent = new SwapchainPresent();
        stageSwapchainPresent.initialize(state);
    }

    /**
     * Whether a pipeline draws anything into the final image, which is copied into the scene
     * window. Without that, the scene window only shows the GUI.
     *
     * @param configuration The pipeline configuration.
     * @return True if the final image is drawn and copied.
     */
    public static boolean drawsFinalImage(@NonNull RenderConfig configuration) {
        return configuration.world();
    }

    /**
     * The GUI renderer, which draws in every window after the pipeline runs.
     *
     * @return The GUI renderer.
     */
    public GuiRender getGuiRender() {
        return stageGuiRender;
    }

    /**
     * Put together the stages a configuration runs. The world is everything from culling to tone
     * mapping: animation, shadows, the scene, lighting, the sky and transparency.
     *
     * @param configuration What to draw.
     * @return The pipeline.
     */
    private PipelineVulkan buildPipeline(@NonNull RenderConfig configuration) {
        return new PipelineVulkan(
                stageList(configuration).toArray(new RenderStage[0]), configuration);
    }

    /**
     * Add the stages that draw a preview scene: the world's, less what streams, caches or simulates
     * the game world, see {@link RenderConfig#preview()}.
     *
     * @param stages The list to add to.
     */
    private void addPreviewStages(@NonNull List<RenderStage> stages) {
        // Particles, which run only in the preview they were given to, see Previews.particles
        stages.add(stageParticleUpdate);
        // Level of detail worlds placed in the preview, like a model's built levels, and their
        // baked tiles; nothing runs for a preview without any
        stages.add(stageLodBake);
        stages.add(stageInstanceDrawUpdate);
        stages.add(stageInstanceTransform);
        stages.add(stageInstanceCull);
        stages.add(stageLodCull);
        stages.add(stageAnimationRender);
        stages.add(stageShadowRender);
        stages.add(stageSceneRender);
        stages.add(stageDepthPyramidBuild);
        stages.add(stageInstanceCullLate);
        stages.add(stageLodCullLate);
        stages.add(stageSceneRender.getLate());
        stages.add(stageLightCull);
        stages.add(stageEnvironmentUpdate);
        stages.add(stageLightRender);
        stages.add(stageSkyboxRender);
        stages.add(previewTransparency);
        stages.add(stageTaa);
        stages.add(stageToneMap);
    }

    /**
     * The stages a configuration runs, in order.
     *
     * @param configuration What to draw.
     * @return The stages.
     */
    List<RenderStage> stageList(@NonNull RenderConfig configuration) {
        List<RenderStage> stages = new ArrayList<>();
        final boolean world = configuration.world();
        if (world && configuration.preview()) {
            addPreviewStages(stages);
        } else if (world) {
            // Bakes first, so what they write is drawn this frame
            // Particles first, when waiting on what came before costs nearly nothing: last
            // frame's draws are done by then, where later this frame's would hold them up
            stages.add(stageParticleUpdate);
            stages.add(stageLodBake);
            stages.add(stageInstanceDrawUpdate);
            stages.add(stageOccupancyVoxelize);
            stages.add(stageDeformUpdate);
            stages.add(stageInstanceTransform);
            if (vulkanState.ultra != null) {
                // Ultra's acceleration structures, from this frame's transforms
                stages.addAll(vulkanState.ultra.afterTransforms());
            }
            stages.add(stageInstanceCull);
            stages.add(stageLodCull);
            // Animated models' poses, then the shadows they and everything else cast
            stages.add(stageAnimationRender);
            stages.add(stageShadowRender);
            // Draw what was visible last frame, test the rest against what that drew, draw those
            stages.add(stageSceneRender);
            stages.add(stageDepthPyramidBuild);
            stages.add(stageInstanceCullLate);
            stages.add(stageLodCullLate);
            stages.add(stageSceneRender.getLate());
            stages.add(stageLightCull);
            stages.add(stageEnvironmentUpdate);
            // What is close around each surface, for the light from all around
            stages.add(stageCloudRender);
            stages.add(stageContactAo);
            stages.add(stageLightRender);
            // The sampled lights' light, smoothed for what hides it, back into the scene color
            stages.add(stageVisibilityFilter);
            // The sky the world is lit by, behind it
            stages.add(stageSkyboxRender);
            // Distant cut out and translucent blocks as volumes: their bricks, and the solid faces
            // among them into the depth, once
            stages.add(stageVolumeUpload);
            stages.add(stageVolumeDepth);
            // The water's depth, which splits what is translucent: what lies behind the water is
            // drawn first, which the water then sees through its surface; what is in front of it
            // after, over it
            stages.add(stageWaterRender.getGate());
            stages.add(transparencyBehindWater);
            stages.add(stageWaterRender);
            // Translucent geometry, over the sky too, in any order: what is in front of each
            // surface first, then the surfaces weighted by it
            stages.add(transparency);
            // Blends this frame into the ones before, in linear light
            stages.add(stageTaa);
            // From linear light to the image shown, before filters, debug lines and the GUI
            stages.add(stageToneMap);
        }
        if (configuration.runsFilters()) {
            stages.add(stageFilterRender);
        }
        if (configuration.drawsDebug()) {
            // After filters so they don't distort the lines, depth tested against the scene
            stages.add(stageDebugRender);
        }
        if (drawsFinalImage(configuration)) {
            // The GUI is drawn over it in the scene window afterward, see GuiRender
            stages.add(stageSwapchainPresent);
        }
        return stages;
    }

    /**
     * Create a 2D image to render into, with a view and its own sampler.
     *
     * @param state The Vulkan state.
     * @param width The width in pixels.
     * @param height The height in pixels.
     * @param format The VkFormat.
     * @param usage The VkImageUsageFlags.
     * @param aspect The VkImageAspectFlags for the view.
     * @param filter The VkFilter for the sampler.
     * @param addressMode The VkSamplerAddressMode for the sampler.
     * @return The texture, in the undefined layout.
     */
    TextureInfoVulkan createRenderTarget(
            @NonNull VulkanState state,
            int width,
            int height,
            int format,
            int usage,
            int aspect,
            int filter,
            int addressMode) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageCreateInfo =
                    VkImageCreateInfo.calloc(stack)
                            .sType$Default()
                            .imageType(VK_IMAGE_TYPE_2D)
                            .format(format)
                            .extent(e -> e.set(width, height, 1))
                            .mipLevels(1)
                            .arrayLayers(1)
                            .samples(VK_SAMPLE_COUNT_1_BIT)
                            .tiling(VK_IMAGE_TILING_OPTIMAL)
                            .usage(usage)
                            .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);

            VmaAllocationCreateInfo imageAlloc =
                    VmaAllocationCreateInfo.calloc(stack)
                            .flags(VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT)
                            .usage(VMA_MEMORY_USAGE_AUTO);

            checkError(
                    vmaCreateImage(
                            state.vmaAllocator,
                            imageCreateInfo,
                            imageAlloc,
                            longOutput,
                            pointerOutput,
                            null));
            final long image = longOutput.get(0);
            final long imageAllocation = pointerOutput.get(0);

            VkImageViewCreateInfo viewCreateInfo =
                    VkImageViewCreateInfo.calloc(stack)
                            .sType$Default()
                            .image(image)
                            .viewType(VK_IMAGE_VIEW_TYPE_2D)
                            .format(format)
                            .subresourceRange(
                                    range -> range.aspectMask(aspect).levelCount(1).layerCount(1));
            checkError(vkCreateImageView(state.device.logical, viewCreateInfo, null, longOutput));
            final long imageView = longOutput.get(0);

            // The default border color is transparent black, like OpenGL
            VkSamplerCreateInfo samplerCreateInfo =
                    VkSamplerCreateInfo.calloc(stack)
                            .sType$Default()
                            .magFilter(filter)
                            .minFilter(filter)
                            .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                            .addressModeU(addressMode)
                            .addressModeV(addressMode)
                            .addressModeW(addressMode)
                            .anisotropyEnable(false)
                            .compareEnable(false)
                            .minLod(0.0f)
                            .maxLod(0.0f);
            checkError(vkCreateSampler(state.device.logical, samplerCreateInfo, null, longOutput));
            final long imageSampler = longOutput.get(0);

            TextureInfoVulkan result =
                    new TextureInfoVulkan()
                            .texture(image)
                            .textureAllocation(imageAllocation)
                            .view(imageView)
                            .sampler(imageSampler);
            result.ownsSampler = true;
            return result;
        }
    }

    /**
     * Create the cascade shadow maps, and the maps of what moves for the cached cascades, cleared
     * to the far plane and ready to be sampled, and give them bindless slots. They are a fixed
     * size, so they don't change when the window resizes.
     *
     * @param state The Vulkan state.
     */
    private void createShadowMaps(@NonNull VulkanState state) {
        shadowMaps = new TextureInfoVulkan[CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT];
        dynamicShadowMaps = new TextureInfoVulkan[CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT];
        final List<TextureInfoVulkan> all = new ArrayList<>();
        for (int i = 0; i < shadowMaps.length; i++) {
            final boolean cached = SunShadowCache.CACHED[i];
            shadowMaps[i] =
                    createShadowMap(
                            state,
                            cached
                                    ? SunShadowCache.STATIC_MAP_SIZE
                                    : CascadeShadowSplit.SHADOW_MAP_SIZE);
            all.add(shadowMaps[i]);
            if (cached) {
                dynamicShadowMaps[i] = createShadowMap(state, SunShadowCache.DYNAMIC_MAP_SIZE);
                all.add(dynamicShadowMaps[i]);
            }
        }
        // Only ever copied into whole before it is read, so it isn't cleared
        scrollCopy = createShadowMap(state, SunShadowCache.STATIC_MAP_SIZE);
        skyMap = createShadowMap(state, SkyOcclusion.MAP_SIZE);
        all.add(skyMap);
        state.sunShadows.invalidateAll();
        state.skyOcclusion.invalidateAll();
        clearShadowMaps(state, all.toArray(new TextureInfoVulkan[0]));
    }

    /**
     * Create one shadow map and give it a bindless slot.
     *
     * @param state The Vulkan state.
     * @param size Its width and height, in texels.
     * @return The map, in the undefined layout.
     */
    private TextureInfoVulkan createShadowMap(@NonNull VulkanState state, int size) {
        final TextureInfoVulkan map =
                createRenderTarget(
                        state,
                        size,
                        size,
                        DEPTH_FORMAT,
                        VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT
                                | VK_IMAGE_USAGE_SAMPLED_BIT
                                | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                                | VK_IMAGE_USAGE_TRANSFER_DST_BIT,
                        VK_IMAGE_ASPECT_DEPTH_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER);
        state.bindlessTextures.register(state, map);
        return map;
    }

    /**
     * Create what only some scenes need, the first frame after one needs it: the point light shadow
     * atlases (128 MB) once a light has a shadow map, and the cascades' translucent maps (72 MB)
     * once there is a see-through material. Until then the shadow and light stages go without. Call
     * between frames, once the frame's fence is waited on.
     *
     * @param state The Vulkan state.
     */
    public void createWhenNeeded(@NonNull VulkanState state) {
        if (pointAtlas == null && state.pointShadows.getMapCount() > 0) {
            pointAtlas = createShadowMap(state, PointShadows.ATLAS_SIZE);
            pointDynamicAtlas = createShadowMap(state, PointShadows.ATLAS_SIZE);
            clearShadowMaps(state, new TextureInfoVulkan[] {pointAtlas, pointDynamicAtlas});
            state.pointShadows.invalidateAll();
            for (PerFrameData data : state.perFrameData) {
                data.pointAtlas = pointAtlas;
                data.pointDynamicAtlas = pointDynamicAtlas;
            }
            log.debug("Created the point light shadow atlases");
        }
        boolean translucent = false;
        for (PerFrameData data : state.perFrameData) {
            translucent |= data.translucentShadowCasters;
        }
        if (translucentMoments == null && translucent) {
            // Drawn whole before they are read
            final int cascades = CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT;
            translucentMoments = new TextureInfoVulkan[cascades];
            translucentAbsorbance = new TextureInfoVulkan[cascades];
            for (int i = 0; i < cascades; i++) {
                translucentMoments[i] = createTranslucentMap(state, TRANSLUCENT_MOMENTS_FORMAT);
                translucentAbsorbance[i] =
                        createTranslucentMap(state, TRANSLUCENT_ABSORBANCE_FORMAT);
            }
            for (PerFrameData data : state.perFrameData) {
                data.cascadeTranslucentMoments = translucentMoments;
                data.cascadeTranslucentAbsorbance = translucentAbsorbance;
            }
            log.debug("Created the translucent shadow maps");
        }
    }

    /**
     * Create one of a cascade's translucent maps and give it a bindless slot.
     *
     * @param state The Vulkan state.
     * @param format Its format.
     * @return The map, in the undefined layout.
     */
    private TextureInfoVulkan createTranslucentMap(@NonNull VulkanState state, int format) {
        final TextureInfoVulkan map =
                createRenderTarget(
                        state,
                        CascadeShadowSplit.TRANSLUCENT_MAP_SIZE,
                        CascadeShadowSplit.TRANSLUCENT_MAP_SIZE,
                        format,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, map);
        return map;
    }

    /**
     * Clear shadow maps to the far plane and leave them ready to be sampled.
     *
     * @param state The Vulkan state.
     * @param shadowMaps The maps, in the undefined layout.
     */
    private static void clearShadowMaps(
            @NonNull VulkanState state, @NonNull TextureInfoVulkan[] shadowMaps) {

        // The light stage samples these even if the shadow stage never draws to them
        state.immediateCommands.submit(
                state,
                commandBuffer -> {
                    try (MemoryStack stack = MemoryStack.stackPush()) {
                        VkImageMemoryBarrier2.Buffer barriers =
                                VkImageMemoryBarrier2.calloc(shadowMaps.length, stack);
                        for (int i = 0; i < shadowMaps.length; i++) {
                            barriers.get(i)
                                    .sType$Default()
                                    .srcStageMask(VK_PIPELINE_STAGE_2_NONE)
                                    .srcAccessMask(VK_ACCESS_2_NONE)
                                    .dstStageMask(VK_PIPELINE_STAGE_2_CLEAR_BIT)
                                    .dstAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                                    .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                                    .image(shadowMaps[i].texture)
                                    .subresourceRange(
                                            range ->
                                                    range.aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                                                            .levelCount(1)
                                                            .layerCount(1));
                        }
                        VkDependencyInfo dependencyInfo =
                                VkDependencyInfo.calloc(stack)
                                        .sType$Default()
                                        .pImageMemoryBarriers(barriers);
                        vkCmdPipelineBarrier2(commandBuffer, dependencyInfo);

                        VkClearDepthStencilValue clearValue =
                                VkClearDepthStencilValue.calloc(stack).depth(1.0f);
                        VkImageSubresourceRange.Buffer ranges =
                                VkImageSubresourceRange.calloc(1, stack);
                        ranges.get(0)
                                .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                                .levelCount(1)
                                .layerCount(1);
                        for (TextureInfoVulkan shadowMap : shadowMaps) {
                            vkCmdClearDepthStencilImage(
                                    commandBuffer,
                                    shadowMap.texture,
                                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                                    clearValue,
                                    ranges);
                        }

                        for (int i = 0; i < shadowMaps.length; i++) {
                            barriers.get(i)
                                    .srcStageMask(VK_PIPELINE_STAGE_2_CLEAR_BIT)
                                    .srcAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                                    .dstStageMask(VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT)
                                    .dstAccessMask(VK_ACCESS_2_SHADER_SAMPLED_READ_BIT)
                                    .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                                    .newLayout(VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
                        }
                        vkCmdPipelineBarrier2(commandBuffer, dependencyInfo);
                    }
                });
    }

    /**
     * Destroy the shadow maps and release their bindless slots.
     *
     * @param state The Vulkan state.
     */
    private void cleanupShadowMaps(@NonNull VulkanState state) {
        for (TextureInfoVulkan shadowMap : shadowMaps) {
            state.bindlessTextures.release(state, shadowMap);
            shadowMap.destroy(state);
        }
        shadowMaps = null;
        for (TextureInfoVulkan shadowMap : dynamicShadowMaps) {
            if (shadowMap != null) {
                state.bindlessTextures.release(state, shadowMap);
                shadowMap.destroy(state);
            }
        }
        dynamicShadowMaps = null;
        for (TextureInfoVulkan[] maps :
                new TextureInfoVulkan[][] {translucentMoments, translucentAbsorbance}) {
            if (maps == null) {
                continue;
            }
            for (TextureInfoVulkan map : maps) {
                state.bindlessTextures.release(state, map);
                map.destroy(state);
            }
        }
        translucentMoments = null;
        translucentAbsorbance = null;
        state.bindlessTextures.release(state, scrollCopy);
        scrollCopy.destroy(state);
        scrollCopy = null;
        state.bindlessTextures.release(state, skyMap);
        skyMap.destroy(state);
        skyMap = null;
        for (TextureInfoVulkan atlas : new TextureInfoVulkan[] {pointAtlas, pointDynamicAtlas}) {
            if (atlas != null) {
                state.bindlessTextures.release(state, atlas);
                atlas.destroy(state);
            }
        }
        pointAtlas = null;
        pointDynamicAtlas = null;
    }

    private void createShaderData(int width, int height, @NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // TODO(ches) make the gBuffer like 2560 × 1440, just use viewport+scissor if smaller
            // than that
            VkExtent3D imageExtent = VkExtent3D.calloc(stack);
            imageExtent.set(width, height, 1);
            state.realSize.set(width, height, 1);
            state.depthPyramid = new DepthPyramid(state);
            state.depthPyramid.resize(state, width, height);
            state.bloomChain = new BloomChain(state);
            state.bloomChain.resize(state, width, height);
            state.oitVolume = new OitVolume(state);
            state.oitVolume.resize(state, width, height);
            state.fogVolume = new FogVolume(state);
            state.fogVolume.resize(state, width, height);
            state.particlePool =
                    new ParticlePool(
                            state, Math.max(1, GraphicsManager.getSettings().maxParticles));
            state.waterVolume = new WaterVolume();
            state.occupancy = new OccupancyVolume(state);
            state.deformation = new DeformationField(state);
            state.environment = new Environment(state);
            state.volumeBricks = new VolumeBricks(state);

            // SharedBuffer adds device address and transfer destination usage to all of these
            final int STORAGE = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
            final int UNIFORM = VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT;

            for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
                state.perFrameData[i] = new PerFrameData();

                final long DEFERRED_UNTIL_LATER = 0;
                state.perFrameData[i].animationOffsets =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].guiUniforms =
                        SharedBuffer.allocate(
                                ShaderBindings.GUI.UNIFORMS_BUFFER_SIZE, state, UNIFORM);
                state.perFrameData[i].guiCommands =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].guiPoints =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].guiPointDetails =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].guiVertices =
                        SharedBuffer.allocate(
                                DEFERRED_UNTIL_LATER, state, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
                state.perFrameData[i].guiTextureIndices =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].guiFontStaging =
                        SharedBuffer.allocate(
                                DEFERRED_UNTIL_LATER, state, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
                state.perFrameData[i].lightUniforms =
                        SharedBuffer.allocate(
                                ShaderBindings.Light.UNIFORMS_BUFFER_SIZE, state, UNIFORM);
                state.perFrameData[i].lights =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].lightTree =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].pointShadowMaps =
                        SharedBuffer.allocate(
                                (long) PointShadows.MAX_MAPS * PointShadows.MAP_ENTRY_SIZE,
                                state,
                                STORAGE);
                state.perFrameData[i].materialTransparency =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].lightClusters =
                        SharedBuffer.allocateDeviceLocal(
                                ShaderBindings.LightCull.CLUSTERS_BUFFER_SIZE, state, STORAGE);
                state.perFrameData[i].lightClusterStats =
                        SharedBuffer.allocate(
                                (long) ShaderBindings.LightCull.STATS_COUNT * Integer.BYTES,
                                state,
                                STORAGE);
                state.perFrameData[i].sceneUniforms =
                        SharedBuffer.allocate(
                                ShaderBindings.Scene.UNIFORMS_BUFFER_SIZE, state, UNIFORM);
                state.perFrameData[i].sceneModelMatrices =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].scenePreviousMatrices =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].cullFrusta =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].cullCounters =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].cullView =
                        SharedBuffer.allocate(ShaderBindings.Cull.VIEW_SIZE, state, STORAGE);
                state.perFrameData[i].visibleInstances =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                // Filled in by the culling pass as well as read as draws
                state.perFrameData[i].sceneDrawCommands =
                        SharedBuffer.allocate(
                                DEFERRED_UNTIL_LATER,
                                state,
                                VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | STORAGE);
                state.perFrameData[i].lodDrawCommands =
                        SharedBuffer.allocate(
                                DEFERRED_UNTIL_LATER,
                                state,
                                VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | STORAGE);
                state.perFrameData[i].lodListLayout =
                        SharedBuffer.allocateDeviceLocal(
                                LodRenderer.LIST_LAYOUT_BYTES,
                                state,
                                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
                state.perFrameData[i].lodCounts =
                        SharedBuffer.allocate(
                                DEFERRED_UNTIL_LATER,
                                state,
                                VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | STORAGE);
                state.perFrameData[i].lodWorlds =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].modelDrawInfo = new LinkedHashMap<>();
                state.perFrameData[i].debugVertices =
                        SharedBuffer.allocate(
                                DEFERRED_UNTIL_LATER, state, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
                state.perFrameData[i].skyboxUniforms =
                        SharedBuffer.allocate(
                                ShaderBindings.Skybox.UNIFORMS_BUFFER_SIZE, state, UNIFORM);
                state.perFrameData[i].filterUniforms =
                        SharedBuffer.allocate(
                                ShaderBindings.Filter.UNIFORMS_BUFFER_SIZE, state, UNIFORM);
                state.perFrameData[i].materials =
                        SharedBuffer.allocate(DEFERRED_UNTIL_LATER, state, STORAGE);
                state.perFrameData[i].cascadeShadowSplits =
                        new CascadeShadowSplit[CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT];

                createIntermediaryTextures(state, state.perFrameData[i], imageExtent);
            }
        }
    }

    private void createIntermediaryTextures(
            @NonNull VulkanState state,
            @NonNull PerFrameData data,
            @NonNull VkExtent3D imageExtent) {
        data.cascadeShadows = shadowMaps;
        data.cascadeDynamicShadows = dynamicShadowMaps;
        data.cascadeTranslucentMoments = translucentMoments;
        data.cascadeTranslucentAbsorbance = translucentAbsorbance;
        data.cascadeScrollCopy = scrollCopy;
        data.skyMap = skyMap;
        data.pointAtlas = pointAtlas;
        data.pointDynamicAtlas = pointDynamicAtlas;
        data.skyView = new CascadeShadowSplit();
        for (int shadow = 0; shadow < CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT; shadow++) {
            data.cascadeShadowSplits[shadow] = new CascadeShadowSplit();
        }
        data.gBuffer = generateGBuffer(state, imageExtent);

        // These are sampled through the bindless array by the light stage
        for (TextureInfoVulkan texture : data.gBuffer.textures()) {
            state.bindlessTextures.register(state, texture);
        }
        state.bindlessTextures.register(state, data.gBuffer.depth());

        data.sceneColor =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        SCENE_COLOR_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
                                | VK_IMAGE_USAGE_SAMPLED_BIT
                                | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                                // Ultra quality lights it from a compute shader
                                | (state.device.physical.rayTracing
                                        ? VK_IMAGE_USAGE_STORAGE_BIT
                                        : 0),
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        // Read through the bindless array by the tone map stage
        state.bindlessTextures.register(state, data.sceneColor);
        // What lies behind the water, copied before it is drawn, read by the water stage
        data.waterBehindColor =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        SCENE_COLOR_FORMAT,
                        VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, data.waterBehindColor);
        data.waterBehindDepth =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        DEPTH_FORMAT,
                        VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_DEPTH_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, data.waterBehindDepth);
        data.waterGate =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        DEPTH_FORMAT,
                        VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_DEPTH_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, data.waterGate);
        // Read through the bindless array, filtered, by the next frame's anti-aliasing as history,
        // and by the tone map stage
        data.taaColor =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        SCENE_COLOR_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, data.taaColor);
        data.oitAccum =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        OIT_ACCUM_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        data.oitExtinction =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        OIT_EXTINCTION_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        // Read through the bindless array by the transparency resolve
        state.bindlessTextures.register(state, data.oitAccum);
        state.bindlessTextures.register(state, data.oitExtinction);
        // Half the size, rounded up, read through the bindless array by the light stage
        data.contactAo =
                createRenderTarget(
                        state,
                        (imageExtent.width() + 1) / 2,
                        (imageExtent.height() + 1) / 2,
                        CONTACT_AO_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, data.contactAo);
        // Half the size, rounded up, read through the bindless array by the skybox
        data.clouds =
                createRenderTarget(
                        state,
                        (imageExtent.width() + 1) / 2,
                        (imageExtent.height() + 1) / 2,
                        CLOUDS_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, data.clouds);
        // A fixed size, read through the bindless array by everything the sun lights
        data.cloudShadow =
                createRenderTarget(
                        state,
                        CloudMath.SHADOW_SIZE,
                        CloudMath.SHADOW_SIZE,
                        CLOUD_SHADOW_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, data.cloudShadow);
        // Full size, read through the bindless array by the visibility filter's passes
        // Ultra quality writes it from a compute shader
        data.visibilityInput =
                createVisibilityTarget(
                        state,
                        imageExtent,
                        VISIBILITY_INPUT_FORMAT,
                        state.device.physical.rayTracing ? VK_IMAGE_USAGE_STORAGE_BIT : 0);
        data.visibilityHistory =
                createVisibilityTarget(state, imageExtent, VISIBILITY_HISTORY_FORMAT);
        data.visibilityPing = createVisibilityTarget(state, imageExtent, VISIBILITY_FILTER_FORMAT);
        data.visibilityPong = createVisibilityTarget(state, imageExtent, VISIBILITY_FILTER_FORMAT);
        data.visibilityReason =
                createVisibilityTarget(state, imageExtent, VISIBILITY_REASON_FORMAT);
        data.oitCullDepth =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        DEPTH_FORMAT,
                        VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT,
                        VK_IMAGE_ASPECT_DEPTH_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);

        // Transfer destination so the filter can clear it if nothing rendered to it
        data.preFilterTexture =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        SCREEN_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
                                | VK_IMAGE_USAGE_SAMPLED_BIT
                                | VK_IMAGE_USAGE_TRANSFER_DST_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        data.finalTexture =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        SCREEN_FORMAT,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
                                | VK_IMAGE_USAGE_SAMPLED_BIT
                                | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_LINEAR,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        if (state.headless) {
            // Stands in for the scene window's swapchain image: the scene is copied in, the GUI
            // drawn over it, and frame captures copy it out
            data.headlessImage =
                    createRenderTarget(
                            state,
                            imageExtent.width(),
                            imageExtent.height(),
                            Presentation.SWAPCHAIN_FORMAT,
                            VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
                                    | VK_IMAGE_USAGE_TRANSFER_DST_BIT
                                    | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
                            VK_IMAGE_ASPECT_COLOR_BIT,
                            VK_FILTER_LINEAR,
                            VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        }
    }

    /** Clean up all the rendering resources. */
    public void cleanup(@NonNull VulkanState state) {
        for (PerFrameData frameData : state.perFrameData) {
            cleanupPerFrameData(state, frameData);
        }
        stageAnimationRender.cleanup(state);
        stageFilterRender.cleanup(state);
        stageDebugRender.cleanup(state);
        stageGuiRender.cleanup(state);
        stageLightRender.cleanup(state);
        stageToneMap.cleanup(state);
        stageTaa.cleanup(state);
        stageOitResolve.cleanup(state);
        stageContactAo.cleanup(state);
        stageCloudRender.cleanup(state);
        stageVisibilityFilter.cleanup(state);
        stageTranslucentRender.cleanup(state);
        stageOitSplat.cleanup(state);
        stageParticleUpdate.cleanup(state);
        stageOitIntegrate.cleanup(state);
        stageOitCullDepth.cleanup(state);
        stageVolumeUpload.cleanup(state);
        stageLodBake.cleanup(state);
        stageVolumeDepth.cleanup(state);
        stageVolumeSplat.cleanup(state);
        stageVolumeColor.cleanup(state);
        stageLightCull.cleanup(state);
        stageEnvironmentUpdate.cleanup(state);
        state.tableScatter.cleanup(state);
        state.tableScatter = null;
        stageInstanceDrawUpdate.cleanup(state);
        stageOccupancyVoxelize.cleanup(state);
        stageDeformUpdate.cleanup(state);
        stageInstanceTransform.cleanup(state);
        stageInstanceCull.cleanup(state);
        stageInstanceCullLate.cleanup(state);
        stageLodCull.cleanup(state);
        stageLodCullLate.cleanup(state);
        stageDepthPyramidBuild.cleanup(state);
        stageSceneRender.cleanup(state);
        stageShadowRender.cleanup(state);
        stageSkyboxRender.cleanup(state);
        stageWaterRender.cleanup(state);
        stageSwapchainPresent.cleanup(state);
        cleanupShadowMaps(state);
        state.depthPyramid.cleanup(state);
        state.depthPyramid = null;
        state.bloomChain.cleanup(state);
        state.bloomChain = null;
        state.oitVolume.cleanup(state);
        state.oitVolume = null;
        state.fogVolume.cleanup(state);
        state.fogVolume = null;
        state.particlePool.cleanup(state);
        state.particlePool = null;
        state.waterVolume.cleanup(state);
        state.waterVolume = null;
        state.occupancy.cleanup(state);
        state.occupancy = null;
        state.deformation.cleanup(state);
        state.deformation = null;
        state.environment.cleanup(state);
        state.environment = null;
        state.volumeBricks.cleanup(state);
        state.volumeBricks = null;
        TextureInfoVulkan fontAtlasInfo = state.textureRegistry.remove(fontAtlas);
        if (fontAtlasInfo != null) {
            GraphicsManager.getDeletionQueue().add(fontAtlasInfo);
        }
        if (IkGui.getIO().fonts.texture == fontAtlas) {
            IkGui.getIO().fonts.texture = null;
        }
        fontAtlas = null;
        TextureInfoVulkan blueNoiseInfo = state.textureRegistry.remove(state.blueNoise);
        if (blueNoiseInfo != null) {
            GraphicsManager.getDeletionQueue().add(blueNoiseInfo);
        }
        state.blueNoise = null;
        skybox.cleanup(state);
        skybox = null;
        quadMesh.cleanup(state);
        quadMesh = null;
    }

    /**
     * Clean up any textures that are tied to the screen size.
     *
     * @param state The state.
     * @param data The frame data we are cleaning up.
     */
    private void cleanupIntermediaryTextures(
            @NonNull VulkanState state, @NonNull PerFrameData data) {
        // Shared between frames, cleaned up separately
        data.cascadeShadows = null;
        data.cascadeDynamicShadows = null;
        data.cascadeTranslucentMoments = null;
        data.cascadeTranslucentAbsorbance = null;
        data.skyMap = null;
        data.pointAtlas = null;
        data.pointDynamicAtlas = null;

        if (data.gBuffer != null) {
            for (TextureInfoVulkan info : data.gBuffer.textures()) {
                state.bindlessTextures.release(state, info);
                info.destroy(state);
            }
            state.bindlessTextures.release(state, data.gBuffer.depth());
            data.gBuffer.depth().destroy(state);
            data.gBuffer = null;
        }

        if (data.oitAccum != null) {
            state.bindlessTextures.release(state, data.oitAccum);
            data.oitAccum.destroy(state);
            data.oitAccum = null;
        }
        if (data.oitExtinction != null) {
            state.bindlessTextures.release(state, data.oitExtinction);
            data.oitExtinction.destroy(state);
            data.oitExtinction = null;
        }
        if (data.oitCullDepth != null) {
            data.oitCullDepth.destroy(state);
            data.oitCullDepth = null;
        }
        data.visibilityInput = releaseTarget(state, data.visibilityInput);
        data.visibilityHistory = releaseTarget(state, data.visibilityHistory);
        data.visibilityPing = releaseTarget(state, data.visibilityPing);
        data.visibilityPong = releaseTarget(state, data.visibilityPong);
        data.visibilityReason = releaseTarget(state, data.visibilityReason);
        data.clouds = releaseTarget(state, data.clouds);
        data.cloudShadow = releaseTarget(state, data.cloudShadow);
        if (data.contactAo != null) {
            state.bindlessTextures.release(state, data.contactAo);
            data.contactAo.destroy(state);
            data.contactAo = null;
        }
        if (data.sceneColor != null) {
            state.bindlessTextures.release(state, data.sceneColor);
            data.sceneColor.destroy(state);
            data.sceneColor = null;
        }
        if (data.waterBehindColor != null) {
            state.bindlessTextures.release(state, data.waterBehindColor);
            data.waterBehindColor.destroy(state);
            data.waterBehindColor = null;
        }
        if (data.waterBehindDepth != null) {
            state.bindlessTextures.release(state, data.waterBehindDepth);
            data.waterBehindDepth.destroy(state);
            data.waterBehindDepth = null;
        }
        if (data.waterGate != null) {
            state.bindlessTextures.release(state, data.waterGate);
            data.waterGate.destroy(state);
            data.waterGate = null;
        }
        if (data.taaColor != null) {
            state.bindlessTextures.release(state, data.taaColor);
            data.taaColor.destroy(state);
            data.taaColor = null;
        }
        if (data.preFilterTexture != null) {
            data.preFilterTexture.destroy(state);
            data.preFilterTexture = null;
        }
        if (data.finalTexture != null) {
            data.finalTexture.destroy(state);
            data.finalTexture = null;
        }
        if (data.headlessImage != null) {
            data.headlessImage.destroy(state);
            data.headlessImage = null;
        }
    }

    private void cleanupPerFrameData(@NonNull VulkanState state, @NonNull PerFrameData data) {
        SharedBuffer.free(data.animationOffsets, state);
        data.animationOffsets = null;
        SharedBuffer.free(data.guiUniforms, state);
        data.guiUniforms = null;
        SharedBuffer.free(data.guiCommands, state);
        data.guiCommands = null;
        SharedBuffer.free(data.guiPoints, state);
        data.guiPoints = null;
        SharedBuffer.free(data.guiPointDetails, state);
        data.guiPointDetails = null;
        SharedBuffer.free(data.guiVertices, state);
        data.guiVertices = null;
        SharedBuffer.free(data.guiTextureIndices, state);
        data.guiTextureIndices = null;
        SharedBuffer.free(data.guiFontStaging, state);
        data.guiFontStaging = null;
        SharedBuffer.free(data.lightUniforms, state);
        data.lightUniforms = null;
        SharedBuffer.free(data.lights, state);
        data.lights = null;
        SharedBuffer.free(data.lightTree, state);
        data.lightTree = null;
        SharedBuffer.free(data.pointShadowMaps, state);
        data.pointShadowMaps = null;
        SharedBuffer.free(data.materialTransparency, state);
        data.materialTransparency = null;
        SharedBuffer.free(data.lightClusters, state);
        data.lightClusters = null;
        SharedBuffer.free(data.lightClusterStats, state);
        data.lightClusterStats = null;
        SharedBuffer.free(data.sceneUniforms, state);
        data.sceneUniforms = null;
        SharedBuffer.free(data.sceneModelMatrices, state);
        data.sceneModelMatrices = null;
        SharedBuffer.free(data.scenePreviousMatrices, state);
        data.scenePreviousMatrices = null;
        SharedBuffer.free(data.cullFrusta, state);
        data.cullFrusta = null;
        SharedBuffer.free(data.cullCounters, state);
        data.cullCounters = null;
        SharedBuffer.free(data.cullView, state);
        data.cullView = null;
        SharedBuffer.free(data.visibleInstances, state);
        data.visibleInstances = null;
        SharedBuffer.free(data.sceneDrawCommands, state);
        data.sceneDrawCommands = null;
        SharedBuffer.free(data.lodDrawCommands, state);
        data.lodDrawCommands = null;
        SharedBuffer.free(data.lodCounts, state);
        data.lodCounts = null;
        SharedBuffer.free(data.lodListLayout, state);
        data.lodListLayout = null;
        SharedBuffer.free(data.lodWorlds, state);
        data.lodWorlds = null;
        data.lodWorldCount = 0;
        data.modelDrawInfo = null;
        SharedBuffer.free(data.skyboxUniforms, state);
        data.skyboxUniforms = null;
        SharedBuffer.free(data.debugVertices, state);
        data.debugVertices = null;
        SharedBuffer.free(data.filterUniforms, state);
        data.filterUniforms = null;
        SharedBuffer.free(data.materials, state);
        data.materials = null;

        data.cascadeShadowSplits = null;

        cleanupIntermediaryTextures(state, data);
    }

    /**
     * Make the blue noise tile the shaders draw their random choices from, the same every run.
     *
     * @param state The Vulkan state.
     */
    private void createBlueNoise(@NonNull VulkanState state) {
        final BlueNoise noise = new BlueNoise(BLUE_NOISE_SIZE);
        noise.generate(BLUE_NOISE_SEED);
        final int count = BLUE_NOISE_SIZE * BLUE_NOISE_SIZE;
        final ByteBuffer texels = MemoryUtil.memAlloc(count * Short.BYTES);
        try {
            for (int y = 0; y < BLUE_NOISE_SIZE; ++y) {
                for (int x = 0; x < BLUE_NOISE_SIZE; ++x) {
                    // The middle of the rank's step, as R16_UNORM
                    final int value = (int) Math.round(noise.value(x, y) * UNORM16_MAX);
                    texels.putShort((y * BLUE_NOISE_SIZE + x) * Short.BYTES, (short) value);
                }
            }
            state.blueNoise =
                    GraphicsManager.getRenderInstance()
                            .getTextureLoader()
                            .loadNow(
                                    GraphicsPlugin.PLUGIN_NAME,
                                    texels,
                                    Format.R16_UNORM,
                                    BLUE_NOISE_SIZE,
                                    BLUE_NOISE_SIZE);
        } finally {
            MemoryUtil.memFree(texels);
        }
    }

    /**
     * Make a full size target for the visibility filter, registered in the bindless array.
     *
     * @param state The Vulkan state.
     * @param imageExtent The scene's size.
     * @param format Its VkFormat.
     * @return The target.
     */
    private TextureInfoVulkan createVisibilityTarget(
            @NonNull VulkanState state, @NonNull VkExtent3D imageExtent, int format) {
        return createVisibilityTarget(state, imageExtent, format, 0);
    }

    /**
     * Create one of the visibility filter's targets, sampled through the bindless array.
     *
     * @param state The Vulkan state.
     * @param imageExtent The size.
     * @param format The format.
     * @param extraUsage Usage beyond a color attachment that is sampled, such as storage.
     * @return The target.
     */
    private TextureInfoVulkan createVisibilityTarget(
            @NonNull VulkanState state,
            @NonNull VkExtent3D imageExtent,
            int format,
            int extraUsage) {
        final TextureInfoVulkan target =
                createRenderTarget(
                        state,
                        imageExtent.width(),
                        imageExtent.height(),
                        format,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
                                | VK_IMAGE_USAGE_SAMPLED_BIT
                                | extraUsage,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        state.bindlessTextures.register(state, target);
        return target;
    }

    /**
     * Release a target from the bindless array and destroy it, if there is one.
     *
     * @param state The Vulkan state.
     * @param target The target, or null.
     * @return Null, to clear the field it came from.
     */
    private static TextureInfoVulkan releaseTarget(
            @NonNull VulkanState state, TextureInfoVulkan target) {
        if (target != null) {
            state.bindlessTextures.release(state, target);
            target.destroy(state);
        }
        return null;
    }

    private void createGuiFont() {
        FontAtlas fontAtlas1 = IkGui.getIO().fonts;
        final String notoSans = "fonts/NotoSans.ttf";
        if (!fontAtlas1.loadFont(notoSans)) {
            log.error("Issue setting up GUI font");
        }
        IkGui.setFont(notoSans, 12);
        IkGui.setFontFallbacks(notoSans);
        fontAtlas1.addDefaultCharacters(notoSans, IkGui.getFontSize());

        this.fontAtlas =
                GraphicsManager.getRenderInstance()
                        .getTextureLoader()
                        .loadNow(
                                GraphicsPlugin.PLUGIN_NAME,
                                null,
                                Format.R8G8B8A8_UNORM,
                                FontAtlas.FONT_ATLAS_IMAGE_WIDTH,
                                FontAtlas.FONT_ATLAS_IMAGE_HEIGHT);
        // So debug tools like the demo and metrics windows can show the atlas
        fontAtlas1.texture = this.fontAtlas;
    }

    private GBuffer generateGBuffer(@NonNull VulkanState state, @NonNull VkExtent3D imageExtent) {
        final int width = imageExtent.width();
        final int height = imageExtent.height();
        final int colorUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;

        // Read 1:1 by the light stage, so nearest filtering like in OpenGL
        TextureInfoVulkan[] textures = new TextureInfoVulkan[GBuffer.TEXTURE_COUNT];
        for (int i = 0; i < GBuffer.MATERIAL; i++) {
            textures[i] =
                    createRenderTarget(
                            state,
                            width,
                            height,
                            GBUFFER_COLOR_FORMAT,
                            colorUsage,
                            VK_IMAGE_ASPECT_COLOR_BIT,
                            VK_FILTER_NEAREST,
                            VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        }
        textures[GBuffer.MATERIAL] =
                createRenderTarget(
                        state,
                        width,
                        height,
                        GBUFFER_MATERIAL_FORMAT,
                        colorUsage,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        textures[GBuffer.EMISSION] =
                createRenderTarget(
                        state,
                        width,
                        height,
                        GBUFFER_EMISSION_FORMAT,
                        colorUsage,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        textures[GBuffer.MOTION] =
                createRenderTarget(
                        state,
                        width,
                        height,
                        GBUFFER_MOTION_FORMAT,
                        colorUsage,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        TextureInfoVulkan depth =
                createRenderTarget(
                        state,
                        width,
                        height,
                        DEPTH_FORMAT,
                        VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT
                                | VK_IMAGE_USAGE_SAMPLED_BIT
                                | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
                        VK_IMAGE_ASPECT_DEPTH_BIT,
                        VK_FILTER_NEAREST,
                        VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);

        return new GBuffer(textures, depth, width, height);
    }

    public PipelineVulkan getPipeline(@NonNull RenderConfig configuration) {
        return renderers.computeIfAbsent(configuration, this::buildPipeline);
    }

    /**
     * Forget the stage lists made so far, so each is made again when next asked for, as when the
     * quality turns Ultra on or off. The stages themselves are kept.
     */
    public void invalidatePipelines() {
        renderers.clear();
    }

    /**
     * The light stage's per-frame set layout, which Ultra's lighting shares.
     *
     * @return The VkDescriptorSetLayout.
     */
    public long getLightSetLayout() {
        return stageLightRender.getDescriptorSetLayout();
    }

    /**
     * Fetch what the filter stage currently shows.
     *
     * @return The current filter view.
     */
    public FilterView getFilterView() {
        return stageFilterRender.getView();
    }

    /**
     * Change what the filter stage shows, starting next frame.
     *
     * @param view The view to show.
     */
    public void setFilterView(@NonNull FilterView view) {
        stageFilterRender.setView(view);
    }

    /**
     * Update the buffers and GUI when we resize the screen.
     *
     * @param width The new screen width in pixels.
     * @param height The new screen height in pixels.
     */
    public void resize(@NonNull VulkanState state, final int width, final int height) {
        if (width <= state.realSize.width() && height <= state.realSize.height()) {
            // We are getting smaller, I don't care
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            /*
             * Keep doubling the image until we get to the full screen size, but always at least fit the window. The
             * monitor size is in screen coordinates, which can be smaller than the window in pixels (high DPI on
             * macOS), and windows can span several monitors.
             */
            final int newWidth =
                    Math.max(
                            width,
                            Math.min(
                                    Math.max(state.realSize.width(), width) * 2,
                                    GlfwPlatform.getLargestMonitorWidth()));
            final int newHeight =
                    Math.max(
                            height,
                            Math.min(
                                    Math.max(state.realSize.height(), height) * 2,
                                    GlfwPlatform.getLargestMonitorHeight()));

            VkExtent3D imageExtent = VkExtent3D.calloc(stack);
            imageExtent.set(newWidth, newHeight, 1);

            state.realSize.set(newWidth, newHeight, 1);

            for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
                cleanupIntermediaryTextures(state, state.perFrameData[i]);
                createIntermediaryTextures(state, state.perFrameData[i], imageExtent);
            }
            state.depthPyramid.resize(state, newWidth, newHeight);
            state.bloomChain.resize(state, newWidth, newHeight);
            state.oitVolume.resize(state, newWidth, newHeight);
            state.fogVolume.resize(state, newWidth, newHeight);
        }
    }
}
