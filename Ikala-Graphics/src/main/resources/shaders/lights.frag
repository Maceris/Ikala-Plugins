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
#include "gbuffer.glsl"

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

void main()
{
    // The g-buffer can be larger than the screen, but we draw 1:1 with it, so read by pixel
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 baseColor = texelFetch(bindlessTextures[nonuniformEXT(baseColorSamplerIndex)], pixel, 0);
    vec4 normalTexel = texelFetch(bindlessTextures[nonuniformEXT(normalSamplerIndex)], pixel, 0);
    vec3 normal = normalTexel.rgb;
    vec4 tangentTexel = texelFetch(bindlessTextures[nonuniformEXT(tangentSamplerIndex)], pixel, 0);
    vec3 tangent = tangentTexel.rgb;
    vec3 bitangent = cross(normal, tangent);// Hopefully close enough, normal isn't the "real" normal
    bool ownShape;
    Material material =
        gbufferMaterial(pixel, normalTexel.w, tangentTexel.w, baseColor, ownShape);

    // How far the texture coordinates move a pixel, before any pixel of the quad is discarded
    vec2 pixelStep = vec2(dFdx(outTextCoord.x), dFdy(outTextCoord.y));
    float depth = texelFetch(bindlessTextures[nonuniformEXT(depthSamplerIndex)], pixel, 0).x;
    if (depth == 1) {
        discard;
    }
    vec3 viewPosition = viewPositionAt(pixel, outTextCoord);
    // What is close around the surface hides some of the light from all around, never direct light
    float contact = contactVisibility(pixel, depth);
    vec3 occlusionTint = occludeByContact(material, baseColor.rgb, contact);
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
        geometricNormal, tangent, bitangent, occlusionTint, outTextCoord, clusterLights);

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
