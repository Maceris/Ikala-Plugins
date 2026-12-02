#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_GOOGLE_include_directive : require

#include "surface_patch.glsl"

// Displaced surface patches into the near sun cascade, see surface_patch.glsl: prints catch the
// sun's shadow. The patch frame goes where shadow_baked.vert's visible list does.

layout(push_constant) uniform ShadowConstants {
    mat4 projViewMatrix;
    PatchFrame patches;
};

void main()
{
    PatchVertex vertex = patchVertex(patches, gl_InstanceIndex, gl_VertexIndex, false);
    gl_Position = projViewMatrix * vec4(vertex.position, 1.0);
}
