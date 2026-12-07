#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require

// Lights the g-buffer, one full screen quad. The lighting itself is in lighting.glsl, shared with
// the transparent stage.

// The occupancy volume is the light stage's set 2 and the sky's environment set 3, see
// LightRender
#define OCCUPANCY_SET 2
#define ENVIRONMENT_SET 3
#include "lighting.glsl"
// The fog volume, set 4, filled just before, see FogRender
#define FOG_SET 4
#include "fog.glsl"

layout(location = 0) in vec2 outTextCoord;
layout(location = 0) out vec4 fragColor;
// With visibilitySampling VISIBILITY_SPLIT, the sampled lights' light, seen through the fog (rgb),
// and the noisy share of it that gets through (a), for the visibility filter to smooth and add back,
// see visibility_temporal.frag; black where nothing was sampled. Where a sampled ray crossed
// surfaces changed lately, a holds -1 less the share, so the filter starts over. Where lights that
// moved give some of the sampled light, a holds MOVING_BASE, plus how much in MOVING_LEVELS steps,
// plus half the share, so the filter keeps a shorter history the more moves. Not written
// otherwise.
layout(location = 1) out vec4 visibilityOut;

// visibilitySampling's value for the sampled light to be left out for the visibility filter
const int VISIBILITY_SPLIT = 2;
// How the moving lights' share of the sampled light is packed with the share that gets through;
// match visibility_temporal.frag
const float MOVING_BASE = 2.0;
const float MOVING_LEVELS = 8.0;

// The least cosine between the normal rebuilt from depth and the g-buffer's for the first to be
// trusted
const float GEOMETRIC_NORMAL_AGREEMENT = 0.5;
// What the g-buffer tangent's w holds, where the material's own look stands, when the g-buffer
// normal is the surface's own shape, finer than its triangles: displaced surface patches, see
// surface_patch.frag. Their triangles' facets would show in the normal rebuilt from depth.
const float OWN_SHAPE = 1.5;
// Where the material's look is overridden too, the tangent's w holds the metalness past this for a
// surface's own shape
const float OWN_SHAPE_BASE = 2.0;

// The view space position of the surface at a pixel, from depth, which is already [0, 1] like
// Vulkan clip space. The scene is drawn with OpenGL style y up, but this quad isn't flipped, so y
// is flipped back.
vec3 viewPositionAt(ivec2 pixel, vec2 textCoord)
{
    float depth = texelFetch(bindlessTextures[nonuniformEXT(depthSamplerIndex)], pixel, 0).x;
    vec4 clip = vec4(textCoord.x * 2.0 - 1.0, 1.0 - textCoord.y * 2.0, depth, 1.0);
    vec4 viewW = invProjectionMatrix * clip;
    return viewW.xyz / viewW.w;
}

// Of the steps to the surface at the pixels on either side, the one that changes depth least, so a
// step across an edge onto another surface is passed over
vec3 smootherStep(vec3 center, vec3 before, vec3 after)
{
    vec3 forward = after - center;
    vec3 backward = center - before;
    return abs(forward.z) < abs(backward.z) ? forward : backward;
}

// The relative difference in depth over which a half resolution contact occlusion texel stops
// counting for a pixel, so occlusion doesn't bleed across edges
const float CONTACT_DEPTH_SHARPNESS = 0.05;

// How far a depth buffer value is in front of the camera, in meters
float viewDistance(float depth)
{
    vec4 viewW = invProjectionMatrix * vec4(0.0, 0.0, depth, 1.0);
    return -viewW.z / viewW.w;
}

// The contact ambient occlusion at a pixel, from the half resolution texels around it, each standing
// for the pixel at twice its coordinates, weighted by how near their depth is to this pixel's
float contactVisibility(ivec2 pixel, float depth)
{
    if (contactAoIndex < 0) {
        return 1.0;
    }
    ivec2 halfSize = textureSize(bindlessTextures[nonuniformEXT(contactAoIndex)], 0);
    vec2 at = (vec2(pixel) + 0.5) * 0.5 - 0.5;
    ivec2 base = ivec2(floor(at));
    vec2 t = at - vec2(base);
    float distance = viewDistance(depth);
    float sum = 0.0;
    float weights = 0.0;
    for (int j = 0; j < 2; ++j) {
        for (int i = 0; i < 2; ++i) {
            ivec2 texel = clamp(base + ivec2(i, j), ivec2(0), halfSize - 1);
            float texelDepth = texelFetch(
                bindlessTextures[nonuniformEXT(depthSamplerIndex)], texel * 2, 0).x;
            float near = abs(viewDistance(texelDepth) - distance)
                / (CONTACT_DEPTH_SHARPNESS * distance);
            float weight = (i == 0 ? 1.0 - t.x : t.x) * (j == 0 ? 1.0 - t.y : t.y)
                * exp(-near * near) + 1e-5;
            sum += weight
                * texelFetch(bindlessTextures[nonuniformEXT(contactAoIndex)], texel, 0).r;
            weights += weight;
        }
    }
    return sum / weights;
}

// Occlusion as light that bounces between nearby surfaces leaves it, so bright surfaces darken less:
// Jimenez et al.'s 2016 fit, for the surface's albedo
float multiBounce(float visible, vec3 albedo)
{
    vec3 a = 2.0404 * albedo - 0.3324;
    vec3 b = -4.7951 * albedo + 0.6417;
    vec3 c = 2.7552 * albedo + 0.6903;
    vec3 bounced = max(vec3(visible), ((visible * a + b) * visible + c) * visible);
    return dot(bounced, vec3(1.0 / 3.0));
}

void main()
{
    // The g-buffer can be larger than the screen, but we draw 1:1 with it, so read by pixel
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 baseColor = texelFetch(bindlessTextures[nonuniformEXT(baseColorSamplerIndex)], pixel, 0);
    vec3 normal = texelFetch(bindlessTextures[nonuniformEXT(normalSamplerIndex)], pixel, 0).rgb;
    vec4 tangentTexel = texelFetch(bindlessTextures[nonuniformEXT(tangentSamplerIndex)], pixel, 0);
    vec3 tangent = tangentTexel.rgb;
    vec3 bitangent = cross(normal, tangent);// Hopefully close enough, normal isn't the "real" normal
    uint materialIndex = texelFetch(bindlessUintTextures[nonuniformEXT(materialSamplerIndex)], pixel, 0).r;

    Material material = materials[materialIndex];
    // An averaged level of detail surface's own look, in place of its material's, see scene.frag
    float override = texelFetch(bindlessTextures[nonuniformEXT(normalSamplerIndex)], pixel, 0).w;
    bool ownShape = false;
    if (override >= 0.0) {
        material.roughness = override;
        ownShape = tangentTexel.w > OWN_SHAPE;
        material.metallic = ownShape ? tangentTexel.w - OWN_SHAPE_BASE : tangentTexel.w;
        material.specular = baseColor.a;
        baseColor.a = 1.0;
    } else {
        ownShape = tangentTexel.w > OWN_SHAPE;
    }
    // The light the surface gives off and how much ambient light reaches it, from its textures
    vec4 emission = texelFetch(bindlessTextures[nonuniformEXT(emissionSamplerIndex)], pixel, 0);
    material.emissive = emission.rgb;
    material.occlusion = emission.a;

    // How far the texture coordinates move a pixel, before any pixel of the quad is discarded
    vec2 pixelStep = vec2(dFdx(outTextCoord.x), dFdy(outTextCoord.y));
    float depth = texelFetch(bindlessTextures[nonuniformEXT(depthSamplerIndex)], pixel, 0).x;
    if (depth == 1) {
        discard;
    }
    vec3 viewPosition = viewPositionAt(pixel, outTextCoord);
    // What is close around the surface hides some of the light from all around, never direct light
    float contact = contactVisibility(pixel, depth);
    material.occlusion *= multiBounce(contact, sRGBToLinear(baseColor.rgb));
    // The surface's own normal, from the positions at the pixels around it, taking the side of
    // each axis that stays on this surface. Where it still disagrees with the g-buffer's normal,
    // which normal maps tilt, the g-buffer's is used instead.
    ivec2 last = textureSize(bindlessTextures[nonuniformEXT(depthSamplerIndex)], 0) - 1;
    ivec2 left = ivec2(max(pixel.x - 1, 0), pixel.y);
    ivec2 right = ivec2(min(pixel.x + 1, last.x), pixel.y);
    ivec2 up = ivec2(pixel.x, max(pixel.y - 1, 0));
    ivec2 down = ivec2(pixel.x, min(pixel.y + 1, last.y));
    vec3 stepX = smootherStep(viewPosition,
        viewPositionAt(left, outTextCoord + vec2(float(left.x - pixel.x) * pixelStep.x, 0)),
        viewPositionAt(right, outTextCoord + vec2(float(right.x - pixel.x) * pixelStep.x, 0)));
    vec3 stepY = smootherStep(viewPosition,
        viewPositionAt(up, outTextCoord + vec2(0, float(up.y - pixel.y) * pixelStep.y)),
        viewPositionAt(down, outTextCoord + vec2(0, float(down.y - pixel.y) * pixelStep.y)));
    vec3 geometricNormal = normalize(cross(stepX, stepY));
    if (dot(geometricNormal, viewPosition) > 0) {
        geometricNormal = -geometricNormal;
    }
    if (ownShape || !(dot(geometricNormal, normal) >= GEOMETRIC_NORMAL_AGREEMENT)) {
        geometricNormal = normal;
    }
    // Render space is world space moved so the camera is at the origin
    vec4 renderPosition = invViewMatrix * vec4(viewPosition, 1);

    // A whole screen of pixels to spread blue noise over, so lights past the ray budget can be
    // sampled
    stochasticRays = visibilitySampling != 0;
    splitVisibility = visibilitySampling == VISIBILITY_SPLIT;
    noisePixel = ivec2(gl_FragCoord.xy);
    uint clusterLights;
    vec3 finalColor = lightSurface(baseColor, material, viewPosition, renderPosition.xyz, normal,
        geometricNormal, tangent, bitangent, outTextCoord, clusterLights);

    // Seen through the fog in front of it, the sampled light as well: the fog is linear in the light
    // behind it, so the filter can add it back after
    if ((fog.enabled & FOG_ENABLED) != 0) {
        FogSeen seen = fogInFront(gl_FragCoord.xy, -viewPosition.z, fog.logScale);
        finalColor = finalColor * seen.through + seen.light;
        sampledLight *= seen.through;
    }

    if (clusterHeatMap != 0 && clusterLights > 0) {
        finalColor = mix(finalColor, heatColor(clusterLights), HEAT_MAP_OPACITY);
        sampledLight *= 1.0 - HEAT_MAP_OPACITY;
    }
    // The debug views below replace the color; only the rays view keeps the sampled light, for the
    // filter to show its share in gray
    bool debugView = occupancyView != 0 || occupancyAoView != 0 || contactAoView != 0
        || skyOcclusionView != 0;
    if (occupancyView != 0) {
        vec3 renderNormal = normalize((invViewMatrix * vec4(normal, 0)).xyz);
        finalColor = occupancyViewColor(renderPosition.xyz, renderNormal);
    }
    if (occupancyAoView != 0) {
        vec3 renderGeometric = normalize((invViewMatrix * vec4(geometricNormal, 0)).xyz);
        finalColor = vec3(occupancyAmbient(renderPosition.xyz, renderGeometric));
    }
    if (occupancyRayView != 0) {
        // Gray for how much of the marched lights' light gets through, blue where none reaches
        finalColor = lastRayVisibility < 0.0 ? vec3(0.0, 0.0, 0.25) : vec3(lastRayVisibility);
    }
    if (visibilityHistoryView != 0) {
        // The filter shows its history where it smooths; dark blue where it doesn't
        finalColor = vec3(0.0, 0.0, 0.25);
    }
    if ((occupancyRayView != 0 || visibilityHistoryView != 0)
        && dot(sampledLight, RAY_LUMINANCE) > 0.0) {
        // The filter draws these
        finalColor = vec3(0.0);
    }
    if (contactAoView != 0) {
        finalColor = vec3(contact);
    }
    if (skyOcclusionView != 0) {
        vec3 renderNormal = normalize((invViewMatrix * vec4(normal, 0)).xyz);
        float sky = mix(skyLightFloor, 1.0, skyVisibility(renderPosition.xyz, renderNormal));
        finalColor = vec3(sky);
    }

    // Linear light into the HDR scene color, tone mapped later
    fragColor = vec4(finalColor, 1.0);
    float movingLevel = round(sampledMovingShare * MOVING_LEVELS);
    float share = sampledChanged ? -1.0 - sampledVisibility
        : movingLevel > 0.0 ? MOVING_BASE + movingLevel + 0.5 * sampledVisibility
        : sampledVisibility;
    visibilityOut = debugView ? vec4(0.0, 0.0, 0.0, 1.0) : vec4(sampledLight, share);
}
