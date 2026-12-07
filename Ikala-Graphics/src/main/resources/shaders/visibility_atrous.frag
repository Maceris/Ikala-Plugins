#version 460
#extension GL_EXT_nonuniform_qualifier : enable

// The visibility filter's spatial passes, see VisibilityFilter: an edge-avoiding a trous wavelet
// filter (Dammertz et al. 2010, as SVGF uses it, Schied et al. 2017) over the share of the sampled
// lights' light that gets through, 3x3 taps spread STEP pixels apart, run with steps 1, 2, 4 and 8.
//
// - A neighbor counts less the farther it is from the pixel's plane, the more its normal turns
//   away, and the more its share differs from the pixel's for how noisy the pixel still is.
// - The first pass reads the temporal pass's history: the share is its mean, the noise the mean's
//   variance, from the mean square and how many frames it holds, or a wide guess while it holds
//   only a few. A pixel whose share has settled keeps it.
// - Each pass carries the variance through, scaled down by how much it averaged.
// - The last pass multiplies the sampled light by the share and adds it to the scene color, or
//   shows the share in gray for the rays view.
//
// Pixels with nothing sampled hold a negative variance and are left out.

layout(location = 0) in vec2 outTextCoord;
layout(location = 0) out vec4 result;

layout(push_constant) uniform Constants {
    // From clip space to view space, jittered as the scene was drawn
    mat4 invProjection;
    // The size of the area drawn, in pixels
    vec2 screenSize;
    // Bindless slots: what this pass filters, the light stage's sampled light, and this frame's
    // depth and normals
    int inputIndex;
    int lightIndex;
    int depthIndex;
    int normalIndex;
    // The temporal pass's history and why it started over, for the history view
    int historyIndex;
    int reasonIndex;
    // How far apart the taps are, in pixels
    int step;
    // MODE_HISTORY, MODE_MIDDLE or MODE_COMPOSITE
    int mode;
    // FLAG_VIEW: show the share in gray; FLAG_HISTORY_VIEW: show the history
    int flags;
};

layout(set = 0, binding = 0) uniform sampler2D bindlessTextures[];

const int MODE_HISTORY = 0;
const int MODE_MIDDLE = 1;
const int MODE_COMPOSITE = 2;
const int FLAG_VIEW = 1;
const int FLAG_HISTORY_VIEW = 2;

// Why the history started over, see visibility_temporal.frag
const float REASON_NEW = 1.0;
const float REASON_LIGHT = 2.0;
const float REASON_CHANGED = 3.0;
const float REASON_MOVING = 4.0;
const float REASON_SCALE = 4.0;
// The most frames the history holds
const float MAX_SAMPLES = 32.0;

// The linear spline's weights, from the middle out
const float KERNEL[2] = float[](1.0 / 2.0, 1.0 / 4.0);
// Fewer frames than this in the history, and its variance is the guess below
const float MIN_SAMPLES = 4.0;
const float NEW_VARIANCE = 0.25;
// How many frames the temporal pass's history averages at most, for its least blend of 0.05:
// 2 / 0.05 - 1
const float EFFECTIVE_SAMPLES = 39.0;
// A share whose variance is below this is kept as it is: the taps can't change it visibly
const float SETTLED_VARIANCE = 1e-5;
// How far from the pixel's plane a neighbor may be, as a share of the distance per tap step, plus
// a floor in meters
const float PLANE_SHARE = 0.005;
const float PLANE_FLOOR = 0.01;
// How sharply normals that turn away count less
const float NORMAL_POWER = 32.0;
// How many standard deviations of difference in the share halve a neighbor's weight, roughly
const float SHARE_DEVIATIONS = 4.0;
// Match RAY_LUMINANCE in occupancy.glsl
const vec3 LUMINANCE = vec3(0.2126, 0.7152, 0.0722);

// The view space position at a pixel
vec3 viewPositionAt(ivec2 pixel)
{
    float depth = texelFetch(bindlessTextures[depthIndex], pixel, 0).x;
    vec2 uv = (vec2(pixel) + 0.5) / screenSize;
    vec4 viewW = invProjection * vec4(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0, depth, 1.0);
    return viewW.xyz / viewW.w;
}

// The share and its variance at a pixel, the variance negative where nothing was sampled
vec2 shareAt(ivec2 pixel)
{
    vec4 texel = texelFetch(bindlessTextures[inputIndex], pixel, 0);
    if (mode != MODE_HISTORY) {
        return texel.xy;
    }
    if (!(texel.z > 0.0)) {
        return vec2(1.0, -1.0);
    }
    // The mean's variance: a single frame's, from the moments, over how many frames it averages
    float variance = texel.z < MIN_SAMPLES
        ? NEW_VARIANCE
        : max(texel.y - texel.x * texel.x, 0.0) / min(texel.z, EFFECTIVE_SAMPLES);
    return vec2(texel.x, variance);
}

// The history view at a pixel: gray for how many frames the history holds, or where it started
// over, yellow for no matching history, red for the light changing, green for surfaces changing,
// and cyan where it was cut short for a light that moved
vec3 historyColor(ivec2 pixel)
{
    float why = round(texelFetch(bindlessTextures[reasonIndex], pixel, 0).r * REASON_SCALE);
    if (why == REASON_NEW) {
        return vec3(1.0, 0.85, 0.1);
    }
    if (why == REASON_LIGHT) {
        return vec3(1.0, 0.1, 0.1);
    }
    if (why == REASON_CHANGED) {
        return vec3(0.1, 1.0, 0.1);
    }
    if (why == REASON_MOVING) {
        return vec3(0.1, 0.9, 1.0);
    }
    float samples = texelFetch(bindlessTextures[historyIndex], pixel, 0).z;
    return vec3(samples / MAX_SAMPLES);
}

void main()
{
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 last = ivec2(screenSize) - 1;
    if (mode == MODE_COMPOSITE && (flags & FLAG_HISTORY_VIEW) != 0) {
        vec3 sampledLight = texelFetch(bindlessTextures[lightIndex], pixel, 0).rgb;
        result = dot(sampledLight, LUMINANCE) > 0.0 ? vec4(historyColor(pixel), 0.0) : vec4(0.0);
        return;
    }
    vec2 center = shareAt(pixel);
    if (center.y < 0.0) {
        result = mode == MODE_COMPOSITE ? vec4(0.0) : vec4(1.0, -1.0, 0.0, 0.0);
        return;
    }
    if (center.y < SETTLED_VARIANCE && mode != MODE_COMPOSITE) {
        result = vec4(center, 0.0, 0.0);
        return;
    }
    vec3 position = viewPositionAt(pixel);
    vec3 normal = texelFetch(bindlessTextures[normalIndex], pixel, 0).rgb;
    float planeTolerance = PLANE_SHARE * -position.z * float(step) + PLANE_FLOOR;
    float shareTolerance = SHARE_DEVIATIONS * sqrt(center.y) + 1e-3;

    float weights = 0.0;
    float sum = 0.0;
    float varianceSum = 0.0;
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            float kernel = KERNEL[abs(x)] * KERNEL[abs(y)];
            if (x == 0 && y == 0) {
                weights += kernel;
                sum += kernel * center.x;
                varianceSum += kernel * kernel * center.y;
                continue;
            }
            ivec2 at = pixel + ivec2(x, y) * step;
            if (any(lessThan(at, ivec2(0))) || any(greaterThan(at, last))) {
                continue;
            }
            vec2 share = shareAt(at);
            if (share.y < 0.0) {
                continue;
            }
            vec3 offset = viewPositionAt(at) - position;
            vec3 atNormal = texelFetch(bindlessTextures[normalIndex], at, 0).rgb;
            float plane = abs(dot(normal, offset)) / planeTolerance;
            float turned = pow(max(dot(normal, atNormal), 0.0), NORMAL_POWER);
            float differs = abs(share.x - center.x) / shareTolerance;
            float weight = kernel * turned * exp(-plane - differs);
            weights += weight;
            sum += weight * share.x;
            varianceSum += weight * weight * share.y;
        }
    }
    float visible = sum / weights;
    float variance = varianceSum / (weights * weights);

    if (mode != MODE_COMPOSITE) {
        result = vec4(visible, variance, 0.0, 0.0);
        return;
    }
    vec3 light = texelFetch(bindlessTextures[lightIndex], pixel, 0).rgb;
    if (!(dot(light, LUMINANCE) > 0.0)) {
        result = vec4(0.0);
    } else if ((flags & FLAG_VIEW) != 0) {
        result = vec4(vec3(visible), 0.0);
    } else {
        result = vec4(light * clamp(visible, 0.0, 1.0), 0.0);
    }
}
