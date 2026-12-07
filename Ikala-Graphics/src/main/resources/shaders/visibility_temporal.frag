#version 460
#extension GL_EXT_nonuniform_qualifier : enable

// The visibility filter's temporal pass, see VisibilityFilter. The light stage leaves out, for each
// pixel whose lights past the ray budget were sampled, those lights' unshadowed light (rgb) and the
// noisy share of it that got through (a), see lightSurface. This blends the share into the history
// of the frames before, where the same surface was last frame, keeping its mean and mean square, so
// the spatial passes after know how noisy it still is.
//
// - Where the pixel was last frame comes from its depth; history is kept only from last frame's
//   texels around that point that show the same surface, by depth, as in taa.frag.
// - The sampled light's luminance is kept too: where it changed by more than double or half, the
//   lights moved or changed and the history starts over. It starts over too where the light stage
//   flags that a sampled ray crossed surfaces changed lately, with a negative share. Where lights
//   that moved give some of the sampled light, packed in with the share (see lights.frag), the
//   history keeps fewer frames the more they give, down to MOVING_SAMPLES where they give it all,
//   so moving shadows don't trail.
// - Why each pixel's history started over goes to a second target, for the history view.
// - A pixel blends the new share in by its share of the frames its history holds, but never less
//   than MIN_BLEND.

layout(location = 0) in vec2 outTextCoord;
layout(location = 0) out vec4 history;
// Why the history started over, REASON_* over REASON_SCALE; written only for the history view
layout(location = 1) out float reason;

layout(push_constant) uniform Constants {
    // From this frame's clip space, without jitter, to last frame's
    mat4 reprojection;
    // The size of the area drawn, in pixels
    vec2 screenSize;
    // Bindless slots: the light stage's sampled light, last frame's history, and this frame's and
    // last frame's depth
    int inputIndex;
    int historyIndex;
    int depthIndex;
    int previousDepthIndex;
    // FLAG_HISTORY: the history can be read
    int flags;
    // Bindless slot of this frame's motion, see GBuffer.MOTION: how far each pixel's surface moved
    // on its own, on screen and in distance, beyond what the camera's move gives
    int motionIndex;
};

layout(set = 0, binding = 0) uniform sampler2D bindlessTextures[];

const int FLAG_HISTORY = 1;
// Follow the g-buffer's motion vectors, see GraphicsSettings.motionVectors
const int FLAG_MOTION = 2;

// Why a pixel's history started over this frame, if it did: it didn't; there was no matching
// history; the sampled light changed; surfaces changed in a sampled ray's way. Match
// visibility_atrous.frag.
const float REASON_KEPT = 0.0;
const float REASON_NEW = 1.0;
const float REASON_LIGHT = 2.0;
const float REASON_CHANGED = 3.0;
const float REASON_MOVING = 4.0;
const float REASON_SCALE = 4.0;
// How the moving lights' share of the sampled light is packed with the share, see lights.frag
const float MOVING_BASE = 2.0;
const float MOVING_LEVELS = 8.0;
// The most frames the history keeps where lights that moved give all the sampled light
const float MOVING_SAMPLES = 3.0;

// The most frames history counts, and the least share a new frame gets
const float MAX_SAMPLES = 32.0;
const float MIN_BLEND = 0.05;
// How far a texel's depth may be from where the point should be, as a share of its distance,
// before it counts as another surface
const float DEPTH_TOLERANCE = 0.02;
// Less matching texel weight than this, and the pixel starts over
const float MIN_HISTORY_WEIGHT = 0.5;
// How far the sampled light's luminance may move, in powers of two, before the history starts over
const float MAX_LUMINANCE_CHANGE = 1.0;
// Match Projection.Z_NEAR and Z_FAR
const float Z_NEAR = 0.01;
const float Z_FAR = 1000.0;
// Match RAY_LUMINANCE in occupancy.glsl
const vec3 LUMINANCE = vec3(0.2126, 0.7152, 0.0722);

// The distance in front of the camera of a point at a depth buffer value
float linearDepth(float depth)
{
    return Z_NEAR * Z_FAR / (Z_FAR - depth * (Z_FAR - Z_NEAR));
}

void main()
{
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 sampled = texelFetch(bindlessTextures[inputIndex], pixel, 0);
    float luminance = dot(sampled.rgb, LUMINANCE);
    if (!(luminance > 0.0)) {
        // Nothing sampled here: no history
        history = vec4(1.0, 1.0, 0.0, 0.0);
        reason = REASON_KEPT;
        return;
    }
    bool changed = sampled.a < 0.0;
    float movingLevel = sampled.a >= MOVING_BASE ? floor(sampled.a - MOVING_BASE) : 0.0;
    float visible = changed ? -1.0 - sampled.a
        : movingLevel > 0.0 ? (sampled.a - MOVING_BASE - movingLevel) * 2.0
        : sampled.a;
    visible = clamp(visible, 0.0, 1.0);
    float movingCap = movingLevel > 0.0
        ? clamp(MOVING_SAMPLES * MOVING_LEVELS / movingLevel, MOVING_SAMPLES, MAX_SAMPLES)
        : MAX_SAMPLES;
    float why = REASON_NEW;

    // Where this pixel's surface was last frame. The scene is drawn with OpenGL style y up, but this
    // quad isn't flipped, so y is flipped both ways.
    float depth = texelFetch(bindlessTextures[depthIndex], pixel, 0).x;
    vec4 clip = vec4(outTextCoord.x * 2.0 - 1.0, 1.0 - outTextCoord.y * 2.0, depth, 1.0);
    vec4 previous = reprojection * clip;
    vec3 motion = (flags & FLAG_MOTION) != 0
        ? texelFetch(bindlessTextures[motionIndex], pixel, 0).xyz : vec3(0.0);
    vec2 previousUv = vec2(previous.x + previous.w * motion.x, -previous.y - previous.w * motion.y)
        / previous.w * 0.5 + 0.5;
    float expectedDistance = linearDepth(previous.z / previous.w) + motion.z;

    vec4 kept = vec4(0.0);
    bool onScreen = all(greaterThanEqual(previousUv, vec2(0.0)))
        && all(lessThanEqual(previousUv, vec2(1.0)));
    if ((flags & FLAG_HISTORY) != 0 && onScreen) {
        ivec2 last = ivec2(screenSize) - 1;
        vec2 previousPixel = previousUv * screenSize;
        vec2 corner = floor(previousPixel - 0.5);
        vec2 f = previousPixel - 0.5 - corner;
        float tolerance = DEPTH_TOLERANCE * expectedDistance;
        float totalWeight = 0.0;
        vec4 weighted = vec4(0.0);
        for (int i = 0; i < 4; ++i) {
            ivec2 offset = ivec2(i & 1, i >> 1);
            ivec2 texel = clamp(ivec2(corner) + offset, ivec2(0), last);
            float bilinear = (offset.x == 1 ? f.x : 1.0 - f.x) * (offset.y == 1 ? f.y : 1.0 - f.y);
            float distance = linearDepth(
                texelFetch(bindlessTextures[previousDepthIndex], texel, 0).x);
            vec4 texelHistory = texelFetch(bindlessTextures[historyIndex], texel, 0);
            if (abs(distance - expectedDistance) <= tolerance && texelHistory.z > 0.0) {
                totalWeight += bilinear;
                weighted += bilinear * texelHistory;
            }
        }
        if (totalWeight >= MIN_HISTORY_WEIGHT) {
            kept = weighted / totalWeight;
            why = REASON_KEPT;
            if (!(abs(log2(luminance / max(kept.w, 1e-20))) <= MAX_LUMINANCE_CHANGE)) {
                kept = vec4(0.0);
                why = REASON_LIGHT;
            }
        }
    }
    if (changed) {
        kept = vec4(0.0);
        why = REASON_CHANGED;
    } else if (kept.z > movingCap) {
        kept.z = movingCap;
        why = REASON_MOVING;
    }
    reason = why / REASON_SCALE;

    float samples = min(floor(kept.z + 0.5) + 1.0, MAX_SAMPLES);
    float blend = max(1.0 / samples, MIN_BLEND);
    vec2 moments = samples > 1.0
        ? mix(kept.xy, vec2(visible, visible * visible), blend)
        : vec2(visible, visible * visible);
    history = vec4(moments, samples, luminance);
}
