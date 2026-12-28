#ifndef LIGHT_INPUTS_GLSL
#define LIGHT_INPUTS_GLSL

// Everything the lighting reads: the light stage's descriptor set (set 0, see LightRender and
// ShaderBindings.Light) and the bindless textures (set 1). The light stage and the transparent
// stage share both.

#include "cloud_layer.glsl"
#include "clusters.glsl"
#include "light_struct.glsl"
#include "light_tree.glsl"
#include "material.glsl"

const int NUM_CASCADES = 3;
// Match OccupancyVolume.MAX_CHANGED_BOXES
const int MAX_CHANGED_BOXES = 16;

struct AmbientLight
{
    vec3 color;
    float intensity;
};

struct DirectionalLight
{
    vec3 color;
	float _padding;
    vec3 direction;
    float intensity;
};

// The fog, see Fog and fog.glsl: its scattering albedo, its extinction per meter at its base height,
// FOG_ENABLED and FOG_HAZE bits, the fog volume's slices' log scale, and its height falloff per
// meter, base height relative to the camera and phase anisotropy
struct Fog
{
    vec3 color;
    float density;
    int enabled;
    float logScale;
    vec3 shape;
};

// The bits of Fog's enabled: the fog volume is filled and drawn through; the physical sky's air and
// haze are in it; the scene's own height fog is in it
const int FOG_ENABLED = 1;
const int FOG_HAZE = 2;
const int FOG_GLOBAL = 4;

struct CascadeShadow {
    mat4 projViewMatrix;
    // The view space z of the far end of the cascade's slice, so negative
    float splitDistance;
    // How wide one texel of the cascade's shadow map is, in meters
    float texelSize;
    // The bindless index of the cascade's map of what moves, at the same place as its shadow map,
    // or -1 for none, see SunShadowCache
    int dynamicMapIndex;
    // The bindless indices of the cascade's translucent maps, see translucent_shadow.glsl: its
    // moments in the low 16 bits and its absorbance in the high, or -1 for none
    int translucentMaps;
};

layout(set = 0, binding = 0) uniform Uniforms {
    mat4 invProjectionMatrix;
    mat4 invViewMatrix;

    AmbientLight ambientLight;
    DirectionalLight directionalLight;
    int lightCount;
    // Nonzero to tint each pixel by how many lights its cluster lists
    int clusterHeatMap;
    Fog fog;
    CascadeShadow cascadeShadowSplits[NUM_CASCADES];

    int baseColorSamplerIndex;
    int normalSamplerIndex;
    int tangentSamplerIndex;
    int materialSamplerIndex;
    int depthSamplerIndex;
    int shadowMap0Index;
    int shadowMap1Index;
    int shadowMap2Index;
    // (CLUSTERS_Z - 1) / ln(viewDistance / FIRST_SLICE_DEPTH)
    float clusterLogScale;

    // The sky occlusion map, see SkyOcclusion: from render space to the map, which looks straight
    // down, its bindless index or -1 for none, how far down it reaches in meters, the least sky
    // light a covered point gets, and nonzero to show sky light in gray
    mat4 skyProjViewMatrix;
    int skyMapIndex;
    float skyDepthRange;
    float skyLightFloor;
    int skyOcclusionView;

    // The point shadow atlases, of what doesn't move and of what moves, see PointShadows
    int pointAtlasIndex;
    int pointDynamicAtlasIndex;

    // The occupancy volume's levels, see OccupancyVolume: each origin in render space with its
    // voxel size, each origin's texel, whether it can be read, and nonzero to show it; how far its
    // ambient occlusion reaches in meters, 0 for none, and nonzero to show that in gray
    vec4 occupancyOrigins[3];
    ivec4 occupancyTexels[3];
    int occupancyEnabled;
    int occupancyView;
    float occupancyAoReach;
    int occupancyAoView;
    // How many lights without a shadow map march a ray through the occupancy volume a pixel, the
    // strongest first, 0 for none
    int occupancyRays;
    // Nonzero to show how much of the light from lights that march rays gets through, in gray
    int occupancyRayView;
    // The g-buffer's emission (rgb) and occlusion (a), see scene.frag
    int emissionSamplerIndex;
    // Nonzero for ambient light from the sky's environment, see environment.glsl, rather than the
    // same from every direction
    int environmentEnabled;
    // What the environment is scaled by: xyz when w is 1, as for the physical sky, per unit of the
    // sun's light; with w 0, so its average is the ambient light
    vec4 environmentScale;
    // Nonzero for the occupancy volume to bend the sky's diffuse light and hide its reflections
    int environmentOcclusion;
    // The water gate's bindless index, see waterGate
    int waterGateIndex;
    // The water around the camera, see WaterVolume and water_map.glsl, or 0 for none
    uvec2 waterMapAddress;
    // The physical sky's own glow, see PhysicalSky.getGlow: in rgb its radiance, the same from
    // every direction above the horizon and not scaled by the sun; in w the albedo of the ground
    // below the horizon, which sends some of it back up
    vec4 environmentGlow;
    // Where render space is in the world: the camera's whole meters (xyz) and where in them it is
    // (xyz), for patterns fixed to the world like glints
    ivec4 cameraCell;
    vec4 cameraFraction;
    // The contact ambient occlusion at half resolution, see contact_ao.frag, its bindless index or
    // -1 for none, and nonzero to show it in gray
    int contactAoIndex;
    int contactAoView;
    // A wrapping tile of blue noise thresholds, its bindless index, and the frame number that
    // shifts them, see blueNoise in lighting.glsl
    int blueNoiseIndex;
    uint frameNumber;
    // Nonzero for the lights without a shadow map to be sampled in proportion to their light for
    // occupancy rays, rather than the strongest few traced and the rest shining through: 1 to take
    // what is hidden away at once, VISIBILITY_SPLIT to leave the sampled light out for the
    // visibility filter, see lights.frag
    int visibilitySampling;
    // How many boxes of surfaces changed in the last few frames there are, and nonzero to show the
    // visibility filter's history, see VisibilityFilter
    int changedBoxCount;
    int visibilityHistoryView;
    // The boxes, in render space: each a minimum then a maximum corner, see
    // OccupancyVolume.getChanges
    vec4 changedBoxes[2 * MAX_CHANGED_BOXES];
    // The clouds, see cloud_layer.glsl, all zero for none
    CloudLayer clouds;
    // The clouds' shadow map, see cloud_shadow.frag: its least corner's x and z in render space
    // and its size in meters, and its bindless index, or -1 for none
    vec4 cloudShadow;
    int cloudShadowIndex;
    // What invProjectionMatrix is the inverse of, to find where on the screen a point lands
    mat4 projectionMatrix;
};

// The irradiance over pi that the sky's glow gives a surface facing a world direction: all of it
// facing up, what the ground sends back facing down
vec3 glowDiffuse(vec3 n) {
    return environmentGlow.rgb * mix(environmentGlow.w, 1.0, 0.5 + 0.5 * n.y);
}

// The sky's glow seen along a world direction: the sky above the horizon, the ground below
vec3 glowSpecular(vec3 r) {
    return environmentGlow.rgb * mix(environmentGlow.w, 1.0, smoothstep(-0.05, 0.05, r.y));
}

// The sky's glow averaged over every direction
vec3 glowAverage() {
    return environmentGlow.rgb * (0.5 + 0.5 * environmentGlow.w);
}

// One point light shadow cube map: each face's matrix from render space, where it is drawn from in
// render space with its range, and its first tile and whether it has a layer of what moves
struct PointShadowMap {
    mat4 faces[6];
    vec4 center;
    ivec4 info;
};

layout(std430, set = 0, binding = 4) readonly buffer PointShadowMaps {
    PointShadowMap pointShadowMaps[];
};

layout(std430, set = 0, binding = 1) readonly buffer Lights {
    Light lights[];
};

// The groups of lights behind the merged lights, which come after the lightCount real ones
layout(std430, set = 0, binding = 5) readonly buffer LightTreeNodes {
    LightTreeNode lightTree[];
};

layout(std430, set = 0, binding = 2) readonly buffer Materials {
    Material materials[];
};

// How many lights each cluster lists, CLUSTER_COUNT of them, then MAX_LIGHTS_PER_CLUSTER light
// indices for each cluster
layout(std430, set = 0, binding = 3) readonly buffer Clusters {
    uint clusterData[];
};

layout(set = 1, binding = 0) uniform sampler2D bindlessTextures[];
// The same array, for reading integer textures like the material indices
layout(set = 1, binding = 0) uniform usampler2D bindlessUintTextures[];

// Whether a transparent fragment is in front of the water gate, which it is left out for: the
// transparent stages draw twice where there is water, first what lies behind it, the gate holding
// the water's depth, before the water copies the scene to see through; then, the gate 0, what is
// in front of it, which the water's own depth leaves to them. See WaterRender. The gate is as large
// as the scene, so shaders drawing at another size pass the full resolution pixel they stand for.
bool inFrontOfWaterGate(vec4 fragCoord) {
    return fragCoord.z < texelFetch(bindlessTextures[waterGateIndex], ivec2(fragCoord.xy), 0).x;
}

#endif
