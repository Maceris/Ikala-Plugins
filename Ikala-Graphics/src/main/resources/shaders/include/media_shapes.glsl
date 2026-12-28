#ifndef MEDIA_SHAPES_GLSL
#define MEDIA_SHAPES_GLSL

#include "fog.glsl"

// The shapes media fill, shared by the fog volume's injection (fog_inject_main.glsl) and Ultra
// quality's rays (ultra/rt_media.glsl): medium volumes, boxes, spheres and upright cylinders with
// soft edges and drifting noise, and, for rays, volumetric particles' balls of smoke. FogMath has
// the math in Java, with tests; keep them in step.

// One medium volume, see FogRender.writeMedia: its middle in render space and its shape; the
// rotation from render space to its own frame; its half size and soft edge's width; its albedo and
// density; its emission and noise feature size; its noise's drift and strength; and its anisotropy.
// A ball of smoke, for rays, has its radius in the half size's x and its density in its middle.
struct MediumVolume {
    vec4 centerShape;
    vec4 toLocal;
    vec4 halfSizeEdge;
    vec4 albedoDensity;
    vec4 emissionNoiseScale;
    vec4 noiseOffsetStrength;
    // x: its anisotropy
    vec4 phase;
};

// The shapes, see MediumVolume.Shape, and a volumetric particle's ball, whose density falls off as
// (1 - (d / r)^2)^2 from its middle, see ParticleMath.sphereProfile
const int SHAPE_BOX = 0;
const int SHAPE_SPHERE = 1;
const int SHAPE_CYLINDER = 2;
const int SHAPE_BALL = 3;

// Turn a vector by a quaternion
vec3 rotateBy(vec4 q, vec3 v) {
    vec3 t = 2.0 * cross(q.xyz, v);
    return v + q.w * t + cross(q.xyz, t);
}

// How far a point is outside a shape, negative inside, in its own frame; FogMath has them in Java
float shapeDistance(int shape, vec3 p, vec3 halfSize) {
    if (shape == SHAPE_BOX) {
        vec3 q = abs(p) - halfSize;
        return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0);
    }
    if (shape == SHAPE_SPHERE || shape == SHAPE_BALL) {
        return length(p) - halfSize.x;
    }
    vec2 d = vec2(length(p.xz) - halfSize.x, abs(p.y) - halfSize.y);
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0);
}

// How far a ray from a point inside a shape goes before it leaves, in its own frame
float shapeChord(int shape, vec3 p, vec3 d, vec3 halfSize) {
    // Slabs across the axes a box or a cylinder's height bound
    vec3 safe = mix(d, vec3(1e-6), lessThan(abs(d), vec3(1e-6)));
    vec3 slab = (sign(safe) * halfSize - p) / safe;
    if (shape == SHAPE_BOX) {
        return max(0.0, min(slab.x, min(slab.y, slab.z)));
    }
    if (shape == SHAPE_SPHERE || shape == SHAPE_BALL) {
        float b = dot(p, d);
        float c = dot(p, p) - halfSize.x * halfSize.x;
        return max(0.0, -b + sqrt(max(b * b - c, 0.0)));
    }
    // Across the circle, then the height
    vec2 q = p.xz;
    vec2 e = d.xz;
    float a = dot(e, e);
    float across = 1e30;
    if (a > 1e-12) {
        float b = dot(q, e);
        float c = dot(q, q) - halfSize.x * halfSize.x;
        across = (-b + sqrt(max(b * b - a * c, 0.0))) / a;
    }
    return max(0.0, min(across, slab.y));
}

// Where a line through a point along a unit direction is inside a shape, in its own frame: from x
// to y along it, y below x where it misses, see FogMath.shapeSpan
vec2 shapeSpan(int shape, vec3 p, vec3 d, vec3 halfSize) {
    vec3 safe = mix(d, vec3(1e-6), lessThan(abs(d), vec3(1e-6)));
    vec3 near = (-sign(safe) * halfSize - p) / safe;
    vec3 far = (sign(safe) * halfSize - p) / safe;
    if (shape == SHAPE_BOX) {
        return vec2(max(near.x, max(near.y, near.z)), min(far.x, min(far.y, far.z)));
    }
    if (shape == SHAPE_SPHERE || shape == SHAPE_BALL) {
        float b = dot(p, d);
        float c = dot(p, p) - halfSize.x * halfSize.x;
        float h = b * b - c;
        if (h < 0.0) {
            return vec2(1.0, -1.0);
        }
        h = sqrt(h);
        return vec2(-b - h, -b + h);
    }
    // The circle across, then the height's slab
    vec2 q = p.xz;
    vec2 e = d.xz;
    float a = dot(e, e);
    vec2 across = vec2(-1e30, 1e30);
    float c = dot(q, q) - halfSize.x * halfSize.x;
    if (a > 1e-12) {
        float b = dot(q, e);
        float h = b * b - a * c;
        if (h < 0.0) {
            return vec2(1.0, -1.0);
        }
        h = sqrt(h);
        across = vec2(-b - h, -b + h) / a;
    } else if (c > 0.0) {
        return vec2(1.0, -1.0);
    }
    return vec2(max(across.x, near.y), min(across.y, far.y));
}

// A well spread hash of a lattice point, 0 to 1
float latticeHash(vec3 p) {
    uvec3 q = uvec3(ivec3(p) + 32768);
    uint h = q.x * 73856093u ^ q.y * 19349663u ^ q.z * 83492791u;
    h = (h ^ (h >> 16)) * 0x7feb352du;
    h = (h ^ (h >> 15)) * 0x846ca68bu;
    return float(h ^ (h >> 16)) / 4294967295.0;
}

// Smooth value noise, 0 to 1
float valueNoise(vec3 p) {
    vec3 cell = floor(p);
    vec3 f = p - cell;
    vec3 u = f * f * (3.0 - 2.0 * f);
    float x00 = mix(latticeHash(cell), latticeHash(cell + vec3(1, 0, 0)), u.x);
    float x10 = mix(latticeHash(cell + vec3(0, 1, 0)), latticeHash(cell + vec3(1, 1, 0)), u.x);
    float x01 = mix(latticeHash(cell + vec3(0, 0, 1)), latticeHash(cell + vec3(1, 0, 1)), u.x);
    float x11 = mix(latticeHash(cell + vec3(0, 1, 1)), latticeHash(cell + vec3(1, 1, 1)), u.x);
    return mix(mix(x00, x10, u.y), mix(x01, x11, u.y), u.z);
}

// Two octaves of value noise, 0 to 1
float mediumNoise(vec3 p) {
    return (valueNoise(p) * 2.0 + valueNoise(p * 2.03 + 17.0)) / 3.0;
}

// A medium volume's density at a point offset from its middle in render space, given how far inside
// its soft edge that is, 0 to 1: broken up by noise fixed in the world, drifting with the wind.
// Without noise its feature size isn't read, as it may be too small to divide by.
float mediumDensityInside(MediumVolume medium, vec3 offset, float inside) {
    float strength = medium.noiseOffsetStrength.w;
    float noise = strength > 0.0
        ? mediumNoise((offset + medium.noiseOffsetStrength.xyz) / medium.emissionNoiseScale.w)
        : 1.0;
    return medium.albedoDensity.w * inside * (1.0 - strength * (1.0 - noise));
}

// A medium volume's density at a point offset from its middle in render space: soft at its edge and
// broken up by its noise; 0 outside
float mediumDensity(MediumVolume medium, vec3 offset) {
    vec3 local = rotateBy(medium.toLocal, offset);
    int shape = int(medium.centerShape.w);
    float inside = edgeWeight(shapeDistance(shape, local, medium.halfSizeEdge.xyz),
        medium.halfSizeEdge.w);
    if (inside <= 0.0) {
        return 0.0;
    }
    return mediumDensityInside(medium, offset, inside);
}

#endif
