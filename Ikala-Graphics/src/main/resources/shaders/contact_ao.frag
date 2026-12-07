#version 460
#extension GL_EXT_nonuniform_qualifier : enable

// Contact ambient occlusion at half resolution: how much of the hemisphere over each surface the
// depth buffer leaves open within a meter or so, by ground-truth ambient occlusion (Jimenez et al.,
// Practical Real-Time Strategies for Accurate Indirect Occlusion, 2016), cosine weighted, as
// Intel's XeGTAO lays it out. A few slices a pixel, turned every frame, so the anti-aliasing
// averages them. The light stage reads it back at full resolution, see contactVisibility in
// lights.frag, and dims only light from all around with it: sky, environment and ambient light.
//
// Each half resolution texel stands for the full resolution pixel at twice its coordinates.
//
// The second channel is 1 where a tap landed on something moving on its own (GBuffer.MOTION):
// that occlusion moves with it, so the anti-aliasing keeps less history there, see taa.frag, and
// one more slice is taken to make up for the shorter average.

layout(location = 0) in vec2 outTextCoord;
layout(location = 0) out vec2 visibility;

layout(push_constant) uniform Constants {
    // From clip space to view space, jittered as the scene was drawn
    mat4 invProjection;
    int depthIndex;
    int normalIndex;
    // The full resolution area drawn, in pixels
    ivec2 size;
    // How far occlusion is looked for, in meters
    float radius;
    // Counts up every frame, to turn the slices
    uint frame;
    // Bindless slot of this frame's motion vectors, or -1 when they aren't followed
    int motionIndex;
};

layout(set = 0, binding = 0) uniform sampler2D bindlessTextures[];

const float PI = 3.14159265;
const float HALF_PI = 1.57079633;
// Slices a pixel, and steps along each side of a slice; one more near something moving
const int SLICES = 2;
const int STEPS = 4;
// The farthest a slice reaches on screen, in full resolution pixels, so close up stays cheap
const float MAX_PIXEL_RADIUS = 96.0;
// How far over the surface's own plane, in cosine, a tap must be to count as an occluder that
// might move
const float OCCLUDER_MARGIN = 0.05;
// The share of the radius over which an occluder's weight fades to nothing, see XeGTAO
const float FALLOFF_SHARE = 0.615;

// The view space position at a full resolution pixel
vec3 viewPositionAt(ivec2 pixel)
{
    float depth = texelFetch(bindlessTextures[nonuniformEXT(depthIndex)], pixel, 0).x;
    vec2 uv = (vec2(pixel) + 0.5) / vec2(size);
    vec4 viewW = invProjection * vec4(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0, depth, 1.0);
    return viewW.xyz / viewW.w;
}

// Whether the surface at a full resolution pixel moves on its own
bool movesAt(ivec2 pixel)
{
    vec3 motion = texelFetch(bindlessTextures[nonuniformEXT(motionIndex)], pixel, 0).xyz;
    return any(notEqual(motion, vec3(0.0)));
}

// Jimenez's interleaved gradient noise, 0 to 1
float gradientNoise(vec2 position)
{
    return fract(52.9829189 * fract(dot(position, vec2(0.06711056, 0.00583715))));
}

void main()
{
    ivec2 pixel = min(ivec2(gl_FragCoord.xy) * 2, size - 1);
    float depth = texelFetch(bindlessTextures[nonuniformEXT(depthIndex)], pixel, 0).x;
    if (depth >= 1.0) {
        visibility = vec2(1.0, 0.0);
        return;
    }
    vec3 position = viewPositionAt(pixel);
    vec3 normal = normalize(texelFetch(bindlessTextures[nonuniformEXT(normalIndex)], pixel, 0).xyz);
    vec3 view = normalize(-position);
    // The radius on screen: the projection's y scale is one over the inverse's
    float pixelRadius = min(radius * 0.5 * float(size.y) / (abs(invProjection[1][1]) * -position.z),
        MAX_PIXEL_RADIUS);
    if (pixelRadius < 1.0) {
        visibility = vec2(1.0, 0.0);
        return;
    }
    float falloffRange = FALLOFF_SHARE * radius;
    float falloffMul = -1.0 / falloffRange;
    float falloffAdd = (radius - falloffRange) / falloffRange + 1.0;

    // Turned by a pattern over the screen and by the frame, for the anti-aliasing to average
    float frameTurn = float(frame % 64u) * 0.618034;
    float noiseSlice = fract(gradientNoise(gl_FragCoord.xy) + frameTurn);
    float noiseStep = fract(gradientNoise(gl_FragCoord.xy + vec2(5.3, 11.7)) + frameTurn * 1.7);

    bool follow = motionIndex >= 0;
    bool nearMover = false;
    float total = 0.0;
    int slices = SLICES;
    for (int slice = 0; slice < slices; ++slice) {
        // The extra slice falls halfway between the first two
        float turn = slice < SLICES ? float(slice) : 0.5;
        float angle = (turn + noiseSlice) * PI / float(SLICES);
        // Along the slice in view space, and on screen, whose y runs down
        vec3 direction = vec3(cos(angle), sin(angle), 0.0);
        vec2 screenDirection = vec2(direction.x, -direction.y);
        vec3 orthoDirection = direction - dot(direction, view) * view;
        vec3 axis = normalize(cross(orthoDirection, view));
        vec3 projectedNormal = normal - axis * dot(normal, axis);
        float projectedLength = length(projectedNormal);
        float signNormal = sign(dot(orthoDirection, projectedNormal));
        float cosNormal = clamp(dot(projectedNormal, view) / max(projectedLength, 1e-4), 0.0, 1.0);
        float n = signNormal * acos(cosNormal);
        // Below the surface counts as no occluder
        float lowCos0 = cos(n + HALF_PI);
        float lowCos1 = cos(n - HALF_PI);
        float horizonCos0 = lowCos0;
        float horizonCos1 = lowCos1;
        for (int step = 0; step < STEPS; ++step) {
            // Closer steps are denser, where contact shadows are
            float along = (float(step) + noiseStep) / float(STEPS);
            along = along * along;
            vec2 offset = screenDirection * max(along * pixelRadius, float(step) + 1.0);
            ivec2 at0 = clamp(ivec2(vec2(pixel) + offset + 0.5), ivec2(0), size - 1);
            ivec2 at1 = clamp(ivec2(vec2(pixel) - offset + 0.5), ivec2(0), size - 1);
            vec3 delta0 = viewPositionAt(at0) - position;
            vec3 delta1 = viewPositionAt(at1) - position;
            float distance0 = length(delta0);
            float distance1 = length(delta1);
            float cos0 = dot(delta0 / max(distance0, 1e-5), view);
            float cos1 = dot(delta1 / max(distance1, 1e-5), view);
            // Occluders fade out toward the radius
            cos0 = mix(lowCos0, cos0, clamp(distance0 * falloffMul + falloffAdd, 0.0, 1.0));
            cos1 = mix(lowCos1, cos1, clamp(distance1 * falloffMul + falloffAdd, 0.0, 1.0));
            // Only taps that raise the horizon above the surface's own plane occlude, so only
            // they are checked for moving
            if (follow && !nearMover) {
                nearMover = (cos0 > max(horizonCos0, lowCos0 + OCCLUDER_MARGIN) && movesAt(at0))
                    || (cos1 > max(horizonCos1, lowCos1 + OCCLUDER_MARGIN) && movesAt(at1));
            }
            horizonCos0 = max(horizonCos0, cos0);
            horizonCos1 = max(horizonCos1, cos1);
        }
        // The horizons as angles, within the hemisphere over the projected normal
        float h0 = -acos(clamp(horizonCos1, -1.0, 1.0));
        float h1 = acos(clamp(horizonCos0, -1.0, 1.0));
        h0 = n + clamp(h0 - n, -HALF_PI, HALF_PI);
        h1 = n + clamp(h1 - n, -HALF_PI, HALF_PI);
        // The cosine weighted arc between them
        float sinN = sin(n);
        float arc0 = (cosNormal + 2.0 * h0 * sinN - cos(2.0 * h0 - n)) * 0.25;
        float arc1 = (cosNormal + 2.0 * h1 * sinN - cos(2.0 * h1 - n)) * 0.25;
        total += projectedLength * (arc0 + arc1);
        if (nearMover && slice == SLICES - 1) {
            slices = SLICES + 1;
        }
    }
    visibility = vec2(clamp(total / float(slices), 0.0, 1.0), nearMover ? 1.0 : 0.0);
}
