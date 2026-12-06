#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require

#include "color.glsl"
#include "material.glsl"
#include "surface_patch.glsl"

// Displaced surface patches into the g-buffer, after surface_patch.vert. The grid's vertices follow
// the deformation field only as finely as their level of detail allows, so each pixel takes its
// normal from the field itself: the slope of the field's bilinear height a texel either way, which
// blends the texels' own slopes smoothly. Where a pixel covers more than a texel, the slope is
// taken that far apart instead, so far prints don't shimmer. Pressed in, the surface takes on its
// material's pressed look, by how deep it is pressed: tinted, and smoother through the g-buffer's
// override of the material's look.

layout(location = 0) in vec2 inLocal;
layout(location = 1) flat in uvec2 inFrame;
layout(location = 2) flat in ivec2 inColumn;
layout(location = 3) flat in uint inKey;
layout(location = 4) flat in float inTop;
layout(location = 5) flat in uint inMaterial;
// The world's axes in view space
layout(location = 6) flat in vec3 inViewX;
layout(location = 7) flat in vec3 inViewY;
layout(location = 8) flat in vec3 inViewZ;

layout(location = 0) out vec4 buffBaseColor;
layout(location = 1) out vec4 buffNormal;
layout(location = 2) out vec4 buffTangent;
layout(location = 3) out uint buffMaterial;
layout(location = 4) out vec4 buffEmission;

layout(set = 1, binding = 0) uniform sampler2D bindlessTextures[];

layout(std430, set = 0, binding = 2) readonly buffer Materials {
    Material materials[];
};

// What the g-buffer normal's w holds when the material's own roughness, metallic and specular
// stand, see lights.frag
const float NO_OVERRIDE = -1.0;
// What the g-buffer tangent's w holds then to say the normal is the surface's own shape, which
// lights.frag uses in place of one rebuilt from depth, where the grid's facets would show; with the
// look overridden, the metalness is added to it
const float OWN_SHAPE = 2.0;
// The shallowest a press reaches the full pressed look at, in meters
const float MIN_PRESSED_DEPTH = 1e-3;

void main() {
    PatchFrame frame = PatchFrame(inFrame);
    Material material = materials[inMaterial];

    // The slope a texel either way, or a pixel's width where that is more
    vec2 footprint = fwidth(inLocal);
    float delta = max(1.0 / DEFORM_TEXELS_PER_METER, max(footprint.x, footprint.y));
    float east = patchHeight(frame, inColumn, inLocal + vec2(delta, 0.0), inKey, inTop);
    float west = patchHeight(frame, inColumn, inLocal - vec2(delta, 0.0), inKey, inTop);
    float north = patchHeight(frame, inColumn, inLocal + vec2(0.0, delta), inKey, inTop);
    float south = patchHeight(frame, inColumn, inLocal - vec2(0.0, delta), inKey, inTop);
    vec3 worldNormal = normalize(vec3(west - east, 2.0 * delta, south - north));
    // u along x, as on a baked top
    vec3 worldTangent = normalize(vec3(worldNormal.y, -worldNormal.x, 0.0));
    vec3 worldBitangent = cross(worldTangent, worldNormal);
    mat3 toView = mat3(inViewX, inViewY, inViewZ);
    vec3 normal = normalize(toView * worldNormal);
    vec3 tangent = normalize(toView * worldTangent);
    vec3 bitangent = normalize(toView * worldBitangent);

    vec4 baseColor = material.baseColor;
    if (material.textureIndex > 0) {
        // Sampled in linear light; the g-buffer holds base colors sRGB encoded
        baseColor = texture(bindlessTextures[nonuniformEXT(material.textureIndex)], inLocal);
        baseColor.rgb = linearToSRGB(baseColor.rgb);
    }
    if (material.normalMapIndex > 0) {
        vec4 texel = texture(bindlessTextures[nonuniformEXT(material.normalMapIndex)], inLocal);
        normal = normalize(mat3(tangent, bitangent, normal) * normalFromMap(texel, material));
    }

    // How far toward the pressed look, by how deep the middle of the four heights is pressed
    float height = 0.25 * (east + west + north + south);
    float pressed = clamp((inTop - height) / max(material.pressedDepth, MIN_PRESSED_DEPTH),
        0.0, 1.0);
    baseColor.rgb = linearToSRGB(sRGBToLinear(baseColor.rgb)
        * mix(vec3(1.0), material.pressedTint, pressed));

    buffBaseColor = baseColor;
    buffNormal = vec4(normal, NO_OVERRIDE);
    buffTangent = vec4(tangent, OWN_SHAPE);
    if (material.pressedSmoothing > 0.0) {
        // The material's look overridden: roughness in the normal's w, metalness with the shape
        // flag, specular in the base color's alpha, see lights.frag
        buffNormal.w = material.roughness * (1.0 - material.pressedSmoothing * pressed);
        buffTangent.w = OWN_SHAPE + material.metallic;
        buffBaseColor.a = material.specular;
    }
    buffMaterial = inMaterial;
    buffEmission = vec4(material.emissive, 1.0);
}
