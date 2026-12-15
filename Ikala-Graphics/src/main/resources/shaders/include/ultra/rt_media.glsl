#ifndef RT_MEDIA_GLSL
#define RT_MEDIA_GLSL

// What the media along a traced ray do to the light it brings back, for Ultra quality: reflections,
// refraction and bounced light cross the same fog, haze, smoke and medium volumes the camera sees
// through, so a far shore mirrored in a lake fades as the real one does. The froxels only cover
// what the camera sees, so rays work their media out themselves: the scene's height fog and the
// air's haze in closed form along the whole ray, and each medium the ray's box test finds (see
// MediaGeometry) by its own depth along it, see rtMediumDepth.
//
// Light is gathered as the fog volume's slices are (FogMath.integrate), energy conserving, but over
// the whole ray at once: the light is T times the light at the end plus (1 - T) times the media's
// own light per unit of optical depth, averaged over them by depth. That needs no order among the
// media, which a ray query doesn't give, and is exact for one medium of even light. Each medium is
// lit at one point, as a froxel is: the sun through the shadow cascades there (the sky map stands in
// past them), with its phase and light scattered more than once in it, the sky's light dimmed under
// cover, and its own glow. FogMath.heightFogDepth has the fog's depth in Java, with tests.
//
// Include after lighting.glsl, with the occupancy and environment sets, and rt_scene.glsl.

#include "atmosphere.glsl"

// What the media along a ray add: the light they send back along it, and how much of the light at
// its end gets through
struct RtMediaSeen {
    vec3 light;
    float through;
};

// Kilometers to meters, for the atmosphere's coefficients
const float RT_MEDIA_PER_KILOMETER = 1e-3;
// The longest the fog's own shade toward the sun is worked out over, and how high the sun must be
// for the fog's fall off to bound it, as fog_inject_main.glsl has them
const float RT_MEDIA_SUN_PATH = 100.0;
const float RT_MEDIA_LOW_SUN = 0.01;
// Optical depth over which half the light a thick medium sends back comes from, ln 2
const float RT_MEDIA_HALF_DEPTH = 0.693147;
const vec3 RT_MEDIA_UP = vec3(0.0, 1.0, 0.0);
// A ball's optical depth through its middle over its middle density and radius,
// ParticleMath.SPHERE_PROFILE_LENGTH
const float RT_BALL_ACROSS = 16.0 / 15.0;
// How far toward the sun the media grid's smoke is marched for its own shade, in meters
const float RT_GRID_SUN_REACH = 32.0;

// How far a ray that hits nothing crosses media: the fog volume's far end, the view distance
float rtMediaReach()
{
    return sliceDepth(float(SLICES), fog.logScale);
}

// The optical depth of height fog along a ray: even at and below its base height, thinning by e
// every 1 / falloff meters above it; from a height, climbing by dy a meter along the ray, over a
// length. See FogMath.heightFogDepth.
float rtHeightFogDepth(float y0, float dy, float len, float density, float falloff, float base)
{
    if (len <= 0.0 || density <= 0.0) {
        return 0.0;
    }
    if (falloff <= 0.0) {
        return density * len;
    }
    if (abs(dy) < 1e-5) {
        return density * exp(-falloff * max(0.0, y0 - base)) * len;
    }
    // Where it crosses the base height, and which part of it lies above
    float crossing = clamp((base - y0) / dy, 0.0, len);
    float below = dy > 0.0 ? crossing : len - crossing;
    float aboveStart = dy > 0.0 ? crossing : 0.0;
    float aboveEnd = dy > 0.0 ? len : crossing;
    float above = 0.0;
    if (aboveEnd > aboveStart) {
        float rate = falloff * dy;
        float startHeight = y0 + aboveStart * dy;
        above = density * exp(-falloff * max(0.0, startHeight - base))
            * (1.0 - exp(-rate * (aboveEnd - aboveStart))) / rate;
    }
    return density * below + above;
}

// How much of the sun reaches a point in the media: the shadow cascades, and past them the sky map
float rtMediaSunVisible(vec3 point)
{
    vec3 viewPosition = transpose(mat3(invViewMatrix)) * point;
    float visible = sunVisibility(viewPosition, point, vec3(0.0));
    if (-viewPosition.z >= -cascadeShadowSplits[NUM_CASCADES - 1].splitDistance) {
        visible = min(visible, skyVisibility(point, RT_MEDIA_UP));
    }
    return visible;
}

// The sky's average light, as the fog volume takes it, before cover dims it
vec3 rtMediaAmbient()
{
    return environmentEnabled != 0 && environmentScale.w > 0.5
        ? environmentScale.rgb * environmentAverage() + glowAverage()
        : ambientLight.color * ambientLight.intensity;
}

// The light a medium sends back along a ray per unit of its optical depth, lit at a point inside
// it: the sun, the sky and its glow, as fog_inject_main.glsl lights a froxel in it. cosTheta is
// between the sun's light's way and the way back along the ray. A shader defining
// RT_MEDIA_NO_EMISSION leaves the glow out: the diffuse light's rays, which the glowing media's
// stand-in lights already light directly (see MediumLights).
vec3 rtMediumSource(MediumVolume medium, vec3 point, vec3 toSun, float cosTheta, vec3 sun,
    vec3 ambient)
{
    vec3 albedo = medium.albedoDensity.rgb;
    float average = dot(albedo, vec3(1.0 / 3.0));
    vec3 offset = point - medium.centerShape.xyz;
    int shape = int(medium.centerShape.w);
    float towardSun;
    float sheltered;
    float thickness;
    if (shape == SHAPE_BALL) {
        float radius = medium.halfSizeEdge.x;
        float density = medium.albedoDensity.w;
        towardSun = rtBallDepth(density, radius, -offset, toSun, 0.0, 2.0 * radius);
        float fromMiddle = length(offset);
        sheltered = fromMiddle > 1e-4
            ? rtBallDepth(density, radius, -offset, offset / fromMiddle, 0.0, radius) : towardSun;
        thickness = density * RT_BALL_ACROSS * radius;
    } else {
        vec3 local = rotateBy(medium.toLocal, offset);
        vec3 size = medium.halfSizeEdge.xyz;
        float mean = medium.albedoDensity.w * (1.0 - 0.5 * medium.noiseOffsetStrength.w);
        towardSun = mean * shapeChord(shape, local, rotateBy(medium.toLocal, toSun), size);
        sheltered = mean * max(0.0, -shapeDistance(shape, local, size));
        thickness = mean * (shape == SHAPE_BOX ? min(size.x, min(size.y, size.z)) : size.x);
    }
    vec3 sunAt = sun * rtMediaSunVisible(point);
    vec3 ambientAt = ambient * mix(skyLightFloor, 1.0, skyVisibility(point, RT_MEDIA_UP));
    vec3 scattered = albedo * (sunAt * multipleScattering(towardSun, thickness, cosTheta,
            medium.phase.x, average) + ambientAt * ambientScattering(sheltered, thickness, average));
#ifdef RT_MEDIA_NO_EMISSION
    return scattered;
#else
    return scattered + (shape == SHAPE_BALL ? vec3(0.0) : medium.emissionNoiseScale.rgb);
#endif
}

// The media along a ray from origin over tMax meters, see above; u from 0 to 1 shifts where noisy
// media are sampled
RtMediaSeen rtMediaAlong(RtGeometry geometry, vec3 origin, vec3 direction, float tMax, float u)
{
    RtMediaSeen seen;
    seen.light = vec3(0.0);
    seen.through = 1.0;
    if ((fog.enabled & FOG_ENABLED) == 0 || tMax <= 0.0) {
        return seen;
    }
    vec3 toSun = normalize(mat3(invViewMatrix) * -directionalLight.direction);
    float cosTheta = dot(toSun, direction);
    vec3 sun = directionalLight.color * directionalLight.intensity;
    vec3 ambient = rtMediaAmbient();
    float depth = 0.0;
    // Each medium's light per unit of optical depth times its depth
    vec3 weighted = vec3(0.0);

    // The scene's fog and the air's haze, along the whole ray
    float fogDepth = (fog.enabled & FOG_GLOBAL) != 0
        ? rtHeightFogDepth(origin.y, direction.y, tMax, fog.density, fog.shape.x, fog.shape.y)
        : 0.0;
    vec3 rayleigh = RAYLEIGH_SCATTERING * RT_MEDIA_PER_KILOMETER;
    float mie = MIE_SCATTERING * RT_MEDIA_PER_KILOMETER;
    float hazeDepth = (fog.enabled & FOG_HAZE) != 0
        ? (dot(rayleigh, vec3(1.0 / 3.0)) + MIE_EXTINCTION * RT_MEDIA_PER_KILOMETER) * tMax
        : 0.0;
    float spread = fogDepth + hazeDepth;
    if (spread > 0.0) {
        // Lit where most of the light it sends back comes from: halfway, or nearer where it's thick
        float at = min(0.5 * tMax, RT_MEDIA_HALF_DEPTH * tMax / spread);
        vec3 point = origin + direction * at;
        vec3 sunAt = sun * rtMediaSunVisible(point);
        vec3 ambientAt = ambient * mix(skyLightFloor, 1.0, skyVisibility(point, RT_MEDIA_UP));
        if (fogDepth > 0.0) {
            float density = fog.density * exp(-fog.shape.x * max(0.0, point.y - fog.shape.y));
            float sunPath = fog.shape.x > 0.0 && toSun.y > RT_MEDIA_LOW_SUN
                ? min(1.0 / (fog.shape.x * toSun.y), RT_MEDIA_SUN_PATH)
                : RT_MEDIA_SUN_PATH;
            float towardSun = density * sunPath;
            float albedo = dot(fog.color, vec3(1.0 / 3.0));
            weighted += fog.color * (sunAt * multipleScattering(towardSun, towardSun, cosTheta,
                fog.shape.z, albedo) + ambientAt) * fogDepth;
            depth += fogDepth;
        }
        if (hazeDepth > 0.0) {
            weighted += (sunAt * (rayleigh * rayleighPhase(cosTheta) + mie * miePhase(cosTheta))
                + (rayleigh + mie) * ambientAt) * tMax;
            depth += hazeDepth;
        }
    }

    // The media the ray's boxes find
    uvec2 mediaAddress = RtExtras(geometry.extras).media;
    if (any(notEqual(mediaAddress, uvec2(0)))) {
        RtMedia media = RtMedia(mediaAddress);
        rayQueryEXT query;
        rayQueryInitializeEXT(query, accelerationStructureEXT(geometry.topLevel),
            gl_RayFlagsNoneEXT, RT_MASK_MEDIA, origin, 0.0, direction, tMax);
        while (rayQueryProceedEXT(query)) {
            if (rayQueryGetIntersectionTypeEXT(query, false)
                    != gl_RayQueryCandidateIntersectionAABBEXT) {
                continue;
            }
            MediumVolume medium = media.media[rayQueryGetIntersectionPrimitiveIndexEXT(query, false)];
            vec2 span;
            float crossed = rtMediumDepth(medium, origin, direction, 0.0, tMax, u, span);
            if (crossed <= 0.0) {
                continue;
            }
            vec3 point = origin + direction * (0.5 * (span.x + span.y));
            weighted += rtMediumSource(medium, point, toSun, cosTheta, sun, ambient) * crossed;
            depth += crossed;
        }
    }

    // The media grid's smoke, lit as one medium at the middle of what the ray crosses by depth,
    // shaded toward the sun by the grid's smoke from there
    uvec2 gridAddress = RtExtras(geometry.extras).grid;
    if (any(notEqual(gridAddress, uvec2(0)))) {
        vec3 gathered;
        float crossed = rtGridMarch(RtGrid(gridAddress), origin, direction, tMax, u, true,
            gathered);
        if (crossed > 0.0) {
            vec3 point = origin + direction * (gathered.z / crossed);
            float albedo = gathered.x / crossed;
            float anisotropy = 2.0 * gathered.y / crossed - 1.0;
            float towardSun = rtGridDepth(geometry, point, toSun, RT_GRID_SUN_REACH, u);
            float thickness = 0.5 * (crossed + towardSun);
            float sheltered = 0.5 * min(crossed, towardSun);
            vec3 sunAt = sun * rtMediaSunVisible(point);
            vec3 ambientAt = ambient * mix(skyLightFloor, 1.0, skyVisibility(point, RT_MEDIA_UP));
            weighted += albedo * (sunAt * multipleScattering(towardSun, thickness, cosTheta,
                anisotropy, albedo) + ambientAt * ambientScattering(sheltered, thickness, albedo))
                * crossed;
            depth += crossed;
        }
    }
    if (depth > 0.0) {
        seen.through = exp(-depth);
        seen.light = (1.0 - seen.through) * weighted / depth;
    }
    return seen;
}

// A ray's light seen through the media along it, from origin to a hit t meters along, or, with t
// below 0, to the view distance
vec3 rtThroughMedia(RtGeometry geometry, vec3 radiance, vec3 origin, vec3 direction, float t)
{
    RtMediaSeen seen = rtMediaAlong(geometry, origin, direction, t < 0.0 ? rtMediaReach() : t,
        rtMediaJitter(origin, direction));
    return radiance * seen.through + seen.light;
}

#endif
