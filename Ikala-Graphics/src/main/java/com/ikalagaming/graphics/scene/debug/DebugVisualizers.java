package com.ikalagaming.graphics.scene.debug;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;

/**
 * Which built-in debug visualizations to draw. The renderer reads these every frame, and they only
 * show when the debug stage is part of the pipeline.
 */
@Getter
@Setter
public class DebugVisualizers {
    /**
     * Mark each point light's position, and its range with a sphere.
     *
     * @param pointLights Whether to show point lights.
     * @return Whether point lights are shown.
     */
    private volatile boolean pointLights;

    /**
     * Show each spot light's cone.
     *
     * @param spotLights Whether to show spot lights.
     * @return Whether spot lights are shown.
     */
    private volatile boolean spotLights;

    /**
     * Show an arrow in front of the camera, pointing the way the directional light travels.
     *
     * @param directionalLight Whether to show the directional light.
     * @return Whether the directional light is shown.
     */
    private volatile boolean directionalLight;

    /**
     * Show a box around each mesh of each entity.
     *
     * @param entityBounds Whether to show entity bounds.
     * @return Whether entity bounds are shown.
     */
    private volatile boolean entityBounds;

    /**
     * Show the area each shadow cascade covers, and in a lighter color the slice of the camera's
     * view it was fit around.
     *
     * @param shadowCascades Whether to show the shadow cascades.
     * @return Whether the shadow cascades are shown.
     */
    private volatile boolean shadowCascades;

    /**
     * Show a line along the normal of every vertex.
     *
     * @param normals Whether to show normals.
     * @return Whether normals are shown.
     */
    private volatile boolean normals;

    /**
     * Show a line along the tangent of every vertex.
     *
     * @param tangents Whether to show tangents.
     * @return Whether tangents are shown.
     */
    private volatile boolean tangents;

    /**
     * How long the normal and tangent lines are, in world units.
     *
     * @param normalLength The new line length.
     * @return The line length.
     */
    private volatile float normalLength = 0.1f;

    /**
     * Show the observer's frustum while it is frozen.
     *
     * @param observerFrustum Whether to show the frozen observer.
     * @return Whether the frozen observer is shown.
     */
    private volatile boolean observerFrustum;

    /**
     * Whether culling is turned off, so everything is drawn, to compare against. Not a visualizer,
     * so {@link #anyEnabled()} ignores it.
     *
     * @param cullingDisabled Whether to draw everything.
     * @return Whether everything is drawn.
     */
    private volatile boolean cullingDisabled;

    /**
     * Whether occlusion culling is turned off, so everything inside the view is drawn, to compare
     * against. Not a visualizer, so {@link #anyEnabled()} ignores it.
     *
     * @param occlusionDisabled Whether to draw hidden things too.
     * @return Whether hidden things are drawn too.
     */
    private volatile boolean occlusionDisabled;

    /**
     * Draw standard meshes, sections and level of detail clusters as wireframes. Unlike the other
     * visualizers, this shows whether or not the debug stage runs.
     *
     * @param wireframe Whether to draw wireframes.
     * @return Whether wireframes are drawn.
     */
    private volatile boolean wireframe;

    /**
     * Tint each pixel by how many lights its cluster lists, from blue for a few to red for {@link
     * #HEAT_MAP_FULL} or more. Drawn by the light stage, so {@link #anyEnabled()} ignores it.
     *
     * @param clusterHeatMap Whether to show the heat map.
     * @return Whether the heat map is shown.
     */
    private volatile boolean clusterHeatMap;

    /**
     * Show how much sky light reaches each pixel, from the sky occlusion map, in gray instead of
     * the lit color. Drawn by the light stage, so {@link #anyEnabled()} ignores it.
     *
     * @param skyOcclusionView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean skyOcclusionView;

    /**
     * Show the occupancy volume around each pixel instead of the lit color: gray for how few of the
     * voxels around the surface are full, red where the surface's own voxel is empty. Drawn by the
     * light stage, so {@link #anyEnabled()} ignores it.
     *
     * @param occupancyView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean occupancyView;

    /**
     * Show how much ambient light the occupancy volume lets reach each pixel, in gray, instead of
     * the lit color. Drawn by the light stage, so {@link #anyEnabled()} ignores it.
     *
     * @param occupancyAoView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean occupancyAoView;

    /**
     * Show how much of the light from lights that march rays through the occupancy volume reaches
     * each pixel, in gray, blue where none of them reaches, instead of the lit color. Drawn by the
     * light stage, so {@link #anyEnabled()} ignores it.
     *
     * @param occupancyRayView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean occupancyRayView;

    /**
     * Show how much light from all around the contact ambient occlusion lets reach each pixel, in
     * gray, instead of the lit color. Drawn by the light stage, so {@link #anyEnabled()} ignores
     * it.
     *
     * @param contactAoView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean contactAoView;

    /**
     * With Ultra quality, show the diffuse light traced for each pixel, filtered, as it lights a
     * white surface, instead of the lit color. Drawn by the light stage, so {@link #anyEnabled()}
     * ignores it.
     *
     * @param ultraDiffuseView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean ultraDiffuseView;

    /**
     * With Ultra quality, show the reflections traced for each pixel smooth enough to trace them,
     * filtered, as a mirror would show them, instead of the lit color. Drawn by the light stage, so
     * {@link #anyEnabled()} ignores it.
     *
     * @param ultraSpecularView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean ultraSpecularView;

    /**
     * Show how many frames of history temporal anti-aliasing holds at each pixel, in gray, red
     * where it started over this frame, instead of the lit color. Drawn by the anti-aliasing stage,
     * so {@link #anyEnabled()} ignores it.
     *
     * @param taaView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean taaView;

    /**
     * Show the visibility filter's history where it smooths sampled light rays, instead of the lit
     * color: gray for how many frames it holds, and where it started over this frame, yellow for no
     * matching history, red for the sampled light changing, green for surfaces changing in the
     * ray's way, and cyan where it was cut short for a light that moved. Dark blue where nothing is
     * sampled. Drawn by the light stage and the filter, so {@link #anyEnabled()} ignores it.
     *
     * @param visibilityHistoryView Whether to show it.
     * @return Whether it is shown.
     */
    private volatile boolean visibilityHistoryView;

    /** What level of detail clusters can be colored by, for debugging, instead of their texture. */
    public enum LodColors {
        /** Their textures, as usual. */
        NONE,
        /** A color for each cluster. */
        CLUSTERS,
        /** A color for each group of clusters that simplify together into the next level. */
        GROUPS,
        /** A color for each level of the hierarchy, leaves first. */
        LEVELS,
        /** A color for each region cell, the unit the live worlds rebuild. */
        CELLS
    }

    /**
     * What level of detail clusters are colored by, in every level of detail world, instead of
     * their texture. Still lit, so the shapes stay readable.
     *
     * @param lodColors The coloring.
     * @return The coloring.
     */
    @NonNull private volatile LodColors lodColors = LodColors.NONE;

    /**
     * How many lights in one cluster show as full red on the cluster heat map. Must match
     * HEAT_MAP_FULL in lights.frag.
     */
    public static final int HEAT_MAP_FULL = 32;

    /**
     * Whether sections' cut out blocks are drawn in one flat color where their own meshes draw
     * them, and another where their volume bricks stand in, to tell the two apart in the hand over:
     * cyan meshes, magenta bricks, still lit so shapes read. Drawn by the scene and volume stages,
     * so {@link #anyEnabled()} ignores it.
     *
     * @param volumeSources Whether to color by source.
     * @return Whether meshes and bricks are colored by source.
     */
    private volatile boolean volumeSources;

    /**
     * Whether translucent surfaces are weighted by the voxel-based transparency volume, which
     * blends them as if sorted, or by weighted blended transparency's depth weights, to compare
     * against. Not a visualizer, so {@link #anyEnabled()} ignores it.
     *
     * @param voxelTransparency Whether to weight by the volume.
     * @return Whether translucent surfaces are weighted by the volume.
     */
    private volatile boolean voxelTransparency = true;

    /**
     * Which slice of the voxel-based transparency volume to show over the whole screen, from black
     * where nothing gets through to white where everything does, or negative to show nothing. Drawn
     * by the transparency resolve, so {@link #anyEnabled()} ignores it.
     *
     * @param transmittanceSlice The slice to show, or negative for none.
     * @return The slice shown, or negative for none.
     */
    private volatile int transmittanceSlice = -1;

    /**
     * Whether any visualizer is turned on.
     *
     * @return True if at least one visualizer is on.
     */
    public boolean anyEnabled() {
        return pointLights
                || spotLights
                || directionalLight
                || entityBounds
                || shadowCascades
                || normals
                || tangents
                || observerFrustum;
    }
}
