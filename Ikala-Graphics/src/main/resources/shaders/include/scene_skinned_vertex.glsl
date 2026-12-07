#ifndef SCENE_SKINNED_VERTEX_GLSL
#define SCENE_SKINNED_VERTEX_GLSL

// The scene vertex shader for skinned meshes: scene_vertex.glsl, with each vertex moved by its
// bones first. Drawn with scene.frag, so skinned meshes shade like everything else.
// FUR_LAYER: defined for the fur layer's top, scene_skinned_fur.vert: each vertex is pushed out
// along its normal by its material's fur length, scaled by its part's fur scales

#include "skinning.glsl"
#ifdef FUR_LAYER
#include "material.glsl"

layout(std430, set = 0, binding = 2) readonly buffer Materials {
    Material materials[];
};
#endif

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
// No material remaps or shells here, see scene_lod.vert
layout(location = 7) flat out uvec4 outRemaps;
layout(location = 8) flat out uint outShellSeed;
// The part's tint colors, one per mask channel, and its tint mask, see skinning.glsl
layout(location = 9) flat out uvec4 outTint;
layout(location = 10) flat out uint outTintMask;
// Where the vertex lies in its instance's decal's box, and how much it faces out of it, and the
// decal's art and colors, art 0 for none; see skinning.glsl
layout(location = 11) out vec4 outDecalCoord;
layout(location = 12) flat out uvec4 outDecal;
// Where this vertex is now and where it was last frame, both seen through last frame's camera, for
// scene.frag's motion vectors: last frame's pose and model matrix give where it was
layout(location = 13) out vec4 outSeenNow;
layout(location = 14) out vec4 outSeenBefore;
#ifdef FUR_LAYER
// How much of its fur's length the vertex keeps, see SkinnedPart.furScales
layout(location = 15) out float outFurScale;
#endif

layout(set = 0, binding = 0) uniform Uniforms {
    mat4 projectionMatrix;
    mat4 viewMatrix;
    // From this frame's render space to last frame's clip space, without jitter
    mat4 previousViewProjection;
};

// Where scene_lod.vert's level of detail tables go, since only one of them is bound at a time
layout(push_constant) uniform SkinnedConstants {
    SkinnedInstances data;
    SkinnedDraws draws;
};

void main()
{
    uvec4 draw = draws.draws[drawRecord(gl_InstanceIndex)];
    uvec4 fallbacks = draws.draws[drawRecord(gl_InstanceIndex) + 1u];
    SkinnedInstance instance = data.instances[drawInstance(draw)];
    outMaterialIdx = draw.y;
    outRemaps = uvec4(0xFFFFFFFFu);
    outShellSeed = 0u;
    outTextCoord = texCoord;
    outTint = tintColors(instance, draw.z, fallbacks);
    outTintMask = draw.w;
    outDecal = decalOf(instance, draw);
    outDecalCoord = outDecal.x == 0u ? vec4(0.0) : decalCoord(instance, position, normal);

    if (regionHidden(instance)) {
        gl_Position = HIDDEN_POSITION;
        outNormal = vec3(0.0, 1.0, 0.0);
        outTangent = vec3(1.0, 0.0, 0.0);
        outBitangent = vec3(0.0, 0.0, 1.0);
        outViewPosition = vec4(0.0);
        outWorldPosition = vec4(0.0);
        outSeenNow = vec4(0.0, 0.0, 0.0, 1.0);
        outSeenBefore = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }

    // Shape bones can scale unevenly, which bends normals a little; they are renormalized
    mat4 modelMatrix = instance.model * skinMatrix(data, instance);
    mat4 modelViewMatrix = viewMatrix * modelMatrix;
    outWorldPosition = modelMatrix * vec4(position, 1.0);
#ifdef FUR_LAYER
    outFurScale = furScale(data, draws.draws[drawRecord(gl_InstanceIndex) + 2u]);
    float furLength = materials[draw.y].furLength * outFurScale;
    outWorldPosition.xyz += normalize(mat3(modelMatrix) * normal) * furLength;
#endif
    outViewPosition = viewMatrix * outWorldPosition;
    gl_Position = projectionMatrix * outViewPosition;
    outNormal = normalize(modelViewMatrix * vec4(normal, 0.0)).xyz;
    outTangent = normalize(modelViewMatrix * vec4(tangent, 0.0)).xyz;
    outBitangent = normalize(modelViewMatrix * vec4(bitangent, 0.0)).xyz;

    outSeenNow = previousViewProjection * outWorldPosition;
    mat4 previousModel = instance.previousModel * previousSkinMatrix(data, instance);
    vec4 before = previousModel * vec4(position, 1.0);
#ifdef FUR_LAYER
    before.xyz += normalize(mat3(previousModel) * normal) * furLength;
#endif
    outSeenBefore = previousViewProjection * before;
}

#endif
