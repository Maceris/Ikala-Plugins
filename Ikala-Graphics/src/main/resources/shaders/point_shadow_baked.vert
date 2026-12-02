#version 460

// Draws a baked section into a point light shadow map's face. The section is placed by the push
// constants rather than an instance, since a section fed to level of detail has no instance for
// its opaque blocks. See PointShadows.

layout(location = 0) in ivec4 position; // xyz: steps from the section's origin, w: user data
layout(location = 1) in uvec2 materialFlags; // x: material index, y: flags, see BakedVertex

// A pressable surface's flat top casts no shadow, as in shadow_baked.vert, so the faces cached
// stay valid as the camera moves
const uint FLAG_SURFACE_TOP = 2u;

layout(push_constant) uniform PointShadowConstants {
    mat4 projViewMatrix;
    // xyz: the section's corner in render space, w: meters per step
    vec4 origin;
};

void main()
{
    gl_Position = (materialFlags.y & FLAG_SURFACE_TOP) != 0u
        ? vec4(2.0, 2.0, 2.0, 1.0)
        : projViewMatrix * vec4(origin.xyz + vec3(position.xyz) * origin.w, 1.0);
}
