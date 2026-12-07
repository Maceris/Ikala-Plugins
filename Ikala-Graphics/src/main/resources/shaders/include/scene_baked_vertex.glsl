#ifndef SCENE_BAKED_VERTEX_GLSL
#define SCENE_BAKED_VERTEX_GLSL

// SCENE_SET: which descriptor set holds the scene stage's bindings
#ifndef SCENE_SET
#define SCENE_SET 0
#endif

// The scene vertex shader for baked sections, which come in the compact vertex format of
// BakedVertex rather than the full one scene.vert reads. Everything after the inputs matches
// scene.vert, and the same fragment shader follows.

layout(location = 0) in ivec4 position;      // xyz: steps from the section's origin, w: user data
layout(location = 1) in vec2 normalOct;      // octahedral
layout(location = 2) in vec2 tangentOct;     // octahedral
layout(location = 3) in vec2 texCoord;
layout(location = 4) in uvec2 materialFlags; // x: material index, y: flags, see BakedVertex

layout(location = 0) out vec3 outNormal;
layout(location = 1) out vec3 outTangent;
layout(location = 2) out vec3 outBitangent;
layout(location = 3) out vec2 outTextCoord;
layout(location = 4) out vec4 outViewPosition;
layout(location = 5) out vec4 outWorldPosition;
layout(location = 6) flat out uint outMaterialIdx;
// Only scene.frag reads these; the transparent stage's fragment shaders don't, so its vertex
// shaders define SCENE_TRANSPARENT and leave them out rather than write what nothing reads
#ifndef SCENE_TRANSPARENT
// A model instance's material remaps, see scene_lod.vert; none here
layout(location = 7) flat out uvec4 outRemaps;
// A seed per triangle for a shell's threshold, see scene_lod.vert; no shells here
layout(location = 8) flat out uint outShellSeed;
// No tint: scene.frag reads these only for skinned meshes, see scene_skinned.vert, but Vulkan
// wants every input it declares written
layout(location = 9) flat out uvec4 outTint;
layout(location = 10) flat out uint outTintMask;
// No decals here, see scene_skinned.vert
layout(location = 11) out vec4 outDecalCoord;
layout(location = 12) flat out uvec4 outDecal;
// No motion: these don't move on their own, and their pipelines don't write the motion target,
// but Vulkan wants every input scene.frag declares written
layout(location = 13) out vec4 outSeenNow;
layout(location = 14) out vec4 outSeenBefore;
#endif

layout(set = SCENE_SET, binding = 0) uniform Uniforms {
    mat4 projectionMatrix;
    mat4 viewMatrix;
};

// The model matrix of every instance slot, relative to the camera. A section's is scaled from
// steps to units.
layout(std430, set = SCENE_SET, binding = 1) readonly buffer Matrices {
	mat4 modelMatrices[];
};

// What this pass draws, written by the culling pass: (instance slot, material) per instance. The
// material comes from each vertex instead, since a section mixes many.
layout(std430, set = SCENE_SET, binding = 3) readonly buffer Visible {
    uvec2 visible[];
};

// Set in the flags when the bitangent is -(normal x tangent)
const uint FLAG_FLIPPED_BITANGENT = 1;
// Set on faces drawn only into shadow maps, see BakedVertex.FLAG_SHADOW_ONLY
const uint FLAG_SHADOW_ONLY = 16u;

#ifndef SCENE_TRANSPARENT
#include "surface_patch.glsl"

// Set on a pressable surface's flat top, with which corner of its column a vertex is: near the
// camera a displaced patch draws the top instead, see surface_patch.glsl
const uint FLAG_SURFACE_TOP = 2u;
const uint FLAG_CORNER_X = 4u;
const uint FLAG_CORNER_Z = 8u;
// Set on a surface's tops and sides, which move while their columns ease to a new height, see
// BakedVertex.FLAG_EASED
const uint FLAG_EASED = 32u;

// The frame's patches, pushed before baked draws where level of detail's draws put their tables
layout(push_constant) uniform BakedConstants {
    PatchFrame patches;
};

// Whether a flat top's vertex, in render space, is in a column a patch draws
bool patchCovers(vec3 position, uint flags) {
    vec2 corner = vec2((flags & FLAG_CORNER_X) != 0u ? 1.0 : 0.0,
                       (flags & FLAG_CORNER_Z) != 0u ? 1.0 : 0.0);
    // The column's middle, from the camera's column
    ivec2 offset = ivec2(floor(position.xz + (0.5 - corner) + patches.cameraFraction));
    return max(abs(offset.x), abs(offset.y)) <= patches.radius;
}

// How far a surface's vertex, in render space, is drawn from where it was baked while its columns
// ease to a new height: it stands on a corner of the columns, at a surface's top there
float easedOffset(vec3 position) {
    ivec2 point = ivec2(round(position.xz + patches.cameraFraction)) + patches.cameraColumn;
    uint key = deformHeightKey(position.y + patches.cameraY);
    return patchOffsetAt(patches, point, key);
}
#endif

// Undo the octahedral folding BakedVertex.octahedral does
vec3 fromOctahedral(vec2 e)
{
    vec3 v = vec3(e, 1.0 - abs(e.x) - abs(e.y));
    if (v.z < 0.0) {
        v.xy = (1.0 - abs(v.yx)) * vec2(v.x >= 0.0 ? 1.0 : -1.0, v.y >= 0.0 ? 1.0 : -1.0);
    }
    return normalize(v);
}

void main()
{
    vec3 normal = fromOctahedral(normalOct);
    vec3 tangent = fromOctahedral(tangentOct);
    float handedness = (materialFlags.y & FLAG_FLIPPED_BITANGENT) != 0 ? -1.0 : 1.0;
    vec3 bitangent = handedness * cross(normal, tangent);

    uvec2 instance = visible[gl_InstanceIndex];
    outMaterialIdx = materialFlags.x;
#ifndef SCENE_TRANSPARENT
    outRemaps = uvec4(0xFFFFFFFFu);
    outShellSeed = 0u;
    outTint = uvec4(0xFFFFFFFFu);
    outTintMask = 0u;
    outDecalCoord = vec4(0.0);
    outDecal = uvec4(0u);
    outSeenNow = vec4(0.0, 0.0, 0.0, 1.0);
    outSeenBefore = vec4(0.0, 0.0, 0.0, 1.0);
#endif

    mat4 modelMatrix = modelMatrices[instance.x];
    mat4 modelViewMatrix = viewMatrix * modelMatrix;
    outWorldPosition = modelMatrix * vec4(vec3(position.xyz), 1.0);
#ifndef SCENE_TRANSPARENT
    if ((materialFlags.y & FLAG_EASED) != 0u && patches.easing != 0) {
        outWorldPosition.y += easedOffset(outWorldPosition.xyz);
    }
#endif
    outViewPosition  = viewMatrix * outWorldPosition;
    gl_Position   = projectionMatrix * outViewPosition;
    // The section's scale is uniform, so normalizing undoes it
    outNormal     = normalize(modelViewMatrix * vec4(normal, 0.0)).xyz;
    outTangent    = normalize(modelViewMatrix * vec4(tangent, 0.0)).xyz;
    outBitangent  = normalize(modelViewMatrix * vec4(bitangent, 0.0)).xyz;
    outTextCoord  = texCoord;
    if ((materialFlags.y & FLAG_SHADOW_ONLY) != 0u) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    }
#ifndef SCENE_TRANSPARENT
    if ((materialFlags.y & FLAG_SURFACE_TOP) != 0u && patches.radius >= 0
            && patchCovers(outWorldPosition.xyz, materialFlags.y)) {
        gl_Position = PATCH_HIDDEN;
    }
#endif
}

#endif
