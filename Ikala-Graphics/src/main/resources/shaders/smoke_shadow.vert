#version 460
#extension GL_GOOGLE_include_directive : require
#extension GL_EXT_buffer_reference : require

// A volumetric particle's ball of smoke, as a square facing the sun in a cascade's translucent
// maps, see smoke_shadow.frag: six vertices per particle, one instance per entry of the alive list,
// drawn indirectly with the billboards' count. Billboards draw nothing here.

#include "particles.glsl"

layout(push_constant) uniform Constants {
    // The cascade's projection and view, from render space; orthographic
    mat4 projectionViewMatrix;
    ParticleBuffer pool;
    // The alive list the billboards draw
    IndexList drawn;
    // The pool's anchor in render space: the anchor minus the camera
    vec3 anchor;
};

// Where in the square, -1 to 1 across its radius
layout(location = 0) out vec2 outCorner;
// The cascade depth of its middle, how far the depth goes over its radius toward the sun, and the
// absorbance of a line through its middle
layout(location = 1) flat out vec3 outMiddleReachAbsorbance;

const vec2 CORNERS[6] = vec2[](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(1.0, 1.0),
    vec2(-1.0, -1.0), vec2(1.0, 1.0), vec2(-1.0, 1.0));

// Opacity is kept below 1, so the absorbance stays finite, as sphereDensity does
const float MAX_OPACITY = 0.999;

void main() {
    Particle particle = pool.particles[drawn.indices[gl_InstanceIndex]];
    float life = lifeFraction(particle.age, particle.lifetime);
    float opacity = mix(unpackParticleColor(particle.colorStart).a,
        unpackParticleColor(particle.colorEnd).a, life);
    float radius = 0.5 * mix(particle.sizeStart, particle.sizeEnd, life);
    outCorner = vec2(0.0);
    outMiddleReachAbsorbance = vec3(0.0);
    if (!behaviorVolumetric(particle.behavior) || radius <= 0.0 || opacity <= 0.0) {
        // Every vertex at one point: nothing is drawn
        gl_Position = vec4(0.0, 0.0, 2.0, 1.0);
        return;
    }
    vec4 middle = projectionViewMatrix * vec4(particle.position + anchor, 1.0);
    // An orthographic map: how far a meter goes across, down and in depth
    mat4 m = projectionViewMatrix;
    vec2 across = vec2(length(vec3(m[0][0], m[1][0], m[2][0])),
        length(vec3(m[0][1], m[1][1], m[2][1])));
    float deep = length(vec3(m[0][2], m[1][2], m[2][2]));
    vec2 corner = CORNERS[gl_VertexIndex];
    outCorner = corner;
    outMiddleReachAbsorbance = vec3(middle.z, deep * radius,
        -log(1.0 - min(opacity, MAX_OPACITY)));
    gl_Position = vec4(middle.xy + corner * across * radius, middle.z, 1.0);
}
