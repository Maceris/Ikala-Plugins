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
//
// While a surface eases to a new height, its drawn top is its top plus the table's offset: a
// patch's own inside it, the larger of two neighbors' along an edge they share, and at corners,
// and along edges no patch shares, what the baked faces there use, see patchOffsetAt.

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
// (nothing pressed yet, so the flat tops stay), and whether any top is easing, 0 for none. Then
// each patch: its world column, slot and level.
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer PatchFrame {
    DeformField field;
    DeformTable table;
    ivec2 cameraColumn;
    vec2 cameraFraction;
    float cameraY;
    int radius;
    int easing;
    int pad0;
    ivec4 instances[];
};

// The level of detail of a column's patch, by how far it is from the camera's
int patchLevel(ivec2 offset) {
    int distance = max(abs(offset.x), abs(offset.y));
    return distance <= PATCH_REACH_0 ? 0 : (distance <= PATCH_REACH_1 ? 1 : 2);
}

// The slot of a column of the window with a pressable surface of this top, which is drawn as a
// patch, or -1
int patchSlot(PatchFrame frame, ivec2 column, uint key) {
    ivec2 offset = column - frame.cameraColumn;
    if (max(abs(offset.x), abs(offset.y)) > frame.radius) {
        return -1;
    }
    for (int slot = 0; slot < DEFORM_SLOTS; ++slot) {
        DeformSurface surface = frame.table.surfaces[deformSlot(column, slot)];
        if (surface.column != column || (surface.flags & DEFORM_PRESENT) == 0u) {
            return -1;
        }
        if ((surface.flags & DEFORM_PRESSABLE) != 0u && deformHeightKey(surface.top) == key) {
            return slot;
        }
    }
    return -1;
}

// How far a corner of the columns, in world meters, is drawn from where its surfaces' tops are
// baked: of the columns around it with a surface whose top is at this key, the one easing least,
// so neighbors meet and a top already there never dips for one easing up beside it. 0 where none.
float patchOffsetAt(PatchFrame frame, ivec2 point, uint key) {
    float offset = 0.0;
    bool found = false;
    for (int c = 0; c < 4; ++c) {
        ivec2 column = point - ivec2(1 - (c & 1), 1 - (c >> 1));
        for (int slot = 0; slot < DEFORM_SLOTS; ++slot) {
            DeformSurface surface = frame.table.surfaces[deformSlot(column, slot)];
            if (surface.column != column || (surface.flags & DEFORM_PRESENT) == 0u) {
                break;
            }
            if (deformHeightKey(surface.top) == key) {
                offset = found ? max(offset, surface.offset) : surface.offset;
                found = true;
                break;
            }
        }
    }
    return offset;
}

// Whether a column of the window has a pressable surface of this top, which is drawn as a patch
bool patchJoins(PatchFrame frame, ivec2 column, uint key) {
    return patchSlot(frame, column, key) >= 0;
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

// The drawn top at a vertex of a patch whose surface's top is target and offset own: see the top
// of this file
float patchTop(PatchFrame frame, ivec2 column, ivec2 vertex, int quads, uint key, float target,
        float own) {
    ivec2 side = patchSide(vertex, quads);
    if (side == ivec2(0)) {
        return target + own;
    }
    if (side.x != 0 && side.y != 0) {
        return target + patchOffsetAt(frame, column + max(side, ivec2(0)), key);
    }
    ivec2 neighbor = column + side;
    int theirs = patchSlot(frame, neighbor, key);
    if (theirs >= 0) {
        return target + max(own, frame.table.surfaces[deformSlot(neighbor, theirs)].offset);
    }
    // Straight between the edge's corners, as a baked face's edge there runs
    bool alongZ = side.x != 0;
    ivec2 start = column + (alongZ ? ivec2(max(side.x, 0), 0) : ivec2(0, max(side.y, 0)));
    ivec2 end = start + (alongZ ? ivec2(0, 1) : ivec2(1, 0));
    float t = float(alongZ ? vertex.y : vertex.x) / float(quads);
    return target + mix(patchOffsetAt(frame, start, key),
        patchOffsetAt(frame, end, key), t);
}

// A vertex's height, with its edge kept on the neighbor's: see the top of this file. The ends of
// a coarser neighbor's segment are corners, or vertices it shares, so no end needs this again.
float patchVertexHeight(PatchFrame frame, ivec2 column, int level, ivec2 vertex, uint key,
        float target, float own) {
    int quads = PATCH_QUADS >> level;
    ivec2 side = patchSide(vertex, quads);
    vec2 local = vec2(vertex) / float(quads);
    float top = patchTop(frame, column, vertex, quads, key, target, own);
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
        float endTop = patchTop(frame, column, endVertex, quads, key, target, own);
        heights[end] = endSide.x != 0 && endSide.y != 0
            ? patchCornerHeight(frame, column, endSide, endLocal, key, endTop)
            : patchHeight(frame, column, endLocal, key, endTop);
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

    float target = surface.top;
    float own = surface.offset;
    float h00 = patchVertexHeight(frame, column, level, first, key, target, own);
    float h10 = patchVertexHeight(frame, column, level, first + ivec2(1, 0), key, target, own);
    float h01 = patchVertexHeight(frame, column, level, first + ivec2(0, 1), key, target, own);
    float h11 = patchVertexHeight(frame, column, level, first + ivec2(1, 1), key, target, own);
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
