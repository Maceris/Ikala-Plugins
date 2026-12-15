#version 460
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require

// The clouds over the sky at half resolution, see CloudRender and clouds.glsl: each texel the
// clouds along the view ray through the full resolution pixel at twice its coordinates, where that
// pixel shows the sky; elsewhere nothing, as the clouds are behind everything drawn. The light they
// send back in rgb, pre-exposed, and how much of the sky behind gets through in a; the skybox puts
// them over the sky before the fog in front, see skybox.frag. Jittered by blue noise each frame,
// which the anti-aliasing averages.
//
// Within the fog volume's reach the froxels hold the clouds as fog (fog_inject_main.glsl), so the
// march starts where the volume ends.

#define ENVIRONMENT_SET 1
#include "atmosphere.glsl"
#include "environment.glsl"
#include "clouds.glsl"

layout(location = 0) in vec2 outTextCoord;
layout(location = 0) out vec4 cloudLight;

layout(set = 0, binding = 0) uniform sampler2D bindlessTextures[];

layout(push_constant) uniform Constants {
    // The view's directions in the world, scaled so the ray through a point x, y in clip space is
    // forward + x right + y up; in w, as int bits, the depth's bindless index, the blue noise's
    // or -1, and a count that goes up every frame
    vec4 right;
    vec4 up;
    vec4 forward;
    CloudLayer layer;
    // Toward the sun, y up, and in w where along each ray the march starts, in meters
    vec4 toSunStart;
    // The sun's light above the atmosphere, pre-exposed, and in w the physical sky's strength,
    // which with it scales the sky's light, see environmentScale in light_inputs.glsl
    vec4 sun;
    // The sky's own glow, pre-exposed, and in w, as uint bits, the full resolution area drawn,
    // its width in the low 16 bits and its height in the high
    vec4 glow;
};

// Steps along each ray, and toward the sun from each step in a cloud
const int STEPS = 64;
const int SUN_STEPS = 6;
// The bottoms of clouds see the ground's light and the cloud above, about half the sky's
const float BOTTOM_AMBIENT = 0.5;

float jitter(ivec2 pixel, int blueNoiseIndex, uint frame)
{
    if (blueNoiseIndex < 0) {
        return 0.5;
    }
    ivec2 tile = textureSize(bindlessTextures[nonuniformEXT(blueNoiseIndex)], 0);
    float threshold = texelFetch(bindlessTextures[nonuniformEXT(blueNoiseIndex)], pixel % tile,
        0).r;
    return fract(threshold + float(frame * 2654435769u) * (1.0 / 4294967296.0));
}

void main()
{
    int depthIndex = floatBitsToInt(right.w);
    int blueNoiseIndex = floatBitsToInt(up.w);
    uint frame = floatBitsToUint(forward.w);
    uint packedSize = floatBitsToUint(glow.w);
    ivec2 size = ivec2(packedSize & 0xFFFFu, packedSize >> 16);
    ivec2 pixel = min(ivec2(gl_FragCoord.xy) * 2, size - 1);
    cloudLight = vec4(0.0, 0.0, 0.0, 1.0);
    if (!cloudsOn(layer)) {
        return;
    }
    // Only where any of the four pixels it stands for shows the sky
    bool sky = false;
    for (int i = 0; i < 4; ++i) {
        ivec2 at = min(pixel + ivec2(i & 1, i >> 1), size - 1);
        sky = sky || texelFetch(bindlessTextures[nonuniformEXT(depthIndex)], at, 0).x >= 1.0;
    }
    if (!sky) {
        return;
    }
    vec2 uv = (vec2(pixel) + 1.0) / vec2(size);
    vec3 direction = normalize(forward.xyz + (uv.x * 2.0 - 1.0) * right.xyz
        + (1.0 - uv.y * 2.0) * up.xyz);
    vec2 span = cloudSpan(layer, direction);
    span.x = max(span.x, toSunStart.w);
    vec3 ambient = sun.rgb * sun.w * environmentAverage() + glow.rgb;
    cloudLight = cloudMarch(layer, direction, span, STEPS, jitter(ivec2(gl_FragCoord.xy), blueNoiseIndex, frame),
        toSunStart.xyz, sun.rgb, ambient, ambient * BOTTOM_AMBIENT, true, SUN_STEPS);
}
