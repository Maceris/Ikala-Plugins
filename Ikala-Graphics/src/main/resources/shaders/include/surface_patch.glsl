#ifndef SURFACE_PATCH_GLSL
#define SURFACE_PATCH_GLSL

// Displaced patches: near the camera, each pressable surface's column top is a grid of quads
// lowered by the prints in the deformation field, in place of the flat top baked into its section,
// which the baked shaders hide there (FLAG_SURFACE_TOP). See DeformationField. Includers enable
// GL_EXT_buffer_reference.
//
// A patch's level of detail follows its column's distance from the camera's, so a shader can tell a
// neighbor's level without being told: where the neighbor is coarser, the edge's extra vertices
// lie on its line, and where the neighbor isn't a patch of the same surface (no surface, another
// height, or past the window), the edge stays at the top, so it meets the flat top or side face
// there.

#include "deform.glsl"

// Quads along a side of a patch at the finest level; each level after has half as many
const int PATCH_QUADS = 32;
// The farthest a column is from the camera's, along x or z, at levels 0 and 1; level 2 reaches
// the window's radius. Keep in step with DeformationField.PATCH_REACH.
const int PATCH_REACH_0 = 3;
const int PATCH_REACH_1 = 10;
// A position no triangle can reach the screen from
const vec4 PATCH_HIDDEN = vec4(2.0, 2.0, 2.0, 1.0);

// A frame's patches, written by DeformationField: the field and column table, the camera's column
// and where in it the camera is, its height, and how many columns out patches reach, -1 for none
// (nothing pressed yet, so the flat tops stay). Then each patch: its world column, slot and level.
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer PatchFrame {
    DeformField field;
    DeformTable table;
    ivec2 cameraColumn;
    vec2 cameraFraction;
    float cameraY;
    int radius;
    int pad0;
    int pad1;
    ivec4 instances[];
};

// The level of detail of a column's patch, by how far it is from the camera's
int patchLevel(ivec2 offset) {
    int distance = max(abs(offset.x), abs(offset.y));
    return distance <= PATCH_REACH_0 ? 0 : (distance <= PATCH_REACH_1 ? 1 : 2);
}

// Whether a column of the window has a pressable surface of this top, which is drawn as a patch
bool patchJoins(PatchFrame frame, ivec2 column, uint key) {
    ivec2 offset = column - frame.cameraColumn;
    if (max(abs(offset.x), abs(offset.y)) > frame.radius) {
        return false;
    }
    for (int slot = 0; slot < DEFORM_SLOTS; ++slot) {
        DeformSurface surface = frame.table.surfaces[deformSlot(column, slot)];
        if (surface.column != column || (surface.flags & DEFORM_PRESENT) == 0u) {
            return false;
        }
        if ((surface.flags & DEFORM_PRESSABLE) != 0u && deformHeightKey(surface.top) == key) {
            return true;
        }
    }
    return false;
}

// How deep a world texel is pressed into the surface with this key; texels pressed into another
// surface, or none, are 0. Stamping keeps presses within the surface's depth.
float patchTexel(PatchFrame frame, ivec2 texel, uint key) {
    uint value = frame.field.texels[deformIndex(texel)];
    return (value & 0xFFFFu) == key ? deformDepth(value) : 0.0;
}

// The surface's height at a point, in meters from the column's corner along x and z, blended
// between the four nearest texels' middles. The texels come from whole numbers, so two patches
// find the same height at a point they share.
float patchHeight(PatchFrame frame, ivec2 column, vec2 local, uint key, float top) {
    vec2 at = local * DEFORM_TEXELS_PER_METER - 0.5;
    vec2 low = floor(at);
    vec2 weight = at - low;
    ivec2 texel = column * int(DEFORM_TEXELS_PER_METER) + ivec2(low);
    float depth = mix(
        mix(patchTexel(frame, texel, key), patchTexel(frame, texel + ivec2(1, 0), key), weight.x),
        mix(patchTexel(frame, texel + ivec2(0, 1), key), patchTexel(frame, texel + ivec2(1, 1), key), weight.x),
        weight.y);
    return top - depth;
}

// A corner's height: at the top unless all four columns around it are patches of the surface
float patchCornerHeight(PatchFrame frame, ivec2 column, ivec2 side, vec2 local, uint key, float top) {
    if (!patchJoins(frame, column + ivec2(side.x, 0), key)
            || !patchJoins(frame, column + ivec2(0, side.y), key)
            || !patchJoins(frame, column + side, key)) {
        return top;
    }
    return patchHeight(frame, column, local, key, top);
}

// Which side of the patch a vertex is on, -1 or 1 along x and z, 0 inside
ivec2 patchSide(ivec2 vertex, int quads) {
    return ivec2(vertex.x == 0 ? -1 : (vertex.x == quads ? 1 : 0),
                 vertex.y == 0 ? -1 : (vertex.y == quads ? 1 : 0));
}

// A vertex's height, with its edge kept on the neighbor's: see the top of this file. The ends of
// a coarser neighbor's segment are corners, or vertices it shares, so no end needs this again.
float patchVertexHeight(PatchFrame frame, ivec2 column, int level, ivec2 vertex, uint key, float top) {
    int quads = PATCH_QUADS >> level;
    ivec2 side = patchSide(vertex, quads);
    vec2 local = vec2(vertex) / float(quads);
    if (side.x != 0 && side.y != 0) {
        return patchCornerHeight(frame, column, side, local, key, top);
    }
    if (side == ivec2(0)) {
        return patchHeight(frame, column, local, key, top);
    }
    ivec2 neighbor = column + side;
    if (!patchJoins(frame, neighbor, key)) {
        return top;
    }
    int theirs = patchLevel(neighbor - frame.cameraColumn);
    if (theirs <= level) {
        return patchHeight(frame, column, local, key, top);
    }
    // On a coarser neighbor's line, between its two vertices
    int span = 1 << (theirs - level);
    bool alongZ = side.x != 0;
    int along = alongZ ? vertex.y : vertex.x;
    int past = along % span;
    if (past == 0) {
        return patchHeight(frame, column, local, key, top);
    }
    float heights[2];
    for (int end = 0; end < 2; ++end) {
        int at = along - past + end * span;
        ivec2 endVertex = alongZ ? ivec2(vertex.x, at) : ivec2(at, vertex.y);
        ivec2 endSide = patchSide(endVertex, quads);
        vec2 endLocal = vec2(endVertex) / float(quads);
        heights[end] = endSide.x != 0 && endSide.y != 0
            ? patchCornerHeight(frame, column, endSide, endLocal, key, top)
            : patchHeight(frame, column, endLocal, key, top);
    }
    return mix(heights[0], heights[1], float(past) / float(span));
}

// One vertex of a patch, in render space (relative to the camera). Shaders that light it take
// the normal from the field per pixel, see surface_patch.frag.
struct PatchVertex {
    vec3 position;
    // Where it is in its column, 0 to 1 along x and z
    vec2 local;
    uint material;
};

// A quad's corners, as offsets along x and z, for its two triangles: split along the diagonal from
// its first corner to its last, or across the other. Both counter-clockwise seen from above, as
// baked tops are.
const ivec2 PATCH_SPLIT_ALONG[6] = ivec2[](
    ivec2(0, 0), ivec2(0, 1), ivec2(1, 1), ivec2(0, 0), ivec2(1, 1), ivec2(1, 0));
const ivec2 PATCH_SPLIT_ACROSS[6] = ivec2[](
    ivec2(0, 0), ivec2(0, 1), ivec2(1, 0), ivec2(1, 0), ivec2(0, 1), ivec2(1, 1));

// A patch's vertex, by the instance and vertex the draw gives: six a quad, quads row by row along
// x, rows along z. Each quad splits along whichever diagonal its heights change least across, so a
// print's wall crossing the grid at a slant follows it rather than turning to teeth; its edges are
// the same either way, so neighbors still meet.
PatchVertex patchVertex(PatchFrame frame, int instance, int vertexIndex) {
    ivec4 entry = frame.instances[instance];
    ivec2 column = entry.xy;
    int level = entry.w;
    DeformSurface surface = frame.table.surfaces[deformSlot(column, entry.z)];
    uint key = deformHeightKey(surface.top);
    int quads = PATCH_QUADS >> level;
    int quad = vertexIndex / 6;
    int corner = vertexIndex % 6;
    ivec2 first = ivec2(quad % quads, quad / quads);

    float h00 = patchVertexHeight(frame, column, level, first, key, surface.top);
    float h10 = patchVertexHeight(frame, column, level, first + ivec2(1, 0), key, surface.top);
    float h01 = patchVertexHeight(frame, column, level, first + ivec2(0, 1), key, surface.top);
    float h11 = patchVertexHeight(frame, column, level, first + ivec2(1, 1), key, surface.top);
    bool along = abs(h00 - h11) <= abs(h10 - h01);
    ivec2 offset = along ? PATCH_SPLIT_ALONG[corner] : PATCH_SPLIT_ACROSS[corner];
    ivec2 vertex = first + offset;
    float height = offset.y == 0 ? (offset.x == 0 ? h00 : h10) : (offset.x == 0 ? h01 : h11);

    PatchVertex result;
    result.local = vec2(vertex) / float(quads);
    result.material = surface.material;
    vec2 xz = vec2(column - frame.cameraColumn) + result.local - frame.cameraFraction;
    result.position = vec3(xz.x, height - frame.cameraY, xz.y);
    return result;
}

#endif
