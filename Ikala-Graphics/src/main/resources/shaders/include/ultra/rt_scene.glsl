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
#define SKINNING_NO_VERTEX_INPUTS
#include "skinning.glsl"

// Where the scene's geometry is, by device address, for hits to read: the instances' model mesh
// list (each top level instance's custom index is its entry), the baked arena's mesh table,
// vertices and indices, the standard arena's, and this frame's extra tables, see RtExtras
struct RtGeometry {
    uvec2 topLevel;
    uvec2 modelMeshes;
    uvec2 bakedMeshTable;
    uvec2 bakedVertices;
    uvec2 bakedIndices;
    uvec2 standardMeshTable;
    uvec2 standardVertices;
    uvec2 standardIndices;
    uvec2 extras;
};

// The tables hits read past the push constants, see TopLevel: this frame's posed skinned parts,
// see RtSkinnedHits, and level of detail cells, see RtLodCells, 0 for none
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtExtras {
    uvec2 skinned;
    uvec2 lodCells;
};

// A level of detail cell's instance's custom index has this bit, its slot in RtLodCells below it,
// see LodRayGeometry
const uint RT_LOD_BIT = 0x800000u;

// Each level of detail cell's slot: where its buffer is, its vertex and triangle counts. The buffer
// holds the cell's float positions from its corner, its indices, then its vertices as LodVertex has
// them, each part aligned to 16 bytes.
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtLodCells {
    uvec4 cells[];
};

layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer RtWords {
    uint words[];
};

// LodVertex in words, and its words of the normal, the tangent, texture coordinates, and material
// and flags
const uint RT_LOD_VERTEX_WORDS = 7u;
const uint RT_LOD_TANGENT_WORD = 4u;
const uint RT_LOD_UV_WORD = 5u;
const uint RT_LOD_MATERIAL_WORD = 6u;
// LodVertex's flags
const uint RT_LOD_TEXTURED = 2u;
const uint RT_LOD_AVERAGED = 4u;
const uint RT_LOD_NAMED = 32u;
// The most a named averaged corner's shade reaches, see Attributes.MAX_SHADE
const float RT_LOD_MAX_SHADE = 2.0;

// The custom index of the one top level instance that holds every posed skinned part, see TopLevel
const uint RT_SKINNED_INDEX = 0xFFFFFFu;

// This frame's posed skinned parts, see SkinnedGeometry: where the skinned instances and draw
// records are, the skinned vertices and indices, and the posed positions; then two uvec4s a part,
// in the order of the skinned structure's geometries: where its vertices start, how many, its draw
// record and where its posed vertices start; then where its indices start
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtSkinnedHits {
    SkinnedInstances data;
    SkinnedDraws draws;
    BakedWords vertices;
    BakedWords indices;
    uvec2 posed;
    uvec2 unused;
    uvec4 parts[];
};

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtPosed {
    vec4 positions[];
};

// A skinned vertex's size in words and where its texture coordinates are, see SkinnedVertex
const uint RT_SKINNED_VERTEX_WORDS = 18u;
const uint RT_SKINNED_UV_WORD = 12u;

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

// What a ray hit: how far along it, the triangle's normal turned to face the ray, in render space,
// its material, its texture coordinates, and what its color is multiplied by in linear light, as a
// skinned part's tint colors do, else 1; t is below 0 where it hit nothing
struct RtHit {
    float t;
    vec3 normal;
    uint material;
    vec2 uv;
    vec3 tint;
    // Whether the material's texture shows, else its average look times the tint
    bool textured;
};

// The kind of mesh a model mesh entry names, as rt_instances.comp has it: standard meshes are in
// the full vertex format, every other kind is baked
const uint RT_KIND_STANDARD = 0u;
// A standard vertex's size in floats: position, normal, tangent, bitangent and texture coordinates
const uint RT_STANDARD_VERTEX_FLOATS = 14u;

layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer RtFloats {
    float values[];
};

vec3 rtStandardPosition(RtFloats vertices, uint vertex)
{
    uint at = vertex * RT_STANDARD_VERTEX_FLOATS;
    return vec3(vertices.values[at], vertices.values[at + 1u], vertices.values[at + 2u]);
}

// A standard vertex's texture coordinates, its last two floats
vec2 rtStandardUv(RtFloats vertices, uint vertex)
{
    uint at = vertex * RT_STANDARD_VERTEX_FLOATS + 12u;
    return vec2(vertices.values[at], vertices.values[at + 1u]);
}

vec2 rtSkinnedUv(BakedWords vertices, uint vertex)
{
    uint at = vertex * RT_SKINNED_VERTEX_WORDS + RT_SKINNED_UV_WORD;
    return vec2(uintBitsToFloat(vertices.words[at]), uintBitsToFloat(vertices.words[at + 1u]));
}

// A hit on a posed skinned part, the skinned structure's geometry by its index: its posed corners,
// already in render space, its material, texture coordinates and tint, as scene_skinned.vert and
// scene.frag have them; its decal is left out
void rtSkinnedHit(RtGeometry geometry, uint part, uint primitive, vec3 weights, out vec3 p0,
    out vec3 p1, out vec3 p2, inout RtHit hit)
{
    RtSkinnedHits table = RtSkinnedHits(RtExtras(geometry.extras).skinned);
    uvec4 info = table.parts[2u * part];
    uint first = table.parts[2u * part + 1u].x + primitive * 3u;
    uint i0 = table.indices.words[first];
    uint i1 = table.indices.words[first + 1u];
    uint i2 = table.indices.words[first + 2u];
    RtPosed posed = RtPosed(table.posed);
    p0 = posed.positions[info.w + i0].xyz;
    p1 = posed.positions[info.w + i1].xyz;
    p2 = posed.positions[info.w + i2].xyz;
    BakedWords vertices = BakedWords(table.vertices);
    hit.uv = rtSkinnedUv(vertices, info.x + i0) * weights.x
        + rtSkinnedUv(vertices, info.x + i1) * weights.y
        + rtSkinnedUv(vertices, info.x + i2) * weights.z;
    uvec4 draw = table.draws.draws[drawRecord(info.z)];
    uvec4 fallbacks = table.draws.draws[drawRecord(info.z) + 1u];
    hit.material = draw.y;
    uvec4 colors = tintColors(table.data.instances[drawInstance(draw)], draw.z, fallbacks);
    if (colors != uvec4(WHITE)) {
        // Without a mask the red channel's color covers the whole part
        vec4 mask = draw.w > 0u
            ? textureLod(bindlessTextures[nonuniformEXT(draw.w)], hit.uv, 0.0)
            : vec4(1.0, 0.0, 0.0, 0.0);
        for (int c = 0; c < 4; ++c) {
            hit.tint *= mix(vec3(1.0), sRGBToLinear(unpackUnorm4x8(colors[c]).rgb), mask[c]);
        }
    }
}

// A float from a level of detail cell's buffer
vec3 rtLodPosition(RtWords data, uint vertex)
{
    uint at = vertex * 3u;
    return vec3(uintBitsToFloat(data.words[at]), uintBitsToFloat(data.words[at + 1u]),
        uintBitsToFloat(data.words[at + 2u]));
}

// A hit on a level of detail cell, as scene_lod.vert and scene.frag draw it: a textured triangle's
// texture coordinates; a projected one's texture along its main axis from the cell's corner, which
// is on a block's, as LodTexturing.axis does; an averaged one's own color, or the material it names
// times its shade. Positions are the cell's own.
void rtLodHit(RtGeometry geometry, uint slot, uint primitive, vec3 weights, vec3 direction,
    out vec3 p0, out vec3 p1, out vec3 p2, inout RtHit hit)
{
    uvec4 cell = RtLodCells(RtExtras(geometry.extras).lodCells).cells[slot];
    RtWords data = RtWords(cell.xy);
    uint indicesAt = ((cell.z * 12u + 15u) & ~15u) / 4u;
    uint rawAt = indicesAt + ((cell.w * 12u + 15u) & ~15u) / 4u;
    uint first = indicesAt + primitive * 3u;
    uint i0 = data.words[first];
    uint i1 = data.words[first + 1u];
    uint i2 = data.words[first + 2u];
    p0 = rtLodPosition(data, i0);
    p1 = rtLodPosition(data, i1);
    p2 = rtLodPosition(data, i2);
    uint w0 = rawAt + i0 * RT_LOD_VERTEX_WORDS;
    uint word = data.words[w0 + RT_LOD_MATERIAL_WORD];
    uint flags = word >> 16;
    hit.material = word & 0xFFFFu;
    if ((flags & RT_LOD_TEXTURED) == 0u) {
        // Projected: flat, its normal facing the ray, the axis preferring up and down on ties
        vec3 local = p0 * weights.x + p1 * weights.y + p2 * weights.z;
        vec3 normal = cross(p1 - p0, p2 - p0);
        if (dot(normal, direction) > 0.0) {
            normal = -normal;
        }
        vec3 size = abs(normal);
        if (size.y >= size.x && size.y >= size.z) {
            hit.uv = local.xz;
        } else if (size.x >= size.z) {
            hit.uv = vec2((normal.x > 0.0 ? -1.0 : 1.0) * local.z, -local.y);
        } else {
            hit.uv = vec2((normal.z > 0.0 ? 1.0 : -1.0) * local.x, -local.y);
        }
        hit.uv = fract(hit.uv);
        return;
    }
    uint w1 = rawAt + i1 * RT_LOD_VERTEX_WORDS;
    uint w2 = rawAt + i2 * RT_LOD_VERTEX_WORDS;
    if ((flags & RT_LOD_AVERAGED) == 0u) {
        hit.uv = unpackHalf2x16(data.words[w0 + RT_LOD_UV_WORD]) * weights.x
            + unpackHalf2x16(data.words[w1 + RT_LOD_UV_WORD]) * weights.y
            + unpackHalf2x16(data.words[w2 + RT_LOD_UV_WORD]) * weights.z;
        return;
    }
    hit.textured = false;
    vec4 look = unpackUnorm4x8(data.words[w0 + RT_LOD_TANGENT_WORD]) * weights.x
        + unpackUnorm4x8(data.words[w1 + RT_LOD_TANGENT_WORD]) * weights.y
        + unpackUnorm4x8(data.words[w2 + RT_LOD_TANGENT_WORD]) * weights.z;
    if ((flags & RT_LOD_NAMED) != 0u) {
        hit.material = data.words[w0 + RT_LOD_UV_WORD] >> 16;
        hit.tint = vec3(look.r * RT_LOD_MAX_SHADE);
    } else {
        hit.tint = sRGBToLinear(look.rgb) / max(materials[hit.material].average.rgb, vec3(1e-4));
    }
}

// The nearest thing a ray hits, cut out blocks tested against their textures as rtVisibility does
RtHit rtClosestHit(RtGeometry geometry, vec3 origin, vec3 direction, float tMax, uint mask)
{
    RtHit hit;
    hit.t = -1.0;
    hit.normal = vec3(0.0, 1.0, 0.0);
    hit.material = 0u;
    hit.uv = vec2(0.0);
    hit.tint = vec3(1.0);
    hit.textured = true;
    if (all(equal(geometry.topLevel, uvec2(0)))) {
        return hit;
    }
    rayQueryEXT query;
    rayQueryInitializeEXT(query, accelerationStructureEXT(geometry.topLevel), gl_RayFlagsNoneEXT,
        mask, origin, 0.0, direction, tMax);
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
    if (rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT) {
        return hit;
    }
    hit.t = rayQueryGetIntersectionTEXT(query, true);
    uint primitive = rayQueryGetIntersectionPrimitiveIndexEXT(query, true);
    vec2 barycentrics = rayQueryGetIntersectionBarycentricsEXT(query, true);
    vec3 weights = vec3(1.0 - barycentrics.x - barycentrics.y, barycentrics);
    uint customIndex = rayQueryGetIntersectionInstanceCustomIndexEXT(query, true);
    mat3 toRender = mat3(rayQueryGetIntersectionObjectToWorldEXT(query, true));
    BakedWords indices;
    vec3 p0;
    vec3 p1;
    vec3 p2;
    if (customIndex == RT_SKINNED_INDEX) {
        rtSkinnedHit(geometry, rayQueryGetIntersectionGeometryIndexEXT(query, true), primitive,
            weights, p0, p1, p2, hit);
    } else if ((customIndex & RT_LOD_BIT) != 0u) {
        rtLodHit(geometry, customIndex & ~RT_LOD_BIT, primitive, weights,
            transpose(toRender) * direction, p0, p1, p2, hit);
    } else {
        uvec4 mesh = RtModelMeshes(geometry.modelMeshes).meshes[customIndex];
        if (mesh.w != RT_KIND_STANDARD) {
            RtMeshEntry entry = RtMeshTable(geometry.bakedMeshTable).entries[mesh.x];
            indices = BakedWords(geometry.bakedIndices);
            BakedWords vertices = BakedWords(geometry.bakedVertices);
            uint first = entry.info.y + primitive * 3u;
            uint v0 = indices.words[first] + entry.info.x;
            uint v1 = indices.words[first + 1u] + entry.info.x;
            uint v2 = indices.words[first + 2u] + entry.info.x;
            // In the section's own scale; only the normal's direction is wanted
            p0 = bakedPosition(vertices, v0);
            p1 = bakedPosition(vertices, v1);
            p2 = bakedPosition(vertices, v2);
            hit.material = bakedMaterial(vertices, v0);
            hit.uv = bakedUv(vertices, v0) * weights.x + bakedUv(vertices, v1) * weights.y
                + bakedUv(vertices, v2) * weights.z;
        } else {
            RtMeshEntry entry = RtMeshTable(geometry.standardMeshTable).entries[mesh.x];
            indices = BakedWords(geometry.standardIndices);
            RtFloats vertices = RtFloats(geometry.standardVertices);
            uint first = entry.info.y + primitive * 3u;
            uint v0 = indices.words[first] + entry.info.x;
            uint v1 = indices.words[first + 1u] + entry.info.x;
            uint v2 = indices.words[first + 2u] + entry.info.x;
            p0 = rtStandardPosition(vertices, v0);
            p1 = rtStandardPosition(vertices, v1);
            p2 = rtStandardPosition(vertices, v2);
            hit.material = mesh.z;
            hit.uv = rtStandardUv(vertices, v0) * weights.x
                + rtStandardUv(vertices, v1) * weights.y + rtStandardUv(vertices, v2) * weights.z;
        }
    }
    vec3 normal = cross(toRender * (p1 - p0), toRender * (p2 - p0));
    float length2 = dot(normal, normal);
    normal = length2 > 0.0 ? normal * inversesqrt(length2) : -direction;
    hit.normal = dot(normal, direction) > 0.0 ? -normal : normal;
    return hit;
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
