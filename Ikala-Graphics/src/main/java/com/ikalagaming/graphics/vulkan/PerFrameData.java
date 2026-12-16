package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.graph.CascadeShadowSplit;
import com.ikalagaming.graphics.graph.Model;

import java.util.BitSet;
import java.util.Map;

/** Data buffers for a frame, only the data that the CPU cares about. */
public class PerFrameData {
    /**
     * Rendering headless, what stands in for the scene window's swapchain image: the scene is
     * copied into it and the GUI drawn over it, in the swapchain's format, for frame captures. Null
     * when rendering to windows.
     */
    public TextureInfoVulkan headlessImage;

    /**
     * The index of the first bone matrix in each animated model's animation buffer, per pose.
     * Entities on the same animation frame share a pose, so it's only skinned once. Every animated
     * model's poses are packed back to back, see {@link ModelDrawInfo#firstPose()}.
     */
    public SharedBuffer animationOffsets;

    public SharedBuffer guiUniforms;
    public SharedBuffer guiCommands;
    public SharedBuffer guiPoints;
    public SharedBuffer guiPointDetails;

    /** Vertices for every GUI draw list this frame, packed back to back. */
    public SharedBuffer guiVertices;

    /** Maps draw data texture IDs to bindless texture slots. */
    public SharedBuffer guiTextureIndices;

    /** Staging buffer for font glyphs that are copied into the font atlas this frame. */
    public SharedBuffer guiFontStaging;

    public SharedBuffer lightUniforms;

    /**
     * Whether each material is translucent, a uint by material index, read by culling. Host
     * coherent, written by the instance draw update stage.
     */
    public SharedBuffer materialTransparency;

    /** The point lights and spotlights, in view space, read by the light stage. */
    public SharedBuffer lights;

    /** The light tree over {@link #lights}, see LightHierarchy, read by light culling. */
    public SharedBuffer lightTree;

    /** How many lights the light cull stage wrote into {@link #lights} this frame. */
    public int lightCount;

    /**
     * The top of {@link #lightTree} this frame, a group or a light marked as a leaf, see
     * LightHierarchy, or -1 when no tree was built: a leaf has its top bit set but is never -1.
     * Ultra quality builds one over any number of lights, for rays to pick a light at what they
     * hit.
     */
    public int lightTreeRoot = -1;

    /**
     * Each cluster's light count and light indices, written by the light cull stage and read by the
     * light stage. See {@link ShaderBindings.LightCull#CLUSTERS_BUFFER_SIZE}.
     */
    public SharedBuffer lightClusters;

    /**
     * What light culling found, for the debug window. Host coherent, read back and cleared once
     * this frame's fence has been waited on.
     */
    public SharedBuffer lightClusterStats;

    public SharedBuffer sceneUniforms;

    /**
     * The model matrix of every instance slot this frame, relative to the camera. Written on the
     * GPU by the instance transform stage.
     */
    public SharedBuffer sceneModelMatrices;

    /**
     * Last frame's model matrix of every instance slot, relative to this frame's camera, written
     * with {@link #sceneModelMatrices} for motion vectors.
     */
    public SharedBuffer scenePreviousMatrices;

    /** How many instance slots there are this frame. */
    public int instanceCount;

    /**
     * What each pass draws: (instance slot, material) pairs, grouped by mesh, which draws find by
     * their first instance. The first regions are filled by the culling pass, one per visible list
     * (see {@code InstanceDrawUpdate.LIST_COUNT}); after them come the CPU-written groups of {@link
     * #modelDrawInfo}.
     */
    public SharedBuffer visibleInstances;

    /** The frustum planes of each pass this frame, for the culling pass. */
    public SharedBuffer cullFrusta;

    /**
     * How many meshes each visible list drew, then how many the occlusion test hid, counted by the
     * culling pass and read back later.
     */
    public SharedBuffer cullCounters;

    /**
     * What the occlusion test needs this frame: the matrix that projects onto the depth pyramid,
     * its size, and the flags. See {@code ShaderBindings.Cull.VIEW_SIZE}.
     */
    public SharedBuffer cullView;

    /** Whether the scene is culled against the depth pyramid this frame. */
    public boolean occlusion;

    /** Whether the depth pyramid is built this frame, rather than kept from before. */
    public boolean buildPyramid;

    /**
     * How many mesh slots there are this frame, which is how many draw commands each visible list
     * has, starting at {@code list * meshSlotCount} in {@link #sceneDrawCommands}.
     */
    public int meshSlotCount;

    /**
     * How many slots the baked mesh table has this frame, which is how many draw commands each
     * visible list of each baked kind has. See {@code InstanceDrawUpdate.commandIndex}.
     */
    public int bakedSlotCount;

    /**
     * Indirect draw commands this frame: one per mesh slot per visible list, which the culling pass
     * fills in, then the CPU-written commands of {@link #modelDrawInfo}.
     */
    public SharedBuffer sceneDrawCommands;

    /**
     * The standard mesh slots whose draw commands {@link #sceneDrawCommands} holds as drawable, as
     * last written: only those and the slots drawable now are written again.
     */
    public final BitSet drawnStandard = new BitSet();

    /**
     * The baked mesh slots whose draw commands it holds as drawable, like {@link #drawnStandard}.
     */
    public final BitSet drawnBaked = new BitSet();

    /**
     * The command buffer, standard slots and baked slots its draw commands were laid out for, or -1
     * before the first: anything else, and every command is written again.
     */
    public final long[] drawnLayout = {-1, -1, -1, -1};

    /**
     * Indirect draw commands for level of detail clusters this frame, written by the culling pass:
     * {@link LodRenderer#LIST_SLOTS} lists, each from {@link #lodListStarts} with room for {@link
     * #lodListRooms} commands.
     */
    public SharedBuffer lodDrawCommands;

    /**
     * How many commands each level of detail list has, then the culling pass's counters, see {@link
     * LodRenderer#COUNTER_COUNT}.
     */
    public SharedBuffer lodCounts;

    /** Every level of detail world slot this frame, see {@link LodCullMath}. */
    public SharedBuffer lodWorlds;

    /** How many level of detail worlds are drawn this frame. */
    public int lodWorldCount;

    /** How many entries the cluster table has. */
    public int lodCapacity;

    /** How many entries the pair table has. */
    public int lodPairCapacity;

    /**
     * How many draw commands each level of detail list has room for this frame, see {@link
     * LodCullMath#listRoom}.
     */
    public final int[] lodListRooms = new int[LodRenderer.LIST_SLOTS];

    /** Where each level of detail list starts in {@link #lodDrawCommands}, in commands. */
    public final int[] lodListStarts = new int[LodRenderer.LIST_SLOTS];

    /**
     * {@link #lodListRooms} then {@link #lodListStarts} on the GPU, for the culling pass, which
     * reads them for every command; copied in each frame, see {@link
     * LodRenderer#LIST_LAYOUT_BYTES}.
     */
    public SharedBuffer lodListLayout;

    /**
     * Models drawn from CPU-written commands this frame, which culling doesn't handle: animated
     * models, and every model while the normal or tangent lines are shown.
     */
    public Map<Model, ModelDrawInfo> modelDrawInfo;

    /**
     * Where a model's CPU-written data starts in the packed per-frame scene buffers.
     *
     * @param firstVisible Where its entries start in {@link #visibleInstances}: one group per mesh,
     *     each with one entry per instance.
     * @param firstCommand The index of the first draw command in {@link #sceneDrawCommands}. Each
     *     mesh has {@code commandCount} commands, one mesh after another.
     * @param commandCount How many draw commands each mesh has.
     * @param firstPose For animated models, where the model's poses start in {@link
     *     #animationOffsets}. Each pose gets its own copy of the mesh vertices in the animation
     *     target buffers.
     * @param poseCount For animated models, the number of distinct poses the entities are in.
     */
    public record ModelDrawInfo(
            int firstVisible, int firstCommand, int commandCount, int firstPose, int poseCount) {}

    public SharedBuffer skyboxUniforms;

    /** Line vertices for debug shapes, see {@link DebugGeometry}. */
    public SharedBuffer debugVertices;

    /** Uniforms for the filter stage, which give filters access to the g-buffer. */
    public SharedBuffer filterUniforms;

    /** Materials used by the light and scene render phases. */
    public SharedBuffer materials;

    public CascadeShadowSplit[] cascadeShadowSplits;
    public TextureInfoVulkan[] cascadeShadows;

    /**
     * The cascades' maps of what moves, drawn every frame, for the cached cascades; null for one
     * that isn't cached. Shared between frames like the cascade maps.
     */
    public TextureInfoVulkan[] cascadeDynamicShadows;

    /**
     * The cascades' translucent maps, for shadows through glass, see {@code
     * translucent_shadow.glsl}: the moments of see-through surfaces' depths, and their absorbance.
     * Drawn every frame, and shared between frames like the cascade maps.
     */
    public TextureInfoVulkan[] cascadeTranslucentMoments;

    public TextureInfoVulkan[] cascadeTranslucentAbsorbance;

    /**
     * A copy of a cached cascade's map, which the map is drawn back from shifted along when the
     * cascade moves across the light. Shared between frames and cascades, used one at a time.
     */
    public TextureInfoVulkan cascadeScrollCopy;

    /** This frame's sky occlusion view: its matrix and what of its map is drawn. */
    public CascadeShadowSplit skyView;

    /** The sky occlusion map, shared between frames like the shadow maps. */
    public TextureInfoVulkan skyMap;

    /** The point light shadow atlas of what doesn't move, shared between frames. */
    public TextureInfoVulkan pointAtlas;

    /** The point light shadow atlas of what moves, shared between frames. */
    public TextureInfoVulkan pointDynamicAtlas;

    /** This frame's point shadow map entries for the light stage, see {@link PointShadows}. */
    public SharedBuffer pointShadowMaps;

    /** Whether anything that moves casts shadows this frame: standard meshes or listed models. */
    public boolean dynamicShadowCasters;

    /**
     * Whether the scene has any see-through material, so the cascades' translucent maps are drawn
     * and read, for shadows through glass.
     */
    public boolean translucentShadowCasters;

    /**
     * Whether the scene has any translucent material, so Ultra quality looks for panes to see
     * through, see {@link com.ikalagaming.graphics.vulkan.stages.TranslucentRender}.
     */
    public boolean translucentMaterials;

    /**
     * Whether volumetric particles were alive, so their smoke is drawn into the cascades'
     * translucent maps, every frame as it moves; part of {@link #translucentShadowCasters}.
     */
    public boolean smokeShadowCasters;

    /** Base color, normal, tangent, material, and depth. */
    public GBuffer gBuffer;

    /**
     * A texture that is rendered to before the filter stage, if there is a filter stage. Unused if
     * there's no filter, as we can just bind the final texture directly.
     */
    public TextureInfoVulkan preFilterTexture;

    /**
     * The lit scene in linear light, before tone mapping, drawn by the light, skybox and
     * transparency stages and read by the tone map stage. Registered in the bindless array.
     */
    public TextureInfoVulkan sceneColor;

    /**
     * The scene's color behind the water, copied from {@link #sceneColor} before the water stage
     * draws over it, which the water shows through its surface. Registered in the bindless array.
     */
    public TextureInfoVulkan waterBehindColor;

    /**
     * The scene's depth behind the water, copied from the G-buffer's before the water stage writes
     * its own. Registered in the bindless array.
     */
    public TextureInfoVulkan waterBehindDepth;

    /**
     * The water's depth, before the transparent stages draw what lies behind the water, which they
     * leave out what is in front of; then 0, so the second time they draw what is in front. See
     * {@code waterGate} in {@code light_inputs.glsl}. Registered in the bindless array.
     */
    public TextureInfoVulkan waterGate;

    /** Whether the gate holds the water's depth this frame, so what lies behind it is drawn. */
    public boolean waterGated;

    /**
     * Whether the transparent stages are drawing what lies behind the water now, see {@link
     * com.ikalagaming.graphics.vulkan.stages.TransparencyChain}: there the water's copy of the
     * scene is still in use, so glass isn't seen through by ray.
     */
    public boolean transparencyBehindWater;

    /**
     * The scene color after temporal anti-aliasing, in linear light: what the tone map stage reads
     * while it runs, and the history the next frame blends into. Registered in the bindless array.
     */
    public TextureInfoVulkan taaColor;

    /** Whether the temporal anti-aliasing stage wrote {@link #taaColor} this frame. */
    public boolean taaApplied;

    /**
     * How much of the hemisphere over each surface the depth buffer leaves open nearby, at half
     * resolution, see {@code contact_ao.frag}: written by the contact occlusion stage and read by
     * the light stage. Registered in the bindless array.
     */
    public TextureInfoVulkan contactAo;

    /** Whether the contact occlusion stage wrote {@link #contactAo} this frame. */
    public boolean contactAoWritten;

    /**
     * The clouds over the sky at half resolution, see {@code clouds.frag}: their light in rgb,
     * pre-exposed, and how much of the sky gets through in a. Written by the cloud stage and read
     * by the skybox. Registered in the bindless array.
     */
    public TextureInfoVulkan clouds;

    /**
     * The clouds' shadow map, see {@code cloud_shadow.frag}: the optical depth of the clouds along
     * the sun ray through each texel at the layer's middle height. Written by the cloud stage and
     * read by everything the sun lights. Registered in the bindless array.
     */
    public TextureInfoVulkan cloudShadow;

    /** Whether the cloud stage wrote {@link #clouds} and {@link #cloudShadow} this frame. */
    public boolean cloudsWritten;

    /**
     * Where the clouds' shadow map lies this frame: its least corner's x and z in render space, and
     * its size in meters.
     */
    public final org.joml.Vector4f cloudShadowPlace = new org.joml.Vector4f();

    /**
     * The light the light stage left out for the visibility filter: the sampled lights' unshadowed
     * light, seen through the fog (rgb), and the noisy share of it that gets through (a), see
     * {@code visibility_temporal.frag}. Registered in the bindless array.
     */
    public TextureInfoVulkan visibilityInput;

    /**
     * The visibility filter's history, written this frame and read by the next: the share's mean
     * and mean square, how many frames it holds, and the sampled light's luminance. Registered in
     * the bindless array.
     */
    public TextureInfoVulkan visibilityHistory;

    /**
     * The visibility filter's spatial passes' targets, in turn. Registered in the bindless array.
     */
    public TextureInfoVulkan visibilityPing;

    /** The other of the visibility filter's spatial passes' targets. */
    public TextureInfoVulkan visibilityPong;

    /**
     * Why the visibility filter's history started over at each pixel this frame, written only for
     * its history view. Registered in the bindless array.
     */
    public TextureInfoVulkan visibilityReason;

    /** Whether the light stage left sampled light out for the visibility filter this frame. */
    public boolean visibilitySplit;

    /**
     * The translucent layers' lit color times opacity times weight, and opacity times weight, added
     * up by the transparent stage and read by the resolve. Registered in the bindless array.
     */
    public TextureInfoVulkan oitAccum;

    /**
     * The translucent layers' summed extinction, -log(1 - opacity), added up by the transparent
     * stage and read by the resolve. Registered in the bindless array.
     */
    public TextureInfoVulkan oitExtinction;

    /**
     * What the transparent stage depth tests against when weighting by the voxel-based volume: the
     * opaque scene's depth, or nearer where no light gets back from, see {@code
     * oit_cull_depth.frag}. Written each time the transparent stages run.
     */
    public TextureInfoVulkan oitCullDepth;

    /**
     * Whether this frame's translucent surfaces are weighted by the voxel-based transparency
     * volume, read once at the start of the transparency stages so they all agree.
     */
    public boolean voxelTransparency;

    /**
     * Whether the light stage filled the fog volume this frame, for the global fog or medium
     * volumes, so the sky and the transparent stages see through it too.
     */
    public boolean fogFilled;

    /**
     * The texture we render to just before moving over to the swapchain. The filter stage renders
     * here if present, otherwise the scene can be rendered here directly. The GUI is rendered on
     * top of here as well at the end.
     */
    public TextureInfoVulkan finalTexture;
}
