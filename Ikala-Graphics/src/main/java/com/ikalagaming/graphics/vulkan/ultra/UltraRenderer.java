package com.ikalagaming.graphics.vulkan.ultra;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.debug.DebugVisualizers;
import com.ikalagaming.graphics.vulkan.RenderStage;
import com.ikalagaming.graphics.vulkan.ShaderVulkan;
import com.ikalagaming.graphics.vulkan.VulkanState;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.util.ArrayList;
import java.util.List;

/**
 * Ultra quality: real-time path tracing on devices with hardware ray tracing. Made when Ultra is
 * turned on and freed when it is turned off, so the other qualities pay nothing for it: its shaders
 * compile, its acceleration structures build over the next frames from every mesh already resident,
 * and its stages join the pipeline.
 *
 * <p>The raster g-buffer stays the first hit. What Ultra changes is how it is lit: everything a ray
 * can answer better than a shadow map or a voxel volume, traced through the scene's acceleration
 * structures with ray queries from compute shaders.
 */
@Slf4j
public class UltraRenderer {

    /**
     * The bottom level structures. -- GETTER -- The bottom level structures.
     *
     * @return The bottom level structures.
     */
    @Getter private final RayTracingGeometry geometry;

    /**
     * The stage that builds the structures. -- GETTER -- The structure build stage.
     *
     * @return The stage.
     */
    @Getter private final TopLevel topLevel;

    /** Skinned meshes' structure, posed and built each frame. */
    private final SkinnedGeometry skinned;

    /** Level of detail worlds' cells' structures. */
    private final LodRayGeometry lods;

    /** This frame's media, for rays. */
    private final MediaGeometry media;

    /**
     * Where a frame in flight's extra tables for rays' hits are listed, the {@code RtExtras} buffer
     * in {@code rt_scene.glsl}: posed skinned parts and level of detail cells.
     *
     * @param frameIndex The frame in flight.
     * @return Its device address, 0 before the first frame.
     */
    public long extras(int frameIndex) {
        return topLevel.extrasAddress(frameIndex);
    }

    /**
     * Whether rays see all that is drawn, with no level of detail cells left to build for them.
     *
     * @param state The Vulkan state.
     * @return True if settled.
     */
    public boolean isSettled(@NonNull VulkanState state) {
        return lods.isSettled(state);
    }

    /** The lighting pass. */
    private final UltraLighting lighting;

    /** The light surfaces give off, for the traced light's bounces. */
    private final RadianceCache cache;

    /** The traced diffuse light. */
    private final TracedLight diffuse;

    /** The traced reflections. */
    private final TracedLight specular;

    /** Every shader made, to free. */
    private final List<ShaderVulkan> shaders = new ArrayList<>();

    /**
     * Turn Ultra on: compile its shaders, make its stages and start building structures. The device
     * must be idle.
     *
     * @param state The Vulkan state, on a device that ray traces.
     * @param lightSetLayout The light stage's per-frame set layout, which Ultra's lighting shares.
     */
    public UltraRenderer(@NonNull VulkanState state, long lightSetLayout) {
        final long start = System.nanoTime();
        geometry = new RayTracingGeometry(state);
        skinned = new SkinnedGeometry(state, compute(state, "shaders/ultra/rt_skin.comp"));
        lods = new LodRayGeometry(state, compute(state, "shaders/ultra/lod_ray_convert.comp"));
        media =
                new MediaGeometry(
                        state,
                        compute(state, "shaders/ultra/rt_media.comp"),
                        new MediaGrid(state, compute(state, "shaders/ultra/rt_media_bricks.comp")));
        topLevel =
                new TopLevel(
                        compute(state, "shaders/ultra/rt_instances.comp"),
                        geometry,
                        skinned,
                        media,
                        lods);
        topLevel.initialize(state);
        lighting = new UltraLighting(compute(state, "shaders/ultra/ultra_light.comp"));
        lighting.initialize(state, lightSetLayout);
        final ShaderVulkan temporal = compute(state, "shaders/ultra/gi_temporal.comp");
        final ShaderVulkan atrous = compute(state, "shaders/ultra/gi_atrous.comp");
        cache = new RadianceCache(compute(state, "shaders/ultra/radiance_cache_resolve.comp"));
        cache.initialize(state);
        topLevel.setCache(cache);
        diffuse =
                new TracedLight(
                        TracedLight.Kind.DIFFUSE,
                        compute(state, "shaders/ultra/gi_trace.comp"),
                        temporal,
                        atrous);
        diffuse.initialize(state, lightSetLayout, cache.buffer());
        specular =
                new TracedLight(
                        TracedLight.Kind.SPECULAR,
                        compute(state, "shaders/ultra/gi_reflect.comp"),
                        temporal,
                        atrous);
        specular.initialize(state, lightSetLayout, cache.buffer());
        log.info("Ultra quality on in {} ms", (System.nanoTime() - start) / 1_000_000);
    }

    /**
     * Compile a bundled compute shader.
     *
     * @param state The Vulkan state.
     * @param path The shader's resource path.
     * @return The shader.
     */
    private ShaderVulkan compute(@NonNull VulkanState state, @NonNull String path) {
        final ShaderVulkan shader =
                new ShaderVulkan(
                        List.of(
                                new ShaderVulkan.ShaderModuleData(
                                        path,
                                        ShaderVulkan.Type.COMPUTE,
                                        ShaderVulkan.Location.BUNDLED)),
                        state);
        shaders.add(shader);
        return shader;
    }

    /**
     * The stages Ultra adds after the instance transforms: building the acceleration structures.
     *
     * @return The stages, in order.
     */
    public List<RenderStage> afterTransforms() {
        return List.of(topLevel);
    }

    /**
     * Light the g-buffer into the scene color, in place of the light stage's full screen pass.
     *
     * @param commandBuffer The frame's command buffer.
     * @param state The Vulkan state.
     * @param lightSets The light stage's sets 0 to 4.
     * @param width The width lit.
     * @param height The height lit.
     * @param split Whether the traced light is left out for the visibility filter.
     * @param scene The scene drawn.
     */
    public void light(
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull VulkanState state,
            @NonNull Scene scene,
            long @NonNull [] lightSets,
            int width,
            int height,
            boolean split) {
        final long structure = topLevel.address(state.frameIndex);
        final boolean traceDiffuse = GraphicsManager.getSettings().ultraDiffuse;
        final boolean traceSpecular = GraphicsManager.getSettings().ultraReflections;
        diffuse.prepare(commandBuffer, state);
        specular.prepare(commandBuffer, state);
        // Only the diffuse rays add to the cache, so without them it would never change
        final boolean useCache = traceDiffuse && GraphicsManager.getSettings().ultraRadianceCache;
        if (useCache) {
            cache.resolve(commandBuffer, state);
        } else {
            cache.forget();
        }
        if (traceDiffuse) {
            diffuse.record(
                    commandBuffer, state, scene, lightSets, structure, width, height, useCache);
        } else {
            diffuse.forget();
        }
        if (traceSpecular) {
            specular.record(
                    commandBuffer, state, scene, lightSets, structure, width, height, useCache);
        } else {
            specular.forget();
        }
        final DebugVisualizers debug = scene.getDebugVisualizers();
        final int view;
        if (traceSpecular && debug.isUltraSpecularView()) {
            view = UltraLighting.VIEW_SPECULAR;
        } else if (traceDiffuse && debug.isUltraDiffuseView()) {
            view = UltraLighting.VIEW_DIFFUSE;
        } else {
            view = 0;
        }
        lighting.record(
                commandBuffer,
                state,
                lightSets,
                structure,
                width,
                height,
                split,
                new UltraLighting.Traced(
                        diffuse.resultView(),
                        specular.resultView(),
                        TracedLight.halfOf(width),
                        TracedLight.halfOf(height),
                        traceDiffuse,
                        traceSpecular,
                        view));
    }

    /**
     * Turn Ultra off, freeing everything. The device must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        lighting.cleanup(state);
        diffuse.cleanup(state);
        specular.cleanup(state);
        cache.cleanup(state);
        topLevel.cleanup(state);
        skinned.cleanup(state);
        media.cleanup(state);
        lods.cleanup(state);
        geometry.cleanup(state);
        for (ShaderVulkan shader : shaders) {
            shader.free();
        }
        shaders.clear();
    }
}
