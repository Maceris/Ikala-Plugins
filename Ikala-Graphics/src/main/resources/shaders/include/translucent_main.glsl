#ifndef TRANSLUCENT_MAIN_GLSL
#define TRANSLUCENT_MAIN_GLSL

// Lights a translucent surface the same way the light stage lights the g-buffer, and adds it to the
// order independent transparency targets, in any order. OitMath and VoxelOitMath have the same
// math in Java.
//
// accum: the lit color times its opacity times its weight, and the opacity times its weight, so
// the resolve can take the weighted average of every layer. The weight is how much light gets
// through to just in front of the surface, read from the voxel-based transparency volume, or
// McGuire and Bavoil's depth weight to compare against.
// extinction: -log(1 - opacity), whose sum gives exactly how much of the background shows through,
// whatever the order; in red and green both, since green leaves out volume bricks, for TAA

// The occupancy volume is set 4 and the sky's environment set 5, see TranslucentRender
#define OCCUPANCY_SET 4
#define ENVIRONMENT_SET 5
#include "lighting.glsl"
#define OIT_VOLUME_SET 3
#include "oit_volume.glsl"
// The fog volume, set 6, see FogRender
#define FOG_SET 6
#include "fog.glsl"
#include "volume_fade.glsl"
#ifdef TRANSLUCENT_TRACED
#include "ultra/rt_scene.glsl"
#include "ultra/ultra_gbuffer.glsl"
#include "ultra/rt_shade.glsl"
#include "ultra/rt_media.glsl"
#endif

// Whether these are sections' baked blocks, which hand over to their volume bricks with distance,
// see volume_fade.glsl
layout(constant_id = 0) const bool VOLUME_FADE = false;

layout(location = 0) in vec3 outNormal;
layout(location = 1) in vec3 outTangent;
layout(location = 2) in vec3 outBitangent;
layout(location = 3) in vec2 outTextCoord;
layout(location = 4) in vec4 outViewPosition;
// Relative to the camera, which is render space
layout(location = 5) in vec4 outWorldPosition;
layout(location = 6) flat in uint outMaterialIdx;

layout(push_constant) uniform Constants {
    // The size of the area drawn, in pixels, to find each pixel's light cluster
    vec2 screenSize;
    // SLICES / ln(viewDistance / FIRST_DEPTH)
    float logScale;
    // Nonzero to weight by the transparency volume, zero for the depth weights
    int voxelWeights;
    // How many tiles across and down this frame's volume holds
    vec2 tiles;
    // Where the hand over to volume bricks starts, and how long it is, in meters
    float volumeFadeStart;
    float volumeFadeLength;
    // The frame number, for the hand over's dither
    uint frame;
#ifdef TRANSLUCENT_TRACED
    // The scene, for Ultra quality's reflections, see rt_scene.glsl, and the light tree's top
    // for lights at their hits, TRACED_NO_TREE for none
    RtGeometry geometry;
    uint tracedLightRoot;
#endif
};

layout(location = 0) out vec4 accum;
layout(location = 1) out vec2 extinction;

#ifdef TRANSLUCENT_TRACED
// How far a reflection ray reaches, in meters
const float TRACED_REACH = 512.0;
// About how wide a pixel is seen from the camera, in radians, at 1080 lines and a 70 degree view,
// and texels a meter, for the level of detail of textures seen in reflections
const float TRACED_PIXEL_ANGLE = 1.1e-3;
const float TRACED_TEXELS_PER_METER = 16.0;
#endif

// Opacity is kept below 1, so the extinction stays finite
const float MAX_OPACITY = 0.999;
// Lighting detail falls off with how much light gets through to just in front of a surface, as
// Smolder lowers its lighting rate (SIGGRAPH 2026): only this share of the surface's light shows,
// so what is dropped can't change the pixel visibly. On the GLASS gate, clear panes are 0.3
// opaque: the first wall looks around in full, the second only along the normal, and the rest not
// at all, which measured within 7/255 of full detail everywhere, blurred.
// Below this, a surface is lit without looking around in the occupancy volume for occlusion, the
// reflection or light rays
const float DETAIL_TRANSMITTANCE = 0.3;
// Below this, ambient occlusion only looks out along the normal
const float AO_FULL_TRANSMITTANCE = 0.5;

// Weighted blended OIT's depth weight, McGuire and Bavoil 2013, equation 10: nearer layers count
// for more in the average. Matches OitMath.weight.
float depthWeight(float alpha, float depth) {
    return alpha * clamp(10.0 / (1e-5 + pow(depth / 5.0, 2.0) + pow(depth / 200.0, 6.0)), 1e-2, 3e3);
}

void main() {
    if (inFrontOfWaterGate(gl_FragCoord)) {
        discard;
    }
    float depth = -outViewPosition.z;
    float inFront = voxelWeights != 0
        ? transmittanceInFront(gl_FragCoord.xy, depth, logScale, tiles)
        : 1.0;
    if (inFront < MIN_VISIBLE) {
        discard;
    }
    Material material = materials[outMaterialIdx];
    vec4 baseColor = material.baseColor;
    if (material.textureIndex > 0) {
        baseColor = texture(bindlessTextures[nonuniformEXT(material.textureIndex)], outTextCoord);
        // Sampled in linear light; lighting takes base colors sRGB encoded, as materials give them
        baseColor.rgb = linearToSRGB(baseColor.rgb);
    }
    float alpha = min(baseColor.a, MAX_OPACITY);
    if (alpha <= 0.0
            || (VOLUME_FADE && volumeTakes(gl_FragCoord.xy, frame, length(outViewPosition.xyz),
                volumeFadeStart, volumeFadeLength))) {
        discard;
    }

    vec3 normal = normalize(outNormal);
    vec3 geometricNormal = gl_FrontFacing ? normal : -normal;
    if (material.normalMapIndex > 0) {
        mat3 TBN = mat3(outTangent, outBitangent, outNormal);
        vec4 texel = texture(bindlessTextures[nonuniformEXT(material.normalMapIndex)], outTextCoord);
        normal = normalize(TBN * normalFromMap(texel, material));
    }
    if (material.emissiveIndex > 0) {
        material.emissive *=
            texture(bindlessTextures[nonuniformEXT(material.emissiveIndex)], outTextCoord).rgb;
    }
    if (material.occlusionRoughnessMetalIndex > 0) {
        vec3 orm = texture(bindlessTextures[nonuniformEXT(material.occlusionRoughnessMetalIndex)],
            outTextCoord).rgb;
        if ((material.flags & MATERIAL_FLAG_PACKED_OCCLUSION) != 0) {
            material.occlusion = orm.r;
        }
        material.roughness = orm.g;
        material.metallic = orm.b;
    }
    // Both sides of a pane are drawn, and the back is lit from behind
    if (!gl_FrontFacing) {
        normal = -normal;
    }
    vec3 tangent = normalize(outTangent);
    vec3 bitangent = cross(normal, tangent);

    float w = voxelWeights != 0 ? inFront : depthWeight(alpha, depth);
    occupancyDetail = inFront >= DETAIL_TRANSMITTANCE;
    occupancyAoNormalOnly = inFront < AO_FULL_TRANSMITTANCE;

#ifdef TRANSLUCENT_TRACED
    // Ultra quality: what a smooth pane mirrors, traced along the mirror direction, for
    // lightSurface to use in place of the sky map's reflection; for the panes in front, which show
    if (occupancyDetail && material.roughness < RT_SPECULAR_ROUGHNESS) {
        vec3 renderPosition = outWorldPosition.xyz;
        vec3 renderNormal = normalize(mat3(invViewMatrix) * geometricNormal);
        vec3 mirrored = normalize(mat3(invViewMatrix)
            * reflect(normalize(outViewPosition.xyz), normal));
        float distance = length(renderPosition);
        vec3 origin = renderPosition + renderNormal * rtOffset(distance);
        RtHit hit = rtClosestHit(geometry, origin, mirrored, TRACED_REACH, RT_MASK_SHADED);
        if (hit.t < 0.0) {
            rtSpecularLight = rtSkyRadiance(mirrored, material.roughness);
        } else {
            float footprint = (distance + hit.t) * TRACED_PIXEL_ANGLE * TRACED_TEXELS_PER_METER;
            // One light picked down the tree a pixel, which the frames average
            rtSpecularLight = rtClampRadiance(rtHitRadiance(geometry, hit, origin, mirrored, 0.0,
                vec2(0.5), tracedLightRoot != TRACED_NO_TREE, tracedLightRoot,
                blueNoise(ivec2(gl_FragCoord.xy)), false, vec2(0.5), max(log2(footprint), 0.0)));
        }
        // Seen through the fog and smoke between the pane and what it mirrors
        rtSpecularLight = rtThroughMedia(geometry, rtSpecularLight, origin, mirrored, hit.t);
    }
#endif
    uint clusterLights;
    vec3 color = lightSurface(baseColor, material, outViewPosition.xyz, outWorldPosition.xyz, normal,
        geometricNormal, tangent, bitangent, vec3(1.0), gl_FragCoord.xy / screenSize, clusterLights);

    // Seen through the fog in front of it: blended over the fogged scene behind, which is right for
    // one layer and near enough for more
    if ((fog.enabled & FOG_ENABLED) != 0) {
        color = fogApply(color, gl_FragCoord.xy, depth, fog.logScale);
    }
    accum = vec4(color * alpha * w, alpha * w);
    extinction = vec2(-log(1.0 - alpha));
}

#endif
