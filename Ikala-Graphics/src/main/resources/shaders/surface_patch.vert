#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_GOOGLE_include_directive : require

#include "surface_patch.glsl"

// Displaced surface patches for the scene pass, see surface_patch.glsl, with no vertex buffer: the
// patch and vertex come from the instance and vertex index. Everything after matches
// scene_baked_vertex.glsl, and scene.frag follows.

layout(location = 0) out vec3 outNormal;
layout(location = 1) out vec3 outTangent;
layout(location = 2) out vec3 outBitangent;
layout(location = 3) out vec2 outTextCoord;
layout(location = 4) out vec4 outViewPosition;
layout(location = 5) out vec4 outWorldPosition;
layout(location = 6) flat out uint outMaterialIdx;
layout(location = 7) flat out uvec4 outRemaps;
layout(location = 8) flat out uint outShellSeed;
layout(location = 9) flat out uvec4 outTint;
layout(location = 10) flat out uint outTintMask;
layout(location = 11) out vec4 outDecalCoord;
layout(location = 12) flat out uvec4 outDecal;

layout(set = 0, binding = 0) uniform Uniforms {
    mat4 projectionMatrix;
    mat4 viewMatrix;
};

// The frame's patches, where level of detail's draws push their tables
layout(push_constant) uniform PatchConstants {
    PatchFrame patches;
};

void main()
{
    PatchVertex vertex = patchVertex(patches, gl_InstanceIndex, gl_VertexIndex, true);
    // u along x and v along z, as on a baked top
    vec3 tangent = normalize(vec3(vertex.normal.y, -vertex.normal.x, 0.0));
    vec3 bitangent = cross(tangent, vertex.normal);

    outMaterialIdx = vertex.material;
    outRemaps = uvec4(0xFFFFFFFFu);
    outShellSeed = 0u;
    outTint = uvec4(0xFFFFFFFFu);
    outTintMask = 0u;
    outDecalCoord = vec4(0.0);
    outDecal = uvec4(0u);

    outWorldPosition = vec4(vertex.position, 1.0);
    outViewPosition = viewMatrix * outWorldPosition;
    gl_Position = projectionMatrix * outViewPosition;
    outNormal = normalize((viewMatrix * vec4(vertex.normal, 0.0)).xyz);
    outTangent = normalize((viewMatrix * vec4(tangent, 0.0)).xyz);
    outBitangent = normalize((viewMatrix * vec4(bitangent, 0.0)).xyz);
    outTextCoord = vertex.local;
}
