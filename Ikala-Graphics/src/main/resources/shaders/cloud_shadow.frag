#version 460
#extension GL_GOOGLE_include_directive : require

// The clouds' shadow map, see CloudRender: looking down on the clouds around the camera, each texel
// the optical depth of the clouds along the sun ray that crosses the layer's middle height there.
// A point at any height finds its ray by sliding along the sun's slope to that height, see
// cloudSunDepth in lighting.glsl, and takes the part of the depth above it. Without the detail
// noise: shadows on the ground are soft anyway.

#define ENVIRONMENT_SET 1
#include "atmosphere.glsl"
#include "clouds.glsl"

layout(location = 0) in vec2 outTextCoord;
layout(location = 0) out float opticalDepth;

layout(push_constant) uniform Constants {
    CloudLayer layer;
    // Toward the sun, y up
    vec4 toSun;
    // The map's least corner's x and z in render space and its size in meters
    vec4 place;
};

// Steps through the layer along the sun ray
const int STEPS = 32;
// The map's texels along each side. Match CloudMath.SHADOW_SIZE.
const int SIZE = 512;

void main()
{
    // Each texel's middle, its row along z
    vec2 across = place.xy + gl_FragCoord.xy / float(SIZE) * place.z;
    opticalDepth = 0.0;
    if (!cloudsOn(layer)) {
        return;
    }
    float bottom = layer.shape.x;
    float top = layer.shape.y;
    float middle = 0.5 * (bottom + top);
    vec2 slope = cloudShadowSlope(toSun.xyz);
    // Meters along the ray per meter it climbs
    float stretch = length(vec3(slope, 1.0));
    float dh = (top - bottom) / float(STEPS);
    float depth = 0.0;
    for (int i = 0; i < STEPS; ++i) {
        float height = bottom + (float(i) + 0.5) * dh;
        vec2 at = across + slope * (height - middle);
        // Render space, flat: the map is near enough the camera for the planet's curve not to show
        vec3 p = vec3(at.x, height - layer.noiseOffset.w, at.y);
        depth += cloudDensity(layer, p, height, false) * dh * stretch;
    }
    opticalDepth = depth;
}
