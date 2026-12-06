#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_GOOGLE_include_directive : require

#include "surface_patch.glsl"

// Displaced surface patches for the scene pass, see surface_patch.glsl, with no vertex buffer: the
// patch and vertex come from the instance and vertex index. surface_patch.frag follows, which
// takes each pixel's normal from the field, so this hands it the patch rather than a normal.

layout(location = 0) out vec2 outLocal;
layout(location = 1) flat out uvec2 outFrame;
layout(location = 2) flat out ivec2 outColumn;
layout(location = 3) flat out uint outKey;
layout(location = 4) flat out float outTop;
layout(location = 5) flat out uint outMaterial;
layout(location = 6) flat out vec3 outViewX;
layout(location = 7) flat out vec3 outViewY;
layout(location = 8) flat out vec3 outViewZ;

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
    PatchVertex vertex = patchVertex(patches, gl_InstanceIndex, gl_VertexIndex);
    ivec4 entry = patches.instances[gl_InstanceIndex];
    DeformSurface surface = patches.table.surfaces[deformSlot(entry.xy, entry.z)];

    outLocal = vertex.local;
    outFrame = uvec2(patches);
    outColumn = entry.xy;
    outKey = deformHeightKey(surface.top);
    outTop = surface.top;
    outMaterial = vertex.material;
    mat3 toView = mat3(viewMatrix);
    outViewX = toView[0];
    outViewY = toView[1];
    outViewZ = toView[2];

    vec4 viewPosition = viewMatrix * vec4(vertex.position, 1.0);
    gl_Position = projectionMatrix * viewPosition;
}
