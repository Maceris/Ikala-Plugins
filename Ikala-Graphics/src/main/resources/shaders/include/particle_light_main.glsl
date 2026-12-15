#ifndef PARTICLE_LIGHT_MAIN_GLSL
#define PARTICLE_LIGHT_MAIN_GLSL

// Lights each particle the billboards draw this frame, once, so overlapping billboards cost
// nothing more to light: one thread per particle in the drawn list, dispatched by its count, see
// ParticleLight. A lit particle is lit the way the fog lights a froxel (see fog_inject.comp): the
// sun through the shadow cascades with its phase and light scattered more than once in the
// particle, the sky's light dimmed under cover, and the point lights and spotlights of its light
// cluster with their shadows. Its light is per unit of its color, its albedo; an unlit particle
// gets none, so only its own emission shows. Ultra quality's, ultra/particle_light_traced.comp,
// traces shadow rays instead, which see smoke and medium volumes as well as what is solid.

// The sets as the light stage binds them, see FogRender
#define OCCUPANCY_SET 2
#define ENVIRONMENT_SET 3
#include "lighting.glsl"
#include "fog.glsl"
#include "particles.glsl"
#ifdef PARTICLE_TRACED
#include "ultra/rt_scene.glsl"
#endif

layout(local_size_x = 64) in;

layout(push_constant) uniform Constants {
    ParticleBuffer pool;
    // The alive list the billboards draw, with its count in the control buffer
    IndexList drawn;
    Control control;
    RadianceList radianceList;
    // The pool's anchor in render space: the anchor minus the camera
    vec3 anchor;
    float padding;
#ifdef PARTICLE_TRACED
    // The scene, for shadow rays
    RtGeometry geometry;
#endif
};

const vec3 UP = vec3(0.0, 1.0, 0.0);

// Opacity is kept below 1, so the optical depth stays finite. Matches OitMath.MAX_OPACITY.
const float MAX_OPACITY = 0.999;
#ifdef PARTICLE_TRACED
// How far a shadow ray toward the sun reaches, in meters
const float TRACED_SUN_REACH = 512.0;
// How far below the horizon the sun's middle may be and still light a particle, its sine
const float SUN_BELOW = 0.01;
// How far short of a light its shadow rays stop, in meters, so the block it sits in doesn't hide it
const float LIGHT_CLEARANCE = 0.12;
// The most lights a particle traces a ray toward; past them, shadow maps where they have them
const uint MAX_TRACED_LIGHTS = 8u;
#endif

void main() {
    uint index = gl_GlobalInvocationID.x;
    if (index >= control.drawArgs.y) {
        return;
    }
    uint slot = drawn.indices[index];
    Particle particle = pool.particles[slot];
    if (behaviorVolumetric(particle.behavior)) {
        // The fog lights it
        return;
    }
    if (!behaviorLit(particle.behavior)) {
        radianceList.radiance[slot] = packParticleColor(vec4(0.0));
        return;
    }
    float anisotropy = behaviorAnisotropy(particle.behavior);
    vec3 renderPosition = particle.position + anchor;
    // In render space the view only turns, so its inverse is its transpose
    vec3 viewPosition = transpose(mat3(invViewMatrix)) * renderPosition;
    float depth = -viewPosition.z;
    vec3 toCamera = normalize(-renderPosition);

    // How thick the particle is, from its opacity now, and how much of its light it scatters
    float life = lifeFraction(particle.age, particle.lifetime);
    vec4 color = mix(unpackParticleColor(particle.colorStart),
        unpackParticleColor(particle.colorEnd), life);
    float thickness = -log(1.0 - min(color.a, MAX_OPACITY));
    float albedo = clamp(dot(color.rgb, vec3(1.0 / 3.0)), 0.0, 1.0);

    // The sun: through the cascades, and past them the sky map stands in for its shadow. Light
    // reaching the middle of the particle crossed half of it.
    vec3 renderSun = normalize((invViewMatrix * vec4(-directionalLight.direction, 0.0)).xyz);
    float cosTheta = dot(-renderSun, toCamera);
    float shadowDistance = -cascadeShadowSplits[NUM_CASCADES - 1].splitDistance;
    float sunVisible = sunVisibility(viewPosition, renderPosition, vec3(0.0));
    float sky = skyVisibility(renderPosition, UP);
    if (depth >= shadowDistance) {
#ifdef PARTICLE_TRACED
        // Past the cascades, a shadow ray, dimmed by the media it crosses, and the clouds' shadow
        sunVisible = renderSun.y > -SUN_BELOW
            ? rtVisibility(geometry, renderPosition, renderSun, TRACED_SUN_REACH, RT_MASK_SHADOW)
                * cloudSunlight(renderPosition)
            : 0.0;
#else
        sunVisible = min(sunVisible, sky);
#endif
    }
#ifdef PARTICLE_TRACED
    else if (sunVisible > 0.0) {
        // Within them, a ray through the media alone: Ultra leaves smoke out of the maps
        sunVisible *= rtVisibility(geometry, renderPosition, renderSun, TRACED_SUN_REACH,
            RT_MASK_MEDIA);
    }
#endif
    vec3 light = directionalLight.color * directionalLight.intensity * sunVisible
        * multipleScattering(0.5 * thickness, thickness, cosTheta, anisotropy, albedo);
    if (sunVisible > 0.0) {
        light *= sunTransmittance(viewPosition, renderPosition, vec3(0.0), true);
    }

    // The sky, the same from every way, which scattering keeps as it is
    vec3 ambient = environmentEnabled != 0 && environmentScale.w > 0.5
        ? environmentScale.rgb * environmentAverage() + glowAverage()
        : ambientLight.color * ambientLight.intensity;
    light += ambient * mix(skyLightFloor, 1.0, sky);

    // The lights of the cluster it is in on the screen
    vec4 clip = inverse(invProjectionMatrix) * vec4(viewPosition, 1.0);
    if (clip.w > 0.0) {
        vec2 ndc = clip.xy / clip.w;
        vec2 screen = clamp(vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5), 0.0, 1.0);
        uint cluster = findCluster(screen, depth);
        uint count = clusterData[cluster];
        uint firstIndex = CLUSTER_COUNT + cluster * MAX_LIGHTS_PER_CLUSTER;
#ifdef PARTICLE_TRACED
        uint traced = 0u;
#endif
        for (uint i = 0; i < count; ++i) {
            Light pointLight = lights[clusterData[firstIndex + i]];
            vec3 toLight = pointLight.position - viewPosition;
            float distance = length(toLight);
            if (distance >= pointLight.range) {
                continue;
            }
            toLight /= distance;
            float intensity = scaleIntensity(max(distance, lightRadius(pointLight)), pointLight.range)
                * pointLight.intensity;
            if (pointLight.type == LIGHT_TYPE_SPOT) {
                float spotAlpha = dot(-toLight, normalize(pointLight.direction));
                if (spotAlpha <= pointLight.cosOuter) {
                    continue;
                }
                float fadeWidth = pointLight.cosInner - pointLight.cosOuter;
                if (fadeWidth > 0.0) {
                    intensity *= clamp((spotAlpha - pointLight.cosOuter) / fadeWidth, 0.0, 1.0);
                }
            }
#ifdef PARTICLE_TRACED
            // A ray each, which sees smoke the maps don't: a particle is lit once a frame, with no
            // frames to average a sampled light over
            if (traced < MAX_TRACED_LIGHTS) {
                intensity *= rtVisibility(geometry, renderPosition, mat3(invViewMatrix) * toLight,
                    max(distance - max(LIGHT_CLEARANCE, lightRadius(pointLight)), 0.0),
                    RT_MASK_SHADOW);
                ++traced;
            } else
#endif
            if (pointLight.shadowMap >= 0) {
                intensity *= pointVisibility(pointLight, renderPosition, vec3(0.0));
            }
            float cosLight = dot(-toLight, normalize(-viewPosition));
            light += pointLight.color * intensity
                * multipleScattering(0.5 * thickness, thickness, cosLight, anisotropy, albedo);
        }
    }
    radianceList.radiance[slot] = packParticleColor(vec4(light, 1.0));
}

#endif
