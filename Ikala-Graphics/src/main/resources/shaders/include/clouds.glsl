#ifndef CLOUDS_GLSL
#define CLOUDS_GLSL

// A layer of clouds under the physical sky, see Clouds and CloudRender: cumulus and stratus shapes
// in the style of Schneider's Nubis (Real-time Volumetric Cloudscapes of Horizon Zero Dawn, 2015)
// from noise fixed in the world (see cloud_noise.comp), lit as Hillaire's Frostbite clouds are
// (Physically Based Sky, Atmosphere and Cloud Rendering in Frostbite, 2016): the sun through the
// atmosphere's transmittance and through the cloud toward it, with Wrenninge's octaves standing in
// for light scattered many times, a forward and a back lobe, and the sky's light from all around.
// Nothing artistic, such as a "powder" darkening: clouds scatter nearly all the light they take.
//
// The same density lights the sky (clouds.frag), the sky's light for the scene (environment.comp),
// the clouds' shadow (cloud_shadow.frag) and the fog near them (fog_inject_main.glsl).
//
// Include after atmosphere.glsl, with ENVIRONMENT_SET defined, for the noise.

#include "cloud_layer.glsl"

layout(set = ENVIRONMENT_SET, binding = 14) uniform sampler3D cloudShapeNoise;
layout(set = ENVIRONMENT_SET, binding = 15) uniform sampler3D cloudDetailNoise;
layout(set = ENVIRONMENT_SET, binding = 16) uniform sampler2D cloudWeatherNoise;

// How far each noise reaches before it repeats, in meters. Match CloudMath.
const float CLOUD_SHAPE_TILE = 3000.0;
const float CLOUD_DETAIL_TILE = 300.0;
const float CLOUD_WEATHER_TILE = 40000.0;
// The farthest along a ray clouds are looked for, in meters: past it the air hides them anyway
const float CLOUD_MAX_DISTANCE = 60000.0;
// The phase's two lobes, forward and back, and the back one's share
const float CLOUD_FORWARD = 0.8;
const float CLOUD_BACK = -0.3;
const float CLOUD_BACK_SHARE = 0.25;
// The two lobes' average anisotropy, for the fog volume's single one
const float CLOUD_ANISOTROPY = mix(CLOUD_FORWARD, CLOUD_BACK, CLOUD_BACK_SHARE);
// Wrenninge's octaves for light scattered many times: each one's share, extinction and
// eccentricity a factor of the last's
const int CLOUD_OCTAVES = 3;
const float CLOUD_OCTAVE_SHARE = 0.5;
const float CLOUD_OCTAVE_EXTINCTION = 0.5;
const float CLOUD_OCTAVE_ECCENTRICITY = 0.5;
// Below this much light getting through, a march stops
const float CLOUD_OPAQUE = 0.01;
// How much the weather moves the coverage up and down from place to place
const float CLOUD_GATHER = 1.0;
// Where nearly all of the billows' Worley noise falls, spread to 0 to 1
const float CLOUD_BILLOWS_LOW = 0.25;
const float CLOUD_BILLOWS_HIGH = 0.75;
// The shape's threshold for a cover, fitted so about that share of the layer's columns hold some
// cloud, and lowered further toward full cover so it closes into overcast
const float CLOUD_THRESHOLD = 0.935;
const float CLOUD_THRESHOLD_SLOPE = 0.22;
const float CLOUD_OVERCAST = 0.25;
// Light scattered many times diffuses through a cloud deep past where the octaves reach: a slab
// of optical depth d lets about 1 / (1 + 3/4 (1 - g) d) through (Bohren 1987), with g a cloud's
// droplets' anisotropy
const float CLOUD_DROPLET_ANISOTROPY = 0.85;
// The longest a shadow ray toward the sun is followed through the layer, in meters
const float CLOUD_SUN_REACH = 3000.0;

float cloudRemap(float v, float low, float high, float newLow, float newHigh)
{
    return newLow + (v - low) * (newHigh - newLow) / (high - low);
}

// The extinction per meter at a render space point of a height; detailed adds the small noise that
// erodes the edges, for what is seen close enough to show it
float cloudDensity(CloudLayer layer, vec3 p, float height, bool detailed)
{
    float f = cloudFraction(layer, height);
    if (f <= 0.0 || f >= 1.0) {
        return 0.0;
    }
    vec3 q = p + layer.noiseOffset.xyz;
    // Where there are clouds and how tall they grow: stratus low and flat, cumulus the whole layer
    vec2 weather = textureLod(cloudWeatherNoise, q.xz / CLOUD_WEATHER_TILE, 0.0).rg;
    // The share of the sky covered here: the coverage, more where the weather gathers clouds. The
    // weather's sway fades as the coverage nears full, so an overcast sky closes everywhere
    float sway = CLOUD_GATHER * (1.0 - layer.shape.z * layer.shape.z);
    float cover = clamp(layer.shape.z + (weather.r - 0.5) * sway, 0.0, 1.0);
    if (cover <= 0.0) {
        return 0.0;
    }
    float tall = mix(0.3, 1.0, weather.g);
    float profile = smoothstep(0.0, 0.08, f) * (1.0 - smoothstep(0.55 * tall, tall, f));
    if (profile <= 0.0) {
        return 0.0;
    }
    vec4 shape = textureLod(cloudShapeNoise, q / CLOUD_SHAPE_TILE, 0.0);
    float billows = clamp((dot(shape.gba, vec3(0.625, 0.25, 0.125)) - CLOUD_BILLOWS_LOW)
        / (CLOUD_BILLOWS_HIGH - CLOUD_BILLOWS_LOW), 0.0, 1.0);
    float base = clamp(cloudRemap(shape.r, billows - 1.0, 1.0, 0.0, 1.0), 0.0, 1.0) * profile;
    // Kept above a threshold that leaves about the cover's share of columns of the layer clouded,
    // fitted to the noise, all of it at full cover
    float threshold = CLOUD_THRESHOLD - CLOUD_THRESHOLD_SLOPE * cover
        - CLOUD_OVERCAST * pow(cover, 6.0);
    base = clamp(cloudRemap(base, threshold, 1.0, 0.0, 1.0), 0.0, 1.0);
    if (detailed && base > 0.0) {
        vec3 detail = textureLod(cloudDetailNoise, q / CLOUD_DETAIL_TILE, 0.0).rgb;
        float erosion = dot(detail, vec3(0.625, 0.25, 0.125));
        // Wispy at the bases, billowing higher up
        float modifier = mix(erosion, 1.0 - erosion, clamp(f * 10.0, 0.0, 1.0));
        base = clamp(cloudRemap(base, modifier * 0.35, 1.0, 0.0, 1.0), 0.0, 1.0);
    }
    return base * layer.shape.w;
}

float cloudHenyeyGreenstein(float cosTheta, float g)
{
    float g2 = g * g;
    return (1.0 - g2) / (4.0 * ATMOSPHERE_PI * pow(max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4), 1.5));
}

// The share of light sent on at an angle, its lobes' eccentricity scaled
float cloudPhase(float cosTheta, float eccentricity)
{
    return mix(cloudHenyeyGreenstein(cosTheta, CLOUD_FORWARD * eccentricity),
        cloudHenyeyGreenstein(cosTheta, CLOUD_BACK * eccentricity), CLOUD_BACK_SHARE);
}

// The optical depth toward the sun from a point in the layer, through the layer's shapes, a few
// steps spaced wider as they go
float cloudSunDepth(CloudLayer layer, vec3 p, float height, vec3 toSun, int steps)
{
    float reach = min((layer.shape.y - height) / max(toSun.y, 0.05), CLOUD_SUN_REACH);
    if (reach <= 0.0) {
        return 0.0;
    }
    float depth = 0.0;
    float last = 0.0;
    for (int i = 0; i < steps; ++i) {
        float s = (float(i) + 1.0) / float(steps);
        float t = reach * s * s;
        float middle = 0.5 * (last + t);
        vec3 at = p + toSun * middle;
        depth += cloudDensity(layer, at, cloudHeight(layer, at), false) * (t - last);
        last = t;
    }
    return depth;
}

// The light a point in the layer sends back along a ray per unit of its extinction: the sun's,
// through the atmosphere and the cloud toward it, and the sky's from all around, the bottom's
// darker than the top's. cosTheta is between the ray's way on and toward the sun.
vec3 cloudSource(CloudLayer layer, vec3 p, float height, vec3 toSun, float cosTheta, vec3 sun,
    vec3 ambientTop, vec3 ambientBottom, int sunSteps)
{
    float depth = cloudSunDepth(layer, p, height, toSun, sunSteps);
    // Through the air, and none once the planet hides the sun: the table doesn't know the ground
    float r = BOTTOM_RADIUS + max(height, 0.0) * 1e-3;
    vec3 sunAt = distanceToGround(r, toSun.y) < 0.0 ? sun * sunTransmittance(r, toSun.y) : vec3(0.0);
    float scattered = 0.0;
    float share = 1.0;
    float extinction = 1.0;
    float eccentricity = 1.0;
    for (int octave = 0; octave < CLOUD_OCTAVES; ++octave) {
        scattered += share * cloudPhase(cosTheta, eccentricity) * exp(-extinction * depth);
        share *= CLOUD_OCTAVE_SHARE;
        extinction *= CLOUD_OCTAVE_EXTINCTION;
        eccentricity *= CLOUD_OCTAVE_ECCENTRICITY;
    }
    // What diffuses through from the sun, spread evenly by then, once there is cloud to scatter it
    scattered += (1.0 - exp(-depth))
        / (1.0 + 0.75 * (1.0 - CLOUD_DROPLET_ANISOTROPY) * depth) / (4.0 * ATMOSPHERE_PI);
    float f = clamp(cloudFraction(layer, height), 0.0, 1.0);
    return sunAt * scattered + mix(ambientBottom, ambientTop, f);
}

// The nearest distance past 0 at which a ray from the camera, climbing by s a meter, reaches a
// height, the planet curving away by d^2 / 2R; below 0 if it never does
float cloudReach(float cameraHeight, float s, float target)
{
    float curve = (1.0 - s * s) / (2.0 * CLOUD_PLANET_RADIUS);
    float k = cameraHeight - target;
    float discriminant = s * s - 4.0 * curve * k;
    if (discriminant < 0.0) {
        return -1.0;
    }
    float q = -0.5 * (s + (s >= 0.0 ? 1.0 : -1.0) * sqrt(discriminant));
    float t1 = abs(curve) > 1e-12 ? q / curve : -1.0;
    float t2 = abs(q) > 1e-12 ? k / q : -1.0;
    float near = min(t1, t2);
    float far = max(t1, t2);
    return near > 0.0 ? near : far;
}

// Where a ray from the camera is in the layer: from x to y meters along it, empty if y <= x
vec2 cloudSpan(CloudLayer layer, vec3 direction)
{
    float camera = layer.noiseOffset.w;
    float s = direction.y;
    float toBottom = cloudReach(camera, s, layer.shape.x);
    float toTop = cloudReach(camera, s, layer.shape.y);
    vec2 span;
    if (camera < layer.shape.x) {
        span = vec2(toBottom, toTop);
    } else if (camera <= layer.shape.y) {
        span = vec2(0.0, toTop > 0.0 && toBottom > 0.0 ? min(toTop, toBottom) : max(toTop, toBottom));
    } else {
        span = vec2(toTop, toBottom > 0.0 ? toBottom : -1.0);
    }
    if (span.x < 0.0 || span.y <= span.x) {
        return vec2(0.0, -1.0);
    }
    span.y = min(span.y, span.x + CLOUD_MAX_DISTANCE);
    return span;
}

// The clouds along a ray from the camera between two distances: the light they send back along
// it in rgb and how much of what is behind gets through in a, in steps jittered by a number from 0
// to 1, each step lit by sunSteps toward the sun. The air between dims them toward the sky behind:
// the light by the air's transmittance, and the sky shows through as much as the air hides them.
vec4 cloudMarch(CloudLayer layer, vec3 direction, vec2 span, int steps, float jitter,
    vec3 toSun, vec3 sun, vec3 ambientTop, vec3 ambientBottom, bool detailed, int sunSteps)
{
    if (span.y <= span.x) {
        return vec4(0.0, 0.0, 0.0, 1.0);
    }
    float dt = (span.y - span.x) / float(steps);
    float cosTheta = dot(direction, toSun);
    vec3 light = vec3(0.0);
    float through = 1.0;
    // Where the clouds are, by how much they hide, for the air in front of them
    float seen = 0.0;
    float hidden = 0.0;
    for (int i = 0; i < steps; ++i) {
        float t = span.x + (float(i) + jitter) * dt;
        vec3 p = direction * t;
        float height = cloudHeight(layer, p);
        float density = cloudDensity(layer, p, height, detailed);
        if (density <= 0.0) {
            continue;
        }
        vec3 source = cloudSource(layer, p, height, toSun, cosTheta, sun, ambientTop,
            ambientBottom, sunSteps);
        float stepThrough = exp(-density * dt);
        light += through * source * (1.0 - stepThrough);
        seen += t * through * (1.0 - stepThrough);
        hidden += through * (1.0 - stepThrough);
        through *= stepThrough;
        if (through < CLOUD_OPAQUE) {
            through = 0.0;
            break;
        }
    }
    if (hidden <= 0.0) {
        return vec4(0.0, 0.0, 0.0, 1.0);
    }
    // The air's haze and molecules between, at the clouds' height, by their weighted distance
    float distance = seen / hidden * 1e-3;
    float height = max(cloudHeight(layer, direction * (seen / hidden)), 0.0) * 1e-3;
    float air = (dot(RAYLEIGH_SCATTERING, vec3(1.0 / 3.0)) * exp(-height / RAYLEIGH_HEIGHT)
        + MIE_EXTINCTION * exp(-height / MIE_HEIGHT)) * distance;
    float airThrough = exp(-air);
    return vec4(light * airThrough, 1.0 - (1.0 - through) * airThrough);
}

#endif
