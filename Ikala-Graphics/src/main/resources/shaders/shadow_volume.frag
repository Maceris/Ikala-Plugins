#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_GOOGLE_include_directive : require

#include "coverage_bricks.glsl"
#include "pcg.glsl"
#include "quaternion.glsl"

// Coverage volumes in a shadow map: scene_volume.frag's walk, along the direction the map looks,
// from where the ray enters the brick's box, writing the depth where its stochastic coverage stops
// it, so light gets through as much as the volume lets it on average. The depth goes a little past
// that, since the scene's walk stops at a random depth of its own: lit surfaces of a volume would
// otherwise shadow themselves about half the time.

layout(location = 0) in vec3 outRender;
layout(location = 1) flat in vec3 outCorner;
layout(location = 2) flat in vec4 outTurn;
layout(location = 3) flat in vec2 outCell;
layout(location = 4) flat in uint outSlot;
layout(location = 5) flat in vec3 outDirection;
layout(location = 6) flat in float outDepthStep;

// Never in front of the box's face toward the light, which the walk starts behind, so the depth
// test drops boxes behind what is already drawn before their walks run
layout(depth_greater) out float gl_FragDepth;

layout(push_constant) uniform ShadowConstants {
    layout(offset = 88) Bricks bricks;
    uint frame;
};

// How far past its stop a volume's shadow starts, in voxels
const float SHADOW_OFFSET = 1.5;

void main()
{
    float cell = outCell.x;
    float scale = outCell.y;
    vec3 direction = outDirection;
    // Walk from well before the box, along the map's direction, through this fragment's point
    float back = 4.0 * float(BRICK_SIDE) * cell;
    vec3 origin = outRender - direction * back;
    vec3 localDirection = unrotate(outTurn, direction) / cell;
    vec3 localOrigin = unrotate(outTurn, origin - outCorner) / cell;
    uint seed = pcg(uint(gl_FragCoord.x) ^ (uint(gl_FragCoord.y) << 16) ^ pcg(frame ^ (outSlot << 8)));
    float threshold = -log(max(1.0 - hashToUnit(seed), 1e-6));

    float hit;
    uvec4 data;
    mat3 S;
    if (!brickWalk(bricks, outSlot, localOrigin, localDirection, unrotate(outTurn, direction), scale,
            threshold, hit, data, S)) {
        discard;
        // Discarding goes on running, and there is no voxel to shade
        return;
    }
    // This fragment's point is back along the ray from the walk's origin
    float fragmentDepth = gl_FragCoord.z + outDepthStep * (hit + SHADOW_OFFSET * cell - back);
    if (!(fragmentDepth >= 0.0 && fragmentDepth <= 1.0)) {
        discard;
    }
    gl_FragDepth = fragmentDepth;
}
