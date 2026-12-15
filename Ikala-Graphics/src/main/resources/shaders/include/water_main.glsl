#ifndef WATER_MAIN_GLSL
#define WATER_MAIN_GLSL

// A water surface, see WaterRender, drawn over the lit scene and the sky with a copy of them, and of
// their depth, behind it. What leaves the surface toward the eye: the sky and the sun reflected by
// the Fresnel share, and the rest from under it: the bottom, dimmed by the water along the view and
// along the light's way down to it, and the light coming down that the water column sends back up,
// in closed form for a uniform column (see WaterMath.columnReflectance), spread evenly over the
// upward directions. Light leaving the water loses n^2 of its radiance as its rays spread out
// through the surface. All seen through the fog in front.

#define ENVIRONMENT_SET 3
#include "lighting.glsl"
#define FOG_SET 4
#include "fog.glsl"
#ifdef WATER_TRACED
#include "ultra/rt_scene.glsl"
#include "ultra/ultra_gbuffer.glsl"
#include "ultra/rt_shade.glsl"
#include "ultra/rt_media.glsl"
#endif
#include "water.glsl"
#include "water_constants.glsl"


layout(location = 0) in vec3 outRenderPosition;
layout(location = 1) in vec4 outViewPosition;
layout(location = 2) flat in uint outTile;
// How much of the waves the depth and the edges allow here
layout(location = 3) in float outCalm;
// A side's outward normal along x and z, zero on the surface
layout(location = 4) in vec2 outSideNormal;
// Each direction's amplitudes here, from the vertices
layout(location = 5) in vec4 outAmplitudes[WAVE_AMPLITUDE_VECTORS];
// How fast the water flows here, and how deep it is
layout(location = 13) in vec2 outFlow;
layout(location = 14) in float outDepth;
// Where the surface is at rest, which the waves are worked out from
layout(location = 15) in vec2 outRestXZ;
// The share of the water the foam breaking crests left covers here, see water_wavelets.comp
layout(location = 16) in float outFoam;
// On a side, how far its water has fallen from the lip, in meters
layout(location = 17) in float outFall;
// How hard it rains here, in drops a square meter a second, from the wave grid
layout(location = 18) in float outRain;
// Near an edge with another wind, the winds blended and how much each counts, see water.vert
layout(location = 19) flat in ivec4 outWinds;
layout(location = 20) in vec4 outWindWeights;

layout(location = 0) out vec4 outColor;

// How deep the water is taken to be where nothing lies behind it, in meters
#ifdef WATER_TRACED
// How rough the surface may be for traced reflections, fading in from the first
const float TRACED_ROUGHNESS_FADE = 0.5;
const float TRACED_ROUGHNESS = 0.7;
// The lowest a mirrored ray may point, its y, so waves tilted far don't mirror into the water
const float TRACED_LOWEST = 0.02;
// How far a reflection ray reaches, in meters
const float TRACED_REACH = 1024.0;
// Texels a meter of the textures seen in reflections, for their level of detail
const float TRACED_TEXELS_PER_METER = 16.0;
// How far a view bent into the water is followed, in meters: past it, the water is deep
const float TRACED_DEPTH_REACH = 64.0;
// How near the point the screen saw must be to the bent view's hit, along the view, for the screen's
// color to stand for it: a share of the distance, and at least this many meters
const float TRACED_SEEN_SHARE = 0.02;
const float TRACED_SEEN_LEAST = 0.05;

#endif

const float DEEP = 1000.0;
// The share of the sky's light a calm surface reflects, averaged over the sky; the rest gets in
const float SKY_REFLECTANCE = 0.066;
// The least cosine to the normal anything gets in a GGX term, so grazing light doesn't blow up
const float MIN_COSINE = 1e-3;
// The least cosine a pixel's footprint is stretched by, seen at a grazing angle
const float MIN_FOOTPRINT_COSINE = 0.2;
// How much of the light reaching it fresh, dense foam sends back, spread evenly: bright, short of
// snow; whitecaps average about 0.22 with old, thinning foam (Koepke 1984), dense foam reaches about
// 0.55 (Frouin et al. 2001)
const float FOAM_ALBEDO = 0.55;
// How big the patches of foam left behind are, in meters, and how sharp their edges, as a share of
// the pattern's range
const float FOAM_PATCH_SIZE = 0.6;
const float FOAM_PATCH_EDGE = 0.08;
// How far, in meters, each cycle of a flow phase moves the foam pattern at random, see foamJump
const float FOAM_JUMP_RANGE = 64.0;
// Rings raindrops leave on the water, see rainRings: drawn in cells of this size, in meters, each
// a whole number of times into WATER_PATTERN_WRAP, a ring at most a cell for every cycle of this
// many seconds, a whole number of times into WATER_SHEET_TIME_PERIOD, in a few layers so rings
// overlap. A ring spreads at about the speed of the shortest capillary-gravity waves, 0.23 m/s, as
// a wave train a few centimeters long, fading over a fraction of a second.
const float RAIN_RING_CELL = 0.4;
const float RAIN_RING_PERIOD = 1.0;
const int RAIN_RING_LAYERS = 2;
const float RAIN_RING_SPEED = 0.23;
const float RAIN_RING_WAVELENGTH = 0.03;
const float RAIN_RING_WIDTH = 0.02;
const float RAIN_RING_FADE = 0.3;
// How steep a fresh ring's crests are, and how many rings each drop the particles count makes:
// the particles' rain is far sparser than real rain's drops, so one stands for a few
const float RAIN_RING_SLOPE = 0.3;
const float RAIN_RINGS_PER_DROP = 1.0;
// The slopes' variance rings too small for a pixel add to the roughness, where every cell rings
const float RAIN_RING_VARIANCE = 0.01;

// The least Jacobian foam is thickened by, where the surface squeezes it together
const float FOAM_MIN_SQUEEZE = 0.25;
// A falling sheet's streaks: how wide, in meters; how long apart in when their water left the
// lip, in seconds, which the fall stretches as it speeds up; and how much they tilt the sheet
const float SHEET_STREAK_WIDTH = 0.15;
const float SHEET_STREAK_TIME = 0.125;
const float SHEET_STREAK_TILT = 0.6;
// Where a falling sheet breaks up and is white through, Horeni's fit for rectangular jets,
// 6 q^0.32 meters, q its flow per meter of lip in m^2/s (small laboratory jets, q under about
// 0.25; Castillo et al.); and how far down it starts to whiten, as a share of that
const float SHEET_BREAKUP_SCALE = 6.0;
const float SHEET_BREAKUP_POWER = 0.32;
const float SHEET_AERATION_START = 0.3;
// The finer strands in a white sheet: how many to a streak, where their pattern starts, and how
// much they thin it
const float SHEET_STRAND_SCALE = 3.0;
const float SHEET_STRAND_OFFSET = 37.0;
const float SHEET_STRAND_DEPTH = 0.55;
// The bubbles in a broken-up sheet: their radius, in meters, about a millimeter as in aerated
// flows, and the share of the sheet that is air where it is white through
const float SHEET_BUBBLE_RADIUS = 1e-3;
const float SHEET_MAX_AIR = 0.3;
// How far the bottom shifts across the screen per unit of the surface's tilt, as a share of the
// screen's height, per meter of water down to 2 m, over the distance
const float REFRACTION_SHIFT = 0.25;
const float REFRACTION_MAX_DEPTH = 2.0;
// How far off the sky is taken to be, seen through a side, in meters
const float SIDE_SKY_DISTANCE = 1e4;

// A number from 0 to 1, advancing a seed (Jarzynski and Olano's PCG hash)
float waterRandom(inout uint seed) {
    seed = seed * 747796405u + 2891336453u;
    uint word = ((seed >> ((seed >> 28u) + 4u)) ^ seed) * 277803737u;
    return float(((word >> 22u) ^ word) >> 8) / 16777216.0;
}

// A smooth value noise from 0 to 1 over a plane, each lattice point's value from a PCG hash,
// repeating every period cells, so a pattern fixed in the world stays put as the camera's place
// wraps, see WATER_PATTERN_WRAP
float foamHash(ivec2 cell, ivec2 period) {
    cell = ((cell % period) + period) % period;
    uint seed = uint(cell.x) * 1973u + uint(cell.y) * 9277u + 26699u;
    return waterRandom(seed);
}

float foamNoise(vec2 point, ivec2 period) {
    ivec2 cell = ivec2(floor(point));
    vec2 f = fract(point);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(foamHash(cell, period), foamHash(cell + ivec2(1, 0), period), f.x),
        mix(foamHash(cell + ivec2(0, 1), period), foamHash(cell + ivec2(1, 1), period), f.x), f.y);
}

// How many of a pattern's cells it takes to repeat over a length
ivec2 foamPeriod(vec2 length, vec2 cell) {
    return ivec2(round(length / cell));
}

// How much of a pixel the foam breaking crests left covers: patches over the share of the water the
// grid says, larger where the surface squeezes them, smaller where it stretches; a far pixel, too
// wide for the patches, just the share
float foamPatches(vec2 rest, float share, float squeeze, float footprint) {
    if (share <= 0.0) {
        return 0.0;
    }
    float thick = clamp(share / max(squeeze, FOAM_MIN_SQUEEZE), 0.0, 1.0);
    vec2 point = (rest + cameraWrap) / FOAM_PATCH_SIZE;
    ivec2 period = foamPeriod(vec2(WATER_PATTERN_WRAP), vec2(FOAM_PATCH_SIZE));
    float pattern = 0.6 * foamNoise(point, period) + 0.4 * foamNoise(2.0 * point + 17.0, 2 * period);
    float patches = smoothstep(1.0 - thick - FOAM_PATCH_EDGE, 1.0 - thick + FOAM_PATCH_EDGE,
        pattern);
    return mix(patches, thick, clamp(footprint / FOAM_PATCH_SIZE, 0.0, 1.0));
}

// Where in the foam pattern a flow phase's current cycle reads, at random: a phase fades back in at
// the start of a new cycle, and with the same pattern every cycle, the patches it faded out would
// come back where they began, looping. Cycles are counted from sheetTime, which spans a whole number
// of them, so the count wraps where no phase is partway.
vec2 foamJump(int phase) {
    uint cycles = uint(WATER_SHEET_TIME_PERIOD / WAVE_FLOW_CYCLE);
    uint cycle = uint(floor(sheetTime / WAVE_FLOW_CYCLE + 0.5 * float(phase))) % cycles;
    uint seed = cycle * 2u + uint(phase) + 1u;
    return vec2(waterRandom(seed), waterRandom(seed)) * FOAM_JUMP_RANGE;
}

// The slope rain's rings give the surface at a point at rest, relative to the camera, for a rain
// of some drops a square meter a second: in each layer's cells, a ring started at a random place
// at a random time each cycle, as often as the rain gives. Rings too small for a pixel fade out
// into roughness, as a variance of the slope, instead.
vec2 rainRings(vec2 rest, float rate, float footprint, out float variance) {
    variance = 0.0;
    if (rate <= 0.0) {
        return vec2(0.0);
    }
    float expected = rate * RAIN_RINGS_PER_DROP * RAIN_RING_CELL * RAIN_RING_CELL
        * RAIN_RING_PERIOD / float(RAIN_RING_LAYERS);
    float chance = 1.0 - exp(-expected);
    // Shown while a pixel is under a quarter of the rings' wavelength, gone past half
    float shown = 1.0 - smoothstep(0.25, 0.5, footprint / RAIN_RING_WAVELENGTH);
    variance = RAIN_RING_VARIANCE * chance * (1.0 - shown);
    if (shown <= 0.0) {
        return vec2(0.0);
    }
    const float TWO_PI = 6.28318530718;
    float k = TWO_PI / RAIN_RING_WAVELENGTH;
    float width2 = RAIN_RING_WIDTH * RAIN_RING_WIDTH;
    ivec2 period = foamPeriod(vec2(WATER_PATTERN_WRAP), vec2(RAIN_RING_CELL));
    vec2 gradient = vec2(0.0);
    for (int layer = 0; layer < RAIN_RING_LAYERS; ++layer) {
        // Each layer's cells offset from the last, so their rings don't line up
        vec2 point = (rest + cameraWrap) / RAIN_RING_CELL + vec2(0.37, 0.71) * float(layer);
        ivec2 base = ivec2(floor(point));
        for (int y = -1; y <= 1; ++y) {
            for (int x = -1; x <= 1; ++x) {
                ivec2 cell = base + ivec2(x, y);
                ivec2 wrapped = ((cell % period) + period) % period;
                uint seed = uint(wrapped.x) * 1973u + uint(wrapped.y) * 9277u
                    + uint(layer) * 104729u + 26699u;
                float cycles = sheetTime / RAIN_RING_PERIOD + waterRandom(seed);
                seed ^= uint(floor(cycles)) * 2654435761u;
                if (waterRandom(seed) >= chance) {
                    continue;
                }
                vec2 center = vec2(cell) + vec2(waterRandom(seed), waterRandom(seed));
                vec2 offset = (point - center) * RAIN_RING_CELL;
                float away = length(offset);
                float age = fract(cycles) * RAIN_RING_PERIOD;
                float along = away - RAIN_RING_SPEED * age;
                float envelope = exp(-along * along / width2);
                if (envelope < 1e-3 || away <= 0.0) {
                    continue;
                }
                // h = a e^(-x^2 / w^2) cos(k x) across the ring, x how far past the crest
                float height = RAIN_RING_SLOPE / k * exp(-age / RAIN_RING_FADE);
                float slope = height * envelope
                    * (-2.0 * along / width2 * cos(k * along) - k * sin(k * along));
                gradient += slope * offset / away;
            }
        }
    }
    return gradient * shown;
}

// Where what lies behind the water at a pixel is, relative to the camera, from its depth
vec3 behindPoint(ivec2 pixel, float behindDepth) {
    vec2 uv = (vec2(pixel) + 0.5) / screenSize;
    vec4 view = invProjectionMatrix * vec4(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0, behindDepth, 1.0);
    return mat3(invViewMatrix) * (view.xyz / view.w);
}

#ifdef WATER_TRACED
// The pixel a point relative to the camera lands on, false where it is off the screen or behind
bool screenPixel(vec3 render, out ivec2 pixel) {
    vec3 view = transpose(mat3(invViewMatrix)) * render;
    pixel = ivec2(0);
    if (view.z >= 0.0) {
        return false;
    }
    vec4 clip = inverse(invProjectionMatrix) * vec4(view, 1.0);
    vec2 ndc = clip.xy / clip.w;
    if (any(greaterThan(abs(ndc), vec2(1.0)))) {
        return false;
    }
    pixel = clamp(ivec2(vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5) * screenSize), ivec2(0),
        ivec2(screenSize) - 1);
    return true;
}
#endif

void main() {
    WaterTileData tile = tileList.waterTiles[outTile];
    vec3 absorption;
    vec3 scattering;
    vec3 backscattering;
    waterTileOptics(tileList, int(outTile), tile, outRestXZ, absorption, scattering,
        backscattering);
    vec3 extinction = absorption + scattering;

    // Render space: world axes, the camera at the origin
    const vec3 up = vec3(0.0, 1.0, 0.0);
    vec3 normal = up;
    vec3 toEye = normalize(-outRenderPosition);
    // How much of the pixel foam covers
    float foam = 0.0;
    float alpha = max(roughness * roughness, 1e-4);
    // A side, where the water ends: seen through its face, the way it faces the eye
    bool side = dot(outSideNormal, outSideNormal) > 0.0;
    if (side) {
        normal = vec3(outSideNormal.x, 0.0, outSideNormal.y);
        if (dot(normal, toEye) < 0.0) {
            normal = -normal;
        }
    }

    // The waves: their slope from the layer whose shortest waves this pixel can still show, and
    // the slopes of those it can't as roughness
    int climate = int(tile.offset.w);
    // Near an edge with another wind, one of the winds a pixel, picked at random each frame by how
    // much each counts, which the anti-aliasing blends, as the vertices blend them. Picking for
    // blocks of pixels, to keep warps on one wind, saved little and left blocks TAA didn't hide
    if (!side && outCalm > 0.0 && waveWindBlends(tile)) {
        uint pickSeed = (uint(gl_FragCoord.x) * 7919u + uint(gl_FragCoord.y) * 6151u
            + frame * 15485863u) | 1u;
        float pick = waterRandom(pickSeed);
        for (int i = 0; i < 4; ++i) {
            pick -= outWindWeights[i];
            if (pick < 0.0) {
                climate = outWinds[i];
                break;
            }
        }
    }
    if ((climate >= 0 || gridOn != 0) && outCalm > 0.0 && !side) {
        WaveField field;
        field.climates = climateList;
        field.profiles = profileList;
        field.grid = gridList;
        field.climate = climate;
        field.ripples = rippleClimate;
        field.gridOn = gridOn != 0;
        // One depth's profiles a pixel, picked at random each frame by how much each counts, which
        // the anti-aliasing blends. The flow's two phases are blended here: their patterns are
        // meters apart, so picking one a pixel only leaves grain.
        uint seed = (uint(gl_FragCoord.x) * 1973u + uint(gl_FragCoord.y) * 9277u + frame * 26699u)
            | 1u;
        float level = waveDepthLevel(outDepth);
        field.level = min(int(floor(level)) + (waterRandom(seed) < fract(level) ? 1 : 0),
            WAVE_DEPTHS - 1);
        float phaseBlend = dot(outFlow, outFlow) > 0.0 ? waveFlowWeight(waveTime) : 0.0;
        float footprint = length(outRenderPosition) * pixelAngle
            / max(dot(up, toEye), MIN_FOOTPRINT_COSINE);
        // One layer a pixel too, picked the same way: neighboring layers share all but the finest
        // waves, so the pick only leaves grain where they differ, and it halves the work
        float layer = waveLayer(footprint);
        int lower = min(int(floor(layer)) + (waterRandom(seed) < fract(layer) ? 1 : 0),
            WAVE_LAYERS - 1);
        vec2 amplitudes[WAVE_DIRECTIONS];
        for (int i = 0; i < WAVE_AMPLITUDE_VECTORS; ++i) {
            amplitudes[2 * i] = outAmplitudes[i].xy;
            amplitudes[2 * i + 1] = outAmplitudes[i].zw;
        }
        int ownClimate = int(tile.offset.w);
        if (climate != ownClimate) {
            // Another wind's, picked near the edge. In the grid the wind band is a share of the
            // climate's strongest direction, so this tile's amplitudes scale by the two winds'
            // strongest; past it, or where this tile's water is still, the other climate's own.
            // Reading the grid again here cost more
            bool inGrid = field.gridOn
                && waveGridAt(outRestXZ, gridCorner, gridCornerCell).inside;
            float ownPeak = ownClimate >= 0 ? climateList.climates[ownClimate].peak.x : 0.0;
            bool scaled = inGrid && ownPeak > 0.0;
            float scale = climate >= 0 && scaled
                ? climateList.climates[climate].peak.x / ownPeak : 0.0;
            for (int b = 0; b < WAVE_DIRECTIONS; ++b) {
                amplitudes[b].x = climate < 0 ? 0.0
                    : scaled ? scale * amplitudes[b].x
                    : climateList.climates[climate].amplitudes[b];
            }
        }
        vec2 firstShift = waveFlowShift(outFlow, waveTime, 0);
        vec2 secondShift = waveFlowShift(outFlow, waveTime, 1);
        field.shift = firstShift;
        vec3 sums;
        vec3 slope = waveSlope(field, amplitudes, lower, outRestXZ, sums);
        if (phaseBlend > 0.0) {
            field.shift = secondShift;
            vec3 otherSums;
            slope = mix(slope, waveSlope(field, amplitudes, lower, outRestXZ, otherSums),
                phaseBlend);
            sums = mix(sums, otherSums, phaseBlend);
        }
        slope *= outCalm;
        float variance = slope.z * outCalm;
        // The choppy surface's slope: the height's gradient at rest through the inverse of the
        // map's Jacobian, which steepens the squeezed crests and flattens the stretched troughs
        mat2 jacobian = waveJacobian(sums * outCalm);
        float squeeze = determinant(jacobian);
        vec2 gradient = slope.xy;
        if (squeeze > WAVE_MIN_JACOBIAN) {
            gradient = inverse(jacobian) * gradient;
        } else {
            gradient = mat2(jacobian[1][1], -jacobian[0][1], -jacobian[1][0], jacobian[0][0])
                * gradient / WAVE_MIN_JACOBIAN;
        }
        if (climate >= 0) {
            foam = waveFoam(squeeze, variance, climateList.climates[climate].peak.y,
                climateList.climates[climate].peak.z);
        }
        // The foam left behind drifts with the flow too, blended between the phases as the waves
        // are: each phase's pattern jumps back once a cycle, while it counts for nothing, to a new
        // place in the pattern on flowing water, see foamJump
        bool flowing = dot(outFlow, outFlow) > 0.0;
        float left = foamPatches(outRestXZ - firstShift + (flowing ? foamJump(0) : vec2(0.0)),
            outFoam, squeeze, footprint);
        if (phaseBlend > 0.0) {
            left = mix(left, foamPatches(outRestXZ - secondShift + foamJump(1), outFoam, squeeze,
                footprint), phaseBlend);
        }
        foam = 1.0 - (1.0 - foam) * (1.0 - left);
        normal = normalize(vec3(-gradient.x, 1.0, -gradient.y));
        alpha = sqrt(alpha * alpha + variance);
    }
    // Rain's rings on the surface, up to the water's edge
    if (!side && outRain > 0.0) {
        float footprint = length(outRenderPosition) * pixelAngle
            / max(dot(up, toEye), MIN_FOOTPRINT_COSINE);
        float ringVariance;
        vec2 rings = rainRings(outRestXZ, outRain, footprint, ringVariance);
        normal = normalize(normal - vec3(rings.x, 0.0, rings.y));
        alpha = sqrt(alpha * alpha + ringVariance);
    }
    // A side's face is water pouring off it: leaving the lip at its flow outward, falling faster
    // as it goes, sqrt(v0^2 + 2 g s) after falling s. Its pattern is fixed to when its water left
    // the lip and where along the lip, so it streams down, stretched as the water speeds up; the
    // waves crossing the lip tilt it as they go over; and it whitens with air as it breaks up
    if (side) {
        vec2 outward = outSideNormal;
        vec2 along = vec2(-outward.y, outward.x);
        float fallen = max(outFall, 0.0);
        float lip = max(dot(outFlow, outward), SHEET_MIN_SPEED);
        float speed = sqrt(lip * lip + 2.0 * WATER_GRAVITY * fallen);
        float launched = sheetTime - (speed - lip) / WATER_GRAVITY;
        float across = dot(outRestXZ + cameraWrap, along);
        vec2 point = vec2(across / SHEET_STREAK_WIDTH, launched / SHEET_STREAK_TIME);
        ivec2 period = foamPeriod(vec2(WATER_PATTERN_WRAP, WATER_SHEET_TIME_PERIOD),
            vec2(SHEET_STREAK_WIDTH, SHEET_STREAK_TIME));
        float streak = foamNoise(point, period);
        float streakSlope = foamNoise(point + vec2(0.5, 0.0), period)
            - foamNoise(point - vec2(0.5, 0.0), period);
        float lipTilt = 0.0;
        if (climate >= 0 || gridOn != 0) {
            WaveField lipField;
            lipField.climates = climateList;
            lipField.profiles = profileList;
            lipField.grid = gridList;
            lipField.climate = climate;
            lipField.ripples = rippleClimate;
            lipField.gridOn = gridOn != 0;
            lipField.level = 0;
            lipField.shift = vec2(0.0);
            vec2 lipAmplitudes[WAVE_DIRECTIONS];
            for (int i = 0; i < WAVE_AMPLITUDE_VECTORS; ++i) {
                lipAmplitudes[2 * i] = outAmplitudes[i].xy;
                lipAmplitudes[2 * i + 1] = outAmplitudes[i].zw;
            }
            vec3 lipSums;
            lipTilt = dot(waveSlope(lipField, lipAmplitudes, WAVE_LAST_LAYER, outRestXZ,
                lipSums).xy, along);
        }
        vec3 face = vec3(outward.x, 0.0, outward.y);
        vec3 tangent = vec3(along.x, 0.0, along.y);
        normal = normalize(face - tangent * (SHEET_STREAK_TILT * streakSlope + lipTilt));
        if (dot(normal, toEye) < 0.0) {
            normal = -normal;
        }
        // A free overfall's brink runs at about critical flow, v = sqrt(g d), so q = v^3 / g
        float perWidth = lip * lip * lip / WATER_GRAVITY;
        float breakup = SHEET_BREAKUP_SCALE * pow(perWidth, SHEET_BREAKUP_POWER);
        float aerated = smoothstep(SHEET_AERATION_START * breakup, breakup, fallen);
        // Thick and thin strands even where it is white through
        float strands = foamNoise(point * vec2(SHEET_STRAND_SCALE, 1.0)
            + vec2(0.0, SHEET_STRAND_OFFSET), period * ivec2(int(SHEET_STRAND_SCALE), 1));
        float bubbly = smoothstep(1.0 - aerated - FOAM_PATCH_EDGE,
            1.0 - aerated + FOAM_PATCH_EDGE, streak) * mix(1.0, strands, SHEET_STRAND_DEPTH);
        // The sheet is thin water full of bubbles, not a coat of foam: as thick as its flow over its
        // speed, q / v, its bubbles of radius r and air share a blocking 1.5 a / r of the light per
        // meter, so it is clear seen square on and whitens toward grazing, where the view's way
        // through it is longer
        float thickness = perWidth / speed;
        float depth = 1.5 * SHEET_MAX_AIR * bubbly * thickness / SHEET_BUBBLE_RADIUS;
        float cosFace = max(abs(dot(face, toEye)), MIN_COSINE);
        foam = 1.0 - exp(-depth / cosFace);
    }
    float surfaceRoughness = sqrt(alpha);
    float cosView = max(dot(normal, toEye), MIN_COSINE);
    float reflected = waterFresnel(cosView);

    // The sun
    vec3 toSun = normalize(mat3(invViewMatrix) * -directionalLight.direction);
    float cosSun = dot(normal, toSun);
    // The sun on the level water above, which lights what is under it
    float cosSunDown = dot(up, toSun);
    vec3 sun = vec3(0.0);
    if (max(cosSun, cosSunDown) > 0.0) {
        sun = directionalLight.color * directionalLight.intensity
            * sunVisibility(outViewPosition.xyz, outRenderPosition, up)
            * sunTransmittance(outViewPosition.xyz, outRenderPosition, up, false);
    }

    // The sky: reflected along the mirror direction, and its average lighting the water from above
    float sky = mix(skyLightFloor, 1.0, skyVisibility(outRenderPosition, up));
    vec3 ambientColor = ambientLight.intensity * ambientLight.color;
    vec3 skyReflected = ambientColor;
    vec3 skyAverage = ambientColor;
    if (environmentEnabled != 0) {
        vec3 scale = environmentScale.w > 0.5
            ? environmentScale.rgb
            : ambientColor / max(dot(environmentAverage(), ENVIRONMENT_LUMINANCE), 1e-4);
        vec3 mirrored = reflect(-toEye, normal);
        // Waves tilted far enough mirror the water, not the sky: keep to the sky
        mirrored.y = max(mirrored.y, 0.0);
        skyReflected = environmentSpecular(normalize(mirrored), surfaceRoughness) * scale
            + glowSpecular(normalize(mirrored));
        skyAverage = environmentAverage() * scale + glowAverage();
    }
    skyReflected *= sky;
#ifdef WATER_TRACED
    // Ultra quality: what the surface mirrors, traced along the mirror direction of the waves'
    // normal; fading back to the sky map, dimmed by how open the sky is, only for very rough water.
    // Picking a facet from those the view sees, a different one each frame, blurred as waves too
    // fine to see would, but left speckle that the frames averaged didn't settle where the bright
    // sky and dark trees meet.
    float traced = 1.0 - smoothstep(TRACED_ROUGHNESS_FADE, TRACED_ROUGHNESS, surfaceRoughness);
    if (underWater == 0 && traced > 0.0) {
        vec3 mirrored = reflect(-toEye, normal);
        mirrored.y = max(mirrored.y, TRACED_LOWEST);
        mirrored = normalize(mirrored);
        float distance = length(outRenderPosition);
        vec3 origin = outRenderPosition + up * rtOffset(distance);
        RtHit hit = rtClosestHit(geometry, origin, mirrored, TRACED_REACH, RT_MASK_SHADED);
        vec3 seen;
        if (hit.t < 0.0) {
            seen = environmentEnabled != 0
                ? environmentSpecular(mirrored, surfaceRoughness) * (environmentScale.w > 0.5
                    ? environmentScale.rgb
                    : ambientColor / max(dot(environmentAverage(), ENVIRONMENT_LUMINANCE), 1e-4))
                    + glowSpecular(mirrored)
                : ambientColor;
        } else {
            // Textures sharp as the ray's footprint where it lands allows, at 16 texels a meter
            float footprint = (distance + hit.t) * pixelAngle * TRACED_TEXELS_PER_METER;
            // One light picked down the tree a pixel, which the frames average
            seen = rtClampRadiance(rtHitRadiance(geometry, hit, origin, mirrored, 0.0, vec2(0.5),
                tracedLightRoot != TRACED_NO_TREE, tracedLightRoot,
                blueNoise(ivec2(gl_FragCoord.xy)), false, vec2(0.5), max(log2(footprint), 0.0)));
        }
        // Seen through the fog and smoke between the water and what it mirrors
        seen = rtThroughMedia(geometry, seen, origin, mirrored, hit.t);
        skyReflected = mix(skyReflected, seen, traced);
    }
#endif
    skyAverage *= sky;

    // The sun's highlight, GGX
    vec3 highlight = vec3(0.0);
    if (cosSun > 0.0) {
        vec3 halfway = normalize(toSun + toEye);
        float cosHalf = max(dot(normal, halfway), 0.0);
        float d = alpha * alpha / (3.14159265 * sqr(cosHalf * cosHalf * (alpha * alpha - 1.0) + 1.0));
        // Smith's separable masking and shadowing, with the 4 n.l n.v already divided out, as
        // the Disney BRDF has it
        float visibility = smithGGX(cosView, alpha) * smithGGX(max(cosSun, MIN_COSINE), alpha);
        highlight = sun * d * visibility * waterFresnel(dot(halfway, toEye)) * cosSun;
    }

    // Under the surface: the view's and the sun's rays bent into the water
    float muView = waterRefractedCosine(cosView);
    float muSun = waterRefractedCosine(max(cosSunDown, 0.0));

    // The bottom: what lies behind the water, shifted as the tilted surface bends the view, unless
    // that would show something in front of the water
    float depth = -outViewPosition.z;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec2 tilt = (transpose(mat3(invViewMatrix)) * vec3(normal.x, 0.0, normal.z)).xy;
    float straightBehind =
        texelFetch(bindlessTextures[nonuniformEXT(behindDepthIndex)], pixel, 0).x;
    float shiftDepth = straightBehind < 1.0 ? REFRACTION_MAX_DEPTH : 0.0;
    vec2 shift = vec2(tilt.x, -tilt.y) * screenSize.y * REFRACTION_SHIFT * shiftDepth
        / max(depth, 1.0);
    ivec2 shifted = clamp(ivec2(gl_FragCoord.xy + shift), ivec2(0), ivec2(screenSize) - 1);
    float shiftedBehind =
        texelFetch(bindlessTextures[nonuniformEXT(behindDepthIndex)], shifted, 0).x;
    if (shiftedBehind >= gl_FragCoord.z) {
        pixel = shifted;
    }
    // Through a side, the view bends in at the face, crosses the water to where it leaves the
    // tile, and bends out there; what it then reaches is what shows, which is how a block of water
    // shows as one
    float sideWater = -1.0;
    if (side) {
        vec3 into = normalize(outRenderPosition);
        vec3 bent = refract(into, normal, 1.0 / WATER_INDEX);
        vec2 low = tile.offset.xz;
        vec2 high = low + vec2(tile.absorption.w, tile.scattering.w);
        vec2 exits = mix((low - outRenderPosition.xz) / min(bent.xz, vec2(-1e-6)),
            (high - outRenderPosition.xz) / max(bent.xz, vec2(1e-6)),
            greaterThan(bent.xz, vec2(0.0)));
        sideWater = max(min(exits.x, exits.y), 0.0);
        // Something solid inside the tile's box, as the stone a pool stands on, stops the view first
        float straight = straightBehind < 1.0
            ? length(behindPoint(ivec2(gl_FragCoord.xy), straightBehind) - outRenderPosition)
            : SIDE_SKY_DISTANCE;
        bool stopped = straight < sideWater;
        sideWater = min(sideWater, straight);
        vec3 leaving = exits.x < exits.y ? vec3(sign(bent.x), 0.0, 0.0)
            : vec3(0.0, 0.0, sign(bent.z));
        vec3 exiting = refract(bent, -leaving, WATER_INDEX);
        // Met too steeply, the far face reflects it back in, and it ends on what the water stands
        // on or against, about where the straight view does
        if (!stopped && dot(exiting, exiting) == 0.0) {
            stopped = true;
            sideWater = straight;
        }
        if (!stopped) {
            vec3 exitPoint = outRenderPosition + bent * sideWater;
            // What is behind, about as far on as the straight view's, or far off for the sky
            vec3 seen = exitPoint + exiting * max(straight - sideWater, 0.0);
            vec4 clip = inverse(invProjectionMatrix)
                * vec4(transpose(mat3(invViewMatrix)) * seen, 1.0);
            vec2 ndc = clip.xy / clip.w;
            vec2 uv = vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
            pixel = clamp(ivec2(uv * screenSize), ivec2(0), ivec2(screenSize) - 1);
        }
    }
#ifdef WATER_TRACED
    // Ultra quality: the view bent into the water by the waves' normal, followed by ray to what it
    // reaches, instead of the screen's color shifted by the tilt. Where the screen saw that same
    // point, its color stands, lit as everything on screen is; where it didn't, off the screen or
    // hidden behind something in front of the water, the hit is shaded by ray, its light dimmed by
    // the water above it. The path's length through the water is the ray's.
    bool bentTraced = false;
    vec3 bentBottom = vec3(0.0);
    float bentLength = DEEP;
    float bentBelow = DEEP;
    if (!side && underWater == 0 && any(notEqual(geometry.topLevel, uvec2(0)))) {
        vec3 bent = refract(normalize(outRenderPosition), normal, 1.0 / WATER_INDEX);
        if (dot(bent, bent) > 0.0) {
            bentTraced = true;
            vec3 origin = outRenderPosition - up * rtOffset(length(outRenderPosition));
            RtHit hit = rtClosestHit(geometry, origin, bent, TRACED_DEPTH_REACH, RT_MASK_SHADED);
            if (hit.t >= 0.0) {
                vec3 at = origin + bent * hit.t;
                bentLength = hit.t;
                bentBelow = max(outRenderPosition.y - at.y, 0.0);
                ivec2 seenPixel;
                bool seen = false;
                if (screenPixel(at, seenPixel)) {
                    float seenDepth =
                        texelFetch(bindlessTextures[nonuniformEXT(behindDepthIndex)], seenPixel, 0)
                            .x;
                    float away = length(at);
                    seen = seenDepth < 1.0 && abs(length(behindPoint(seenPixel, seenDepth)) - away)
                        < max(TRACED_SEEN_LEAST, away * TRACED_SEEN_SHARE);
                }
                if (seen) {
                    bentBottom =
                        texelFetch(bindlessTextures[nonuniformEXT(behindColorIndex)], seenPixel, 0)
                            .rgb;
                    if ((fog.enabled & FOG_ENABLED) != 0) {
                        vec3 seenView = transpose(mat3(invViewMatrix)) * at;
                        FogSeen fogged = fogInFront(vec2(seenPixel) + 0.5, -seenView.z,
                            fog.logScale);
                        bentBottom = max(bentBottom - fogged.light, vec3(0.0))
                            / max(fogged.through, vec3(1e-3));
                    }
                } else {
                    float footprint = (length(outRenderPosition) + hit.t) * pixelAngle
                        * TRACED_TEXELS_PER_METER;
                    // Its light came down through the water above it
                    bentBottom = rtClampRadiance(rtHitRadiance(geometry, hit, origin, bent, 0.0,
                        vec2(0.5), tracedLightRoot != TRACED_NO_TREE, tracedLightRoot,
                        blueNoise(ivec2(gl_FragCoord.xy)), false, vec2(0.5),
                        max(log2(footprint), 0.0)))
                        * exp(-extinction * bentBelow / max(muSun, 0.05));
                }
            }
        }
    }
#endif
    float behindDepth = texelFetch(bindlessTextures[nonuniformEXT(behindDepthIndex)], pixel, 0).x;
    vec3 bottom = vec3(0.0);
    float depthBelow = DEEP;
    // Through a side, how far the view goes in the water
    float across = DEEP;
    if (behindDepth < 1.0) {
        vec3 render = behindPoint(pixel, behindDepth);
        vec4 view = vec4(transpose(mat3(invViewMatrix)) * render, 1.0);
        depthBelow = max(outRenderPosition.y - render.y, 0.0);
        across = length(render - outRenderPosition);
        bottom = texelFetch(bindlessTextures[nonuniformEXT(behindColorIndex)], pixel, 0).rgb;
        // The light stage fogged it as if the air reached all the way: take that fog back off
        if ((fog.enabled & FOG_ENABLED) != 0) {
            FogSeen fogged = fogInFront(gl_FragCoord.xy, -view.z, fog.logScale);
            bottom = max(bottom - fogged.light, vec3(0.0)) / max(fogged.through, vec3(1e-3));
        }
    } else if (side) {
        // Through a side with only the sky behind, the sky, past the air beyond the water
        bottom = texelFetch(bindlessTextures[nonuniformEXT(behindColorIndex)], pixel, 0).rgb;
    }
    float distance = depthBelow / muView;
#ifdef WATER_TRACED
    if (bentTraced) {
        bottom = bentBottom;
        depthBelow = bentBelow;
        distance = bentLength;
    }
#endif
    // The light's way down to what is seen: through a side, what is behind is about as deep as
    // the side's point, lit from the surface just above
    float down = depthBelow / muSun;
    if (side) {
        // The view leaves the water by the far side of the tile at the latest
        distance = min(across, sideWater);
        down = 0.0;
    }
    // Seen through the water in front of it; the light stage already lit it through the water
    // above it, see waterAbove in lighting.glsl
    bottom *= exp(-extinction * distance);

    // The light coming down into the water, from the sun and the sky, on a level surface
    vec3 downwelling = sun * (1.0 - waterFresnel(cosSunDown)) * max(cosSunDown, 0.0)
        + 3.14159265 * skyAverage * (1.0 - SKY_REFLECTANCE);
    // What the column sends back, evenly over the directions it leaves in
    vec3 column = downwelling / 3.14159265
        * waterColumnReflectance(absorption, backscattering, down, distance);

    vec3 below = (bottom + column) / (WATER_INDEX * WATER_INDEX);
    vec3 color = reflected * skyReflected + highlight + (1.0 - reflected) * below;

    // From inside the water, looking out through the surface or a side: what lies beyond, bent
    // and gaining n^2 of its radiance as its rays crowd into the water, inside Snell's window;
    // outside it, and as Fresnel reflects within it, the water's own glow from below
    vec3 sideOutward = vec3(outSideNormal.x, 0.0, outSideNormal.y);
    bool inside = underWater != 0
        && (side ? dot(sideOutward, toEye) < 0.0 : outRenderPosition.y > 0.0);
    if (inside) {
        vec3 outward = side ? sideOutward : normal;
        vec3 into = normalize(outRenderPosition);
        // Deep water's light, scattered from the light coming down, as it fades with depth
        vec3 fading = (absorption + backscattering) / WATER_DOWNWELLING_COSINE;
        vec3 glow = scattering * downwelling / (4.0 * 3.14159265) / (extinction + fading);
        vec3 exiting = refract(into, -outward, WATER_INDEX);
        if (dot(exiting, exiting) == 0.0) {
            // Past the critical angle the surface is a mirror
            color = glow;
        } else {
            float leaving = waterFresnel(dot(exiting, outward));
            float straight = straightBehind < 1.0
                ? length(behindPoint(ivec2(gl_FragCoord.xy), straightBehind) - outRenderPosition)
                : SIDE_SKY_DISTANCE;
            vec3 seen = outRenderPosition + exiting * straight;
            vec4 clip = inverse(invProjectionMatrix)
                * vec4(transpose(mat3(invViewMatrix)) * seen, 1.0);
            vec2 ndc = clip.xy / max(clip.w, 1e-6);
            vec2 uv = vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5);
            ivec2 beyondPixel = clamp(ivec2(uv * screenSize), ivec2(0), ivec2(screenSize) - 1);
            vec3 beyond =
                texelFetch(bindlessTextures[nonuniformEXT(behindColorIndex)], beyondPixel, 0).rgb;
            // It was seen through the water in front of this surface: that is put back below
            if ((fog.enabled & FOG_ENABLED) != 0) {
                FogSeen water = fogInFront(gl_FragCoord.xy, depth, fog.logScale);
                beyond = max(beyond - water.light, vec3(0.0)) / max(water.through, vec3(1e-3));
            }
            color = (1.0 - leaving) * beyond * WATER_INDEX * WATER_INDEX + leaving * glow;
        }
        foam = 0.0;
    }

    // Foam over it, lit by the sun on the wave and the sky above
    if (foam > 0.0) {
        vec3 irradiance = sun * max(cosSun, 0.0) + 3.14159265 * skyAverage;
        color = mix(color, FOAM_ALBEDO / 3.14159265 * irradiance, foam);
    }

    if ((fog.enabled & FOG_ENABLED) != 0) {
        color = fogApply(color, gl_FragCoord.xy, depth, fog.logScale);
    }
    outColor = vec4(color, 1.0);
}

#endif
