#version 460
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require

// The fur layer: drawn on the mesh pushed out by its fur length (scene_fur.vert,
// scene_skinned_fur.vert), after the rest of the scene. Each pixel steps along the eye's ray down
// through the layer to the skin, against a field of strands: one to a cell of a grid in texture
// coordinates, FurMath's, placed and sized by the cell's hash, tapering to their tips and leaning
// along the comb. The first strand the ray meets writes the g-buffer, its depth included; a ray
// that meets none is dropped, and the mesh under the layer shows. The steps start at a different
// point each frame, which temporal antialiasing averages. FurMath has the field in Java, with
// tests.

#include "color.glsl"
#include "material.glsl"

layout(location = 0) in vec3 outNormal;
layout(location = 1) in vec3 outTangent;
layout(location = 2) in vec3 outBitangent;
layout(location = 3) in vec2 outTextCoord;
layout(location = 4) in vec4 outViewPosition;
layout(location = 5) in vec4 outWorldPosition;
layout(location = 6) flat in uint outMaterialIdx;
// Tint colors and the tint mask's index, for skinned meshes, see scene.frag
layout(location = 9) flat in uvec4 outTint;
layout(location = 10) flat in uint outTintMask;
layout(location = 13) in vec4 outSeenNow;
layout(location = 14) in vec4 outSeenBefore;
// How much of its fur's length the surface keeps, pressed down under clothing; see SkinnedPart
layout(location = 15) in float outFurScale;

// Whether the surface takes its instance's tint colors, as scene.frag does: the skinned pipeline's
layout(constant_id = 3) const bool TINTED = false;

layout(push_constant) uniform SceneConstants {
    layout(offset = 16) float volumeFadeStart;
    float volumeFadeLength;
    uint frame;
    uint debugSources;
};

layout(location = 0) out vec4 buffBaseColor;
layout(location = 1) out vec4 buffNormal;
layout(location = 2) out vec4 buffTangent;
layout(location = 3) out uint buffMaterial;
layout(location = 4) out vec4 buffEmission;
layout(location = 5) out vec4 buffMotion;
// A strand is always at or behind the layer's top, so the depth test can still run early
layout(depth_greater) out float gl_FragDepth;

layout(set = 0, binding = 0) uniform Uniforms {
    mat4 projectionMatrix;
    mat4 viewMatrix;
    mat4 previousViewProjection;
};

layout(std430, set = 0, binding = 2) readonly buffer Materials {
    Material materials[];
};

layout(set = 1, binding = 0) uniform sampler2D bindlessTextures[];

// How many steps a ray takes down through the layer
const int FUR_STEPS = 8;
// The steepest a ray is taken to cross the layer at: rays nearer the surface's plane go no farther
// than the layer's depth over this, so a grazing ray's cost is bounded
const float FUR_MIN_CROSSING = 0.25;
// The most the surface is taken to curve, per meter, a radius of 1 cm
const float FUR_MAX_CURVATURE = 100.0;
// How much ambient light reaches a strand's root against its tip, through the strands above
const float FUR_ROOT_OCCLUSION = 0.3;
// The shortest fur drawn, in meters: fur pressed shorter than this isn't
const float FUR_MIN_DEPTH = 1e-4;
// The g-buffer normal's w for the material's own roughness, see scene.frag
const float NO_OVERRIDE = -1.0;

// Hashes, after Jarzynski and Olano, "Hash Functions for GPU Rendering", 2020; FurMath has the same
uvec3 pcg3d(uvec3 v)
{
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    return v;
}

// A strand's place in its cell, its length against the fur's, and whether it grows, each 0 to 1
vec4 strandOf(ivec2 cell)
{
    uvec3 h = pcg3d(uvec3(uvec2(cell), 0x9E3779B9u));
    uvec3 g = pcg3d(h);
    return vec4(vec3(h) / 4294967296.0, float(g.x) / 4294967296.0);
}

void main()
{
    Material material = materials[outMaterialIdx];
    vec3 normal = normalize(outNormal);
    vec3 tangent = normalize(outTangent - normal * dot(outTangent, normal));
    vec3 bitangent = cross(normal, tangent) * sign(dot(cross(normal, tangent), outBitangent));
    vec3 top = outViewPosition.xyz;
    vec3 ray = normalize(top);

    // How texture coordinates change a meter along the tangent and the bitangent, from how both
    // change across the pixel; where the surface is seen edge on, only by how much
    vec3 dx = dFdx(top);
    vec3 dy = dFdy(top);
    mat2 surfaceStep = mat2(vec2(dot(dx, tangent), dot(dx, bitangent)),
        vec2(dot(dy, tangent), dot(dy, bitangent)));
    mat2 textureStep = mat2(dFdx(outTextCoord), dFdy(outTextCoord));
    float surfaceArea = abs(determinant(surfaceStep));
    float textureArea = abs(determinant(textureStep));
    float uvPerMeter = sqrt(textureArea / max(surfaceArea, 1e-20));
    mat2 toTexture = surfaceArea > 0.01 * length(dx) * length(dy) && textureArea > 0.0
        ? textureStep * inverse(surfaceStep)
        : mat2(uvPerMeter);
    mat2 toSurface = inverse(toTexture);
    // How much the surface curves away, by how its normal turns across the pixel: above zero where
    // it is convex. A ray past a convex edge rises out of the layer instead of reaching skin that
    // isn't there.
    vec3 normalDx = dFdx(outNormal);
    vec3 normalDy = dFdy(outNormal);
    float curvature = 0.5 * (dot(normalDx, dx) / max(dot(dx, dx), 1e-20)
        + dot(normalDy, dy) / max(dot(dy, dy), 1e-20));
    curvature = clamp(curvature, -FUR_MAX_CURVATURE, FUR_MAX_CURVATURE);

    // The ray in the surface's frame, meters along the tangent, bitangent and normal
    vec3 local = vec3(dot(ray, tangent), dot(ray, bitangent), dot(ray, normal));
    float depth = material.furLength * outFurScale;
    // Fur pressed flat is left to the skin under it
    if (depth < FUR_MIN_DEPTH) {
        discard;
    }
    float crossing = max(-local.z, FUR_MIN_CROSSING);
    float stepLength = depth / crossing / float(FUR_STEPS);
    // Where along the first step to start, new each frame
    uvec3 noise = pcg3d(uvec3(uvec2(gl_FragCoord.xy), frame));
    float t = stepLength * (float(noise.x) / 4294967296.0);

    float density = material.furDensity;
    float lean = material.furLean * depth;
    bool hit = false;
    float height = 0.0;
    float along = 0.0;
    vec2 comb = vec2(1.0, 0.0);
    vec2 rootUv = outTextCoord;
    for (int i = 0; i < FUR_STEPS; ++i, t += stepLength) {
        vec3 at = local * t;
        // Up from the skin, 0 there to 1 at the layer's top, the skin curving away under the ray
        float h = 1.0 + (at.z + 0.5 * curvature * dot(at.xy, at.xy)) / depth;
        if (h <= 0.0 || h > 1.0) {
            break;
        }
        vec2 uv = outTextCoord + toTexture * at.xy;
        float lengthScale = 1.0;
        float cover = 1.0;
        // The comb on the surface, along the tangent without a map
        vec2 combHere = vec2(1.0, 0.0);
        if (material.furMapIndex > 0) {
            vec4 map = textureLod(bindlessTextures[nonuniformEXT(material.furMapIndex)], uv, 0.0);
            lengthScale = map.r;
            cover = map.g;
            vec2 stated = toSurface * (map.ba * 2.0 - 1.0);
            combHere = dot(stated, stated) > 1e-12 ? normalize(stated) : vec2(0.0);
        }
        // The strand here leans from its root along the comb, more toward its tip
        vec2 root = uv - toTexture * (combHere * (lean * h * h));
        vec2 cellPosition = root * density;
        ivec2 cell = ivec2(floor(cellPosition));
        vec4 strand = strandOf(cell);
        float strandLength = lengthScale * mix(0.75, 1.0, strand.z);
        if (strand.w >= cover || h >= strandLength) {
            continue;
        }
        float share = h / strandLength;
        float radius = 0.5 * material.furThickness * (1.0 - share);
        vec2 center = 0.5 + (strand.xy - 0.5) * (1.0 - material.furThickness);
        if (length(fract(cellPosition) - center) < radius) {
            hit = true;
            height = h;
            along = share;
            comb = combHere;
            rootUv = (vec2(cell) + center) / density;
            break;
        }
    }
    if (!hit) {
        discard;
    }

    // Where the ray met the strand, and its depth
    vec3 position = top + ray * t;
    vec4 clip = projectionMatrix * vec4(position, 1.0);
    gl_FragDepth = clip.z / clip.w;

    // The strand's color is its root's on the skin, darker toward the root
    vec4 baseColor = material.baseColor;
    if (material.textureIndex > 0) {
        baseColor = textureLod(bindlessTextures[nonuniformEXT(material.textureIndex)], rootUv, 0.0);
        baseColor.rgb = linearToSRGB(baseColor.rgb);
    }
    vec3 linear = sRGBToLinear(baseColor.rgb);
    if (TINTED && outTint != uvec4(0xFFFFFFFFu)) {
        vec4 mask = outTintMask > 0u
            ? textureLod(bindlessTextures[nonuniformEXT(outTintMask)], rootUv, 0.0)
            : vec4(1.0, 0.0, 0.0, 0.0);
        for (int c = 0; c < 4; ++c) {
            vec3 tint = sRGBToLinear(unpackUnorm4x8(outTint[c]).rgb);
            linear *= mix(vec3(1.0), tint, mask[c]);
        }
    }
    linear *= mix(material.furRootTint, vec3(1.0), along);

    // The strand runs up from the skin, bending along the comb as it leans
    vec3 combDirection = comb.x * tangent + comb.y * bitangent;
    vec3 strandDirection = normalize(normal * depth + combDirection * (2.0 * lean * height));

    buffBaseColor = vec4(linearToSRGB(linear), 1.0);
    buffNormal = vec4(normal, NO_OVERRIDE);
    buffTangent = vec4(strandDirection, 1.0);
    buffMaterial = outMaterialIdx;
    buffEmission = vec4(material.emissive, mix(FUR_ROOT_OCCLUSION, 1.0, height));
    vec4 motion = vec4(0.0);
    if (outSeenNow.w > 1e-4 && outSeenBefore.w > 1e-4) {
        motion.xy = outSeenBefore.xy / outSeenBefore.w - outSeenNow.xy / outSeenNow.w;
        motion.z = outSeenBefore.w - outSeenNow.w;
    }
    buffMotion = motion;
}
