#ifndef ULTRA_GBUFFER_GLSL
#define ULTRA_GBUFFER_GLSL

// Reading the g-buffer and picking directions, for Ultra quality's compute passes. Needs
// lighting.glsl included first, for the g-buffer's bindless slots and the inverse projection.

#include "gbuffer.glsl"

const float GOLDEN = 0.61803398875;
const float TAU = 6.28318530718;

// The view space position at a pixel of a screen of a size, from depth, as lights.frag works it out
vec3 viewPositionAt(ivec2 pixel, ivec2 size)
{
    vec2 textCoord = (vec2(pixel) + 0.5) / vec2(size);
    float depth = texelFetch(bindlessTextures[nonuniformEXT(depthSamplerIndex)], pixel, 0).x;
    vec4 clip = vec4(textCoord.x * 2.0 - 1.0, 1.0 - textCoord.y * 2.0, depth, 1.0);
    vec4 viewW = invProjectionMatrix * clip;
    return viewW.xyz / viewW.w;
}

// The pixel a point relative to the camera lands on, on a screen of a size, false where it is off
// the screen or behind the camera
bool screenPixel(vec3 render, vec2 size, out ivec2 pixel) {
    vec3 view = transpose(mat3(invViewMatrix)) * render;
    pixel = ivec2(0);
    if (view.z >= 0.0) {
        return false;
    }
    vec4 clip = projectionMatrix * vec4(view, 1.0);
    vec2 ndc = clip.xy / clip.w;
    if (any(greaterThan(abs(ndc), vec2(1.0)))) {
        return false;
    }
    pixel = clamp(ivec2(vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5) * size), ivec2(0),
        ivec2(size) - 1);
    return true;
}

// The surface's own normal at a pixel in view space, rebuilt from the depth around it, or the
// g-buffer's normal where the two disagree or the surface keeps its own shape
vec3 geometricNormalAt(ivec2 pixel, ivec2 size, vec3 viewPosition, vec3 normal, bool ownShape)
{
    ivec2 last = size - 1;
    vec3 stepX = smootherStep(viewPosition,
        viewPositionAt(ivec2(max(pixel.x - 1, 0), pixel.y), size),
        viewPositionAt(ivec2(min(pixel.x + 1, last.x), pixel.y), size));
    vec3 stepY = smootherStep(viewPosition,
        viewPositionAt(ivec2(pixel.x, max(pixel.y - 1, 0)), size),
        viewPositionAt(ivec2(pixel.x, min(pixel.y + 1, last.y)), size));
    vec3 geometric = normalize(cross(stepX, stepY));
    if (dot(geometric, viewPosition) > 0) {
        geometric = -geometric;
    }
    if (ownShape || !(dot(geometric, normal) >= GEOMETRIC_NORMAL_AGREEMENT)) {
        return normal;
    }
    return geometric;
}

// Two directions at right angles to an axis and each other
void basisAround(vec3 axis, out vec3 tangent, out vec3 bitangent)
{
    vec3 helper = abs(axis.y) < 0.99 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    tangent = normalize(cross(helper, axis));
    bitangent = cross(axis, tangent);
}

// A normal of a GGX surface as rough as alpha, picked from those a view along a tangent space
// direction sees, by u in [0, 1)
// (Heitz 2018, by Dupuy and Benyoub's spherical caps)
vec3 visibleNormal(vec3 view, float alpha, vec2 u)
{
    vec3 stretched = normalize(vec3(alpha * view.xy, view.z));
    float phi = TAU * u.x;
    float z = (1.0 - u.y) * (1.0 + stretched.z) - stretched.z;
    float sinTheta = sqrt(clamp(1.0 - z * z, 0.0, 1.0));
    vec3 hemisphere = vec3(sinTheta * cos(phi), sinTheta * sin(phi), z) + stretched;
    return normalize(vec3(alpha * hemisphere.xy, max(hemisphere.z, 0.0)));
}

// A direction within a cone around an axis, from two numbers in [0, 1), uniform over the cone's cap
vec3 coneDirection(vec3 axis, float radius, vec2 u)
{
    float cosMax = cos(radius);
    float cosTheta = mix(1.0, cosMax, u.x);
    float sinTheta = sqrt(max(0.0, 1.0 - cosTheta * cosTheta));
    float phi = TAU * u.y;
    vec3 tangent;
    vec3 bitangent;
    basisAround(axis, tangent, bitangent);
    return normalize(axis * cosTheta + (tangent * cos(phi) + bitangent * sin(phi)) * sinTheta);
}

// A direction over the hemisphere around a normal, from two numbers in [0, 1), more of them the
// nearer the normal, in proportion to the cosine: the light a diffuse surface takes in
vec3 cosineDirection(vec3 normal, vec2 u)
{
    float r = sqrt(u.x);
    float phi = TAU * u.y;
    vec3 tangent;
    vec3 bitangent;
    basisAround(normal, tangent, bitangent);
    return normalize(tangent * (r * cos(phi)) + bitangent * (r * sin(phi))
        + normal * sqrt(max(0.0, 1.0 - u.x)));
}

#endif

// A unit vector folded onto an octahedron and packed into one word, 16 bits a coordinate
uint packNormal(vec3 n)
{
    n /= abs(n.x) + abs(n.y) + abs(n.z);
    vec2 folded = n.z >= 0.0 ? n.xy : (1.0 - abs(n.yx)) * vec2(n.x >= 0.0 ? 1.0 : -1.0,
        n.y >= 0.0 ? 1.0 : -1.0);
    return packSnorm2x16(folded);
}

// The unit vector packNormal packed
vec3 unpackNormal(uint packed)
{
    vec2 f = unpackSnorm2x16(packed);
    vec3 n = vec3(f, 1.0 - abs(f.x) - abs(f.y));
    float t = max(-n.z, 0.0);
    n.x += n.x >= 0.0 ? -t : t;
    n.y += n.y >= 0.0 ? -t : t;
    return normalize(n);
}
