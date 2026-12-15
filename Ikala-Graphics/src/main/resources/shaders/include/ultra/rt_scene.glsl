#ifndef RT_SCENE_GLSL
#define RT_SCENE_GLSL

// Tracing rays through the scene's acceleration structures with ray queries, for Ultra quality.
// Needs GL_EXT_ray_query and GL_EXT_buffer_reference, and materials[] and bindlessTextures[] from
// light_inputs.glsl, included first. Render space throughout: the top level structure is rebuilt
// every frame around the camera, see TopLevel.
//
// Cut out blocks are non-opaque instances: a candidate hit on one fetches the triangle's texture
// coordinates and material from the baked geometry and keeps the hit only where the texture's alpha
// covers, as the scene's alpha test does up close.

#include "baked_mesh.glsl"
#include "ultra/rt_masks.glsl"

// Where the scene's geometry is, by device address, for hits to read: the instances' model mesh
// list (each top level instance's custom index is its entry), and the baked arena's mesh table,
// vertices and indices
struct RtGeometry {
    uvec2 topLevel;
    uvec2 modelMeshes;
    uvec2 bakedMeshTable;
    uvec2 bakedVertices;
    uvec2 bakedIndices;
    uvec2 standardMeshTable;
    uvec2 standardVertices;
    uvec2 standardIndices;
};

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtModelMeshes {
    // Mesh slot, mesh generation, material, mesh kind
    uvec4 meshes[];
};

// One mesh table entry, see GeometryArena: vertex offset, first index, index count, generation,
// then the bounds
struct RtMeshEntry {
    uvec4 info;
    vec4 boundsMin;
    vec4 boundsMax;
};

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtMeshTable {
    RtMeshEntry entries[];
};

// A baked vertex's texture coordinates, two halfs in its fifth word
vec2 bakedUv(BakedWords vertices, uint vertex)
{
    return unpackHalf2x16(vertices.words[vertex * BAKED_VERTEX_WORDS + 4]);
}

// Whether a candidate hit on a cut out block's triangle is covered by its texture
bool rtCutoutCovers(RtGeometry geometry, uint customIndex, uint primitive, vec2 barycentrics)
{
    uvec4 mesh = RtModelMeshes(geometry.modelMeshes).meshes[customIndex];
    RtMeshEntry entry = RtMeshTable(geometry.bakedMeshTable).entries[mesh.x];
    BakedWords indices = BakedWords(geometry.bakedIndices);
    BakedWords vertices = BakedWords(geometry.bakedVertices);
    uint first = entry.info.y + primitive * 3u;
    uint v0 = indices.words[first] + entry.info.x;
    uint v1 = indices.words[first + 1u] + entry.info.x;
    uint v2 = indices.words[first + 2u] + entry.info.x;
    vec2 uv = bakedUv(vertices, v0) * (1.0 - barycentrics.x - barycentrics.y)
        + bakedUv(vertices, v1) * barycentrics.x + bakedUv(vertices, v2) * barycentrics.y;
    Material material = materials[bakedMaterial(vertices, v0)];
    float alpha = material.baseColor.a;
    if (material.textureIndex >= 0) {
        alpha *= textureLod(bindlessTextures[nonuniformEXT(material.textureIndex)], uv, 0.0).a;
    }
    return alpha >= 0.5;
}

// Whether nothing solid lies along a ray, 1 if the light gets through and 0 if not. Cut out blocks
// are tested against their textures; translucent ones are left out unless the mask names them.
float rtVisibility(RtGeometry geometry, vec3 origin, vec3 direction, float tMax, uint mask)
{
    if (all(equal(geometry.topLevel, uvec2(0)))) {
        return 1.0;
    }
    rayQueryEXT query;
    rayQueryInitializeEXT(query, accelerationStructureEXT(geometry.topLevel),
        gl_RayFlagsTerminateOnFirstHitEXT, mask, origin, 0.0, direction,
        tMax);
    while (rayQueryProceedEXT(query)) {
        if (rayQueryGetIntersectionTypeEXT(query, false)
            == gl_RayQueryCandidateIntersectionTriangleEXT) {
            if (rtCutoutCovers(geometry,
                    rayQueryGetIntersectionInstanceCustomIndexEXT(query, false),
                    rayQueryGetIntersectionPrimitiveIndexEXT(query, false),
                    rayQueryGetIntersectionBarycentricsEXT(query, false))) {
                rayQueryConfirmIntersectionEXT(query);
            }
        }
    }
    return rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT
        ? 1.0 : 0.0;
}

// How far to start a ray off a surface at some distance from the camera, so it doesn't hit the
// surface it leaves. Positions rebuilt from depth lose precision with the square of the distance
// (about 7 mm at 34 m with the 1 cm near plane); less than 0.2% of the distance left rows of
// grazing rays to the ground shadowed, as the occupancy rays' RAY_START_PER_METER found too.
float rtOffset(float distance)
{
    return 0.002 + distance * 0.002;
}

#endif
