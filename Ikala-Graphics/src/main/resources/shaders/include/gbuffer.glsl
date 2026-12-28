#ifndef GBUFFER_GLSL
#define GBUFFER_GLSL

// Reading the surface at a pixel of the g-buffer, shared by the light stage (lights.frag) and Ultra
// quality's passes. Needs lighting.glsl included first.

// The least cosine between the normal rebuilt from depth and the g-buffer's for the first to be
// trusted
const float GEOMETRIC_NORMAL_AGREEMENT = 0.5;
// What the g-buffer tangent's w holds, where the material's own look stands, when the g-buffer
// normal is the surface's own shape, finer than its triangles: displaced surface patches, see
// surface_patch.frag. Their triangles' facets would show in the normal rebuilt from depth.
const float OWN_SHAPE = 1.5;
// Where the material's look is overridden too, the tangent's w holds the metalness past this for a
// surface's own shape
const float OWN_SHAPE_BASE = 2.0;

// Of the steps to the surface at the pixels on either side, the one that changes depth least, so a
// step across an edge onto another surface is passed over
vec3 smootherStep(vec3 center, vec3 before, vec3 after)
{
    vec3 forward = after - center;
    vec3 backward = center - before;
    return abs(forward.z) < abs(backward.z) ? forward : backward;
}

// The relative difference in depth over which a half resolution contact occlusion texel stops
// counting for a pixel, so occlusion doesn't bleed across edges
const float CONTACT_DEPTH_SHARPNESS = 0.05;

// How far a depth buffer value is in front of the camera, in meters
float viewDistance(float depth)
{
    vec4 viewW = invProjectionMatrix * vec4(0.0, 0.0, depth, 1.0);
    return -viewW.z / viewW.w;
}

// The contact ambient occlusion at a pixel, from the half resolution texels around it, each standing
// for the pixel at twice its coordinates, weighted by how near their depth is to this pixel's
float contactVisibility(ivec2 pixel, float depth)
{
    if (contactAoIndex < 0) {
        return 1.0;
    }
    ivec2 halfSize = textureSize(bindlessTextures[nonuniformEXT(contactAoIndex)], 0);
    vec2 at = (vec2(pixel) + 0.5) * 0.5 - 0.5;
    ivec2 base = ivec2(floor(at));
    vec2 t = at - vec2(base);
    float distance = viewDistance(depth);
    float sum = 0.0;
    float weights = 0.0;
    for (int j = 0; j < 2; ++j) {
        for (int i = 0; i < 2; ++i) {
            ivec2 texel = clamp(base + ivec2(i, j), ivec2(0), halfSize - 1);
            float texelDepth = texelFetch(
                bindlessTextures[nonuniformEXT(depthSamplerIndex)], texel * 2, 0).x;
            float near = abs(viewDistance(texelDepth) - distance)
                / (CONTACT_DEPTH_SHARPNESS * distance);
            float weight = (i == 0 ? 1.0 - t.x : t.x) * (j == 0 ? 1.0 - t.y : t.y)
                * exp(-near * near) + 1e-5;
            sum += weight
                * texelFetch(bindlessTextures[nonuniformEXT(contactAoIndex)], texel, 0).r;
            weights += weight;
        }
    }
    return sum / weights;
}

// A pixel's material as the g-buffer has it: the stored index's, with an averaged level of detail
// surface's own look in place of its material's (see scene.frag), and the light the surface gives
// off and how much ambient light reaches it, from its textures. override is the normal texel's w and
// tangentW the tangent's. ownShape is whether the g-buffer normal is the surface's own shape, see
// OWN_SHAPE.
Material gbufferMaterial(ivec2 pixel, float override, float tangentW, inout vec4 baseColor,
    out bool ownShape)
{
    uint materialIndex =
        texelFetch(bindlessUintTextures[nonuniformEXT(materialSamplerIndex)], pixel, 0).r;
    Material material = materials[materialIndex];
    ownShape = tangentW > OWN_SHAPE;
    if (override >= 0.0) {
        material.roughness = override;
        material.metallic = ownShape ? tangentW - OWN_SHAPE_BASE : tangentW;
        material.specular = baseColor.a;
        baseColor.a = 1.0;
    }
    vec4 emission = texelFetch(bindlessTextures[nonuniformEXT(emissionSamplerIndex)], pixel, 0);
    material.emissive = emission.rgb;
    material.occlusion = emission.a;
    return material;
}

// Take the contact occlusion off the ambient light a material gets. Light bouncing in the hidden
// part keeps the albedo's color: grey in the occlusion, the color in the tint returned, which the
// diffuse ambient light takes.
vec3 occludeByContact(inout Material material, vec3 baseColor, float contact)
{
    vec3 bounced = multiBounce(contact, sRGBToLinear(baseColor));
    float bouncedGrey = dot(bounced, vec3(1.0 / 3.0));
    material.occlusion *= bouncedGrey;
    return bounced / max(bouncedGrey, 1e-4);
}

#endif
