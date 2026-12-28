package com.ikalagaming.graphics.vulkan.stages;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.graph.CascadeShadowSplit;
import com.ikalagaming.graphics.graph.ChangedBoxes;
import com.ikalagaming.graphics.graph.OccupancyClipmap;
import com.ikalagaming.graphics.scene.Fog;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.lights.AmbientLight;
import com.ikalagaming.graphics.scene.lights.DirectionalLight;
import com.ikalagaming.graphics.vulkan.*;

import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;

/**
 * Handles rendering the lighting for a scene, given the g-buffer, lighting, and shadow information.
 * Renders linear light into the HDR scene color, clearing the sky's pixels for the skybox, and
 * leaves it as a color attachment for the stages after; {@link ToneMap} turns it into the image
 * shown.
 */
@Setter
@Slf4j
public class LightRender implements RenderStage {

    /** The name of the fog's part of the frame timings. */
    public static final String FOG_TIMING = "Fog";

    /** What the particles' lighting is called in frame timings. */
    public static final String PARTICLE_LIGHT_TIMING = "ParticleLight";

    /** The most the fog's phase anisotropy goes either way, short of all one way. */
    private static final float MAX_ANISOTROPY = 0.95f;

    /** Scratch for the sun's direction in view space, as the uniforms are written every frame. */
    private static final Vector4f AUX_DIR = new Vector4f();

    /** Scratch for the sun's color. */
    private static final Vector3f SUN_COLOR = new Vector3f();

    /** Scratch for a vector written straight into the uniforms. */
    private static final Vector3f SCRATCH3 = new Vector3f();

    /** Scratch for the environment light's scale. */
    private static final Vector4f ENVIRONMENT_SCALE = new Vector4f();

    /** Scratch for the sky's glow. */
    private static final Vector4f ENVIRONMENT_GLOW = new Vector4f();

    /** The sets the fog, particles and lighting share, kept. Render thread. */
    private final long[] lightSets = new long[4];

    /** The lighting pass's sets: {@link #lightSets} and the fog volume's. */
    private final long[] lightingSets = new long[5];

    /** The storage buffers, kept. */
    private final SharedBuffer[] storageBuffers = new SharedBuffer[5];

    /**
     * The frame's storage buffers, in the order of {@link #STORAGE_BINDINGS}.
     *
     * @param frameData The frame.
     * @return The kept array, filled.
     */
    private SharedBuffer[] storageBuffers(@NonNull PerFrameData frameData) {
        storageBuffers[0] = frameData.lights;
        storageBuffers[1] = frameData.materials;
        storageBuffers[2] = frameData.lightClusters;
        storageBuffers[3] = frameData.pointShadowMaps;
        storageBuffers[4] = frameData.lightTree;
        return storageBuffers;
    }

    /** The storage buffer bindings in the descriptor set, in the order we update them. */
    private static final int[] STORAGE_BINDINGS = {
        ShaderBindings.Light.LIGHTS_BINDING,
        ShaderBindings.Light.MATERIALS_BINDING,
        ShaderBindings.Light.CLUSTERS_BINDING,
        ShaderBindings.Light.POINT_SHADOWS_BINDING,
        ShaderBindings.Light.LIGHT_TREE_BINDING
    };

    /** The shader to use for rendering. */
    @NonNull private ShaderVulkan shader;

    /** A mesh for rendering onto. */
    @NonNull private QuadMesh quadMesh;

    /** Fills the fog volume, which the scene is lit through. */
    @NonNull private final FogRender fogRender;

    /** Lights the particles, with this stage's sets, before they are drawn. */
    @NonNull private final ParticleLight particleLight;

    /** VkDescriptorSetLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long descriptorSetLayout;

    /** VkPipelineLayout pointer, will be VK_NULL_HANDLE if not set up. */
    private long pipelineLayout;

    /**
     * VkPipeline pointer, writing the sampled light for the visibility filter too, will be
     * VK_NULL_HANDLE if not set up.
     */
    private long pipeline;

    /**
     * VkPipeline pointer for frames that don't split out the sampled light, into the scene color
     * alone. A missing attachment needs the pipeline made without it, unless the device enables
     * dynamicRenderingUnusedAttachments.
     */
    private long colorPipeline;

    /** VkDescriptorPool pointer, will be VK_NULL_HANDLE if not set up. */
    private long descriptorPool;

    /** The VkDescriptorSet for each frame in flight, VK_NULL_HANDLE if not set up. */
    private final long[] descriptorSets;

    /**
     * The VkBuffer each storage binding of each frame's descriptor set points at, so we know when
     * to rewrite them.
     */
    private final long[][] writtenBuffers;

    /**
     * Set up the light render.
     *
     * @param shader Shader to use for rendering.
     * @param quadMesh Mesh for rendering onto.
     * @param fogRender Fills the fog volume, before the scene is lit through it.
     * @param particleLight Lights the particles, with the same sets.
     */
    public LightRender(
            final @NonNull ShaderVulkan shader,
            final @NonNull QuadMesh quadMesh,
            final @NonNull FogRender fogRender,
            final @NonNull ParticleLight particleLight) {
        this.shader = shader;
        this.quadMesh = quadMesh;
        this.fogRender = fogRender;
        this.particleLight = particleLight;

        this.descriptorSetLayout = VK_NULL_HANDLE;
        this.pipelineLayout = VK_NULL_HANDLE;
        this.pipeline = VK_NULL_HANDLE;
        this.colorPipeline = VK_NULL_HANDLE;
        this.descriptorPool = VK_NULL_HANDLE;
        this.descriptorSets = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];
        this.writtenBuffers =
                new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT][STORAGE_BINDINGS.length];
    }

    @Override
    public void initialize(@NonNull VulkanState vulkanState) {
        log.debug("Initializing light render");
        createPipelineLayout(vulkanState);
        pipeline =
                FullScreenPass.createPipeline(
                        vulkanState,
                        shader,
                        pipelineLayout,
                        new int[] {
                            PipelineManagerVulkan.SCENE_COLOR_FORMAT,
                            PipelineManagerVulkan.VISIBILITY_INPUT_FORMAT
                        },
                        null);
        colorPipeline =
                FullScreenPass.createPipeline(
                        vulkanState,
                        shader,
                        pipelineLayout,
                        PipelineManagerVulkan.SCENE_COLOR_FORMAT,
                        null);
        fogRender.initialize(vulkanState, descriptorSetLayout);
        particleLight.initialize(vulkanState, descriptorSetLayout);
    }

    @Override
    public void cleanup(@NonNull VulkanState vulkanState) {
        fogRender.cleanup(vulkanState);
        particleLight.cleanup(vulkanState);
        // Freed along with the pool
        Arrays.fill(descriptorSets, VK_NULL_HANDLE);
        vkDestroyDescriptorPool(vulkanState.device.logical, descriptorPool, null);
        descriptorPool = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, pipeline, null);
        pipeline = VK_NULL_HANDLE;
        vkDestroyPipeline(vulkanState.device.logical, colorPipeline, null);
        colorPipeline = VK_NULL_HANDLE;
        vkDestroyPipelineLayout(vulkanState.device.logical, pipelineLayout, null);
        pipelineLayout = VK_NULL_HANDLE;
        vkDestroyDescriptorSetLayout(vulkanState.device.logical, descriptorSetLayout, null);
        descriptorSetLayout = VK_NULL_HANDLE;
    }

    @Override
    public void render(
            Scene scene,
            @NonNull SceneTarget sceneTarget,
            @NonNull VulkanState vulkanState,
            RenderConfig renderConfig) {
        final VkCommandBuffer commandBuffer =
                vulkanState.commandBuffersGraphics[vulkanState.frameIndex];
        final PerFrameData frameData = vulkanState.perFrameData[vulkanState.frameIndex];
        final TextureInfoVulkan target = frameData.sceneColor;

        // The fog volume is filled for the scene's fog, any medium volumes, or water, whose medium
        // it carries under the surface
        frameData.fogFilled =
                scene.getFog().isActive()
                        || scene.getMediumRegistry().getCount() > 0
                        || scene.getWaterRegistry().getCount() > 0
                        || CloudRender.reachesFog(scene)
                        || !renderConfig.preview()
                                && vulkanState.particlesFor(scene) != null
                                && vulkanState.particlesFor(scene).readVolumetricCount() > 0;
        // The sampled lights' light is left out for the visibility filter to smooth and add back
        final boolean ultra = vulkanState.ultra != null && !renderConfig.preview();
        frameData.visibilitySplit =
                ultra
                        ? VisibilityFilter.splitsUltra(renderConfig)
                        : VisibilityFilter.splits(renderConfig);
        // The light cull stage wrote the lights and sorted them into clusters
        updateUniforms(scene, vulkanState, frameData, frameData.lightCount, renderConfig.preview());
        SceneRender.writeStorageBindings(
                vulkanState,
                descriptorSets[vulkanState.frameIndex],
                storageBuffers(frameData),
                STORAGE_BINDINGS,
                writtenBuffers[vulkanState.frameIndex]);

        final int width = Math.min(sceneTarget.width(), vulkanState.realSize.width());
        final int height = Math.min(sceneTarget.height(), vulkanState.realSize.height());
        // Kept, as they are set every frame; the fog and particles only read them in the call
        final long[] sets = lightSets;
        sets[0] = descriptorSets[vulkanState.frameIndex];
        sets[1] = vulkanState.bindlessTextures.getDescriptorSet();
        sets[2] = vulkanState.occupancy.getSet();
        sets[3] = vulkanState.environment.getSet();
        // The fog, lit by what lights the scene, before the scene is lit through it
        if (frameData.fogFilled && width > 0 && height > 0) {
            fogRender.record(commandBuffer, vulkanState, sets, width, height, scene);
            vulkanState.frameTimings.mark(commandBuffer, vulkanState.frameIndex, FOG_TIMING);
        } else {
            fogRender.skip(vulkanState);
        }
        // The particles, lit once each by the same lights, before the billboards draw them
        particleLight.record(commandBuffer, vulkanState, sets, scene, ultra);
        vulkanState.frameTimings.mark(commandBuffer, vulkanState.frameIndex, PARTICLE_LIGHT_TIMING);

        if (ultra) {
            // Ultra quality lights the scene with its own compute passes, which trace rays
            final long[] lighting = lightingSets;
            System.arraycopy(sets, 0, lighting, 0, sets.length);
            lighting[sets.length] = vulkanState.fogVolume.getReadSet();
            vulkanState.ultra.light(
                    commandBuffer,
                    vulkanState,
                    scene,
                    lighting,
                    width,
                    height,
                    frameData.visibilitySplit);
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Last read by the tone map stage, a frame or more ago
            Commands.imageBarrier(
                    commandBuffer,
                    target.texture,
                    VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_2_NONE,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            if (frameData.visibilitySplit) {
                // Last read by this frame slot's visibility filter, a frame or more ago
                Commands.imageBarrier(
                        commandBuffer,
                        frameData.visibilityInput.texture,
                        VK_IMAGE_ASPECT_COLOR_BIT,
                        VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                        VK_ACCESS_2_NONE,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                        VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_IMAGE_LAYOUT_UNDEFINED,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }

            // Cleared, so the sky's pixels are empty until the skybox draws them. The sampled
            // light is cleared to nothing sampled, and has no target when it isn't split out.
            final boolean split = frameData.visibilitySplit;
            VkRenderingAttachmentInfo.Buffer colorAttachments =
                    VkRenderingAttachmentInfo.calloc(split ? 2 : 1, stack);
            colorAttachments
                    .get(0)
                    .sType$Default()
                    .imageView(target.view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            if (split) {
                colorAttachments
                        .get(1)
                        .sType$Default()
                        .imageView(frameData.visibilityInput.view)
                        .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                        .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
                colorAttachments.get(1).clearValue().color().float32(3, 1.0f);
            }
            VkRenderingInfo renderingInfo =
                    Commands.renderArea(
                                    VkRenderingInfo.calloc(stack).sType$Default(), width, height)
                            .layerCount(1)
                            .pColorAttachments(colorAttachments);
            vkCmdBeginRendering(commandBuffer, renderingInfo);

            if (width > 0 && height > 0) {
                vkCmdBindPipeline(
                        commandBuffer,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        split ? pipeline : colorPipeline);

                final long[] lighting = lightingSets;
                System.arraycopy(sets, 0, lighting, 0, sets.length);
                lighting[sets.length] = vulkanState.fogVolume.getReadSet();
                Commands.bindDescriptorSets(
                        commandBuffer,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        pipelineLayout,
                        0,
                        lighting);
                FullScreenPass.draw(commandBuffer, quadMesh, width, height, stack);
            }

            vkCmdEndRendering(commandBuffer);
        }
    }

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** The largest bindless index that packs into half of {@code CascadeShadow.translucentMaps}. */
    private static final int PACKED_INDEX = (1 << Short.SIZE) - 1;

    /**
     * A cascade's translucent maps' bindless indices, packed for {@code CascadeShadow}: the moments
     * in the low 16 bits and the absorbance in the high.
     *
     * @param frameData This frame's data.
     * @param cascade Which cascade.
     * @return The packed indices, or -1 for none.
     */
    private static int translucentMaps(@NonNull PerFrameData frameData, int cascade) {
        if (frameData.cascadeTranslucentMoments == null || !frameData.translucentShadowCasters) {
            return -1;
        }
        final int moments = frameData.cascadeTranslucentMoments[cascade].bindlessIndex;
        final int absorbance = frameData.cascadeTranslucentAbsorbance[cascade].bindlessIndex;
        if (moments < 0 || absorbance < 0 || moments > PACKED_INDEX || absorbance > PACKED_INDEX) {
            return -1;
        }
        return moments | absorbance << Short.SIZE;
    }

    /**
     * Write the uniforms for the current frame.
     *
     * @param scene The scene.
     * @param vulkanState The Vulkan state.
     * @param frameData The data for the current frame.
     * @param lightCount How many lights are in the lights buffer.
     * @param preview Whether a preview scene is drawn, which the world's sky map and occupancy
     *     volume don't cover.
     */
    private static void updateUniforms(
            @NonNull Scene scene,
            @NonNull VulkanState vulkanState,
            @NonNull PerFrameData frameData,
            int lightCount,
            boolean preview) {
        final ByteBuffer uniformData =
                frameData.lightUniforms.mapped(ShaderBindings.Light.UNIFORMS_BUFFER_SIZE);

        scene.getProjection()
                .getInverseJitteredProjectionMatrix()
                .get(ShaderBindings.Light.INVERSE_PROJECTION_MATRIX_OFFSET, uniformData);
        scene.getProjection()
                .getJitteredProjectionMatrix()
                .get(ShaderBindings.Light.PROJECTION_MATRIX_OFFSET, uniformData);
        scene.getCamera()
                .getInvViewMatrix()
                .get(ShaderBindings.Light.INVERSE_VIEW_MATRIX_OFFSET, uniformData);

        // Lights are physical; the GPU gets them pre-exposed, see LightUnits
        final float preExposure = scene.getPreExposure();
        AmbientLight ambientLight = scene.getSceneLights().getAmbientLight();
        int offset = ShaderBindings.Light.AMBIENT_LIGHT_OFFSET;
        ambientLight.getColor().get(offset + ShaderBindings.Light.AmbientLight.COLOR, uniformData);
        uniformData.putFloat(
                offset + ShaderBindings.Light.AmbientLight.INTENSITY,
                ambientLight.getIntensity() * preExposure);

        // The light direction is in view space, like the other lights and the normals
        DirectionalLight dirLight = scene.getSceneLights().getDirLight();
        final Vector4f auxDir = AUX_DIR.set(dirLight.getDirection(), 0);
        auxDir.mul(scene.getCamera().getViewMatrix());
        offset = ShaderBindings.Light.DIRECTIONAL_LIGHT_OFFSET;
        // Under a physical sky the sun's light crosses the atmosphere first, going red near the
        // horizon and out below it
        final Vector3f sunColor = SUN_COLOR.set(dirLight.getColor());
        final PhysicalSky atmosphere = scene.getPhysicalSky();
        if (atmosphere != null) {
            final Vector3f toward = AtmosphereMath.towardSun(atmosphere, dirLight.getDirection());
            sunColor.mul(
                    AtmosphereMath.transmittance(
                            AtmosphereMath.cameraRadius(
                                    atmosphere, scene.getCamera().getPosition().y()),
                            toward.y));
        }
        sunColor.get(offset + ShaderBindings.Light.DirectionalLight.COLOR, uniformData);
        SCRATCH3.set(auxDir.x, auxDir.y, auxDir.z)
                .get(offset + ShaderBindings.Light.DirectionalLight.DIRECTION, uniformData);
        uniformData.putFloat(
                offset + ShaderBindings.Light.DirectionalLight.INTENSITY,
                dirLight.getIntensity() * preExposure);

        uniformData.putInt(ShaderBindings.Light.LIGHT_COUNT_OFFSET, lightCount);
        uniformData.putInt(
                ShaderBindings.Light.CLUSTER_HEAT_MAP_OFFSET,
                scene.getDebugVisualizers().isClusterHeatMap() ? 1 : 0);
        uniformData.putFloat(
                ShaderBindings.Light.CLUSTER_LOG_SCALE_OFFSET,
                ClusterMath.logScale(scene.getViewDistance()));

        final CascadeShadowSplit sky = frameData.skyView;
        sky.getProjViewMatrix()
                .get(ShaderBindings.Light.SKY_PROJECTION_VIEW_MATRIX_OFFSET, uniformData);
        uniformData.putInt(
                ShaderBindings.Light.SKY_MAP_INDEX_OFFSET,
                !preview && GraphicsManager.getSettings().skyOcclusion && frameData.skyMap != null
                        ? frameData.skyMap.bindlessIndex
                        : -1);
        uniformData.putFloat(ShaderBindings.Light.SKY_DEPTH_RANGE_OFFSET, sky.getDepthRange());
        uniformData.putFloat(
                ShaderBindings.Light.SKY_LIGHT_FLOOR_OFFSET,
                (float) GraphicsManager.getSettings().skyLightFloor);
        uniformData.putInt(
                ShaderBindings.Light.SKY_OCCLUSION_VIEW_OFFSET,
                scene.getDebugVisualizers().isSkyOcclusionView() ? 1 : 0);
        // The occupancy levels, from render space
        final OccupancyClipmap clipmap = vulkanState.occupancy.getClipmap();
        final Vector3dc camera = scene.getCamera().getPosition();
        boolean occupancyReady = !preview && GraphicsManager.getSettings().occupancy;
        for (int level = 0; level < OccupancyClipmap.LEVELS; ++level) {
            final long[] origin = clipmap.origin(level);
            final int size = OccupancyClipmap.VOXEL_SIZES[level];
            final int at = ShaderBindings.Light.OCCUPANCY_ORIGINS_OFFSET + level * 4 * Float.BYTES;
            for (int axis = 0; axis < 3; ++axis) {
                uniformData.putFloat(
                        at + axis * Float.BYTES,
                        (float) ((double) origin[axis] * size - camera.get(axis)));
                uniformData.putInt(
                        ShaderBindings.Light.OCCUPANCY_TEXELS_OFFSET
                                + (level * 4 + axis) * Integer.BYTES,
                        OccupancyClipmap.texel(origin[axis]));
            }
            uniformData.putFloat(at + 3 * Float.BYTES, size);
            occupancyReady &= clipmap.isValid(level);
        }
        uniformData.putInt(ShaderBindings.Light.OCCUPANCY_ENABLED_OFFSET, occupancyReady ? 1 : 0);
        uniformData.putInt(
                ShaderBindings.Light.OCCUPANCY_VIEW_OFFSET,
                scene.getDebugVisualizers().isOccupancyView() ? 1 : 0);
        uniformData.putFloat(
                ShaderBindings.Light.OCCUPANCY_AO_REACH_OFFSET,
                GraphicsManager.getSettings().occupancyAo
                        ? (float) GraphicsManager.getSettings().occupancyAoReach
                        : 0);
        uniformData.putInt(
                ShaderBindings.Light.OCCUPANCY_AO_VIEW_OFFSET,
                scene.getDebugVisualizers().isOccupancyAoView() ? 1 : 0);
        uniformData.putInt(
                ShaderBindings.Light.OCCUPANCY_RAY_VIEW_OFFSET,
                scene.getDebugVisualizers().isOccupancyRayView() ? 1 : 0);
        // Only the world's frames work it out; previews go without
        uniformData.putInt(
                ShaderBindings.Light.CONTACT_AO_INDEX_OFFSET,
                !preview && frameData.contactAoWritten ? frameData.contactAo.bindlessIndex : -1);
        uniformData.putInt(
                ShaderBindings.Light.CONTACT_AO_VIEW_OFFSET,
                scene.getDebugVisualizers().isContactAoView() ? 1 : 0);
        uniformData.putInt(
                ShaderBindings.Light.BLUE_NOISE_INDEX_OFFSET,
                vulkanState.textureRegistry.slotOrDefault(vulkanState.blueNoise));
        uniformData.putInt(ShaderBindings.Light.FRAME_NUMBER_OFFSET, (int) vulkanState.frameNumber);
        // The clouds, and their shadow when the cloud stage drew it this frame
        CloudMath.putLayer(
                uniformData,
                ShaderBindings.Light.CLOUDS_OFFSET,
                scene.getPhysicalSky() != null ? scene.getClouds() : null,
                scene.getCamera().getPosition(),
                CloudDrift.now(scene.getClouds()));
        frameData.cloudShadowPlace.get(ShaderBindings.Light.CLOUD_SHADOW_OFFSET, uniformData);
        uniformData.putInt(
                ShaderBindings.Light.CLOUD_SHADOW_INDEX_OFFSET,
                !preview && frameData.cloudsWritten ? frameData.cloudShadow.bindlessIndex : -1);
        uniformData.putInt(
                ShaderBindings.Light.VISIBILITY_SAMPLING_OFFSET,
                frameData.visibilitySplit
                        ? ShaderBindings.Light.VISIBILITY_SPLIT
                        : !preview && GraphicsManager.getSettings().visibilitySampling ? 1 : 0);
        uniformData.putInt(
                ShaderBindings.Light.VISIBILITY_HISTORY_VIEW_OFFSET,
                frameData.visibilitySplit && scene.getDebugVisualizers().isVisibilityHistoryView()
                        ? 1
                        : 0);
        // Where surfaces changed lately, for the filter to start over for rays through them. Only
        // the world's frames count down how long they are kept.
        final ChangedBoxes changes =
                vulkanState.occupancy == null ? null : vulkanState.occupancy.getChanges();
        final int changed = frameData.visibilitySplit && changes != null ? changes.count() : 0;
        uniformData.putInt(ShaderBindings.Light.CHANGED_BOX_COUNT_OFFSET, changed);
        for (int i = 0; i < changed; ++i) {
            for (int corner = 0; corner < ChangedBoxes.CORNERS; ++corner) {
                final int axis = corner % AXES;
                final double origin = axis == 0 ? camera.x() : axis == 1 ? camera.y() : camera.z();
                uniformData.putFloat(
                        ShaderBindings.Light.CHANGED_BOXES_OFFSET
                                + (2 * i + corner / AXES) * 4 * Float.BYTES
                                + axis * Float.BYTES,
                        (float) (changes.get(i, corner) - origin));
            }
        }
        if (!preview && changes != null) {
            changes.age();
        }
        uniformData.putInt(
                ShaderBindings.Light.OCCUPANCY_RAYS_OFFSET,
                GraphicsManager.getSettings().occupancyLightRays
                        ? Math.clamp(
                                GraphicsManager.getSettings().occupancyRaysPerPixel,
                                0,
                                ShaderBindings.Light.MAX_OCCUPANCY_RAYS)
                        : 0);
        uniformData.putInt(
                ShaderBindings.Light.POINT_ATLAS_INDEX_OFFSET,
                frameData.pointAtlas == null ? -1 : frameData.pointAtlas.bindlessIndex);
        uniformData.putInt(
                ShaderBindings.Light.POINT_DYNAMIC_ATLAS_INDEX_OFFSET,
                frameData.pointDynamicAtlas == null
                        ? -1
                        : frameData.pointDynamicAtlas.bindlessIndex);

        Fog fog = scene.getFog();
        offset = ShaderBindings.Light.FOG_OFFSET;
        fog.getColor().get(offset + ShaderBindings.Light.Fog.COLOR, uniformData);
        uniformData.putFloat(offset + ShaderBindings.Light.Fog.DENSITY, fog.getDensity());
        int fogEnabled = 0;
        if (frameData.fogFilled) {
            fogEnabled |= ShaderBindings.Light.Fog.ENABLED_FOG;
        }
        if (fog.isActive()) {
            fogEnabled |= ShaderBindings.Light.Fog.ENABLED_GLOBAL;
            // The air and haze are the physical sky's
            if (fog.isHaze() && scene.getPhysicalSky() != null) {
                fogEnabled |= ShaderBindings.Light.Fog.ENABLED_HAZE;
            }
        }
        uniformData.putInt(offset + ShaderBindings.Light.Fog.ENABLED, fogEnabled);
        uniformData.putFloat(
                offset + ShaderBindings.Light.Fog.LOG_SCALE,
                VoxelOitMath.logScale(scene.getViewDistance()));
        // Its base height in render space, which is world space with the camera at the origin
        SCRATCH3.set(
                        fog.getHeightFalloff(),
                        (float) (fog.getBaseHeight() - scene.getCamera().getPosition().y()),
                        Math.clamp(fog.getAnisotropy(), -MAX_ANISOTROPY, MAX_ANISOTROPY))
                .get(offset + ShaderBindings.Light.Fog.SHAPE, uniformData);

        CascadeShadowSplit[] cascadeShadowSplits = frameData.cascadeShadowSplits;
        for (int i = 0; i < CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT; ++i) {
            offset =
                    ShaderBindings.Light.CASCADE_SHADOWS_OFFSET
                            + i * ShaderBindings.Light.CascadeShadow.ARRAY_STRIDE;
            cascadeShadowSplits[i]
                    .getProjViewMatrix()
                    .get(
                            offset + ShaderBindings.Light.CascadeShadow.PROJECTION_VIEW_MATRIX,
                            uniformData);
            uniformData.putFloat(
                    offset + ShaderBindings.Light.CascadeShadow.SPLIT_DISTANCE,
                    cascadeShadowSplits[i].getSplitDistance());
            uniformData.putFloat(
                    offset + ShaderBindings.Light.CascadeShadow.TEXEL_SIZE,
                    cascadeShadowSplits[i].getTexelSize());
            // What moves is only drawn separately for a cached cascade, and only if there is any
            final TextureInfoVulkan dynamicMap = frameData.cascadeDynamicShadows[i];
            uniformData.putInt(
                    offset + ShaderBindings.Light.CascadeShadow.DYNAMIC_MAP_INDEX,
                    cascadeShadowSplits[i].isCached()
                                    && frameData.dynamicShadowCasters
                                    && dynamicMap != null
                            ? dynamicMap.bindlessIndex
                            : -1);
            uniformData.putInt(
                    offset + ShaderBindings.Light.CascadeShadow.TRANSLUCENT_MAPS,
                    translucentMaps(frameData, i));
        }

        TextureInfoVulkan[] gBuffer = frameData.gBuffer.textures();
        uniformData.putInt(
                ShaderBindings.Light.BASE_COLOR_SAMPLER_INDEX_OFFSET,
                gBuffer[GBuffer.BASE_COLOR].bindlessIndex);
        uniformData.putInt(
                ShaderBindings.Light.NORMAL_SAMPLER_INDEX_OFFSET,
                gBuffer[GBuffer.NORMAL].bindlessIndex);
        uniformData.putInt(
                ShaderBindings.Light.TANGENT_SAMPLER_INDEX_OFFSET,
                gBuffer[GBuffer.TANGENT].bindlessIndex);
        uniformData.putInt(
                ShaderBindings.Light.MATERIAL_SAMPLER_INDEX_OFFSET,
                gBuffer[GBuffer.MATERIAL].bindlessIndex);
        uniformData.putInt(
                ShaderBindings.Light.DEPTH_SAMPLER_INDEX_OFFSET,
                frameData.gBuffer.depth().bindlessIndex);
        uniformData.putInt(
                ShaderBindings.Light.EMISSION_SAMPLER_INDEX_OFFSET,
                gBuffer[GBuffer.EMISSION].bindlessIndex);
        uniformData.putInt(
                ShaderBindings.Light.ENVIRONMENT_ENABLED_OFFSET,
                GraphicsManager.getSettings().environmentLighting ? 1 : 0);
        // A physical sky's light is per unit of the sun's, so it follows the sun; w stays 0 for a
        // skybox, scaled to the ambient light in the shader (JOML's new Vector4f() has w 1)
        final PhysicalSky physicalSky = scene.getPhysicalSky();
        final Vector4f environmentScale = ENVIRONMENT_SCALE.set(0, 0, 0, 0);
        if (physicalSky != null) {
            final DirectionalLight sun = scene.getSceneLights().getDirLight();
            environmentScale.set(
                    SCRATCH3.set(sun.getColor())
                            .mul(sun.getIntensity() * physicalSky.getStrength() * preExposure),
                    1);
        }
        environmentScale.get(ShaderBindings.Light.ENVIRONMENT_SCALE_OFFSET, uniformData);
        // The sky's own glow, which does not follow the sun
        final Vector4f environmentGlow = ENVIRONMENT_GLOW.set(0, 0, 0, 0);
        if (physicalSky != null) {
            final Vector3f ground = physicalSky.getGroundAlbedo();
            environmentGlow.set(
                    SCRATCH3.set(physicalSky.getGlow()).mul(preExposure),
                    (ground.x + ground.y + ground.z) / 3);
        }
        environmentGlow.get(ShaderBindings.Light.ENVIRONMENT_GLOW_OFFSET, uniformData);
        // Where render space is in the world, split so the fraction keeps its precision
        final double cellX = Math.floor(camera.x());
        final double cellY = Math.floor(camera.y());
        final double cellZ = Math.floor(camera.z());
        uniformData.putInt(ShaderBindings.Light.CAMERA_CELL_OFFSET, (int) cellX);
        uniformData.putInt(ShaderBindings.Light.CAMERA_CELL_OFFSET + Integer.BYTES, (int) cellY);
        uniformData.putInt(
                ShaderBindings.Light.CAMERA_CELL_OFFSET + 2 * Integer.BYTES, (int) cellZ);
        uniformData.putFloat(
                ShaderBindings.Light.CAMERA_FRACTION_OFFSET, (float) (camera.x() - cellX));
        uniformData.putFloat(
                ShaderBindings.Light.CAMERA_FRACTION_OFFSET + Float.BYTES,
                (float) (camera.y() - cellY));
        uniformData.putFloat(
                ShaderBindings.Light.CAMERA_FRACTION_OFFSET + 2 * Float.BYTES,
                (float) (camera.z() - cellZ));
        uniformData.putInt(
                ShaderBindings.Light.ENVIRONMENT_OCCLUSION_OFFSET,
                GraphicsManager.getSettings().environmentOcclusion ? 1 : 0);
        uniformData.putInt(
                ShaderBindings.Light.WATER_GATE_OFFSET, frameData.waterGate.bindlessIndex);
        // Brought up to date by the particles' stage at the frame's start, else here
        long waterMap = 0;
        if (vulkanState.waterVolume != null) {
            vulkanState.waterVolume.update(
                    vulkanState, scene.getWaterRegistry(), scene.getCamera().getPosition());
            waterMap = vulkanState.waterVolume.mapAddress();
        }
        uniformData.putLong(ShaderBindings.Light.WATER_MAP_OFFSET, waterMap);
        for (int i = 0; i < CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT; ++i) {
            uniformData.putInt(
                    ShaderBindings.Light.SHADOW_MAP_0_INDEX_OFFSET + i * Integer.BYTES,
                    frameData.cascadeShadows[i].bindlessIndex);
        }
    }

    private void createPipelineLayout(@NonNull VulkanState state) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer longOutput = stack.callocLong(1);

            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(1 + STORAGE_BINDINGS.length, stack);
            bindings.get(0)
                    .binding(ShaderBindings.Light.UNIFORMS_BINDING)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1)
                    // The fog's injection lights the fog with the same inputs
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT | VK_SHADER_STAGE_COMPUTE_BIT);
            for (int i = 0; i < STORAGE_BINDINGS.length; i++) {
                bindings.get(i + 1)
                        .binding(STORAGE_BINDINGS[i])
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT | VK_SHADER_STAGE_COMPUTE_BIT);
            }

            // Each frame has its own set, only updated once the GPU is done with that frame
            VkDescriptorSetLayoutCreateInfo descriptorSetLayoutCreateInfo =
                    VkDescriptorSetLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pBindings(bindings);
            checkError(
                    vkCreateDescriptorSetLayout(
                            state.device.logical, descriptorSetLayoutCreateInfo, null, longOutput));
            descriptorSetLayout = longOutput.get(0);

            VkPipelineLayoutCreateInfo pipelineLayoutCreateInfo =
                    VkPipelineLayoutCreateInfo.calloc(stack)
                            .sType$Default()
                            .pSetLayouts(
                                    stack.longs(
                                            descriptorSetLayout,
                                            state.bindlessTextures.getDescriptorSetLayout(),
                                            state.occupancy.getSetLayout(),
                                            state.environment.getSetLayout(),
                                            state.fogVolume.getReadSetLayout()));
            checkError(
                    vkCreatePipelineLayout(
                            state.device.logical, pipelineLayoutCreateInfo, null, longOutput));
            pipelineLayout = longOutput.get(0);

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
            poolSizes
                    .get(0)
                    .type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(GraphicsManager.MAX_FRAMES_IN_FLIGHT);
            poolSizes
                    .get(1)
                    .type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(
                            STORAGE_BINDINGS.length * GraphicsManager.MAX_FRAMES_IN_FLIGHT);
            VkDescriptorPoolCreateInfo descriptorPoolCreateInfo =
                    VkDescriptorPoolCreateInfo.calloc(stack)
                            .sType$Default()
                            .maxSets(GraphicsManager.MAX_FRAMES_IN_FLIGHT)
                            .pPoolSizes(poolSizes);
            checkError(
                    vkCreateDescriptorPool(
                            state.device.logical, descriptorPoolCreateInfo, null, longOutput));
            descriptorPool = longOutput.get(0);

            LongBuffer setLayouts = stack.callocLong(GraphicsManager.MAX_FRAMES_IN_FLIGHT);
            for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
                setLayouts.put(i, descriptorSetLayout);
            }
            VkDescriptorSetAllocateInfo descriptorSetAlloc =
                    VkDescriptorSetAllocateInfo.calloc(stack)
                            .sType$Default()
                            .descriptorPool(descriptorPool)
                            .pSetLayouts(setLayouts);
            checkError(
                    vkAllocateDescriptorSets(
                            state.device.logical, descriptorSetAlloc, descriptorSets));

            // The uniform buffers never change, so write them once
            VkWriteDescriptorSet.Buffer writes =
                    VkWriteDescriptorSet.calloc(GraphicsManager.MAX_FRAMES_IN_FLIGHT, stack);
            for (int i = 0; i < GraphicsManager.MAX_FRAMES_IN_FLIGHT; i++) {
                VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack);
                bufferInfo
                        .get(0)
                        .buffer(state.perFrameData[i].lightUniforms.buffer)
                        .offset(0)
                        .range(VK_WHOLE_SIZE);
                writes.get(i)
                        .sType$Default()
                        .dstSet(descriptorSets[i])
                        .dstBinding(ShaderBindings.Light.UNIFORMS_BINDING)
                        .descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                        .pBufferInfo(bufferInfo);
            }
            vkUpdateDescriptorSets(state.device.logical, writes, null);
        }
    }

    /**
     * The layout of this stage's per-frame descriptor set, for stages that read the same inputs.
     *
     * @return The VkDescriptorSetLayout.
     */
    public long getDescriptorSetLayout() {
        return descriptorSetLayout;
    }

    /**
     * This stage's descriptor set for a frame, written when the stage renders that frame.
     *
     * @param frameIndex The frame in flight.
     * @return The VkDescriptorSet.
     */
    public long getDescriptorSet(int frameIndex) {
        return descriptorSets[frameIndex];
    }
}
