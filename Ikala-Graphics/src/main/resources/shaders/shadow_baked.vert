#version 460
#extension GL_EXT_buffer_reference : require

// The shadow vertex shader for baked sections: shadow.vert, reading the position from the compact
// vertex format of BakedVertex.

layout(location = 0) in ivec4 position; // xyz: steps from the section's origin, w: user data
layout(location = 1) in uvec2 materialFlags; // x: material index, y: flags, see BakedVertex

// A pressable surface's flat top casts no shadow: what it would shade is under it already, and
// near the camera its displaced patches cast instead (see shadow_surface_patch.vert). Leaving it
// out whatever the camera does keeps the cached cascades valid.
const uint FLAG_SURFACE_TOP = 2u;

// What this frame draws, written by the culling pass: (instance slot, material) per instance,
// grouped by mesh. Each draw command's first instance points at its mesh's group.
layout(buffer_reference, std430, buffer_reference_align = 8) readonly buffer Visible {
    uvec2 visible[];
};

// These change for every cascade
layout(push_constant) uniform ShadowConstants {
    mat4 projViewMatrix;
    Visible visible;
};

// The model matrix of every instance slot, relative to the camera
layout(std430, set = 0, binding = 0) readonly buffer Matrices {
	mat4 modelMatrices[];
};

void main()
{
    mat4 modelMatrix = modelMatrices[visible.visible[gl_InstanceIndex].x];
    gl_Position = (materialFlags.y & FLAG_SURFACE_TOP) != 0u
        ? vec4(2.0, 2.0, 2.0, 1.0)
        : projViewMatrix * modelMatrix * vec4(vec3(position.xyz), 1.0);
}
