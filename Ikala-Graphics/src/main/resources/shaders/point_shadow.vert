#version 460

// Draws a standard mesh that moves into a point light shadow map's face, placed by its instance's
// model matrix. Its texture can cut holes, by shadow_cutout.frag, as in the sun's maps. See
// PointShadows.

layout(location = 0) in vec3 position;
layout(location = 1) in vec2 texCoord;

layout(location = 0) out vec2 outTextCoord;
layout(location = 1) flat out uint outMaterialIdx;
// Never a coverage volume shell's, see shadow_cutout.frag
layout(location = 2) out float outShellAlpha;
layout(location = 3) flat out uint outShellSeed;

layout(push_constant) uniform PointShadowConstants {
    mat4 projViewMatrix;
    // x: the instance slot, y: the material index
    uvec4 instance;
};

// The model matrix of every instance slot, relative to the camera
layout(std430, set = 0, binding = 0) readonly buffer Matrices {
    mat4 modelMatrices[];
};

void main()
{
    gl_Position = projViewMatrix * modelMatrices[instance.x] * vec4(position, 1.0);
    outTextCoord = texCoord;
    outMaterialIdx = instance.y;
    outShellAlpha = -1.0;
    outShellSeed = 0u;
}
