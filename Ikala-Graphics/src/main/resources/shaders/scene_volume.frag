#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_GOOGLE_include_directive : require
#extension GL_EXT_nonuniform_qualifier : enable

#include "color.glsl"
#include "coverage_bricks.glsl"
#include "material.glsl"
#include "roughening.glsl"
#include "pcg.glsl"
#include "quaternion.glsl"

// Coverage volumes, see CoverageVolume and CoverageBricks: each fragment of a brick's box walks
// the brick a voxel at a time (Amanatides and Woo 1987), each voxel's microflakes stopping light by
// their density times the area they project along the ray, sqrt(w^T S w) for the voxel's SGGX
// matrix S (Heitz et al., The SGGX Microflake Distribution, 2015). Coverage is stochastic: the
// walk stops where the light stopped so far passes a random threshold for the pixel and frame, and
// writes a surface there into the g-buffer, as hashed alpha testing does, so temporal
// antialiasing averages the coverage. The surface's normal is the mean of a few samples of the
// microflakes' visible normals (the paper's algorithm 1): lit by lights.frag as a diffuse surface,
// one sample would be one sample of the diffuse microflake phase function (its equation 26), but
// so noisy that temporal antialiasing's history clamping keeps the noise; the mean shades smoothly,
// a little brighter than the true average. The samples' spread widens the roughness, see
// roughening.glsl, so the mean doesn't shine sharper than the microflakes it stands for.
//
// Boxes are drawn by their front faces, since volumes are only drawn far off and the camera is
// never inside one; the walk starts where the ray enters the box, and the depth it writes is never
// in front of the face's, so the depth test drops boxes behind what is already drawn before their
// walks run.

layout(location = 0) in vec3 outRender;
layout(location = 1) flat in vec3 outCorner;
layout(location = 2) flat in vec4 outTurn;
layout(location = 3) flat in vec2 outCell;
layout(location = 4) flat in uint outSlot;
layout(location = 5) flat in uvec4 outRemapFrom;
layout(location = 6) flat in uvec4 outRemapTo;
layout(location = 7) flat in uint outRemapCount;

// Never in front of the box's face, see above
layout(depth_greater) out float gl_FragDepth;

layout(location = 0) out vec4 buffBaseColor;
layout(location = 1) out vec4 buffNormal;
layout(location = 2) out vec4 buffTangent;
layout(location = 3) out uint buffMaterial;
layout(location = 4) out vec4 buffEmission;

layout(set = 0, binding = 0) uniform Uniforms {
    mat4 projectionMatrix;
    mat4 viewMatrix;
};

layout(std430, set = 0, binding = 2) readonly buffer Materials {
    Material materials[];
};

layout(set = 1, binding = 0) uniform sampler2D bindlessTextures[];

#include "material_average.glsl"

layout(push_constant) uniform SceneConstants {
    layout(offset = 24) uint frame;
    uint debugSources;
    Bricks bricks;
};

// The specular a volume's surfaces get, as materials' default
const float SPECULAR = 0.5;
const float TWO_PI = 6.28318530718;
// Samples of the visible normals the surface's normal is the mean of
const int NORMAL_SAMPLES = 8;

// A sample of the visible normals of the microflakes S stands for, seen from wi (toward the
// viewer), after Heitz et al.'s algorithm 1
vec3 sampleVisibleNormal(vec3 wi, mat3 S, float u1, float u2)
{
    vec3 wk = abs(wi.x) < 0.9 ? normalize(cross(wi, vec3(1.0, 0.0, 0.0)))
                              : normalize(cross(wi, vec3(0.0, 1.0, 0.0)));
    vec3 wj = cross(wi, wk);
    float skk = dot(wk, S * wk);
    float sjj = dot(wj, S * wj);
    float sii = dot(wi, S * wi);
    float skj = dot(wk, S * wj);
    float ski = dot(wk, S * wi);
    float sji = dot(wj, S * wi);
    float det = skk * sjj * sii - skj * skj * sii - ski * ski * sjj - sji * sji * skk
        + 2.0 * skj * ski * sji;
    float sqrtDet = sqrt(max(det, 1e-12));
    float inverseSqrtSii = 1.0 / sqrt(max(sii, 1e-12));
    float tmp = sqrt(max(sjj * sii - sji * sji, 1e-12));
    vec3 mk = vec3(sqrtDet / tmp, 0.0, 0.0);
    vec3 mj = inverseSqrtSii * vec3(-(ski * sji - skj * sii) / tmp, tmp, 0.0);
    vec3 mi = inverseSqrtSii * vec3(ski, sji, sii);
    float r = sqrt(u1);
    float u = r * cos(TWO_PI * u2);
    float v = r * sin(TWO_PI * u2);
    float w = sqrt(max(0.0, 1.0 - u * u - v * v));
    vec3 m = normalize(u * mk + v * mj + w * mi);
    return normalize(m.x * wk + m.y * wj + m.z * wi);
}

void main()
{
    float cell = outCell.x;
    float scale = outCell.y;
    vec3 direction = normalize(outRender);
    // The ray in the brick's voxels: the camera is at the render origin
    vec3 localDirection = unrotate(outTurn, direction) / cell;
    vec3 localOrigin = unrotate(outTurn, -outCorner) / cell;

    // The pixel's random numbers: the threshold, then the normal's sample
    uint seed = uint(gl_FragCoord.x) ^ (uint(gl_FragCoord.y) << 16) ^ pcg(frame ^ (outSlot << 8));
    float threshold = -log(max(1.0 - pcgRandom(seed), 1e-6));

    // The microflakes' facing is in the model's axes
    vec3 modelDirection = unrotate(outTurn, direction);
    float hit;
    uvec4 data;
    mat3 S;
    if (!brickWalk(bricks, outSlot, localOrigin, localDirection, modelDirection, scale, threshold,
            hit, data, S)) {
        discard;
        // Discarding goes on running, and there is no voxel to shade
        return;
    }
    vec3 render = direction * hit;
    vec4 clip = projectionMatrix * viewMatrix * vec4(render, 1.0);
    float fragmentDepth = clip.z / clip.w;
    if (!(fragmentDepth >= 0.0 && fragmentDepth <= 1.0)) {
        discard;
    }
    gl_FragDepth = fragmentDepth;
    vec3 sampled = vec3(0.0);
    for (int n = 0; n < NORMAL_SAMPLES; ++n) {
        // Stratified over the disk's angle
        float angle = (float(n) + pcgRandom(seed)) / float(NORMAL_SAMPLES);
        sampled += sampleVisibleNormal(-modelDirection, S, pcgRandom(seed), angle);
    }
    float spread = length(sampled) / float(NORMAL_SAMPLES);
    sampled = normalize(sampled);
    if (any(isnan(sampled))) {
        // A matrix too flat to sample: face the viewer
        sampled = -modelDirection;
    }
    vec3 normal = rotate(outTurn, sampled);
    vec3 viewNormal = normalize(mat3(viewMatrix) * normal);
    if (any(isnan(viewNormal)) || any(isinf(viewNormal))) {
        viewNormal = normalize(mat3(viewMatrix) * -direction);
    }
    vec3 across = abs(viewNormal.x) < 0.9 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    vec3 tangent = normalize(cross(viewNormal, across));
    vec4 extra = unpackUnorm4x8(data.x);
    vec3 color = unpackUnorm4x8(data.y).rgb;
    float roughness = extra.z;
    float metallic = extra.w;
    if (bricks.words[outSlot].w != 0u) {
        // A model's voxel names its material, through the instance's remaps, and its
        // shade against that material's average
        uint material = data.y & 0xFFFFu;
        uint own = material;
        for (uint r = 0u; r < outRemapCount; ++r) {
            if (outRemapFrom[r] == own) {
                material = outRemapTo[r];
            }
        }
        vec3 linear;
        averageLook(materials[material], linear, roughness, metallic);
        float shade = float((data.y >> 16) & 0xFFu) / 255.0;
        color = linearToSRGB(linear * shade);
    }
    buffBaseColor = vec4(color, SPECULAR);
    buffNormal = vec4(viewNormal, roughenBySpread(roughness, spread));
    buffTangent = vec4(tangent, metallic);
    buffMaterial = 0u;
    buffEmission = vec4(0.0, 0.0, 0.0, 1.0);
}
