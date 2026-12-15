#ifndef FOG_INJECT_MAIN_GLSL
#define FOG_INJECT_MAIN_GLSL

// Fills the fog volume's froxels, one thread each: the media at the froxel's middle, its extinction
// per meter, and the light they scatter toward the camera per meter, from the sun through its
// shadow cascades, the sky dimmed under cover, and the point lights and spotlights of the froxel's
// light cluster through their shadow maps. See fog.glsl and FogMath.
//
// The media are the scene's fog, thick at and below its base height and thinning above it; the
// medium volumes plugins placed, shapes with soft edges and drifting noise, like smoke; and, with a
// physical sky, the air and haze it is made of at sea level, so far land fades into the sky. The
// fog and the volumes shade themselves, worked out for each shape and for the fog's fall off with
// height rather than marched: the sun's light reaching a point is dimmed by what of them lies toward
// the sun, with the light scattered more than once on its way (see multipleScattering), and the
// sky's, which comes from all around, by how deep inside each volume the point is. Extinction is
// kept by color, so a medium can turn what is seen through it, as water does; the fog, the volumes
// and the air stop every color alike, the air's averaged over its colors, its own color coming from
// the light it scatters.

// The light stage's sets, see LightRender
#define OCCUPANCY_SET 2
#define ENVIRONMENT_SET 3
#include "lighting.glsl"
#include "atmosphere.glsl"
#include "clouds.glsl"
#include "fog.glsl"
#include "media_shapes.glsl"
#include "water_optics.glsl"
#include "water_map.glsl"
#ifdef FOG_TRACED
#include "ultra/rt_scene.glsl"
#include "ultra/ultra_gbuffer.glsl"
#include "ultra/radiance_cache.glsl"
#include "ultra/rt_shade.glsl"
#endif

layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer MediaList {
    uint mediumCount;
    // Nonzero if volumetric particles were splatted into the froxels this frame, see
    // particle_froxel.comp, and where their values are
    uint particleFroxels;
    uvec2 particleFroxelAddress;
    // Where the water around the camera is, see WaterVolume, or 0 for none
    uvec2 waterAddress;
    uvec2 unused;
    MediumVolume media[];
};


// Which way water scatters light: strongly onward, its Henyey-Greenstein g for the 1.8% Petzold's
// particles send back
const float WATER_ANISOTROPY = 0.92;
// The share of the sky's light a calm surface reflects, averaged over the sky
const float WATER_SKY_REFLECTANCE = 0.066;

// What volumetric particles left in each froxel: density, scattering by color, the optical depth
// out to their edge, scattering times anisotropy, the optical depth through them toward the sun,
// and their optical depth across through their middles, in fixed point
layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer ParticleFroxels {
    uint particleValues[];
};

// Values per froxel and their fixed point scale, ParticleMath.FROXEL_CHANNELS and FROXEL_SCALE
const uint PARTICLE_CHANNELS = 8;
const float PARTICLE_SCALE = 65536.0;

// This frame's media's light, per froxel, blended with the frames before's, see FogVolume, and
// their extinction by color, likewise
layout(set = 4, binding = 0, rgba16f) uniform restrict writeonly image3D media;
layout(set = 4, binding = 1) uniform sampler3D history;
layout(set = 4, binding = 2, rgba16f) uniform restrict writeonly image3D mediaExtinction;
layout(set = 4, binding = 3) uniform sampler3D historyExtinction;

layout(push_constant) uniform Constants {
    // From this frame's render space to last frame's view space
    mat4 toPreviousView;
    // Last frame's projection's m00, m11, m20 and m21, without jitter
    vec4 previousProjection;
    // How many tiles across and down this frame's volume holds
    uvec2 tiles;
    // The drawn area, in pixels
    vec2 screenSize;
    // Where this frame samples each froxel: across, down and in depth, -0.5 to 0.5 of its size
    vec3 jitter;
    // How much of the frames before each froxel keeps, 0 for none
    float historyWeight;
    // Last frame's slices' log scale
    float previousLogScale;
    // This frame's medium volumes
    MediaList mediaList;
#ifdef FOG_TRACED
    // The scene, for shadow rays
    RtGeometry geometry;
#endif
};

// Straight up, in render space
const vec3 UP = vec3(0.0, 1.0, 0.0);
#ifdef FOG_TRACED
// How far a shadow ray toward the sun reaches, in meters
const float TRACED_SUN_REACH = 512.0;
// How far below the horizon the sun's middle may be and still light the fog, its sine
const float SUN_BELOW = 0.01;
// How far short of a light its shadow rays stop, in meters, so the block it sits in doesn't hide it
const float LIGHT_CLEARANCE = 0.12;

// How far the rays for the light from all around reach, in meters: past it, the sky
const float AMBIENT_REACH = 64.0;
// How many lights without a shadow map each froxel traces a ray toward
const uint PICKS = 2u;
// How blurred the sky those rays see is, as a surface that rough reflects it
const float AMBIENT_SKY_ROUGHNESS = 0.5;

// A 32 bit hash (PCG, as Jarzynski and Olano 2020 recommend)
uint fogHash(uint value)
{
    uint state = value * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

// The light reaching a point from one way: the sky's where a ray that way hits nothing, else what
// the surface it hits gives off, from the radiance cache where it has it, as the traced diffuse
// light's bounces read it, else its color under the sky as open as the sky map says and its glow
vec3 lightAlong(vec3 origin, vec3 direction)
{
    RtHit hit = rtClosestHit(geometry, origin, direction, AMBIENT_REACH, RT_MASK_SHADED);
    if (hit.t < 0.0) {
        return rtSkyRadiance(direction, AMBIENT_SKY_ROUGHNESS);
    }
    vec3 at = origin + direction * hit.t;
    uvec2 cacheAddress = RtExtras(geometry.extras).radianceCache;
    if (any(notEqual(cacheAddress, uvec2(0)))) {
        vec4 held = rcLookup(RcCells(cacheAddress), at, hit.normal, cameraCell.xyz,
            cameraFraction.xyz);
        if (held.a > 0.0) {
            return rtClampRadiance(held.rgb);
        }
    }
    Material material = materials[hit.material];
    return rtClampRadiance(material.average.rgb * hit.tint * (1.0 - material.averageMetallic)
        * rtSkyIrradiance(hit.normal) * skyVisibility(at, hit.normal) + material.emissive);
}
#endif
// Kilometers to meters, for the atmosphere's coefficients
const float PER_KILOMETER = 1e-3;
// The longest the fog's own shade toward the sun is worked out over, in meters: even fog stretches
// forever, and would hide the sun entirely
const float SUN_PATH = 100.0;
// How far the sun must be above the horizon for the fog's fall off to bound its shade
const float LOW_SUN = 0.01;

void main() {
    uvec3 froxel = gl_GlobalInvocationID;
    if (any(greaterThanEqual(froxel.xy, tiles)) || froxel.z >= SLICES) {
        return;
    }
    // A point in the froxel, a different one each frame, which the frames before average over
    vec2 screen = min((vec2(froxel.xy) + 0.5 + jitter.xy) * float(FOG_TILE), screenSize) / screenSize;
    float depth = sliceDepth(float(froxel.z) + 0.5 + jitter.z, fog.logScale);
    // Along the pixel's ray to that depth, as lights.frag rebuilds points: y flipped back
    vec4 far = invProjectionMatrix * vec4(screen.x * 2.0 - 1.0, 1.0 - screen.y * 2.0, 1.0, 1.0);
    vec3 ray = far.xyz / far.w;
    vec3 viewPosition = ray * (depth / -ray.z);
    vec3 renderPosition = (invViewMatrix * vec4(viewPosition, 1.0)).xyz;
    // Toward the camera, which is at render space's origin
    vec3 toCamera = normalize(-renderPosition);

    float extinction = 0.0;
    // The light scattered toward the camera per meter, by what scatters it
    vec3 scattered = vec3(0.0);
    // What scatters light from the sun, the sky and the lights alike, and what gives off its own
    vec3 scattering = vec3(0.0);
    vec3 emitted = vec3(0.0);
    // The optical depth of the fog and the volumes toward the sun, and to the nearest way out of the
    // volumes, which stands in for the sky's light from all around
    float towardSun = 0.0;
    float sheltered = 0.0;
    // How much deeper the way back through the volumes is than the nearest way out: the sky's light
    // comes from all around, about half of it the near way and half the far
    float behind = 0.0;
    // The optical thickness of the media around here, across each, for multiple scattering
    float thickness = 0.0;
    // The anisotropies of what scatters here, weighted by how much each scatters
    float weightedAnisotropy = 0.0;

    vec3 renderSun = normalize((invViewMatrix * vec4(-directionalLight.direction, 0.0)).xyz);
    // From the sun's direction of travel to the camera
    float cosTheta = dot(-renderSun, toCamera);
    float shadowDistance = -cascadeShadowSplits[NUM_CASCADES - 1].splitDistance;
    // The maps alone: the clouds' shadow is worked in below
    float sunVisible = sunMapVisibility(viewPosition, renderPosition, vec3(0.0));
    float sky = skyVisibility(renderPosition, UP);
    if (depth >= shadowDistance) {
#ifdef FOG_TRACED
        // Past the cascades, a shadow ray, from the sun's middle: the fog averages its edge away.
        // It is dimmed by the media it crosses, but not those this is in, which shade it below,
        // nor the media grid's smoke, see gridSunward.
        sunVisible = renderSun.y > -SUN_BELOW
            ? rtVisibility(geometry, renderPosition, renderSun, TRACED_SUN_REACH, RT_MASK_SHADOW,
                true, false)
            : 0.0;
#else
        // Past the cascades, the sky map stands in for the sun's shadow
        sunVisible = min(sunVisible, sky);
#endif
    }
#ifdef FOG_TRACED
    else if (sunVisible > 0.0) {
        // Within them the maps shade it, and a ray through the media alone dims it, as above:
        // Ultra leaves smoke out of the maps, see MediaGeometry
        sunVisible *= rtVisibility(geometry, renderPosition, renderSun, TRACED_SUN_REACH,
            RT_MASK_MEDIA, true, false);
    }
    // The media grid's smoke toward the sun, this froxel's own included: it shades the light as
    // the balls this is in do, scattered onward through it, in place of those balls' own depth
    float gridSunward = sunVisible > 0.0
        ? rtGridDepth(geometry, renderPosition, renderSun, TRACED_SUN_REACH,
            float(fogHash(froxel.x + fogHash(froxel.y + fogHash(froxel.z
                + fogHash(floatBitsToUint(jitter.x)))))) * (1.0 / 4294967296.0))
        : 0.0;
    bool gridSmoke = any(notEqual(RtExtras(geometry.extras).grid, uvec2(0)));
#endif

    vec3 sun = directionalLight.color * directionalLight.intensity * sunVisible;
    // Tinted by any glass on its way, for colored shafts, and dimmed by smoke, both from the
    // translucent maps; applied once the smoke here is known, see below
    vec3 sunThrough = sunVisible > 0.0
        ? sunTransmittance(viewPosition, renderPosition, vec3(0.0), true) : vec3(1.0);
    // The optical depth toward the sun through the balls of smoke this is in, worked out exactly
    // for them; the maps hold those balls too
    float ownSunward = 0.0;
    // The sky's average light, which for the skybox is the ambient light, and for the physical sky
    // follows the sun, dimmed under cover
    vec3 ambient = environmentEnabled != 0 && environmentScale.w > 0.5
        ? environmentScale.rgb * environmentAverage() + glowAverage()
        : ambientLight.color * ambientLight.intensity;
#ifndef FOG_TRACED
    ambient *= mix(skyLightFloor, 1.0, sky);
#endif

    if ((fog.enabled & FOG_GLOBAL) != 0) {
        float density = fog.density * exp(-fog.shape.x * max(0.0, renderPosition.y - fog.shape.y));
        extinction += density;
        scattering += density * fog.color;
        weightedAnisotropy += density * dot(fog.color, vec3(1.0 / 3.0)) * fog.shape.z;
        // Fog falling off with height thins out toward a high sun: e^-(falloff h) integrates to
        // the density over falloff times how fast the ray climbs
        float sunPath = fog.shape.x > 0.0 && renderSun.y > LOW_SUN
            ? min(1.0 / (fog.shape.x * renderSun.y), SUN_PATH)
            : SUN_PATH;
        towardSun += density * sunPath;
        thickness += density * sunPath;
    }
    uint mediumCount = mediaList.mediumCount;
    for (uint i = 0; i < mediumCount; ++i) {
        MediumVolume medium = mediaList.media[i];
        vec3 offset = renderPosition - medium.centerShape.xyz;
        vec3 local = rotateBy(medium.toLocal, offset);
        int shape = int(medium.centerShape.w);
        float distance = shapeDistance(shape, local, medium.halfSizeEdge.xyz);
        float inside = edgeWeight(distance, medium.halfSizeEdge.w);
        if (inside <= 0.0) {
            continue;
        }
        // Broken up by noise fixed in the world, drifting with the wind
        float strength = medium.noiseOffsetStrength.w;
        float noise = mediumNoise(offset / medium.emissionNoiseScale.w + medium.noiseOffsetStrength.xyz
            / medium.emissionNoiseScale.w);
        float density = medium.albedoDensity.w * inside * (1.0 - strength * (1.0 - noise));
        extinction += density;
        scattering += density * medium.albedoDensity.rgb;
        weightedAnisotropy += density * dot(medium.albedoDensity.rgb, vec3(1.0 / 3.0))
            * medium.phase.x;
        emitted += density * medium.emissionNoiseScale.rgb;
        // Its shade, from its average density toward the sun and to its nearest edge
        float average = medium.albedoDensity.w * (1.0 - 0.5 * strength);
        towardSun += average * shapeChord(shape, local, rotateBy(medium.toLocal, renderSun),
            medium.halfSizeEdge.xyz);
        sheltered += average * max(0.0, -distance);
        vec3 size = medium.halfSizeEdge.xyz;
        float across = shape == SHAPE_BOX ? min(size.x, min(size.y, size.z)) : size.x;
        thickness += inside * average * across;
    }
    // Volumetric particles' smoke, shaded by how deep in their balls this is
    if (mediaList.particleFroxels != 0u) {
        ParticleFroxels particles = ParticleFroxels(mediaList.particleFroxelAddress);
        uint base = ((froxel.z * tiles.y + froxel.y) * tiles.x + froxel.x) * PARTICLE_CHANNELS;
        float density = float(particles.particleValues[base]) / PARTICLE_SCALE;
        if (density > 0.0) {
            vec3 particleScattering = vec3(particles.particleValues[base + 1],
                particles.particleValues[base + 2], particles.particleValues[base + 3])
                / PARTICLE_SCALE;
            float shade = float(particles.particleValues[base + 4]) / PARTICLE_SCALE;
            float share = float(particles.particleValues[base + 5]) / PARTICLE_SCALE;
            float sunward = float(particles.particleValues[base + 6]) / PARTICLE_SCALE;
            float across = float(particles.particleValues[base + 7]) / PARTICLE_SCALE;
            extinction += density;
            scattering += particleScattering;
            // The sky's light comes in from the nearest edge of the balls and from the far side
            // through their middles, the sun's through them toward it
#ifdef FOG_TRACED
            // With the grid, its march has the balls' depth toward the sun instead
            towardSun += gridSmoke ? 0.0 : sunward;
#else
            towardSun += sunward;
#endif
            ownSunward += sunward;
            sheltered += shade;
            behind += max(0.0, across - 2.0 * shade);
            thickness += across;
            weightedAnisotropy += 2.0 * share - dot(particleScattering, vec3(1.0 / 3.0));
        }
    }
    // The clouds, where the froxel is in their layer: as fog, lit through the clouds toward the sun
    // as the other media are, scattered onward through them. Elsewhere their shadow dims the sun.
    float cloudDepth = cloudShadowDepth(renderPosition);
    float cloud = 0.0;
    if (cloudsOn(clouds)) {
        float height = cloudHeight(clouds, renderPosition);
        if (height > clouds.shape.x && height < clouds.shape.y) {
            cloud = cloudDensity(clouds, renderPosition, height, true);
        }
    }
    if (cloud > 0.0) {
        extinction += cloud;
        scattering += vec3(cloud);
        weightedAnisotropy += cloud * CLOUD_ANISOTROPY;
        towardSun += cloudDepth;
        thickness = max(thickness, cloudDepth);
    } else {
        sun *= exp(-cloudDepth);
    }
#ifdef FOG_TRACED
    // The maps hold no smoke in Ultra; the ray saw the other media
    sun *= sunThrough;
    towardSun += gridSunward;
    thickness = max(thickness, gridSunward);
    if (any(greaterThan(scattering, vec3(0.0)))) {
        // The light from all around, from two rays a froxel a frame, one any way and one the
        // opposite way (so the ground and the sky each get one), which the frames average: the
        // sky's average light plus how much what those rays found differs from the sky those ways. In the open that is nothing, so open fog doesn't flicker and keeps the light
        // High gives it; under cover, the walls' light takes the sky's place, so fog in a hut
        // glows with the light its walls send back and a sealed cave's goes dark.
        uint seed = fogHash(froxel.x + fogHash(froxel.y + fogHash(froxel.z
            + fogHash(floatBitsToUint(jitter.y)))));
        float z = float(seed & 0xFFFFu) / 32768.0 - 1.0;
        float phi = float(seed >> 16) * (TAU / 65536.0);
        float across = sqrt(max(0.0, 1.0 - z * z));
        vec3 direction = vec3(across * cos(phi), z, across * sin(phi));
        vec3 differs = lightAlong(renderPosition, direction)
            - rtSkyRadiance(direction, AMBIENT_SKY_ROUGHNESS)
            + lightAlong(renderPosition, -direction)
            - rtSkyRadiance(-direction, AMBIENT_SKY_ROUGHNESS);
        ambient = max(ambient + 0.5 * differs, vec3(0.0));
    } else {
        ambient *= mix(skyLightFloor, 1.0, sky);
    }
#else
    // The maps' smoke counts only the other balls: the ones this is in are already in towardSun,
    // with the light they scatter onward
    sun *= min(sunThrough * exp(ownSunward), vec3(1.0));
#endif
    float scatteringAverage = dot(scattering, vec3(1.0 / 3.0));
    float albedo = extinction > 0.0 ? scatteringAverage / extinction : 0.0;
    float anisotropy = scatteringAverage > 0.0 ? weightedAnisotropy / scatteringAverage : 0.0;
    float fromSun = multipleScattering(towardSun, thickness, cosTheta, anisotropy, albedo);
    scattered += scattering
        * (sun * fromSun + ambient * 0.5 * (ambientScattering(sheltered, thickness, albedo)
            + ambientScattering(sheltered + behind, thickness, albedo))) + emitted;
    if ((fog.enabled & FOG_HAZE) != 0) {
        vec3 rayleigh = RAYLEIGH_SCATTERING * PER_KILOMETER;
        float mie = MIE_SCATTERING * PER_KILOMETER;
        extinction += dot(rayleigh, vec3(1.0 / 3.0)) + MIE_EXTINCTION * PER_KILOMETER;
        scattered += sun * (rayleigh * rayleighPhase(cosTheta) + mie * miePhase(cosTheta))
            + (rayleigh + mie) * ambient;
    }

    // Under water the medium is the water's alone: the air's fog and haze stop at its surface. The
    // sun's light comes in through the surface and down, bent toward straight down, dimmed along
    // its way; the light the water scatters on the way, and the sky's, come down as a diffuse glow
    // fading with depth
    bool underWater = false;
    vec3 waterExtinction = vec3(0.0);
    if (any(notEqual(mediaList.waterAddress, uvec2(0)))) {
        WaterMap map = WaterMap(mediaList.waterAddress);
        ivec2 cell = ivec2(floor(renderPosition.xz - map.cornerCamera.xy));
        if (all(greaterThanEqual(cell, ivec2(0))) && all(lessThan(cell, ivec2(map.size)))) {
            vec4 water = map.cells[cell.y * map.size + cell.x];
            float height = renderPosition.y + map.cornerCamera.z;
            if (water.w > 0.0 && height < water.x && height > water.y) {
                underWater = true;
                WaterBodyOptics body = map.bodies[int(water.z)];
                vec3 absorption = body.absorption.rgb;
                vec3 waterScattering = body.scattering.rgb;
                waterExtinction = absorption + waterScattering;
                float below = water.x - height;
                float cosSunDown = renderSun.y;
                vec3 sunIn = cosSunDown > 0.0 ? sun * (1.0 - waterFresnel(cosSunDown)) : vec3(0.0);
                float muSun = max(waterRefractedCosine(max(cosSunDown, 0.0)), LOW_SUN);
                vec3 direct = sunIn * exp(-waterExtinction * below / muSun);
                vec3 travel = refract(-renderSun, UP, 1.0 / WATER_INDEX);
                vec3 fading = (absorption + body.backscattering.rgb) / WATER_DOWNWELLING_COSINE;
                vec3 downwelling = (sunIn * max(cosSunDown, 0.0)
                    + 3.14159265359 * ambient * (1.0 - WATER_SKY_REFLECTANCE))
                    * exp(-fading * below);
                scattered = waterScattering * (direct * henyeyGreenstein(dot(travel, toCamera),
                    WATER_ANISOTROPY) + downwelling / (4.0 * 3.14159265359));
                scattering = waterScattering;
                anisotropy = WATER_ANISOTROPY;
            }
        }
    }

    // The lights that can reach the froxel's cluster
    if (any(greaterThan(scattering, vec3(0.0)))) {
#ifdef FOG_TRACED
        // The lights without a shadow map summed unshadowed, and two of them picked by their share
        // of that sum to trace shadow rays toward: the sum times what those rays see is, averaged
        // over frames, the light that gets through, as the ratio estimator lights surfaces. The
        // two picks come from one number and its half turn, so they spread over the lights
        vec3 unshadowed = vec3(0.0);
        float unshadowedWeight = 0.0;
        vec3 pickedDirection[PICKS];
        float pickedDistance[PICKS];
        float u[PICKS];
        u[0] = float(fogHash(froxel.x + fogHash(froxel.y + fogHash(froxel.z
            + floatBitsToUint(jitter.x))))) * (1.0 / 4294967296.0) * (1.0 / float(PICKS));
        for (uint pick = 0u; pick < PICKS; ++pick) {
            u[pick] = u[0] + float(pick) / float(PICKS);
            pickedDirection[pick] = vec3(0.0);
            pickedDistance[pick] = 0.0;
        }
#endif
        uint cluster = findCluster(screen, depth);
        uint count = clusterData[cluster];
        uint firstIndex = CLUSTER_COUNT + cluster * MAX_LIGHTS_PER_CLUSTER;
        for (uint i = 0; i < count; ++i) {
            Light light = lights[clusterData[firstIndex + i]];
            vec3 toLight = light.position - viewPosition;
            float distance = length(toLight);
            if (distance >= light.range) {
                continue;
            }
            toLight /= distance;
            float intensity = scaleIntensity(max(distance, lightRadius(light)), light.range)
                * light.intensity;
            if (light.type == LIGHT_TYPE_SPOT) {
                float spotAlpha = dot(-toLight, normalize(light.direction));
                if (spotAlpha <= light.cosOuter) {
                    continue;
                }
                float fadeWidth = light.cosInner - light.cosOuter;
                if (fadeWidth > 0.0) {
                    intensity *= clamp((spotAlpha - light.cosOuter) / fadeWidth, 0.0, 1.0);
                }
            }
            if (light.shadowMap >= 0) {
                intensity *= pointVisibility(light, renderPosition, vec3(0.0));
#ifdef FOG_TRACED
                // The map leaves smoke out with Ultra: a ray through the media alone sees it
                if (intensity > 0.0) {
                    intensity *= rtVisibility(geometry, renderPosition,
                        mat3(invViewMatrix) * toLight, max(distance - LIGHT_CLEARANCE, 0.0),
                        RT_MASK_MEDIA, true);
                }
#endif
            }
            // From the light's direction of travel to the camera, both in view space
            float cosLight = dot(-toLight, normalize(-viewPosition));
            vec3 lit = scattering * light.color * intensity
                * henyeyGreenstein(cosLight, anisotropy);
#ifdef FOG_TRACED
            if (light.shadowMap < 0) {
                float weight = dot(lit, vec3(1.0));
                unshadowed += lit;
                unshadowedWeight += weight;
                // Each uniform number picks among them as they come: kept with chance weight over
                // the sum so far, and stretched back over 0 to 1 either way
                float chance = unshadowedWeight > 0.0 ? weight / unshadowedWeight : 0.0;
                for (uint pick = 0u; pick < PICKS; ++pick) {
                    if (u[pick] < chance) {
                        pickedDirection[pick] = mat3(invViewMatrix) * toLight;
                        pickedDistance[pick] = distance - max(LIGHT_CLEARANCE, lightRadius(light));
                        u[pick] /= chance;
                    } else {
                        u[pick] = (u[pick] - chance) / (1.0 - chance);
                    }
                }
                continue;
            }
#endif
            scattered += lit;
        }
#ifdef FOG_TRACED
        if (unshadowedWeight > 0.0) {
            float through = 0.0;
            for (uint pick = 0u; pick < PICKS; ++pick) {
                through += rtVisibility(geometry, renderPosition, pickedDirection[pick],
                    max(pickedDistance[pick], 0.0), RT_MASK_SHADOW, true);
            }
            scattered += unshadowed * (through / float(PICKS));
        }
#endif
    }
    vec4 sampled = vec4(scattered, 0.0);
    vec4 sampledExtinction = vec4(underWater ? waterExtinction : vec3(extinction), 0.0);

    // Blended with where the froxel's middle was last frame, if it was on screen
    if (historyWeight > 0.0) {
        vec2 middleScreen = min((vec2(froxel.xy) + 0.5) * float(FOG_TILE), screenSize) / screenSize;
        float middleDepth = sliceDepth(float(froxel.z) + 0.5, fog.logScale);
        vec4 middleFar = invProjectionMatrix
            * vec4(middleScreen.x * 2.0 - 1.0, 1.0 - middleScreen.y * 2.0, 1.0, 1.0);
        vec3 middleRay = middleFar.xyz / middleFar.w;
        vec3 middleView = middleRay * (middleDepth / -middleRay.z);
        vec3 middleRender = (invViewMatrix * vec4(middleView, 1.0)).xyz;
        vec3 before = (toPreviousView * vec4(middleRender, 1.0)).xyz;
        float beforeDepth = -before.z;
        if (beforeDepth > 0.0) {
            vec2 ndc = vec2(previousProjection.x * before.x + previousProjection.z * before.z,
                previousProjection.y * before.y + previousProjection.w * before.z) / beforeDepth;
            vec2 beforeScreen = vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
            float beforeSlice = sliceCoordinate(beforeDepth, previousLogScale);
            if (all(greaterThanEqual(beforeScreen, vec2(0.0))) && all(lessThanEqual(beforeScreen, vec2(1.0)))
                    && beforeSlice < float(SLICES)) {
                vec3 size = vec3(textureSize(history, 0));
                vec3 at = vec3(beforeScreen * screenSize / float(FOG_TILE) / size.xy,
                    beforeSlice / size.z);
                sampled = mix(sampled, texture(history, at), historyWeight);
                sampledExtinction =
                    mix(sampledExtinction, texture(historyExtinction, at), historyWeight);
            }
        }
    }
    imageStore(media, ivec3(froxel), sampled);
    imageStore(mediaExtinction, ivec3(froxel), sampledExtinction);
}

#endif
