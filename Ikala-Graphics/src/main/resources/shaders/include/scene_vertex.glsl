#ifndef SCENE_VERTEX_GLSL
#define SCENE_VERTEX_GLSL

// The scene vertex shader for meshes in the full vertex format. The scene stage includes it
// with SCENE_SET 0, the transparent stage with its own set.
// SCENE_SET: which descriptor set holds the scene stage's bindings
// FUR_LAYER: defined for the fur layer's top, scene_fur.vert: each vertex is pushed out along its
// normal by its material's fur length
#ifndef SCENE_SET
#define SCENE_SET 0
#endif

#include "material.glsl"


layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normal;
layout(location = 2) in vec3 tangent;
layout(location = 3) in vec3 bitangent;
layout(location = 4) in vec2 texCoord;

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
// Where this vertex is now and where it was last frame, both seen through last frame's camera, for
// scene.frag's motion vectors, see GBuffer.MOTION
layout(location = 13) out vec4 outSeenNow;
layout(location = 14) out vec4 outSeenBefore;
#ifdef FUR_LAYER
// How much of its fur's length the vertex keeps: all of it, see scene_skinned_vertex.glsl
layout(location = 15) out float outFurScale;
#endif
#endif

layout(set = SCENE_SET, binding = 0) uniform Uniforms {
    mat4 projectionMatrix;
    mat4 viewMatrix;
#ifndef SCENE_TRANSPARENT
    // From this frame's render space to last frame's clip space, without jitter
    mat4 previousViewProjection;
#endif
};

// The model matrix of every instance slot, relative to the camera
layout(std430, set = SCENE_SET, binding = 1) readonly buffer Matrices {
	mat4 modelMatrices[];
};

layout(std430, set = SCENE_SET, binding = 2) readonly buffer Materials {
    Material materials[];
};

// What this pass draws, written by the culling pass: (instance slot, material) per instance,
// grouped by mesh. Each draw command's first instance points at its mesh's group.
layout(std430, set = SCENE_SET, binding = 3) readonly buffer Visible {
    uvec2 visible[];
};

#ifndef SCENE_TRANSPARENT
// Last frame's model matrix of every instance slot, relative to this frame's camera
layout(std430, set = SCENE_SET, binding = 4) readonly buffer PreviousMatrices {
    mat4 previousModelMatrices[];
};
#endif

void main()
{
    vec4 initPos = vec4(position, 1.0);
    vec4 initNormal = vec4(normal, 0.0);
    vec4 initTangent = vec4(tangent, 0.0);
    vec4 initBitangent = vec4(bitangent, 0.0);

    // gl_InstanceIndex already includes the base instance, unlike gl_InstanceID in OpenGL
    uvec2 instance = visible[gl_InstanceIndex];
    outMaterialIdx = instance.y;
#ifndef SCENE_TRANSPARENT
    outRemaps = uvec4(0xFFFFFFFFu);
    outShellSeed = 0u;
    outTint = uvec4(0xFFFFFFFFu);
    outTintMask = 0u;
    outDecalCoord = vec4(0.0);
    outDecal = uvec4(0u);
#endif

    mat4 modelMatrix = modelMatrices[instance.x];
    mat4 modelViewMatrix = viewMatrix * modelMatrix;
    outWorldPosition = modelMatrix * initPos;
#ifdef FUR_LAYER
    outFurScale = 1.0;
    float furLength = materials[instance.y].furLength;
    outWorldPosition.xyz += normalize(mat3(modelMatrix) * normal) * furLength;
#endif
    outViewPosition  = viewMatrix * outWorldPosition;
    gl_Position   = projectionMatrix * outViewPosition;
    outNormal     = normalize(modelViewMatrix * initNormal).xyz;
    outTangent    = normalize(modelViewMatrix * initTangent).xyz;
    outBitangent  = normalize(modelViewMatrix * initBitangent).xyz;
    outTextCoord  = texCoord;
#ifndef SCENE_TRANSPARENT
    outSeenNow = previousViewProjection * outWorldPosition;
    mat4 previousModel = previousModelMatrices[instance.x];
    vec4 before = previousModel * initPos;
#ifdef FUR_LAYER
    before.xyz += normalize(mat3(previousModel) * normal) * furLength;
#endif
    outSeenBefore = previousViewProjection * before;
#endif
}

#endif
