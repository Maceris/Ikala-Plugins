package com.ikalagaming.graphics.benchmark;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.GraphicsSettings;
import com.ikalagaming.graphics.scene.Clouds;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.debug.DebugVisualizers;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;

/**
 * A {@link GateBenchmark} run's scene options: what its preset or caller set, else the startup
 * property of the same name after {@code ikala.benchmark.}. Also applies the startup properties
 * that change the renderer's settings rather than the run's scene.
 */
@Slf4j
final class GateOptions {

    /** The option that lights the scene with the physical sky. */
    static final String PHYSICAL_SKY = "physicalSky";

    /**
     * The option that puts clouds under the physical sky: {@code coverage[,bottom,top,density]},
     * the coverage from 0 to 1, the heights in meters and the density per meter, still, see {@link
     * com.ikalagaming.graphics.scene.Clouds}.
     */
    static final String CLOUDS = "clouds";

    /**
     * The option naming the quality a run draws at, such as {@code ultra} for path tracing: set
     * when the run starts and put back when its world goes.
     */
    static final String QUALITY = "quality";

    /** The most values in the clouds option: coverage, bottom, top and density. */
    private static final int CLOUD_VALUES = 4;

    /** Values in a point option: x, y and z. */
    private static final int POINT_VALUES = 3;

    /** Bytes in a mebibyte. */
    private static final double BYTES_PER_MIB = 1024.0 * 1024.0;

    /** The options set for the run, which come before the startup properties. */
    private final Map<String, String> options = new HashMap<>();

    /**
     * Set options for the run, over any set before.
     *
     * @param set The options, by name.
     */
    void putAll(@NonNull Map<String, String> set) {
        options.putAll(set);
        measureSeconds = Double.NaN;
    }

    /**
     * One of the run's options: what was set for it, else the startup property of that name.
     *
     * @param key The option, the property's name after {@code ikala.benchmark.}.
     * @return Its value, or null if neither sets it.
     */
    @Nullable String get(@NonNull String key) {
        final String value = options.get(key);
        if (value != null) {
            return value;
        }
        // The property's name made once a key, as some options are asked every frame
        final String name =
                propertyNames.computeIfAbsent(key, k -> GateBenchmark.PROPERTY + "." + k);
        return System.getProperty(name);
    }

    /**
     * One of the run's options, or a default.
     *
     * @param key The option.
     * @param fallback What it is if nothing sets it.
     * @return Its value.
     */
    String get(@NonNull String key, @NonNull String fallback) {
        final String value = get(key);
        return value != null ? value : fallback;
    }

    /**
     * Whether an option is set to true.
     *
     * @param key The option.
     * @return True if it says true, ignoring case.
     */
    boolean flag(@NonNull String key) {
        return Boolean.parseBoolean(get(key));
    }

    /**
     * A point option, {@code x,y,z}.
     *
     * @param key The option.
     * @return The point, or null if it isn't set or isn't three values, which is logged.
     */
    @Nullable Vector3d point(@NonNull String key) {
        final String value = get(key);
        if (value == null) {
            return null;
        }
        final String[] parts = value.split(",");
        if (parts.length != POINT_VALUES) {
            log.warn("The benchmark's {} must be x,y,z, not {}", key, value);
            return null;
        }
        return new Vector3d(
                Double.parseDouble(parts[0].trim()),
                Double.parseDouble(parts[1].trim()),
                Double.parseDouble(parts[2].trim()));
    }

    /**
     * The clouds an option's value describes, see {@link #CLOUDS}: the coverage, then optionally
     * the bottom and top heights and the density, the rest their defaults; still.
     *
     * @param value The option's value.
     * @return The clouds, or null if the value is not one to four numbers or not valid clouds,
     *     which is logged.
     */
    @Nullable static Clouds parseClouds(@NonNull String value) {
        final String[] parts = value.split(",");
        if (parts.length > CLOUD_VALUES) {
            log.warn("The benchmark's clouds must be coverage[,bottom,top,density], not {}", value);
            return null;
        }
        try {
            final float[] numbers = {
                0, Clouds.DEFAULT_BOTTOM, Clouds.DEFAULT_TOP, Clouds.DEFAULT_DENSITY
            };
            for (int i = 0; i < parts.length; ++i) {
                numbers[i] = Float.parseFloat(parts[i].trim());
            }
            return new Clouds(numbers[0], numbers[1], numbers[2], numbers[3], 0, 0);
        } catch (IllegalArgumentException e) {
            log.warn("The benchmark's clouds are not valid: {} ({})", value, e.getMessage());
            return null;
        }
    }

    /**
     * How long the measuring turn takes, in seconds: {@link GateBenchmark#TURN_SECONDS}, or the
     * {@code .seconds} option's, so a walk can go farther through the world while it is measured.
     *
     * @return The seconds.
     */
    double measureSeconds() {
        // Worked out once, as it is asked every frame while measuring
        if (Double.isNaN(measureSeconds)) {
            final String value = get("seconds");
            measureSeconds =
                    value == null
                            ? GateBenchmark.TURN_SECONDS
                            : Math.max(1, Double.parseDouble(value.trim()));
        }
        return measureSeconds;
    }

    /**
     * Where the camera turns while measuring: over the world's middle, or where the {@code
     * .turnAt=x,y,z} option says, as under the sea.
     *
     * @param world The world.
     * @return The place, in the world.
     */
    Vector3d turnPosition(@NonNull SyntheticTerrain world) {
        final Vector3d at = point("turnAt");
        return at != null ? at : new Vector3d(0.5, world.cameraY(), 0.5);
    }

    /**
     * Apply the startup properties that change the renderer's settings and debug views, before a
     * run from the startup property starts: the level of detail cache and budget, which effects are
     * drawn, and which debug views show. Render thread only.
     *
     * @param scene The scene, whose debug views they turn on.
     */
    static void applyStartupSettings(@NonNull Scene scene) {
        final String prefix = GateBenchmark.PROPERTY + ".";
        final var settings = GraphicsManager.getSettings();
        final DebugVisualizers debug = scene.getDebugVisualizers();
        // Another quality, such as ultra for path tracing
        final String quality = System.getProperty(prefix + QUALITY);
        if (quality != null) {
            final GraphicsSettings.Quality chosen =
                    GraphicsSettings.Quality.valueOf(quality.trim().toUpperCase(Locale.ROOT));
            if (GraphicsManager.getRenderInstance() == null) {
                settings.quality = chosen;
            } else {
                GraphicsManager.setQuality(chosen);
            }
        }
        // Sections' cut out meshes cyan and volume bricks magenta
        if (Boolean.getBoolean(prefix + "volumeSources")) {
            debug.setVolumeSources(true);
        }
        // Another level of detail cache folder, such as an empty one to build every cell; before
        // starting, which opens the cache
        final String lodCache = System.getProperty(prefix + "lodCache");
        if (lodCache != null) {
            settings.lodCacheDirectory = lodCache;
        }
        // A bigger level of detail cache for test runs, in MiB; players keep the default
        final String lodCacheMb = System.getProperty(prefix + "lodCacheMb");
        if (lodCacheMb != null) {
            settings.lodCacheMaxBytes = (long) (Long.parseLong(lodCacheMb.trim()) * BYTES_PER_MIB);
        }
        // Another GPU budget for level of detail, in MiB, to test cutting coarser for it
        final String lodBudgetMb = System.getProperty(prefix + "lodBudgetMb");
        if (lodBudgetMb != null) {
            settings.lodResidentBytes = (long) (Long.parseLong(lodBudgetMb.trim()) * BYTES_PER_MIB);
        }
        // Whether far level of detail blends its materials' looks, for comparisons
        settings.lodAverageMaterials = toggle("average", settings.lodAverageMaterials);
        // On, far parts finer than their group's resolution become coverage volumes; before
        // starting, which makes the live world
        settings.lodVolumes = toggle("volumes", settings.lodVolumes);
        // Off, every cascade is drawn whole every frame, for comparing against the cache
        settings.sunShadowCache = toggle("sunCache", settings.sunShadowCache);
        // Off, far leaves whose meshes are off the GPU cast no sun shadow
        settings.coarseBricks = toggle("coarseBricks", settings.coarseBricks);
        // Off, bright light doesn't glow; or how much of the blur is blended in
        settings.bloom = toggle("bloom", settings.bloom);
        final String bloomStrength = System.getProperty(prefix + "bloomStrength");
        if (bloomStrength != null) {
            settings.bloomStrength = Float.parseFloat(bloomStrength.trim());
        }
        settings.translucentShadows = toggle("translucentShadows", settings.translucentShadows);
        settings.volumeShadows = toggle("volumeShadows", settings.volumeShadows);
        // Off, ambient light isn't dimmed under cover; the view shows sky light in gray
        settings.skyOcclusion = toggle("sky", settings.skyOcclusion);
        if (Boolean.getBoolean(prefix + "occupancyView")) {
            debug.setOccupancyView(true);
        }
        // Off, the occupancy volume isn't kept, so nothing reads it
        settings.occupancy = toggle("occupancy", settings.occupancy);
        // Off, ambient light isn't dimmed by the occupancy volume; the view shows it in gray
        settings.environmentOcclusion =
                toggle("environmentOcclusion", settings.environmentOcclusion);
        settings.occupancyAo = toggle("ao", settings.occupancyAo);
        if (Boolean.getBoolean(prefix + "aoView")) {
            debug.setOccupancyAoView(true);
        }
        // Off, no contact ambient occlusion; the view shows it in gray
        settings.contactAo = toggle("contactAo", settings.contactAo);
        if (Boolean.getBoolean(prefix + "contactAoView")) {
            debug.setContactAoView(true);
        }
        if (Boolean.getBoolean(prefix + "rayView")) {
            debug.setOccupancyRayView(true);
        }
        // With ultra, the traced diffuse light alone, or none traced
        if (Boolean.getBoolean(prefix + "diffuseView")) {
            debug.setUltraDiffuseView(true);
        }
        settings.ultraDiffuse = toggle("ultraDiffuse", settings.ultraDiffuse);
        // With ultra, the traced reflections alone, or none traced
        if (Boolean.getBoolean(prefix + "specularView")) {
            debug.setUltraSpecularView(true);
        }
        settings.ultraReflections = toggle("ultraReflections", settings.ultraReflections);
        // With ultra, light bounced once only, without the radiance cache
        settings.ultraRadianceCache = toggle("ultraRadianceCache", settings.ultraRadianceCache);
        // Off, the strongest lights march rays and the rest shine through
        settings.visibilitySampling = toggle("visibilitySampling", settings.visibilitySampling);
        // Off, every light is tested against every cluster
        settings.lightCuts = toggle("lightCuts", settings.lightCuts);
        final String lightCutError = System.getProperty(prefix + "lightCutError");
        if (lightCutError != null) {
            settings.lightCutError = Float.parseFloat(lightCutError);
        }
        if (Boolean.getBoolean(prefix + "visibilityHistoryView")) {
            debug.setVisibilityHistoryView(true);
        }
        // Off, the sampled lights' share is left noisy
        settings.visibilityFilter = toggle("visibilityFilter", settings.visibilityFilter);
        // Off, no temporal anti-aliasing; the view shows each pixel's history
        settings.taa = toggle("taa", settings.taa);
        if (Boolean.getBoolean(prefix + "taaView")) {
            debug.setTaaView(true);
        }
        // Off, anti-aliasing and the visibility filter follow the camera alone
        settings.motionVectors = toggle("motionVectors", settings.motionVectors);
        // 0 draws every section's own cut out and translucent blocks, with no volumes
        final String volumeDistance = System.getProperty(prefix + "volumeDistance");
        if (volumeDistance != null) {
            settings.volumeDistance = Double.parseDouble(volumeDistance);
        }
        // Level of detail colored by CLUSTERS, GROUPS, LEVELS or CELLS
        final String lodColors = System.getProperty(prefix + "lodColors");
        if (lodColors != null) {
            debug.setLodColors(
                    DebugVisualizers.LodColors.valueOf(lodColors.trim().toUpperCase(Locale.ROOT)));
        }
        // Off, lights without a shadow map shine through walls
        settings.occupancyLightRays = toggle("lightRays", settings.occupancyLightRays);
        settings.occupancyRaysPerPixel =
                Integer.getInteger(prefix + "raysPerPixel", settings.occupancyRaysPerPixel);
        if (Boolean.getBoolean(prefix + "skyView")) {
            debug.setSkyOcclusionView(true);
        }
    }

    /**
     * A setting turned on or off by a startup property.
     *
     * @param key The option's name.
     * @param current What the setting is.
     * @return What the property says, or the setting as it is if it isn't set.
     */
    private static boolean toggle(String key, boolean current) {
        final String value = System.getProperty(GateBenchmark.PROPERTY + "." + key);
        return value == null ? current : Boolean.parseBoolean(value.trim());
    }

    /**
     * Each option's startup property name, by option. Concurrent, as the build thread and the
     * render thread both ask for options.
     */
    private final Map<String, String> propertyNames = new ConcurrentHashMap<>();

    /** {@link #measureSeconds()}, or NaN before it is worked out. */
    private double measureSeconds = Double.NaN;
}
