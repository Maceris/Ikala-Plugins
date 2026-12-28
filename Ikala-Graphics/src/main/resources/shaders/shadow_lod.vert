#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_GOOGLE_include_directive : require

#include "lod_tables.glsl"
#include "quaternion.glsl"

// The shadow vertex shader for level of detail clusters: shadow.vert, reading the position from the
// vertex format of LodVertex the way scene_lod.vert does, instances of models included.

layout(location = 0) in ivec3 position; // grid steps from the world's origin

// The cascade's matrix, then the world and cluster tables after the visible list address
// shadow.vert reads, unused here
layout(push_constant) uniform ShadowConstants {
    mat4 projViewMatrix;
    layout(offset = 72) Worlds worldTable;
    Clusters clusterTable;
};

void main()
{
    uint id = uint(gl_InstanceIndex);
    vec3 render;
    if ((id & INSTANCED) != 0u) {
        World world = worldTable.worlds[(id & ~INSTANCED) >> INSTANCE_SHIFT];
        render = rotate(world.rotation, vec3(position) * (world.renderOffset.w / STEPS_PER_UNIT))
            + world.renderOffset.xyz;
    } else {
        World world = worldTable.worlds[clusterTable.clusters[id].place.x - 1];
        render = vec3(position - world.cameraGrid.xyz) / STEPS_PER_UNIT
            - world.cameraFraction.xyz;
    }
    gl_Position = projViewMatrix * vec4(render, 1.0);
}
