#version 460
#extension GL_EXT_nonuniform_qualifier : enable

// Temporal anti-aliasing, see Taa: each frame samples its pixels a little apart (TaaMath), and this
// blends the new frame into the history of the ones before, in linear light before tone mapping.
//
// - Each pixel finds where it was last frame from its depth, using the depth nearest the camera
//   around it so edges don't smear, then adds how far that surface moved on its own, from the
//   g-buffer's motion (GBuffer.MOTION): instances and skinned meshes write it, and it is 0 for
//   everything that stands still.
// - Last frame's depth at the four texels around that point says which of them still show the same
//   surface; history from texels that don't is dropped. A pixel whose surface is outside the whole
//   range of last frame's depths around it was hidden then, and starts over. Thin, cut out surfaces
//   such as leaves and plants land on different depths as the jitter moves, so a mismatch inside
//   that range keeps all four texels and leaves the rest to clipping.
// - History is read with a Catmull-Rom filter where every texel matches, so it doesn't blur over
//   many frames, and clipped toward the spread of the new frame's colors around the pixel, in
//   YCoCg, so changes in lighting don't leave trails. Pixels with a long steady history get a
//   wider clip, so a steady picture isn't clipped back toward the new frame's noise. The clip never
//   reaches past the darkest and brightest colors around the pixel: next to a bright highlight the
//   spread is wide enough to take in black, and the filter's negative lobes ring dark there.
// - Each pixel keeps how many frames its history holds in alpha, and blends the new one in by its
//   share of them, but never less than MIN_BLEND. Translucent surfaces have no history of their
//   own, so where they cover the pixel it blends faster and clips tighter.
// - Colors are weighted by 1 / (1 + luma) as they blend, so a single bright sample can't flare.
// - A surface moving on its own keeps fewer frames and clips tighter the faster it moves: its
//   history is resampled from a new place every frame, and its edges pass over other surfaces, so
//   old frames are worth less there and trail behind it if kept long. Still surfaces whose contact
//   occlusion comes from something moving keep as few frames, so the darkening doesn't trail
//   behind a character's feet, but clip as usual.

layout(location = 0) in vec2 outTextCoord;
layout(location = 0) out vec4 fragColor;

layout(push_constant) uniform Constants {
    // From this frame's clip space, without jitter, to last frame's
    mat4 reprojection;
    // Bindless slots: the new frame's color, the history, this frame's and last frame's depth, and
    // the transparency pass's summed extinction
    int colorIndex;
    int historyIndex;
    int depthIndex;
    int previousDepthIndex;
    int extinctionIndex;
    // FLAG_HISTORY: the history can be read; FLAG_VIEW: show how much history each pixel has
    int flags;
    // The size of the area drawn, in pixels
    vec2 screenSize;
    // What the colors will be multiplied by before tone mapping
    float exposure;
    // Bindless slot of this frame's motion: on screen in normalized device coordinates, and in
    // distance from the camera, beyond what the camera's move gives
    int motionIndex;
    // Bindless slot of this frame's half resolution contact occlusion, or -1; its second channel is
    // 1 near something moving
    int contactAoIndex;
};

layout(set = 0, binding = 0) uniform sampler2D bindlessTextures[];

const int FLAG_HISTORY = 1;
const int FLAG_VIEW = 2;
// Follow the g-buffer's motion vectors, see GraphicsSettings.motionVectors
const int FLAG_MOTION = 4;

// The most frames history counts, and the least share a new frame gets
const float MAX_SAMPLES = 16.0;
const float MIN_BLEND = 0.1;
// How much a pixel fully covered by translucent surfaces blends in each frame
const float REACTIVE_BLEND = 0.5;
// How far the clip reaches, in standard deviations: for a new or moving pixel, for one with a long
// steady history, and how much tighter it gets under translucent surfaces
const float CLIP_GAMMA = 1.0;
const float STEADY_CLIP_GAMMA = 1.25;
const float REACTIVE_CLIP_SCALE = 0.75;
// How far a texel's depth may be from where the point should be, as a share of its distance plus
// how much depth changes across a pixel there, before it counts as another surface
const float DEPTH_TOLERANCE = 0.02;
const float SLOPE_TOLERANCE = 1.5;
// Less matching texel weight than this, and the pixel starts over
const float MIN_HISTORY_WEIGHT = 0.5;
// From how many pixels a frame a surface's own move starts to count, and at how many it counts in
// full: then history holds at most MOVING_MAX_SAMPLES frames, and the clip is MOVING_CLIP_SCALE
// as wide
const float MOTION_START_PIXELS = 0.5;
const float MOTION_FULL_PIXELS = 8.0;
const float MOVING_MAX_SAMPLES = 4.0;
const float MOVING_CLIP_SCALE = 0.75;
// Match Projection.Z_NEAR and Z_FAR
const float Z_NEAR = 0.01;
const float Z_FAR = 1000.0;

// The distance in front of the camera of a point at a depth buffer value
float linearDepth(float depth)
{
    return Z_NEAR * Z_FAR / (Z_FAR - depth * (Z_FAR - Z_NEAR));
}

vec3 toYCoCg(vec3 c)
{
    return vec3(0.25 * c.r + 0.5 * c.g + 0.25 * c.b, 0.5 * c.r - 0.5 * c.b,
        -0.25 * c.r + 0.5 * c.g - 0.25 * c.b);
}

vec3 fromYCoCg(vec3 c)
{
    return vec3(c.x + c.y - c.z, c.x + c.z, c.x - c.y - c.z);
}

float luma(vec3 c)
{
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

// Sample at a pixel position, in pixels from the drawn area's corner, through linear filtering. The
// images can be larger than the area drawn, so it stays half a pixel inside: what lies past the
// edge is left from before
vec4 sampleAt(int index, vec2 pixel)
{
    pixel = clamp(pixel, vec2(0.5), screenSize - 0.5);
    vec2 size = vec2(textureSize(bindlessTextures[nonuniformEXT(index)], 0));
    return textureLod(bindlessTextures[nonuniformEXT(index)], pixel / size, 0.0);
}

// The history at a pixel position through a Catmull-Rom filter, from five bilinear samples
// (Jimenez 2016), the outer corners left out
vec3 catmullRom(int index, vec2 pixel)
{
    vec2 position1 = floor(pixel - 0.5) + 0.5;
    vec2 f = pixel - position1;
    vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
    vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
    vec2 w3 = f * f * (-0.5 + 0.5 * f);
    vec2 w12 = w1 + w2;
    vec2 position0 = position1 - 1.0;
    vec2 position3 = position1 + 2.0;
    vec2 position12 = position1 + w2 / w12;
    vec3 sum = sampleAt(index, vec2(position12.x, position0.y)).rgb * (w12.x * w0.y)
        + sampleAt(index, vec2(position0.x, position12.y)).rgb * (w0.x * w12.y)
        + sampleAt(index, position12).rgb * (w12.x * w12.y)
        + sampleAt(index, vec2(position3.x, position12.y)).rgb * (w3.x * w12.y)
        + sampleAt(index, vec2(position12.x, position3.y)).rgb * (w12.x * w3.y);
    float weight = w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y;
    return max(sum / weight, vec3(0.0));
}

// Clip a color toward the middle of a box, so it ends on the box's surface if it was outside
vec3 clipToBox(vec3 color, vec3 middle, vec3 extent)
{
    vec3 offset = color - middle;
    vec3 units = abs(offset / max(extent, vec3(1e-5)));
    float largest = max(units.x, max(units.y, units.z));
    return largest > 1.0 ? middle + offset / largest : color;
}

void main()
{
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 last = ivec2(screenSize) - 1;
    vec3 current = texelFetch(bindlessTextures[nonuniformEXT(colorIndex)], pixel, 0).rgb;

    // The colors around the pixel, and the depth nearest the camera among them. A color that isn't
    // a finite number is left out: one in the box made its neighbors' boxes NaN too, so a single bad
    // pixel from the lighting spread to a few black ones
    vec3 moment1 = vec3(0.0);
    vec3 moment2 = vec3(0.0);
    vec3 lowest = vec3(1e30);
    vec3 highest = vec3(-1e30);
    float finite = 0.0;
    float centerDepth = texelFetch(bindlessTextures[nonuniformEXT(depthIndex)], pixel, 0).x;
    float nearestDepth = centerDepth;
    ivec2 nearest = pixel;
    float centerDistance = linearDepth(centerDepth);
    float slope = 0.0;
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            ivec2 at = clamp(pixel + ivec2(x, y), ivec2(0), last);
            vec3 raw = texelFetch(bindlessTextures[nonuniformEXT(colorIndex)], at, 0).rgb;
            if (!any(isnan(raw)) && !any(isinf(raw))) {
                vec3 color = toYCoCg(raw);
                moment1 += color;
                moment2 += color * color;
                lowest = min(lowest, color);
                highest = max(highest, color);
                finite += 1.0;
            }
            float depth = texelFetch(bindlessTextures[nonuniformEXT(depthIndex)], at, 0).x;
            if (depth < nearestDepth) {
                nearestDepth = depth;
                nearest = at;
            }
            slope = max(slope, abs(linearDepth(depth) - centerDistance));
        }
    }
    vec3 mean = moment1 / max(finite, 1.0);
    vec3 deviation = sqrt(max(moment2 / max(finite, 1.0) - mean * mean, vec3(0.0)));
    // A pixel that isn't a finite number takes its neighbors' mean
    if (any(isnan(current)) || any(isinf(current))) {
        current = fromYCoCg(mean);
    }

    // Translucent surfaces over the pixel, which history can't follow; volume bricks, which it can,
    // are left out of this channel
    float extinction = texelFetch(bindlessTextures[nonuniformEXT(extinctionIndex)], pixel, 0).y;
    float reactive = 1.0 - exp(-max(extinction, 0.0));

    // Where the pixel was last frame: moved as the nearest surface around it moved. The scene is
    // drawn with OpenGL style y up, but this quad isn't flipped, so y is flipped both ways.
    vec2 nearestUv = (vec2(nearest) + 0.5) / screenSize;
    vec4 nearestClip = vec4(nearestUv.x * 2.0 - 1.0, 1.0 - nearestUv.y * 2.0, nearestDepth, 1.0);
    vec4 nearestPrevious = reprojection * nearestClip;
    vec2 nearestPreviousUv = vec2(nearestPrevious.x, -nearestPrevious.y) / nearestPrevious.w * 0.5
        + 0.5;
    // Plus the nearest surface's own move, with y flipped like the rest
    bool moves = (flags & FLAG_MOTION) != 0;
    vec2 nearestMotion = moves
        ? texelFetch(bindlessTextures[nonuniformEXT(motionIndex)], nearest, 0).xy : vec2(0.0);
    vec2 previousUv = outTextCoord + (nearestPreviousUv - nearestUv)
        + vec2(nearestMotion.x, -nearestMotion.y) * 0.5;
    // How much the surface moves on its own, from 0 for still to 1 for fast
    float moving = smoothstep(MOTION_START_PIXELS, MOTION_FULL_PIXELS,
        length(nearestMotion * 0.5 * screenSize));
    // And how far away this pixel's own surface was then
    vec4 ownClip = vec4(outTextCoord.x * 2.0 - 1.0, 1.0 - outTextCoord.y * 2.0, centerDepth, 1.0);
    vec4 ownPrevious = reprojection * ownClip;
    float expectedDistance = linearDepth(ownPrevious.z / ownPrevious.w)
        + (moves ? texelFetch(bindlessTextures[nonuniformEXT(motionIndex)], pixel, 0).z : 0.0);

    float samples = 0.0;
    vec3 history = current;
    bool steady = false;
    bool onScreen = all(greaterThanEqual(previousUv, vec2(0.0)))
        && all(lessThanEqual(previousUv, vec2(1.0)));
    if ((flags & FLAG_HISTORY) != 0 && onScreen) {
        // The four texels around the point, each kept if it shows the same surface
        vec2 previousPixel = previousUv * screenSize;
        vec2 corner = floor(previousPixel - 0.5);
        vec2 f = previousPixel - 0.5 - corner;
        float tolerance = DEPTH_TOLERANCE * expectedDistance + SLOPE_TOLERANCE * slope;
        float totalWeight = 0.0;
        vec4 weighted = vec4(0.0);
        int matched = 0;
        for (int i = 0; i < 4; ++i) {
            ivec2 offset = ivec2(i & 1, i >> 1);
            ivec2 texel = clamp(ivec2(corner) + offset, ivec2(0), last);
            float bilinear = (offset.x == 1 ? f.x : 1.0 - f.x) * (offset.y == 1 ? f.y : 1.0 - f.y);
            float distance = linearDepth(
                texelFetch(bindlessTextures[nonuniformEXT(previousDepthIndex)], texel, 0).x);
            if (abs(distance - expectedDistance) <= tolerance) {
                ++matched;
                totalWeight += bilinear;
                weighted += bilinear
                    * texelFetch(bindlessTextures[nonuniformEXT(historyIndex)], texel, 0);
            }
        }
        if (totalWeight >= MIN_HISTORY_WEIGHT) {
            vec4 kept = weighted / totalWeight;
            samples = kept.a;
            history = matched == 4 ? catmullRom(historyIndex, previousPixel) : kept.rgb;
            steady = matched == 4 && samples >= MAX_SAMPLES * 0.5;
        } else {
            // Was the surface hidden last frame, or only between the depths the jitter saw?
            float nearestBefore = Z_FAR;
            float farthestBefore = 0.0;
            for (int y = -1; y <= 2; ++y) {
                for (int x = -1; x <= 2; ++x) {
                    ivec2 texel = clamp(ivec2(corner) + ivec2(x, y), ivec2(0), last);
                    float distance = linearDepth(
                        texelFetch(bindlessTextures[nonuniformEXT(previousDepthIndex)], texel, 0).x);
                    nearestBefore = min(nearestBefore, distance);
                    farthestBefore = max(farthestBefore, distance);
                }
            }
            if (expectedDistance >= nearestBefore - tolerance
                && expectedDistance <= farthestBefore + tolerance) {
                vec4 kept = sampleAt(historyIndex, previousPixel);
                samples = kept.a;
                history = kept.rgb;
            }
        }
    }
    // A moving surface keeps fewer frames, see MOVING_MAX_SAMPLES, and so does one darkened by
    // something moving nearby
    float nearMover = moves && contactAoIndex >= 0
        ? texelFetch(bindlessTextures[nonuniformEXT(contactAoIndex)],
            min(pixel / 2, textureSize(bindlessTextures[nonuniformEXT(contactAoIndex)], 0) - 1), 0).g
        : 0.0;
    samples = min(samples, mix(MAX_SAMPLES, MOVING_MAX_SAMPLES, max(moving, nearMover)));
    steady = steady && moving == 0.0;
    // Anything not a number starts over
    if (any(isnan(history)) || isnan(samples)) {
        history = current;
        samples = 0.0;
    }

    // Clip the history toward this frame's colors around the pixel, within the colors there really
    // are: the spread alone can take in black beside a highlight the history rang dark against, and
    // the 1 / (1 + luma) weights then keep the black
    float gamma = (steady ? STEADY_CLIP_GAMMA : CLIP_GAMMA) * mix(1.0, REACTIVE_CLIP_SCALE, reactive)
        * mix(1.0, MOVING_CLIP_SCALE, moving);
    vec3 boxLow = max(mean - deviation * gamma, lowest);
    vec3 boxHigh = min(mean + deviation * gamma, highest);
    if (finite > 0.0) {
        history = fromYCoCg(clipToBox(toYCoCg(history), 0.5 * (boxLow + boxHigh),
            0.5 * (boxHigh - boxLow)));
    }

    // Blend by the pixel's share of the frames, weighted against fireflies
    float blend = max(1.0 / (samples + 1.0), mix(MIN_BLEND, REACTIVE_BLEND, reactive));
    float currentWeight = blend / (1.0 + luma(current) * exposure);
    float historyWeight = (1.0 - blend) / (1.0 + luma(history) * exposure);
    vec3 color = (current * currentWeight + history * historyWeight) / (currentWeight + historyWeight);
    float total = min(samples + 1.0, MAX_SAMPLES);

    if ((flags & FLAG_VIEW) != 0) {
        // Gray for how much history the pixel has, red where it started over this frame
        color = samples == 0.0 ? vec3(1.0, 0.0, 0.0) : vec3(total / MAX_SAMPLES);
        color /= max(exposure, 1e-5);
    }
    fragColor = vec4(color, total);
}
