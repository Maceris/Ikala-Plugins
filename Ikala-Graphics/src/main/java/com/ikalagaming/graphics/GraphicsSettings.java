package com.ikalagaming.graphics;

import lombok.NonNull;

import java.util.Locale;

public class GraphicsSettings {

    /** The general rendering quality. */
    public enum Quality {
        // TODO(ches) document specific technical details. ... Once we decide what they are.
        // NOTE(ches) Low to high don't do anything yet. Intended to crank down effects
        /** Intentionally lowered quality. */
        LOW,
        /** Regular quality. */
        MEDIUM,
        /** Extra quality. */
        HIGH,
        /**
         * Real-time path tracing: lighting, shadows and more traced through hardware ray tracing,
         * see {@code com.ikalagaming.graphics.vulkan.ultra.UltraRenderer}. Only on devices that ray
         * trace, see {@link com.ikalagaming.graphics.GraphicsManager#supportsUltra()}; elsewhere
         * asking for it gives {@link #HIGH}.
         */
        ULTRA,
    }

    /**
     * Whether bright light glows, scattered around what is much brighter than its surroundings, as
     * by a lens or the eye: the whole image is blurred and {@link #bloomStrength} of it blended in,
     * with no brightness threshold, so it doesn't change with exposure.
     */
    public boolean bloom = true;

    /** How much of the blurred image {@link #bloom} blends in, from 0 to 1. */
    public float bloomStrength = 0.04f;

    /**
     * How much brighter than the exposure picked the image is shown, in stops: 1 is twice as
     * bright, -1 half. For the player's taste and screen; the light itself doesn't change.
     */
    public float exposureCompensation = 0;

    /**
     * What {@link #exposureCompensation} multiplies the exposure by.
     *
     * @return The factor, 1 for none.
     */
    public float exposureScale() {
        return (float) Math.pow(2, exposureCompensation);
    }

    /** Whether anti-aliasing is enabled. */
    public boolean antiAliasing = true;

    /**
     * The graphics quality. Should not be set directly once rendering is up and running, see {@link
     * com.ikalagaming.graphics.GraphicsManager#setQuality(Quality)}. Fine to set before initial
     * setup though.
     */
    @NonNull public Quality quality = Quality.MEDIUM;

    /**
     * With {@link Quality#ULTRA}, about how many triangles of acceleration structures to build a
     * frame, so a burst of meshes, as when Ultra turns on or the world streams in, is spread over
     * frames. At least one mesh is built a frame while any wait.
     */
    public int ultraBuildTriangles = 400_000;

    /**
     * With {@link Quality#ULTRA}, how many rays a pixel go toward the lights near it, picked in
     * proportion to their light, before the visibility filter smooths what they found. The sun has
     * a ray of its own.
     */
    public int ultraLightRays = 1;

    /**
     * With {@link Quality#ULTRA}, whether the diffuse light surfaces take from everything around
     * them is traced, a ray a pixel at half the resolution, filtered, in place of the sky's light
     * as the sky map and occupancy volume let it through.
     */
    public boolean ultraDiffuse = true;

    /**
     * With {@link Quality#ULTRA}, whether smooth surfaces' reflections are traced, a ray a pixel at
     * half the resolution, filtered, in place of the sky map's reflection.
     */
    public boolean ultraReflections = true;

    /**
     * With {@link Quality#ULTRA} and {@link #ultraDiffuse}, whether a world space radiance cache
     * keeps the light surfaces give off, so traced light bounces more than once and is steadier.
     */
    public boolean ultraRadianceCache = true;

    /** The height of the window in pixels. Only respected if greater than 0. */
    public int requestedWindowHeight = 0;

    /** The width of the window in pixels. Only respected if greater than 0. */
    public int requestedWindowWidth = 0;

    /**
     * Whether to render without showing anything, for frame captures: the main window is hidden and
     * gets no swapchain, the GUI runs but isn't drawn, and the scene is only kept for {@link
     * com.ikalagaming.graphics.vulkan.VulkanInstance#saveFrame}. Read when graphics start; see
     * {@link #applyHeadless(String)}.
     */
    public boolean headless = false;

    /** The scene's size when headless and no size was asked for. */
    public static final int HEADLESS_WIDTH = 1280;

    /** The scene's size when headless and no size was asked for. */
    public static final int HEADLESS_HEIGHT = 720;

    /**
     * Turn headless rendering on from a setting like the {@code ikala.headless} system property:
     * {@code true} for the default size, or a size like {@code 1024x1024}. Anything else, or null,
     * leaves the settings alone. Headless rendering has no GUI viewports, and doesn't save the GUI
     * layout, so a capture run doesn't change the user's.
     *
     * @param value The setting.
     * @return True if headless rendering was turned on.
     * @throws IllegalArgumentException If the size isn't two positive numbers.
     */
    public boolean applyHeadless(String value) {
        if (value == null || value.isBlank() || "false".equalsIgnoreCase(value.trim())) {
            return false;
        }
        int width = HEADLESS_WIDTH;
        int height = HEADLESS_HEIGHT;
        if (!"true".equalsIgnoreCase(value.trim())) {
            String[] parts = value.trim().toLowerCase(Locale.ROOT).split("x");
            try {
                if (parts.length != 2) {
                    throw new NumberFormatException(value);
                }
                width = Integer.parseInt(parts[0].trim());
                height = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "A headless size is like 1024x1024, not '" + value + "'", e);
            }
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("A headless size must be positive: " + value);
            }
        }
        headless = true;
        requestedWindowWidth = width;
        requestedWindowHeight = height;
        guiViewports = false;
        guiLayoutFile = null;
        return true;
    }

    /**
     * Whether GUI windows can be dragged out of the main window into windows of their own, using
     * IkGui viewports. Read when graphics start.
     */
    public boolean guiViewports = true;

    /**
     * Where IkGui saves window positions, sizes and docking between runs, or null to not save them.
     * Read when graphics start.
     */
    public String guiLayoutFile = null;

    /**
     * The most frames a second to render. Zero or less renders a little faster than the monitor
     * refreshes, see {@link GraphicsManager#REFRESH_HEADROOM}, so every refresh has a new frame:
     * frames are presented without waiting for the display where it allows, see {@link
     * com.ikalagaming.graphics.vulkan.Presentation}, and this keeps a fast scene from rendering far
     * more frames than are shown. Read when graphics start.
     */
    public int targetFPS = 0;

    /**
     * The most error, in pixels, a level of detail cluster may have and be drawn, for worlds added
     * after it is set; see {@link Lods#setThreshold}. At 1, Nanite's choice, the switch between
     * levels can't be seen; at 4, the default, the cut on block terrain was 42% smaller and the
     * difference barely seen (2026-10-14).
     */
    public double lodThresholdPixels = 4;

    /**
     * Whether level of detail groups far enough out that textures can't be told apart, past where
     * one texture repeat drops under the error threshold, blend the look of the surface they stand
     * for per vertex instead of keeping one material a triangle, for live worlds added after it is
     * set.
     */
    public boolean lodAverageMaterials = true;

    /**
     * How near the observer, in world units, a section feeding level of detail draws its own opaque
     * blocks while its newest bake isn't in the level of detail yet, as right after an edit.
     * Further away, changes show once the level of detail is rebuilt.
     */
    public double lodOverrideDistance = 32;

    /**
     * Whether level of detail keeps on the GPU only what a cut near the observer can need, loading
     * and evicting groups as it moves. Off, everything stays on the GPU, for comparisons.
     */
    public boolean lodStreaming = true;

    /**
     * The most level of detail mesh bytes to keep on the GPU. When the cut wants more, only the
     * groups most over the error threshold are loaded, and the rest are drawn by their coarser
     * parents; past it, groups no longer wanted go at once instead of after a delay. Within the
     * geometry arena's 2 GiB of vertices with room to spare.
     */
    public long lodResidentBytes = 3L << 29;

    /**
     * The folder built level of detail cells are cached in, so an area seen before loads without
     * building; null or blank for no cache. A relative path is in the application's cache folder.
     * Set from the {@code lod-cache-folder} config value.
     */
    public String lodCacheDirectory = "lod";

    /**
     * The folder compiled shaders are cached in, so they aren't compiled again on the next start;
     * null or blank for no cache. A relative path is in the application's cache folder. Set from
     * the {@code shader-cache-folder} config value.
     */
    public String shaderCacheDirectory = "shaders";

    /**
     * The most bytes the level of detail cache keeps, least recently used out. Set from the {@code
     * lod-cache-max-mb} config value.
     */
    public long lodCacheMaxBytes = 2048L * 1024 * 1024;

    /**
     * Whether the sun's far shadow cascades are kept in place in the world, so what doesn't move is
     * drawn into them only when it changes. Off, every cascade is drawn whole every frame.
     */
    public boolean sunShadowCache = true;

    /**
     * Whether volume bricks cast the shadows of the cut out and translucent blocks they stand in
     * for, once those blocks' own meshes are off the GPU. Off, far leaves cast no sun shadow.
     */
    public boolean volumeShadows = true;

    /**
     * Whether see-through surfaces, like glass, cast colored shadows: the sun through them is
     * dimmed and tinted as the camera sees a white light through them. Off, they cast none.
     */
    public boolean translucentShadows = true;

    /**
     * Whether coarse volume bricks stand in for far sections' bricks, each covering several
     * sections with wider voxels where they are too small on screen to tell apart, so the brick
     * atlas reaches much further. Off, every section has its own brick, and the farthest go without
     * once the atlas is full.
     */
    public boolean coarseBricks = true;

    /**
     * Whether live worlds' level of detail turns parts finer than a group's resolution into
     * coverage volumes, as the asset workbench can, instead of keeping them as triangles that stop
     * the DAG halving. Read when a plugin's live world starts. Sparse volumes fill their bricks
     * thinly, so worlds with few fine parts pay GPU memory for little.
     */
    public boolean lodVolumes = true;

    /**
     * How small a coverage volume's sphere must be on screen, as a radius in pixels, before it is
     * drawn as its shell, a hull of its voxels with a hashed alpha test, rather than walked brick
     * by brick. 0 never draws shells.
     */
    public float lodShellPixels = 16;

    /**
     * Whether ambient light is dimmed where something stands above a point, from the sky occlusion
     * map, so caves and rooms aren't lit like open ground.
     */
    public boolean skyOcclusion = true;

    /**
     * Whether ambient light comes from the sky, reflected by roughness and spread over normals by
     * its spherical harmonics, rather than the same from every direction. Either way its average is
     * the ambient light's color times its intensity.
     */
    public boolean environmentLighting = true;

    /**
     * Whether what the occupancy volume holds shapes the sky's light: its diffuse light comes from
     * the way the ambient occlusion finds most open, and a ray along each smooth surface's
     * reflection hides the sky where something is in the way.
     */
    public boolean environmentOcclusion = true;

    /**
     * The least ambient light a point well under cover gets, as a part of open ground's, from 0 for
     * none to 1 for no dimming.
     */
    public double skyLightFloor = 0.25;

    /**
     * The most point light shadow maps a frame, each a cube map one light or a tight group of
     * lights shares; 0 for no point light shadows. At most {@code PointShadows.MAX_MAPS}.
     */
    public int pointShadowBudget = 8;

    /** The farthest apart shadow-casting lights may be and share a map, in meters. */
    public double pointShadowShareExtent = 2;

    /**
     * Whether the occupancy volume is kept up to date: which voxels around the camera hold
     * something that doesn't move, for ambient occlusion and light visibility.
     */
    public boolean occupancy = true;

    /**
     * Whether the occupancy volume dims ambient light where something nearby blocks the way out, in
     * corners, under trees and indoors. Needs {@link #occupancy}.
     */
    public boolean occupancyAo = true;

    /**
     * How far the occupancy volume's ambient occlusion looks for something in the way, in meters.
     */
    public double occupancyAoReach = 8;

    /**
     * Whether light from all around (sky, environment and ambient) is dimmed where the depth buffer
     * shows something close by, in creases and where a block's top meets the side above it.
     */
    public boolean contactAo = true;

    /** How far contact ambient occlusion looks for something in the way, in meters. */
    public double contactAoRadius = 1;

    /**
     * Whether lights without a shadow map are kept from shining through what the occupancy volume
     * holds, by marching a ray from each surface toward them. Needs {@link #occupancy}.
     */
    public boolean occupancyLightRays = true;

    /**
     * How many lights without a shadow map march a ray a pixel, the strongest there first; the rest
     * shine through. At most {@code ShaderBindings.Light.MAX_OCCUPANCY_RAYS}.
     */
    public int occupancyRaysPerPixel = 8;

    /**
     * Whether a pixel with more lights without a shadow map than {@link #occupancyRaysPerPixel}
     * picks which to march rays for at random, in proportion to their light, so every light is
     * stopped by walls on average. Off, the strongest are traced and the rest shine through. The
     * picks are noisy until the visibility filter smooths them. On by default: with a still camera
     * the filtered result flickers no more than tracing the strongest, for about 0.4 ms.
     */
    public boolean visibilitySampling = true;

    /**
     * Whether the visibility filter smooths the sampled lights' share that gets through, over
     * frames and then across the screen, see {@code VisibilityFilter}. Only matters with {@link
     * #visibilitySampling} on; off, each pixel keeps its own noisy share.
     */
    public boolean visibilityFilter = true;

    /**
     * Whether light culling lists far groups of lights as one merged light (lightcuts), splitting
     * the groups that matter most to each cluster until its list is full or the rest are below
     * {@link #lightCutError}. Only with at least {@code LightHierarchy.MIN_LIGHTS} lights; with
     * fewer, or off, every light is tested against every cluster, and a cluster with more lights
     * than its list holds keeps the strongest.
     */
    public boolean lightCuts = true;

    /**
     * With {@link #lightCuts}, the share of a cluster's light, at most, that a group may bring and
     * stay merged. Smaller splits more and shades slower; 0 splits until the list is full.
     */
    public float lightCutError = 0.02f;

    /**
     * Whether temporal anti-aliasing and the visibility filter follow things that move on their
     * own, instances and skinned meshes, by the g-buffer's motion vectors. Off, they follow the
     * camera alone, and moving things smear or start their history over; for comparing.
     */
    public boolean motionVectors = true;

    /**
     * How far from the observer, in meters, sections draw their own cut out and translucent blocks,
     * like leaves and glass. Further away, a volume of each section's blocks is ray marched in
     * their place, the two blended over a stretch centered here. 0 or less draws every section's
     * own blocks, with no volumes.
     */
    public double volumeDistance = 96;

    /**
     * Whether temporal anti-aliasing is on: each frame samples its pixels a little apart, and is
     * blended into the history of the frames before.
     */
    public boolean taa = true;

    /**
     * How many particles the GPU's pool holds, all emitters together; spawns past it are dropped.
     * Read when graphics starts. 80 bytes each, plus 12 bytes of lists.
     */
    public int maxParticles = 1 << 18;
}
