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
#include "media_shapes.glsl"
#include "ultra/media_grid.glsl"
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

// The tables rays read past the push constants, see TopLevel: this frame's posed skinned parts,
// see RtSkinnedHits, level of detail cells, see RtLodCells, media, see RtMedia, the radiance
// cache's cells, see radiance_cache.glsl, the media grid, see RtGrid, the soft surfaces'
// patches, see rt_prints.glsl, and the volume bricks, see RtBricks, 0 for none
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtExtras {
    uvec2 skinned;
    uvec2 lodCells;
    uvec2 media;
    uvec2 radianceCache;
    uvec2 grid;
    uvec2 patches;
    uvec2 bricks;
};

#include "ultra/rt_prints.glsl"
#include "volume.glsl"
#include "alpha_test.glsl"

// The custom index of the one top level instance that holds this frame's media, boxes around them
// that rays test themselves, see MediaGeometry
const uint RT_MEDIA_INDEX = 0xFFFFFEu;

// This frame's media, in the order of the media structure's boxes: medium volumes, then
// volumetric particles' balls, see MediaGeometry
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtMedia {
    uint count;
    uint unused0;
    uint unused1;
    uint unused2;
    MediumVolume media[];
};

// How little light a shadow ray may carry through media before it counts as stopped
const float RT_MEDIA_OPAQUE = 1e-3;
// The fewest and most points a ray samples a noisy medium volume at, about one per noise feature
const int RT_MEDIA_MIN_STEPS = 2;
const int RT_MEDIA_MAX_STEPS = 8;

// The optical depth a line through a ball of smoke crosses between two distances along it: its
// density in its middle, its radius, from the line's start to its middle, and the line's unit
// direction. The (1 - (d / r)^2)^2 profile integrates in closed form along any chord, see
// ParticleMath.sphereDepthBetween.
float rtBallDepth(float middleDensity, float radius, vec3 toMiddle, vec3 direction, float t0,
    float t1)
{
    float m = dot(toMiddle, direction);
    float r2 = radius * radius;
    float h2 = r2 - (dot(toMiddle, toMiddle) - m * m);
    if (h2 <= 0.0 || radius <= 0.0) {
        return 0.0;
    }
    float h = sqrt(h2);
    float s0 = clamp(t0 - m, -h, h);
    float s1 = clamp(t1 - m, -h, h);
    if (s1 <= s0) {
        return 0.0;
    }
    float a0 = s0 * s0;
    float a1 = s1 * s1;
    float f0 = s0 * (h2 * h2 - 2.0 * h2 * a0 / 3.0 + a0 * a0 / 5.0);
    float f1 = s1 * (h2 * h2 - 2.0 * h2 * a1 / 3.0 + a1 * a1 / 5.0);
    return middleDensity * (f1 - f0) / (r2 * r2);
}

// Whether a point lies inside a medium
bool rtMediumHolds(MediumVolume medium, vec3 point)
{
    vec3 local = rotateBy(medium.toLocal, point - medium.centerShape.xyz);
    return shapeDistance(int(medium.centerShape.w), local, medium.halfSizeEdge.xyz) < 0.0;
}

// The optical depth a ray crosses in a medium between two distances along it, and where along the
// ray that part of it is, in span (y below x for none). A ball in closed form; a volume without
// noise as its shape shrunk by half its soft edge, which its edge's density averages to; a noisy
// one sampled at points spread evenly along it, shifted by u from 0 to 1, which averages to the
// right depth over frames and always stays a depth, unlike tracking, which could give more light
// than came in.
float rtMediumDepth(MediumVolume medium, vec3 origin, vec3 direction, float t0, float t1, float u,
    out vec2 span)
{
    span = vec2(1.0, -1.0);
    vec3 offset = origin - medium.centerShape.xyz;
    int shape = int(medium.centerShape.w);
    if (shape == SHAPE_BALL) {
        float radius = medium.halfSizeEdge.x;
        float m = -dot(offset, direction);
        float h2 = radius * radius - (dot(offset, offset) - m * m);
        if (h2 <= 0.0) {
            return 0.0;
        }
        float h = sqrt(h2);
        span = vec2(max(m - h, t0), min(m + h, t1));
        return span.y > span.x
            ? rtBallDepth(medium.albedoDensity.w, radius, -offset, direction, span.x, span.y)
            : 0.0;
    }
    vec3 local = rotateBy(medium.toLocal, offset);
    vec3 localDirection = rotateBy(medium.toLocal, direction);
    float edge = medium.halfSizeEdge.w;
    float strength = medium.noiseOffsetStrength.w;
    if (strength <= 0.0) {
        vec3 inner = max(medium.halfSizeEdge.xyz - 0.5 * edge, vec3(0.0));
        vec2 inside = shapeSpan(shape, local, localDirection, inner);
        span = vec2(max(inside.x, t0), min(inside.y, t1));
        return span.y > span.x ? medium.albedoDensity.w * (span.y - span.x) : 0.0;
    }
    vec2 inside = shapeSpan(shape, local, localDirection, medium.halfSizeEdge.xyz);
    span = vec2(max(inside.x, t0), min(inside.y, t1));
    float chord = span.y - span.x;
    if (chord <= 0.0) {
        return 0.0;
    }
    int steps = clamp(int(ceil(chord / max(medium.emissionNoiseScale.w, 1e-3))),
        RT_MEDIA_MIN_STEPS, RT_MEDIA_MAX_STEPS);
    float spacing = chord / float(steps);
    float depth = 0.0;
    for (int i = 0; i < steps; ++i) {
        float t = span.x + (float(i) + u) * spacing;
        depth += mediumDensity(medium, offset + direction * t);
    }
    return depth * spacing;
}

// A number from 0 to 1 that changes with a ray's start, for sampling media along it
float rtMediaJitter(vec3 origin, vec3 direction)
{
    uint h = floatBitsToUint(origin.x) * 73856093u ^ floatBitsToUint(origin.y) * 19349663u
        ^ floatBitsToUint(origin.z) * 83492791u ^ floatBitsToUint(direction.x) * 2654435761u;
    h = (h ^ (h >> 16)) * 0x7feb352du;
    h = (h ^ (h >> 15)) * 0x846ca68bu;
    return float(h ^ (h >> 16)) * (1.0 / 4294967296.0);
}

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

// The custom index of the one top level instance that holds the volume bricks' boxes, see
// BrickGeometry
const uint RT_BRICKS_INDEX = 0xFFFFFDu;

// The volume bricks that stand in for far sections' cut out blocks, such as a forest's leaves
// past the volume distance, see BrickGeometry and volume.glsl: where each slot's cell masks and
// each voxel's material are, how many bricks, then each brick's draw, in render space, in the
// order of the structure's boxes
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtBricks {
    uvec2 masks;
    uvec2 materials;
    uint count;
    uint pad0;
    uint pad1;
    uint pad2;
    VolumeDraw draws[];
};

// Each slot's cell masks, as VolumeCellMasks has them
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RtBrickMasks {
    uvec4 cells[];
};

// Each voxel's material index plus 1, two a word, as VolumeMaterials has them
layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer RtBrickMaterials {
    uint pairs[];
};

// A solid voxel's material index plus 1, or 0 for an empty or see-through one
uint rtBrickMaterial(RtBrickMaterials materials, uint slot, ivec3 voxel)
{
    uint at = slot * uint(VOLUME_BRICK * VOLUME_BRICK * VOLUME_BRICK)
        + uint(voxel.x + VOLUME_BRICK * (voxel.y + VOLUME_BRICK * voxel.z));
    return (materials.pairs[at >> 1] >> ((at & 1u) * 16u)) & 0xFFFFu;
}

// The first solid face a ray meets in a brick between two distances, walking it a voxel at a time
// as volume_depth.frag does, holes cut in a face's texture letting the ray through as the block's
// mesh would: the distance, the face's normal, its material and its texture coordinates. A solid
// voxel the ray starts in is passed over, as the surface the ray leaves.
bool rtBrickHit(RtGeometry geometry, uint brick, vec3 origin, vec3 direction, float tMin,
    float tMax, out float t, out vec3 normal, out uint material, out vec2 uv)
{
    t = 0.0;
    normal = vec3(0.0, 1.0, 0.0);
    material = 0u;
    uv = vec2(0.0);
    RtBricks bricks = RtBricks(RtExtras(geometry.extras).bricks);
    VolumeDraw draw = bricks.draws[brick];
    uint slot = volumeDrawSlot(draw);
    // Distances along the ray in the brick's voxels, scale meters each; no axis exactly 0, which
    // the slab tests divide by
    float scale = volumeDrawScale(draw);
    vec3 way = mix(vec3(-1e-7), vec3(1e-7), greaterThanEqual(direction, vec3(0.0)));
    way = mix(direction, way, lessThan(abs(direction), vec3(1e-7)));
    vec3 corner = (draw.corner - origin) / scale;
    vec3 boxMax = corner + float(VOLUME_BRICK);
    vec2 span = volumeRayBox(way, corner, boxMax);
    float start = max(span.x, tMin / scale);
    float end = min(span.y, tMax / scale);
    if (end <= start) {
        return false;
    }
    bool inside = span.x <= tMin / scale;
    VolumeWalk walk = volumeWalkStart(way, corner, start);
    int axis = volumeEntryAxis(way, corner, boxMax);
    uvec2 solidCells = RtBrickMasks(bricks.masks).cells[slot].xy;
    RtBrickMaterials pairs = RtBrickMaterials(bricks.materials);
    float at = start;
    ivec3 first = walk.voxel;
    for (int i = 0; i < VOLUME_MAX_VOXELS; ++i) {
        if (!volumeCellSet(solidCells, walk.voxel / VOLUME_CELL)) {
            at = volumeWalkSkipCell(walk, way, corner, axis);
            if (at >= end || volumeWalkOutside(walk)) {
                break;
            }
            continue;
        }
        uint stored = rtBrickMaterial(pairs, slot, walk.voxel);
        if (stored != 0u && !(inside && walk.voxel == first)) {
            float side = -float(walk.stepTo[axis]);
            Material faceMaterial = materials[stored - 1u];
            vec2 faceUv = fract(volumeFaceUv(fract(way * at - corner), axis, side));
            float alpha = faceMaterial.baseColor.a;
            if (faceMaterial.textureIndex > 0) {
                alpha *= textureLod(bindlessTextures[nonuniformEXT(faceMaterial.textureIndex)],
                    faceUv, 0.0).a;
            }
            if (alpha >= ALPHA_CUT) {
                t = at * scale;
                normal = vec3(0.0);
                normal[axis] = side;
                material = stored - 1u;
                uv = faceUv;
                return true;
            }
        }
        float leave = min(volumeWalkNext(walk), end);
        if (leave >= end) {
            break;
        }
        at = leave;
        axis = volumeWalkStep(walk);
        if (volumeWalkOutside(walk)) {
            break;
        }
    }
    return false;
}

// Whether a candidate hit on a cut out triangle is covered by its texture, see below
bool rtCutoutCovers(RtGeometry geometry, uint customIndex, uint primitive, vec2 barycentrics,
    vec3 direction);

// The optical depth of the media grid's smoke along a ray, 0 with no grid this frame
float rtGridDepth(RtGeometry geometry, vec3 origin, vec3 direction, float tMax, float u)
{
    uvec2 address = RtExtras(geometry.extras).grid;
    if (all(equal(address, uvec2(0)))) {
        return 0.0;
    }
    vec3 unused;
    return rtGridMarch(RtGrid(address), origin, direction, tMax, u, false, unused);
}

// How much light gets through along a ray, 0 if something solid stops it. Cut out blocks are
// tested against their textures; translucent ones are left out unless the mask names them. Where
// the mask names media, each medium the ray crosses dims it by its optical depth along the ray, in
// any order, as multiplying doesn't care; with outside, media the ray starts in are left out, for
// a point that shades itself by them already, as the fog's froxels do; withGrid adds the
// media grid's smoke, which a point that works its own depth toward the light out from the grid
// leaves out.
float rtVisibility(RtGeometry geometry, vec3 origin, vec3 direction, float tMax, uint mask,
    bool outside, bool withGrid)
{
    if (all(equal(geometry.topLevel, uvec2(0)))) {
        return 1.0;
    }
    // From inside a print, out over the top first, see rt_prints.glsl
    RtPrint print;
    if (rtInPrint(RtExtras(geometry.extras).patches, origin, print)) {
        float climbed = rtPrintExit(print, origin, direction);
        if (climbed < 0.0) {
            return 0.0;
        }
        if (climbed >= tMax) {
            return 1.0;
        }
        origin += direction * climbed;
        tMax -= climbed;
    }
    float through = 1.0;
    RtMedia media = RtMedia(RtExtras(geometry.extras).media);
    float u = rtMediaJitter(origin, direction);
    rayQueryEXT query;
    rayQueryInitializeEXT(query, accelerationStructureEXT(geometry.topLevel),
        gl_RayFlagsTerminateOnFirstHitEXT, mask, origin, 0.0, direction,
        tMax);
    while (rayQueryProceedEXT(query)) {
        uint kind = rayQueryGetIntersectionTypeEXT(query, false);
        if (kind == gl_RayQueryCandidateIntersectionAABBEXT
                && rayQueryGetIntersectionInstanceCustomIndexEXT(query, false)
                    == RT_BRICKS_INDEX) {
            float t;
            vec3 normal;
            uint material;
            vec2 uv;
            if (rtBrickHit(geometry, rayQueryGetIntersectionPrimitiveIndexEXT(query, false),
                    origin, direction, 0.0, tMax, t, normal, material, uv)) {
                rayQueryGenerateIntersectionEXT(query, t);
            }
        } else if (kind == gl_RayQueryCandidateIntersectionAABBEXT) {
            MediumVolume medium = media.media[rayQueryGetIntersectionPrimitiveIndexEXT(query, false)];
            if (outside && rtMediumHolds(medium, origin)) {
                continue;
            }
            vec2 span;
            through *= exp(-rtMediumDepth(medium, origin, direction, 0.0, tMax, u, span));
            if (through < RT_MEDIA_OPAQUE) {
                rayQueryTerminateEXT(query);
            }
        } else if (rtCutoutCovers(geometry,
                rayQueryGetIntersectionInstanceCustomIndexEXT(query, false),
                rayQueryGetIntersectionPrimitiveIndexEXT(query, false),
                rayQueryGetIntersectionBarycentricsEXT(query, false),
                rayQueryGetIntersectionObjectRayDirectionEXT(query, false))) {
            rayQueryConfirmIntersectionEXT(query);
        }
    }
    if (rayQueryGetIntersectionTypeEXT(query, true) != gl_RayQueryCommittedIntersectionNoneEXT
            || through < RT_MEDIA_OPAQUE) {
        return 0.0;
    }
    // The grid's smoke, marched once the ray is known to get through
    if (withGrid && (mask & RT_MASK_MEDIA) != 0u) {
        through *= exp(-rtGridDepth(geometry, origin, direction, tMax, u));
    }
    return through >= RT_MEDIA_OPAQUE ? through : 0.0;
}

// How much light gets through along a ray, the media grid's smoke included
float rtVisibility(RtGeometry geometry, vec3 origin, vec3 direction, float tMax, uint mask,
    bool outside)
{
    return rtVisibility(geometry, origin, direction, tMax, mask, outside, true);
}

// How much light gets through along a ray, media the ray starts in included, see above
float rtVisibility(RtGeometry geometry, vec3 origin, vec3 direction, float tMax, uint mask)
{
    return rtVisibility(geometry, origin, direction, tMax, mask, false);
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

// Whether a candidate hit on a cut out triangle is covered by its texture: a baked cut out block's,
// or a level of detail cell's of cut out clusters, such as far leaves, whose averaged triangles
// always cover, as scene.frag draws them. direction is the ray's in the instance's own space.
bool rtCutoutCovers(RtGeometry geometry, uint customIndex, uint primitive, vec2 barycentrics,
    vec3 direction)
{
    vec2 uv;
    Material material;
    if (customIndex != RT_SKINNED_INDEX && (customIndex & RT_LOD_BIT) != 0u) {
        RtHit hit;
        hit.material = 0u;
        hit.uv = vec2(0.0);
        hit.tint = vec3(1.0);
        hit.textured = true;
        vec3 p0;
        vec3 p1;
        vec3 p2;
        rtLodHit(geometry, customIndex & ~RT_LOD_BIT, primitive,
            vec3(1.0 - barycentrics.x - barycentrics.y, barycentrics), direction, p0, p1, p2, hit);
        if (!hit.textured) {
            return true;
        }
        uv = hit.uv;
        material = materials[hit.material];
    } else {
        uvec4 mesh = RtModelMeshes(geometry.modelMeshes).meshes[customIndex];
        RtMeshEntry entry = RtMeshTable(geometry.bakedMeshTable).entries[mesh.x];
        BakedWords indices = BakedWords(geometry.bakedIndices);
        BakedWords vertices = BakedWords(geometry.bakedVertices);
        uint first = entry.info.y + primitive * 3u;
        uint v0 = indices.words[first] + entry.info.x;
        uint v1 = indices.words[first + 1u] + entry.info.x;
        uint v2 = indices.words[first + 2u] + entry.info.x;
        uv = bakedUv(vertices, v0) * (1.0 - barycentrics.x - barycentrics.y)
            + bakedUv(vertices, v1) * barycentrics.x + bakedUv(vertices, v2) * barycentrics.y;
        material = materials[bakedMaterial(vertices, v0)];
    }
    float alpha = material.baseColor.a;
    if (material.textureIndex >= 0) {
        alpha *= textureLod(bindlessTextures[nonuniformEXT(material.textureIndex)], uv, 0.0).a;
    }
    // A translucent face, which only rays that ask for them see, as glass's view through does:
    // every face that shows at all
    if ((material.flags & MATERIAL_FLAG_TRANSLUCENT) != 0) {
        return alpha > 0.0;
    }
    return alpha >= ALPHA_CUT;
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
    // From inside a print, out over the top first, see rt_prints.glsl; where its snow stops the
    // ray, the hit is that snow, facing the ray
    float skipped = 0.0;
    RtPrint print;
    if (rtInPrint(RtExtras(geometry.extras).patches, origin, print)) {
        float climbed = rtPrintExit(print, origin, direction);
        if (climbed < 0.0) {
            hit.t = -climbed;
            hit.normal = -direction;
            hit.material = print.material;
            hit.uv = fract((origin + direction * hit.t).xz + print.frame.cameraFraction);
            return hit;
        }
        if (climbed >= tMax) {
            return hit;
        }
        origin += direction * climbed;
        tMax -= climbed;
        skipped = climbed;
    }
    // What a brick's face hit gives, kept from the walk that found it
    vec3 brickNormal = vec3(0.0, 1.0, 0.0);
    uint brickMaterial = 0u;
    vec2 brickUv = vec2(0.0);
    rayQueryEXT query;
    rayQueryInitializeEXT(query, accelerationStructureEXT(geometry.topLevel), gl_RayFlagsNoneEXT,
        mask & ~RT_MASK_MEDIA, origin, 0.0, direction, tMax);
    while (rayQueryProceedEXT(query)) {
        if (rayQueryGetIntersectionTypeEXT(query, false)
            == gl_RayQueryCandidateIntersectionAABBEXT) {
            // Only the bricks' boxes, as media are masked out; nearer than what is kept so far
            float nearest = rayQueryGetIntersectionTypeEXT(query, true)
                    == gl_RayQueryCommittedIntersectionNoneEXT
                ? tMax : rayQueryGetIntersectionTEXT(query, true);
            float t;
            vec3 normal;
            uint material;
            vec2 uv;
            if (rtBrickHit(geometry, rayQueryGetIntersectionPrimitiveIndexEXT(query, false),
                    origin, direction, 0.0, nearest, t, normal, material, uv)) {
                brickNormal = normal;
                brickMaterial = material;
                brickUv = uv;
                rayQueryGenerateIntersectionEXT(query, t);
            }
        } else if (rayQueryGetIntersectionTypeEXT(query, false)
            == gl_RayQueryCandidateIntersectionTriangleEXT) {
            if (rtCutoutCovers(geometry,
                    rayQueryGetIntersectionInstanceCustomIndexEXT(query, false),
                    rayQueryGetIntersectionPrimitiveIndexEXT(query, false),
                    rayQueryGetIntersectionBarycentricsEXT(query, false),
                    rayQueryGetIntersectionObjectRayDirectionEXT(query, false))) {
                rayQueryConfirmIntersectionEXT(query);
            }
        }
    }
    if (rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT) {
        return hit;
    }
    hit.t = skipped + rayQueryGetIntersectionTEXT(query, true);
    if (rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionGeneratedEXT) {
        // A brick's face, in render space already
        hit.normal = brickNormal;
        hit.material = brickMaterial;
        hit.uv = brickUv;
        return hit;
    }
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
