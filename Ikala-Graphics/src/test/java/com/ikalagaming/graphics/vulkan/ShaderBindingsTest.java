package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.ikalagaming.graphics.vulkan.stages.DebugRender;
import com.ikalagaming.graphics.vulkan.stages.DeformUpdate;
import com.ikalagaming.graphics.vulkan.stages.FogRender;
import com.ikalagaming.graphics.vulkan.stages.LodBake;
import com.ikalagaming.graphics.vulkan.stages.OccupancyVoxelize;
import com.ikalagaming.graphics.vulkan.stages.ParticleLight;
import com.ikalagaming.graphics.vulkan.stages.VolumeColor;
import com.ikalagaming.graphics.vulkan.stages.VolumeDepth;
import com.ikalagaming.graphics.vulkan.stages.VolumeSplat;
import com.ikalagaming.graphics.vulkan.stages.VolumeUpload;
import com.ikalagaming.graphics.vulkan.ultra.LodRayGeometry;
import com.ikalagaming.graphics.vulkan.ultra.MediaGeometry;
import com.ikalagaming.graphics.vulkan.ultra.SkinnedGeometry;
import com.ikalagaming.graphics.vulkan.ultra.TopLevel;
import com.ikalagaming.graphics.vulkan.ultra.TracedLight;
import com.ikalagaming.graphics.vulkan.ultra.UltraLighting;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * Checks the offsets and sizes in {@link ShaderBindings}, and those the stages keep to themselves,
 * against the layouts glslang really gives the shaders' blocks, read from their SPIR-V. A constant
 * is matched to the block member of the same name, ignoring case and underscores: {@code
 * PUSH_CONSTANT_COLOR_INDEX_OFFSET} in the TAA constants is {@code colorIndex}. Where the names
 * differ, the block's table of renames says which member a constant stands for, with {@code .x} to
 * {@code .w} for one component of a vector.
 */
class ShaderBindingsTest {

    /** The push constant space every device has. */
    private static final int MIN_PUSH_CONSTANT_BYTES = 128;

    /** The size of a std140 struct is rounded up to this. */
    private static final int STD140_STRUCT_ALIGNMENT = 16;

    /** The vector components, by index, for renames of one component. */
    private static final String COMPONENTS = "xyzw";

    /** The usual suffix of an offset constant. */
    private static final String OFFSET = "_OFFSET";

    /** The usual prefix of a push constant offset. */
    private static final String PUSH_CONSTANT = "PUSH_CONSTANT_";

    /** The usual name of a push constant block's size. */
    private static final String PUSH_CONSTANTS_SIZE = "PUSH_CONSTANTS_SIZE";

    /** The usual name of a uniform block's size. */
    private static final String UNIFORMS_BUFFER_SIZE = "UNIFORMS_BUFFER_SIZE";

    /** The name glslang gives push constant blocks in these shaders. */
    private static final String CONSTANTS = "Constants";

    /** The name of the uniform blocks of the lighting shaders and the skybox. */
    private static final String UNIFORMS = "Uniforms";

    /** The lighting shader, which has the light uniforms and structs. */
    private static final String LIGHTS_FRAG = "lights.frag";

    /** Each shader's layouts, compiled once. */
    private static final Map<String, SpirvReflection> SHADERS = new HashMap<>();

    /**
     * The layouts of a shader, compiled the first time they are asked for.
     *
     * @param shader The shader's path under the shader folder.
     * @return Its layouts.
     */
    private static SpirvReflection shader(String shader) {
        return SHADERS.computeIfAbsent(shader, SpirvReflection::of);
    }

    /**
     * A struct's size: the end of its last member.
     *
     * @param shader The shader with the struct.
     * @return How to work the size out.
     */
    private static ToIntFunction<SpirvReflection.Struct> end(String shader) {
        return struct -> shader(shader).end(struct);
    }

    /**
     * A std140 struct's size, which is rounded up to 16 bytes.
     *
     * @param shader The shader with the struct.
     * @return How to work the size out.
     */
    private static ToIntFunction<SpirvReflection.Struct> std140(String shader) {
        return struct -> {
            final int end = shader(shader).end(struct);
            return (end + STD140_STRUCT_ALIGNMENT - 1)
                    / STD140_STRUCT_ALIGNMENT
                    * STD140_STRUCT_ALIGNMENT;
        };
    }

    /**
     * One block or struct of one shader, and the constants that describe it.
     *
     * @param name What to call it in messages.
     * @param bindings The class of the constants.
     * @param prefix What the constants' names start with.
     * @param suffix What the constants' names end with.
     * @param shader The shader with the block.
     * @param struct The block or struct's name in the shader.
     * @param renames The member each constant stands for where the names differ, by the part of the
     *     constant's name between its prefix and suffix.
     * @param skipped Constants with the prefix and suffix that are about something else.
     * @param size The name of the constant for the block's size, or null.
     * @param expectedSize What the size constant should be.
     * @param pushConstants Whether the block is push constants, which must fit the space every
     *     device has.
     */
    record Block(
            String name,
            Class<?> bindings,
            String prefix,
            String suffix,
            String shader,
            String struct,
            Map<String, String> renames,
            Set<String> skipped,
            String size,
            ToIntFunction<SpirvReflection.Struct> expectedSize,
            boolean pushConstants) {
        @Override
        public String toString() {
            return name;
        }
    }

    /**
     * A push constant block whose offsets are {@code PUSH_CONSTANT_*_OFFSET} and size {@code
     * PUSH_CONSTANTS_SIZE}.
     *
     * @param name What to call it.
     * @param bindings The class of the constants.
     * @param shader The shader.
     * @param renames Members whose names differ, as name and member pairs.
     * @return The block.
     */
    private static Block pushConstants(
            String name, Class<?> bindings, String shader, String... renames) {
        return new Block(
                name,
                bindings,
                PUSH_CONSTANT,
                OFFSET,
                shader,
                CONSTANTS,
                pairs(renames),
                Set.of(),
                PUSH_CONSTANTS_SIZE,
                end(shader),
                true);
    }

    /**
     * Push constants whose constants share a prefix of their own, like {@code SIMULATE_}, and whose
     * size is {@code <prefix>CONSTANTS_SIZE}.
     *
     * @param name What to call it.
     * @param bindings The class of the constants.
     * @param prefix The constants' prefix.
     * @param shader The shader.
     * @param renames Members whose names differ, as name and member pairs.
     * @return The block.
     */
    private static Block prefixedConstants(
            String name, Class<?> bindings, String prefix, String shader, String... renames) {
        return new Block(
                name,
                bindings,
                prefix,
                OFFSET,
                shader,
                CONSTANTS,
                pairs(renames),
                Set.of(),
                prefix + "CONSTANTS_SIZE",
                end(shader),
                true);
    }

    /**
     * A struct whose member offsets are constants named for the members alone, with its size in
     * {@code SIZEOF}.
     *
     * @param name What to call it.
     * @param bindings The class of the constants.
     * @param shader The shader.
     * @param struct The struct's name.
     * @param size How the size constant is worked out.
     * @param skipped Constants that aren't offsets.
     * @param renames Members whose names differ, as name and member pairs.
     * @return The block.
     */
    private static Block struct(
            String name,
            Class<?> bindings,
            String shader,
            String struct,
            ToIntFunction<SpirvReflection.Struct> size,
            Set<String> skipped,
            String... renames) {
        return new Block(
                name,
                bindings,
                "",
                "",
                shader,
                struct,
                pairs(renames),
                skipped,
                "SIZEOF",
                size,
                false);
    }

    /**
     * Pairs of strings as a map.
     *
     * @param pairs Keys and values, alternating.
     * @return The map.
     */
    private static Map<String, String> pairs(String... pairs) {
        final Map<String, String> out = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put(pairs[i], pairs[i + 1]);
        }
        return out;
    }

    /**
     * Every block whose layout constants describe.
     *
     * @return The blocks.
     */
    static Stream<Block> blocks() {
        return Stream.of(
                new Block(
                        "light uniforms",
                        ShaderBindings.Light.class,
                        "",
                        OFFSET,
                        LIGHTS_FRAG,
                        UNIFORMS,
                        pairs(
                                "INVERSE_PROJECTION_MATRIX", "invProjectionMatrix",
                                "INVERSE_VIEW_MATRIX", "invViewMatrix",
                                "CASCADE_SHADOWS", "cascadeShadowSplits",
                                "SKY_PROJECTION_VIEW_MATRIX", "skyProjViewMatrix",
                                "WATER_GATE", "waterGateIndex",
                                "WATER_MAP", "waterMapAddress"),
                        Set.of(),
                        UNIFORMS_BUFFER_SIZE,
                        end(LIGHTS_FRAG),
                        false),
                struct(
                        "ambient light",
                        ShaderBindings.Light.AmbientLight.class,
                        LIGHTS_FRAG,
                        "AmbientLight",
                        std140(LIGHTS_FRAG),
                        Set.of()),
                struct(
                        "directional light",
                        ShaderBindings.Light.DirectionalLight.class,
                        LIGHTS_FRAG,
                        "DirectionalLight",
                        std140(LIGHTS_FRAG),
                        Set.of()),
                struct(
                        "cloud layer",
                        ShaderBindings.Light.CloudLayer.class,
                        LIGHTS_FRAG,
                        "CloudLayer",
                        std140(LIGHTS_FRAG),
                        Set.of()),
                struct(
                        "fog",
                        ShaderBindings.Light.Fog.class,
                        LIGHTS_FRAG,
                        "Fog",
                        std140(LIGHTS_FRAG),
                        Set.of("ENABLED_FOG", "ENABLED_HAZE", "ENABLED_GLOBAL")),
                new Block(
                        "cascade shadow",
                        ShaderBindings.Light.CascadeShadow.class,
                        "",
                        "",
                        LIGHTS_FRAG,
                        "CascadeShadow",
                        pairs("PROJECTION_VIEW_MATRIX", "projViewMatrix"),
                        Set.of(),
                        "ARRAY_STRIDE",
                        struct ->
                                shader(LIGHTS_FRAG)
                                        .stride(
                                                member(
                                                        shader(LIGHTS_FRAG).struct(UNIFORMS),
                                                        "cascadeShadowSplits")),
                        false),
                struct(
                        "light struct",
                        ShaderBindings.Light.LightStruct.class,
                        LIGHTS_FRAG,
                        "Light",
                        struct ->
                                shader(LIGHTS_FRAG)
                                        .stride(
                                                member(
                                                        shader(LIGHTS_FRAG).struct("Lights"),
                                                        "lights")),
                        Set.of("FLAG_MOVED")),
                struct(
                        "light tree node",
                        ShaderBindings.LightTreeNode.class,
                        "light_cull.comp",
                        "LightTreeNode",
                        struct ->
                                shader("light_cull.comp")
                                        .stride(
                                                member(
                                                        shader("light_cull.comp")
                                                                .struct("LightTree"),
                                                        "nodes")),
                        Set.of()),
                pushConstants(
                        "instance transform",
                        ShaderBindings.Instances.class,
                        "instance_transform.comp"),
                pushConstants("TAA", ShaderBindings.Taa.class, "taa.frag"),
                pushConstants(
                        "tone map",
                        ShaderBindings.ToneMap.class,
                        "tonemap.frag",
                        "AUTO_EXPOSURE",
                        "useAutoExposure"),
                pushConstants("bloom", ShaderBindings.Bloom.class, "bloom.comp"),
                pushConstants(
                        "smoke shadow", ShaderBindings.SmokeShadow.class, "smoke_shadow.vert"),
                pushConstants(
                        "visibility temporal",
                        ShaderBindings.VisibilityTemporal.class,
                        "visibility_temporal.frag"),
                pushConstants(
                        "visibility a trous",
                        ShaderBindings.VisibilityAtrous.class,
                        "visibility_atrous.frag"),
                pushConstants(
                        "light culling",
                        ShaderBindings.LightCull.class,
                        "light_cull.comp",
                        "LIGHTS",
                        "lightBuffer"),
                pushConstants(
                        "culling", ShaderBindings.Cull.class, "cull.comp", "INSTANCES", "table"),
                new Block(
                        "culling view",
                        ShaderBindings.Cull.class,
                        "VIEW_",
                        OFFSET,
                        "cull.comp",
                        "View",
                        pairs("MATRIX", "projectionView", "DEPTH_SIZE", "size", "ID", "viewID"),
                        Set.of(),
                        "VIEW_SIZE",
                        end("cull.comp"),
                        false),
                new Block(
                        "filter uniforms",
                        ShaderBindings.Filter.class,
                        "",
                        OFFSET,
                        "filters/gbuffer_average.frag",
                        "FilterUniforms",
                        pairs(),
                        Set.of(),
                        UNIFORMS_BUFFER_SIZE,
                        std140("filters/gbuffer_average.frag"),
                        false),
                new Block(
                        "skybox uniforms",
                        ShaderBindings.Skybox.class,
                        "",
                        OFFSET,
                        "skybox.frag",
                        UNIFORMS,
                        pairs("LAYOUT", "skyLayout"),
                        Set.of(),
                        UNIFORMS_BUFFER_SIZE,
                        end("skybox.frag"),
                        false),
                pushConstants(
                        "translucent",
                        ShaderBindings.Translucent.class,
                        "translucent.frag",
                        "VOLUME_FADE",
                        "volumeFadeStart"),
                new Block(
                        "OIT splat",
                        ShaderBindings.OitVolume.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "oit_splat.frag",
                        CONSTANTS,
                        pairs("VOLUME_FADE", "volumeFadeStart"),
                        Set.of("PUSH_CONSTANT_ZERO_SLICES_OFFSET"),
                        "SPLAT_PUSH_CONSTANTS_SIZE",
                        end("oit_splat.frag"),
                        true),
                new Block(
                        "OIT integrate",
                        ShaderBindings.OitVolume.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "oit_integrate.comp",
                        CONSTANTS,
                        pairs("ZERO_SLICES", "zero"),
                        Set.of(
                                "PUSH_CONSTANT_LOG_SCALE_OFFSET",
                                "PUSH_CONSTANT_VOLUME_FADE_OFFSET",
                                "PUSH_CONSTANT_FRAME_OFFSET",
                                "PUSH_CONSTANT_SCREEN_SIZE_OFFSET"),
                        "INTEGRATE_PUSH_CONSTANTS_SIZE",
                        end("oit_integrate.comp"),
                        true),
                new Block(
                        "OIT depth culling",
                        ShaderBindings.OitVolume.class,
                        "CULL_",
                        OFFSET,
                        "oit_cull_depth.frag",
                        CONSTANTS,
                        pairs("ZERO_SLICES", "zero"),
                        Set.of(),
                        "CULL_PUSH_CONSTANTS_SIZE",
                        end("oit_cull_depth.frag"),
                        true),
                pushConstants("OIT resolve", ShaderBindings.OitResolve.class, "oit_resolve.frag"),
                pushConstants("Contact AO", ShaderBindings.ContactAo.class, "contact_ao.frag"),
                pushConstants("clouds", ShaderBindings.Clouds.class, "clouds.frag"),
                pushConstants(
                        "cloud shadow", ShaderBindings.CloudShadow.class, "cloud_shadow.frag"),
                new Block(
                        "GUI push constants",
                        ShaderBindings.GUI.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "ikgui.vert",
                        "DrawListInfo",
                        pairs(
                                "COMMAND", "commandOffset",
                                "POINT", "pointOffset",
                                "DETAIL", "detailOffset"),
                        Set.of(),
                        PUSH_CONSTANTS_SIZE,
                        end("ikgui.vert"),
                        true),
                new Block(
                        "GUI uniforms",
                        ShaderBindings.GUI.class,
                        "UNIFORM_BUFFER_",
                        OFFSET,
                        "ikgui.frag",
                        UNIFORMS,
                        pairs(),
                        Set.of(),
                        UNIFORMS_BUFFER_SIZE,
                        std140("ikgui.frag"),
                        false),
                prefixedConstants(
                        "particle control",
                        ShaderBindings.Particles.class,
                        "CONTROL_",
                        "particle_control.comp"),
                prefixedConstants(
                        "particle simulation",
                        ShaderBindings.Particles.class,
                        "SIMULATE_",
                        "particle_simulate.comp",
                        "LINKS",
                        "linkList",
                        "HITS",
                        "hitList"),
                prefixedConstants(
                        "particle emission",
                        ShaderBindings.Particles.class,
                        "EMIT_",
                        "particle_emit.comp",
                        "LINKS",
                        "linkList"),
                prefixedConstants(
                        "particle splashes",
                        ShaderBindings.Particles.class,
                        "SPLASH_",
                        "particle_splash.comp",
                        "WATER_HITS",
                        "waterHitList"),
                prefixedConstants(
                        "particle drawing",
                        ShaderBindings.Particles.class,
                        "DRAW_",
                        "particle.vert",
                        "RADIANCE",
                        "radianceList"),
                prefixedConstants(
                        "particle lighting",
                        ShaderBindings.Particles.class,
                        "LIGHT_",
                        "particle_light.comp"),
                pushConstants(
                        "water",
                        ShaderBindings.Water.class,
                        "water.vert",
                        "TILES",
                        "tileList",
                        "CLIMATES",
                        "climateList",
                        "PROFILES",
                        "profileList",
                        "GRID",
                        "gridList",
                        "BEHIND_COLOR",
                        "behindColorIndex",
                        "BEHIND_DEPTH",
                        "behindDepthIndex",
                        "GRID_CELL",
                        "gridCornerCell"),
                prefixedConstants(
                        "water wavelets",
                        ShaderBindings.Water.class,
                        "WAVELETS_",
                        "water_wavelets.comp",
                        "DISTURBANCES",
                        "disturbanceList",
                        "PAINTS",
                        "paintList",
                        "HITS",
                        "hitListAddress",
                        "HIT_COUNT",
                        "hitCountAddress"),
                prefixedConstants(
                        "water waves",
                        ShaderBindings.Water.class,
                        "WAVES_",
                        "water_waves.comp",
                        "COUNT",
                        "waveCount",
                        "LONG",
                        "longPass"),
                new Block(
                        "wave climate",
                        ShaderBindings.Water.class,
                        "CLIMATE_",
                        "",
                        "water_waves.comp",
                        "WaveClimate",
                        pairs(
                                "HAS_SWELL", "levels.w",
                                "FOAM_JACOBIAN", "peak.y",
                                "JACOBIAN_VARIANCE", "peak.z"),
                        Set.of(),
                        "CLIMATE_SIZE",
                        end("water_waves.comp"),
                        false),
                new Block(
                        "water tile",
                        ShaderBindings.Water.class,
                        "TILE_",
                        "",
                        "water.vert",
                        "WaterTileData",
                        pairs(
                                "WIDTH_X", "absorption.w",
                                "WIDTH_Z", "scattering.w",
                                "BLENDS", "backscattering.w",
                                "CELL_SIZE", "level.y"),
                        Set.of(),
                        "TILE_SIZE",
                        end("water.vert"),
                        false),
                pushConstants(
                        "level of detail culling",
                        ShaderBindings.LodCull.class,
                        "lod_cull.comp",
                        "CLUSTERS",
                        "clusterTable",
                        "HISTORY",
                        "historyTable",
                        "MESHES",
                        "meshTable",
                        "WORLDS",
                        "worldTable",
                        "COMMANDS",
                        "commandList",
                        "COUNTS",
                        "countList",
                        "CELL_FLAGS",
                        "cellFlagTable",
                        "HIDDEN",
                        "hiddenTable",
                        "SHOWN_UNITS",
                        "shownUnitTable",
                        "PAIRS",
                        "pairTable"),
                new Block(
                        "level of detail cluster",
                        LodCullMath.class,
                        "CLUSTER_",
                        OFFSET,
                        "lod_cull.comp",
                        "Cluster",
                        pairs(),
                        Set.of(),
                        "CLUSTER_ENTRY_SIZE",
                        end("lod_cull.comp"),
                        false),
                new Block(
                        "level of detail world",
                        LodCullMath.class,
                        "WORLD_",
                        OFFSET,
                        "lod_cull.comp",
                        "World",
                        pairs(),
                        Set.of(),
                        "WORLD_ENTRY_SIZE",
                        end("lod_cull.comp"),
                        false),
                new Block(
                        "mesh table entry",
                        GeometryArena.class,
                        "MESH_",
                        OFFSET,
                        "cull.comp",
                        "Mesh",
                        pairs("MIN", "aabbMin", "MAX", "aabbMax"),
                        Set.of(),
                        "MESH_ENTRY_SIZE",
                        end("cull.comp"),
                        false),
                new Block(
                        "point shadow map",
                        PointShadows.class,
                        "MAP_",
                        OFFSET,
                        "lights.frag",
                        "PointShadowMap",
                        pairs(),
                        Set.of(),
                        "MAP_ENTRY_SIZE",
                        end("lights.frag"),
                        false),
                new Block(
                        "environment",
                        ShaderBindings.Environment.class,
                        "",
                        OFFSET,
                        "environment.comp",
                        CONSTANTS,
                        pairs("LAYOUT", "skyLayout"),
                        Set.of(),
                        "PUSH_CONSTANTS_SIZE",
                        end("environment.comp"),
                        true),
                new Block(
                        "atmosphere",
                        ShaderBindings.Atmosphere.class,
                        "",
                        OFFSET,
                        "atmosphere.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        null,
                        end("atmosphere.comp"),
                        true),
                new Block(
                        "auto exposure",
                        ShaderBindings.AutoExposure.class,
                        "",
                        OFFSET,
                        "auto_exposure.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        "PUSH_CONSTANTS_SIZE",
                        end("auto_exposure.comp"),
                        true),
                pushConstants(
                        "depth pyramid", ShaderBindings.DepthPyramid.class, "depth_pyramid.comp"),
                pushConstants(
                        "model animation",
                        ShaderBindings.Animation.class,
                        "anim.comp",
                        "ANIMATION_DATA",
                        "frames",
                        "ANIMATION_OFFSETS",
                        "offsets",
                        "MODEL_DATA",
                        "model",
                        "BONE_WEIGHTS",
                        "weights",
                        "ANIMATION_TARGET",
                        "target"),
                new Block(
                        "shadow",
                        ShaderBindings.Shadow.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "shadow_cutout.vert",
                        "ShadowConstants",
                        pairs("PROJECTION_VIEW_MATRIX", "projViewMatrix"),
                        Set.of(
                                "PUSH_CONSTANT_LOD_WORLDS_OFFSET",
                                "PUSH_CONSTANT_LOD_CLUSTERS_OFFSET",
                                "PUSH_CONSTANT_BRICKS_OFFSET",
                                "PUSH_CONSTANT_FRAME_OFFSET",
                                "PUSH_CONSTANT_SCROLL_SOURCE_OFFSET",
                                "PUSH_CONSTANT_SCROLL_SHIFT_OFFSET"),
                        null,
                        end("shadow_cutout.vert"),
                        true),
                new Block(
                        "level of detail shadow",
                        ShaderBindings.Shadow.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "shadow_lod.vert",
                        "ShadowConstants",
                        pairs(
                                "PROJECTION_VIEW_MATRIX",
                                "projViewMatrix",
                                "LOD_WORLDS",
                                "worldTable",
                                "LOD_CLUSTERS",
                                "clusterTable"),
                        Set.of(
                                "PUSH_CONSTANT_VISIBLE_OFFSET",
                                "PUSH_CONSTANT_BRICKS_OFFSET",
                                "PUSH_CONSTANT_FRAME_OFFSET",
                                "PUSH_CONSTANT_SCROLL_SOURCE_OFFSET",
                                "PUSH_CONSTANT_SCROLL_SHIFT_OFFSET"),
                        "PUSH_CONSTANTS_SIZE",
                        end("shadow_lod.vert"),
                        true),
                new Block(
                        "volume brick shadow",
                        ShaderBindings.Shadow.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "shadow_volume.frag",
                        "ShadowConstants",
                        pairs(),
                        Set.of(
                                "PUSH_CONSTANT_PROJECTION_VIEW_MATRIX_OFFSET",
                                "PUSH_CONSTANT_VISIBLE_OFFSET",
                                "PUSH_CONSTANT_LOD_WORLDS_OFFSET",
                                "PUSH_CONSTANT_LOD_CLUSTERS_OFFSET",
                                "PUSH_CONSTANT_SCROLL_SOURCE_OFFSET",
                                "PUSH_CONSTANT_SCROLL_SHIFT_OFFSET"),
                        "VOLUME_PUSH_CONSTANTS_SIZE",
                        struct ->
                                shader("shadow_volume.frag").end(struct)
                                        - member(struct, "bricks").offset(),
                        false),
                new Block(
                        "shadow scrolling",
                        ShaderBindings.Shadow.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "shadow_scroll.frag",
                        "ScrollConstants",
                        pairs("SCROLL_SOURCE", "source", "SCROLL_SHIFT", "shiftX"),
                        Set.of(
                                "PUSH_CONSTANT_PROJECTION_VIEW_MATRIX_OFFSET",
                                "PUSH_CONSTANT_VISIBLE_OFFSET",
                                "PUSH_CONSTANT_LOD_WORLDS_OFFSET",
                                "PUSH_CONSTANT_LOD_CLUSTERS_OFFSET",
                                "PUSH_CONSTANT_BRICKS_OFFSET",
                                "PUSH_CONSTANT_FRAME_OFFSET"),
                        null,
                        end("shadow_scroll.frag"),
                        true),
                new Block(
                        "scene uniforms",
                        ShaderBindings.Scene.class,
                        "",
                        OFFSET,
                        "scene.vert",
                        UNIFORMS,
                        pairs(),
                        Set.of(
                                "PUSH_CONSTANT_LOD_WORLDS_OFFSET",
                                "PUSH_CONSTANT_LOD_CLUSTERS_OFFSET",
                                "PUSH_CONSTANT_VOLUME_FADE_OFFSET",
                                "PUSH_CONSTANT_FRAME_OFFSET",
                                "PUSH_CONSTANT_DEBUG_OFFSET",
                                "PUSH_CONSTANT_BRICKS_OFFSET"),
                        "UNIFORMS_BUFFER_SIZE",
                        end("scene.vert"),
                        false),
                struct(
                        "material",
                        ShaderBindings.Scene.Material.class,
                        "scene.frag",
                        "Material",
                        std140("scene.frag"),
                        Set.of(
                                "FLAG_NORMAL_GREEN_DOWN",
                                "FLAG_PACKED_OCCLUSION",
                                "FLAG_BAKED_DATA",
                                "FLAG_INDEXED_BAKE",
                                "FLAG_FIBER",
                                "FLAG_TRANSLUCENT")),
                new Block(
                        "level of detail scene",
                        ShaderBindings.Scene.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "scene_lod.vert",
                        "LodConstants",
                        pairs("LOD_WORLDS", "worldTable", "LOD_CLUSTERS", "clusterTable"),
                        Set.of(
                                "PUSH_CONSTANT_VOLUME_FADE_OFFSET",
                                "PUSH_CONSTANT_FRAME_OFFSET",
                                "PUSH_CONSTANT_DEBUG_OFFSET",
                                "PUSH_CONSTANT_BRICKS_OFFSET"),
                        "LOD_PUSH_CONSTANTS_SIZE",
                        end("scene_lod.vert"),
                        true),
                new Block(
                        "scene",
                        ShaderBindings.Scene.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "scene.frag",
                        "SceneConstants",
                        pairs("VOLUME_FADE", "volumeFadeStart", "DEBUG", "debugSources"),
                        Set.of(
                                "PUSH_CONSTANT_LOD_WORLDS_OFFSET",
                                "PUSH_CONSTANT_LOD_CLUSTERS_OFFSET",
                                "PUSH_CONSTANT_BRICKS_OFFSET"),
                        null,
                        end("scene.frag"),
                        true),
                new Block(
                        "volume brick scene",
                        ShaderBindings.Scene.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "scene_volume.frag",
                        "SceneConstants",
                        pairs("DEBUG", "debugSources"),
                        Set.of(
                                "PUSH_CONSTANT_LOD_WORLDS_OFFSET",
                                "PUSH_CONSTANT_LOD_CLUSTERS_OFFSET",
                                "PUSH_CONSTANT_VOLUME_FADE_OFFSET"),
                        "PUSH_CONSTANTS_SIZE",
                        end("scene_volume.frag"),
                        true),
                new Block(
                        "traced water",
                        ShaderBindings.Water.class,
                        "TRACED_",
                        OFFSET,
                        "ultra/water_traced.frag",
                        CONSTANTS,
                        pairs("LIGHT_ROOT", "tracedLightRoot"),
                        Set.of(),
                        "TRACED_PUSH_CONSTANTS_SIZE",
                        end("ultra/water_traced.frag"),
                        false),
                new Block(
                        "traced translucent",
                        ShaderBindings.Translucent.class,
                        "TRACED_",
                        OFFSET,
                        "ultra/translucent_traced.frag",
                        CONSTANTS,
                        pairs("LIGHT_ROOT", "tracedLightRoot"),
                        Set.of(),
                        "TRACED_PUSH_CONSTANTS_SIZE",
                        end("ultra/translucent_traced.frag"),
                        false),
                new Block(
                        "fog injection",
                        FogRender.class,
                        "INJECT_",
                        OFFSET,
                        "fog_inject.comp",
                        CONSTANTS,
                        pairs(
                                "TO_PREVIOUS",
                                "toPreviousView",
                                "SCREEN",
                                "screenSize",
                                "HISTORY",
                                "historyWeight",
                                "MEDIA",
                                "mediaList"),
                        Set.of(),
                        "INJECT_CONSTANTS_SIZE",
                        end("fog_inject.comp"),
                        false),
                new Block(
                        "traced fog injection",
                        FogRender.class,
                        "TRACED_",
                        OFFSET,
                        "ultra/fog_inject_traced.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        "TRACED_INJECT_CONSTANTS_SIZE",
                        end("ultra/fog_inject_traced.comp"),
                        false),
                new Block(
                        "fog media",
                        FogRender.class,
                        "MEDIA_",
                        OFFSET,
                        "fog_inject.comp",
                        "MediaList",
                        pairs(
                                "PARTICLES",
                                "particleFroxels",
                                "PARTICLE_ADDRESS",
                                "particleFroxelAddress"),
                        Set.of(),
                        "MEDIA_HEADER_SIZE",
                        end("fog_inject.comp"),
                        false),
                new Block(
                        "fog integration",
                        FogRender.class,
                        "INTEGRATE_",
                        OFFSET,
                        "fog_integrate.comp",
                        CONSTANTS,
                        pairs("INVERSE_PROJECTION", "invProjectionMatrix", "SCREEN", "screenSize"),
                        Set.of(),
                        "INTEGRATE_CONSTANTS_SIZE",
                        end("fog_integrate.comp"),
                        true),
                new Block(
                        "particle froxels",
                        FogRender.class,
                        "FROXEL_",
                        OFFSET,
                        "particle_froxel.comp",
                        CONSTANTS,
                        pairs("VALUES", "froxels", "SCREEN", "screenSize"),
                        Set.of("FROXEL_DISPATCH_OFFSET"),
                        "FROXEL_CONSTANTS_SIZE",
                        end("particle_froxel.comp"),
                        true),
                new Block(
                        "traced particle lighting",
                        ParticleLight.class,
                        "TRACED_",
                        OFFSET,
                        "ultra/particle_light_traced.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        "TRACED_CONSTANTS_SIZE",
                        end("ultra/particle_light_traced.comp"),
                        false),
                new Block(
                        "table scatter",
                        TableScatter.class,
                        "",
                        OFFSET,
                        "table_scatter.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        "PUSH_CONSTANTS_SIZE",
                        end("table_scatter.comp"),
                        true),
                new Block(
                        "deformation",
                        DeformUpdate.class,
                        "",
                        OFFSET,
                        "deform.comp",
                        CONSTANTS,
                        pairs("STAMPS", "stampList", "COUNT", "stampCount"),
                        Set.of(),
                        "CONSTANTS_SIZE",
                        end("deform.comp"),
                        true),
                new Block(
                        "volume brick upload",
                        VolumeUpload.class,
                        "",
                        OFFSET,
                        "volume_upload.comp",
                        "UploadConstants",
                        pairs(),
                        Set.of(),
                        "CONSTANTS_SIZE",
                        end("volume_upload.comp"),
                        true),
                new Block(
                        "level of detail bake",
                        LodBake.class,
                        "",
                        OFFSET,
                        "lod_bake.comp",
                        "BakeConstants",
                        pairs(),
                        Set.of(),
                        "CONSTANTS_SIZE",
                        end("lod_bake.comp"),
                        true),
                new Block(
                        "occupancy voxelizing",
                        OccupancyVoxelize.class,
                        "VOXELIZE_",
                        OFFSET,
                        "occupancy_voxelize.comp",
                        "VoxelizeConstants",
                        pairs("ORIGINS", "originTexel"),
                        Set.of(),
                        "VOXELIZE_CONSTANTS_SIZE",
                        end("occupancy_voxelize.comp"),
                        true),
                new Block(
                        "occupancy clearing",
                        OccupancyVoxelize.class,
                        "CLEAR_",
                        OFFSET,
                        "occupancy_clear.comp",
                        "ClearConstants",
                        pairs("LEVEL", "first.w", "BOX", "size"),
                        Set.of(),
                        "CLEAR_CONSTANTS_SIZE",
                        end("occupancy_clear.comp"),
                        true),
                new Block(
                        "occupancy bricks",
                        OccupancyVoxelize.class,
                        "BRICK_",
                        OFFSET,
                        "occupancy_bricks.comp",
                        "BrickConstants",
                        pairs("ORIGINS", "originTexel"),
                        Set.of(),
                        "BRICK_CONSTANTS_SIZE",
                        end("occupancy_bricks.comp"),
                        true),
                new Block(
                        "volume brick color",
                        VolumeColor.class,
                        "",
                        OFFSET,
                        "volume_color.frag",
                        "VolumeConstants",
                        pairs("FADE", "fadeStart", "HITS", "hitBuffer", "DEBUG", "debugSources"),
                        Set.of(),
                        "CONSTANTS_SIZE",
                        end("volume_color.frag"),
                        true),
                new Block(
                        "volume brick depth",
                        VolumeDepth.class,
                        "",
                        OFFSET,
                        "volume_depth.frag",
                        "VolumeDepthConstants",
                        pairs("FADE", "fadeStart", "HITS", "hitBuffer"),
                        Set.of(),
                        "CONSTANTS_SIZE",
                        end("volume_depth.frag"),
                        true),
                new Block(
                        "volume brick splat",
                        VolumeSplat.class,
                        "",
                        OFFSET,
                        "volume_splat.frag",
                        "VolumeSplatConstants",
                        pairs(
                                "FADE",
                                "fadeStart",
                                "HITS",
                                "hitBuffer",
                                "EXTINCTION",
                                "extinctionBuffer"),
                        Set.of(),
                        "CONSTANTS_SIZE",
                        end("volume_splat.frag"),
                        true),
                new Block(
                        "debug normals",
                        DebugRender.class,
                        "NORMALS_",
                        OFFSET,
                        "debug_normals.vert",
                        CONSTANTS,
                        pairs("MATRIX", "projectionViewMatrix", "LENGTH", "lineLength"),
                        Set.of(),
                        "NORMALS_PUSH_CONSTANT_SIZE",
                        end("debug_normals.vert"),
                        true),
                pushConstants(
                        "level of detail ray geometry",
                        LodRayGeometry.class,
                        "ultra/lod_ray_convert.comp",
                        "JOBS",
                        "jobTable"),
                new Block(
                        "ray traced media",
                        MediaGeometry.class,
                        "",
                        OFFSET,
                        "ultra/rt_media.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        "PUSH_CONSTANTS_SIZE",
                        struct ->
                                (int) SharedBuffer.align(shader("ultra/rt_media.comp").end(struct)),
                        true),
                new Block(
                        "ray traced skins",
                        SkinnedGeometry.class,
                        PUSH_CONSTANT,
                        OFFSET,
                        "ultra/rt_skin.comp",
                        CONSTANTS,
                        pairs("PARTS", "partTable"),
                        Set.of(),
                        "PUSH_CONSTANTS_SIZE",
                        struct ->
                                (int) SharedBuffer.align(shader("ultra/rt_skin.comp").end(struct)),
                        true),
                pushConstants(
                        "ray traced instances",
                        TopLevel.class,
                        "ultra/rt_instances.comp",
                        "INSTANCES",
                        "table"),
                new Block(
                        "ray traced extra tables",
                        TopLevel.class,
                        "EXTRAS_",
                        OFFSET,
                        "ultra/ultra_light.comp",
                        "RtExtras",
                        pairs(),
                        Set.of(),
                        "EXTRAS_SIZE",
                        end("ultra/ultra_light.comp"),
                        false),
                new Block(
                        "ray traced geometry",
                        UltraLighting.class,
                        "GEOMETRY_",
                        OFFSET,
                        "ultra/ultra_light.comp",
                        "RtGeometry",
                        pairs(),
                        Set.of(),
                        "GEOMETRY_SIZE",
                        end("ultra/ultra_light.comp"),
                        false),
                pushConstants("traced lighting", UltraLighting.class, "ultra/ultra_light.comp"),
                new Block(
                        "traced diffuse rays",
                        TracedLight.class,
                        "TRACE_",
                        OFFSET,
                        "ultra/gi_trace.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        null,
                        end("ultra/gi_trace.comp"),
                        true),
                new Block(
                        "traced reflection rays",
                        TracedLight.class,
                        "TRACE_",
                        OFFSET,
                        "ultra/gi_reflect.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        null,
                        end("ultra/gi_reflect.comp"),
                        true),
                new Block(
                        "traced light history",
                        TracedLight.class,
                        "TEMPORAL_",
                        OFFSET,
                        "ultra/gi_temporal.comp",
                        CONSTANTS,
                        pairs("PREVIOUS_DEPTH", "previousDepthIndex", "MOTION", "motionIndex"),
                        Set.of(),
                        null,
                        end("ultra/gi_temporal.comp"),
                        true),
                new Block(
                        "traced light smoothing",
                        TracedLight.class,
                        "SMOOTH_",
                        OFFSET,
                        "ultra/gi_atrous.comp",
                        CONSTANTS,
                        pairs(),
                        Set.of(),
                        null,
                        end("ultra/gi_atrous.comp"),
                        true));
    }

    /**
     * A struct's member by name.
     *
     * @param struct The struct.
     * @param name The member's name.
     * @return The member.
     */
    private static SpirvReflection.Member member(SpirvReflection.Struct struct, String name) {
        return struct.members().stream()
                .filter(m -> m.name().equals(name))
                .findFirst()
                .orElseThrow(
                        () ->
                                new AssertionError(
                                        struct.name()
                                                + " has no member "
                                                + name
                                                + ": "
                                                + names(struct)));
    }

    /**
     * A struct's member names, for messages.
     *
     * @param struct The struct.
     * @return The names.
     */
    private static List<String> names(SpirvReflection.Struct struct) {
        return struct.members().stream().map(SpirvReflection.Member::name).toList();
    }

    /**
     * A name for comparing: upper case, without underscores.
     *
     * @param name The name.
     * @return The key.
     */
    private static String comparable(String name) {
        return name.replace("_", "").toUpperCase(Locale.ROOT);
    }

    /**
     * Where a constant's member is, by the member's name or the rename table.
     *
     * @param block The block.
     * @param struct The block's layout.
     * @param key The constant's name between its prefix and suffix.
     * @return The offset the constant should hold.
     */
    private static int offsetOf(Block block, SpirvReflection.Struct struct, String key) {
        final String renamed = block.renames().get(key);
        if (renamed == null) {
            return struct.members().stream()
                    .filter(m -> comparable(m.name()).equals(comparable(key)))
                    .findFirst()
                    .map(SpirvReflection.Member::offset)
                    .orElseGet(
                            () ->
                                    fail(
                                            "No member of "
                                                    + struct.name()
                                                    + " in "
                                                    + block.shader()
                                                    + " is called "
                                                    + key
                                                    + "; add it to the renames of "
                                                    + block
                                                    + ". The members are "
                                                    + names(struct)));
        }
        final int dot = renamed.indexOf('.');
        if (dot < 0) {
            return member(struct, renamed).offset();
        }
        return shader(block.shader())
                .componentOffset(
                        member(struct, renamed.substring(0, dot)),
                        COMPONENTS.indexOf(renamed.charAt(dot + 1)));
    }

    /**
     * Every constant of a block's class that names one of its offsets.
     *
     * @param block The block.
     * @return The constants, by name.
     * @throws IllegalAccessException If one can't be read, which won't happen as private ones are
     *     made readable first.
     */
    private static Map<String, Integer> offsetConstants(Block block) throws IllegalAccessException {
        final Map<String, Integer> out = new HashMap<>();
        for (Field field : block.bindings().getDeclaredFields()) {
            final int modifiers = field.getModifiers();
            final String name = field.getName();
            if (Modifier.isStatic(modifiers)
                    && field.getType() == int.class
                    && name.startsWith(block.prefix())
                    && name.endsWith(block.suffix())
                    && !name.equals(block.size())
                    && !block.skipped().contains(name)) {
                field.setAccessible(true);
                out.put(name, field.getInt(null));
            }
        }
        return out;
    }

    /**
     * Every offset constant of a block matches the member it names, its size constant matches the
     * block's size, and every rename is still used.
     *
     * @param block The block.
     * @throws ReflectiveOperationException If a constant can't be read.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("blocks")
    void theConstantsMatchTheShader(Block block) throws ReflectiveOperationException {
        final SpirvReflection.Struct struct = shader(block.shader()).struct(block.struct());
        final Map<String, Integer> constants = offsetConstants(block);
        assertFalse(constants.isEmpty(), "No constants for " + block);

        final List<String> wrong = new ArrayList<>();
        final Set<String> keys = new HashSet<>();
        for (Map.Entry<String, Integer> constant : constants.entrySet()) {
            final String name = constant.getKey();
            final String key =
                    name.substring(
                            block.prefix().length(), name.length() - block.suffix().length());
            keys.add(key);
            final int expected = offsetOf(block, struct, key);
            if (expected != constant.getValue()) {
                wrong.add(name + " is " + constant.getValue() + ", the shader has " + expected);
            }
        }
        assertTrue(wrong.isEmpty(), block + " in " + block.shader() + ": " + wrong);
        assertTrue(
                keys.containsAll(block.renames().keySet()),
                "Renames no constant uses: " + block.renames().keySet() + " of " + keys);

        if (block.size() != null) {
            final Field sizeField = block.bindings().getDeclaredField(block.size());
            sizeField.setAccessible(true);
            final int size = sizeField.getInt(null);
            assertEquals(
                    block.expectedSize().applyAsInt(struct),
                    size,
                    block.size() + " of " + block + " in " + block.shader());
            if (block.pushConstants()) {
                assertTrue(size <= MIN_PUSH_CONSTANT_BYTES, block + " fits every device");
            }
        }
    }

    /** Sizes that aren't of a block: the cluster buffer, and the water vertex. */
    @Test
    void sizesOutsideTheBlocks() {
        // 3,456 clusters, each a count and 256 indices
        assertEquals(3456L * 257 * Integer.BYTES, ShaderBindings.LightCull.CLUSTERS_BUFFER_SIZE);
        // Ten floats, see WaterMesh: a vertex buffer's stride, which no block in a shader has
        assertEquals(40, ShaderBindings.Water.VERTEX_SIZE);
        final SpirvReflection fog = shader("fog_inject.comp");
        assertEquals(fog.stride(member(fog.struct("MediaList"), "media")), FogRender.MEDIUM_SIZE);
    }
}
