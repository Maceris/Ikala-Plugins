#ifndef RT_PRINTS_GLSL
#define RT_PRINTS_GLSL

// Prints in soft surfaces as Ultra's rays see them. The acceleration structures hold a soft
// surface's flat top as its section baked it; near the camera, displaced patches draw it pressed in
// by the deformation field instead, see surface_patch.glsl. A ray leaving a point inside a print
// would hit that flat top from below, so the print's floor would be dark. Instead such a ray climbs
// through the field until it is over the top and goes on from just above it, and the snow it
// passes under on the way, the print's walls, stops it. Rays from elsewhere that meet a flat top
// over a print still see the top, as the far tops and shadow caches do, see the Deformable
// Surfaces design note. Needs rt_scene.glsl's RtExtras.

#include "surface_patch.glsl"

// How deep under its surface's top a point must be to count as in a print, in meters
const float RT_PRINT_DEPTH = 0.01;
// How far a point may be from the pressed surface the field gives at it, in meters, and still be
// on it: the field is blended between texels where the drawn surface is, and stacked surfaces are
// more than this apart
const float RT_PRINT_NEAR = 0.1;
// The steps a ray climbing out of a print takes, half a texel's length at least, and how many at
// most
const float RT_PRINT_STEP = 0.5 / DEFORM_TEXELS_PER_METER;
const int RT_PRINT_STEPS = 96;
// How far above the top a ray that climbed out goes on from, in meters, past the flat top
const float RT_PRINT_CLEAR = 0.01;

// A point in a print: the frame's patches, the top of the surface it is pressed into, in render
// space, that surface's height key, and its material
struct RtPrint {
    PatchFrame frame;
    float top;
    uint key;
    uint material;
};

// The world texel a point in render space is in
ivec2 rtPrintTexel(PatchFrame frame, vec3 position)
{
    return ivec2(floor((position.xz + frame.cameraFraction) * DEFORM_TEXELS_PER_METER))
        + frame.cameraColumn * int(DEFORM_TEXELS_PER_METER);
}

// Whether a point in render space is in a print near the camera, and which
bool rtInPrint(uvec2 patches, vec3 position, out RtPrint print)
{
    if (all(equal(patches, uvec2(0)))) {
        return false;
    }
    print.frame = PatchFrame(patches);
    if (print.frame.radius < 0) {
        // Nothing pressed yet
        return false;
    }
    ivec2 texel = rtPrintTexel(print.frame, position);
    ivec2 fromCamera = texel - print.frame.cameraColumn * int(DEFORM_TEXELS_PER_METER);
    if (max(abs(fromCamera.x), abs(fromCamera.y)) >= DEFORM_SIZE / 2 - 1) {
        return false;
    }
    uint value = print.frame.field.texels[deformIndex(texel)];
    float depth = deformDepth(value);
    if (depth < RT_PRINT_DEPTH) {
        return false;
    }
    // The key holds the top's 16 low bits: the top nearest where the point's depth puts it
    print.key = value & 0xFFFFu;
    int guess = int(round((position.y + print.frame.cameraY + depth) * DEFORM_HEIGHT_STEPS));
    int apart = (int(print.key) - guess) & 0xFFFF;
    int steps = guess + (apart >= 0x8000 ? apart - 0x10000 : apart);
    print.top = float(steps) / DEFORM_HEIGHT_STEPS - print.frame.cameraY;
    if (abs(position.y - (print.top - depth)) > RT_PRINT_NEAR) {
        return false;
    }
    ivec2 column = ivec2(floor(vec2(texel) / DEFORM_TEXELS_PER_METER));
    int slot = patchSlot(print.frame, column, print.key);
    if (slot < 0) {
        return false;
    }
    print.material = print.frame.table.surfaces[deformSlot(column, slot)].material;
    return true;
}

// How deep the surface is pressed at a point in render space, blended between the four nearest
// texels' middles as the patches draw it
float rtPrintDepth(RtPrint print, vec3 position)
{
    vec2 at = (position.xz + print.frame.cameraFraction) * DEFORM_TEXELS_PER_METER - 0.5;
    vec2 low = floor(at);
    vec2 weight = at - low;
    ivec2 texel = ivec2(low) + print.frame.cameraColumn * int(DEFORM_TEXELS_PER_METER);
    PatchFrame frame = print.frame;
    return mix(
        mix(patchTexel(frame, texel, print.key), patchTexel(frame, texel + ivec2(1, 0), print.key),
            weight.x),
        mix(patchTexel(frame, texel + ivec2(0, 1), print.key),
            patchTexel(frame, texel + ivec2(1, 1), print.key), weight.x),
        weight.y);
}

// The pressable surface near the camera that a point in render space lies on, pressed there or
// not, and whether there is one; its top is where it is drawn, eased as the patches ease it
bool rtSoftSurfaceAt(uvec2 patches, vec3 position, out RtPrint surface)
{
    if (all(equal(patches, uvec2(0)))) {
        return false;
    }
    surface.frame = PatchFrame(patches);
    if (surface.frame.radius < 0) {
        return false;
    }
    ivec2 texel = rtPrintTexel(surface.frame, position);
    ivec2 column = ivec2(floor(vec2(texel) / DEFORM_TEXELS_PER_METER));
    ivec2 offset = column - surface.frame.cameraColumn;
    if (max(abs(offset.x), abs(offset.y)) > surface.frame.radius) {
        return false;
    }
    for (int slot = 0; slot < DEFORM_SLOTS; ++slot) {
        DeformSurface found = surface.frame.table.surfaces[deformSlot(column, slot)];
        if (found.column != column || (found.flags & DEFORM_PRESENT) == 0u) {
            return false;
        }
        if ((found.flags & DEFORM_PRESSABLE) == 0u) {
            continue;
        }
        surface.key = deformHeightKey(found.top);
        surface.top = found.top + found.offset - surface.frame.cameraY;
        surface.material = found.material;
        if (abs(position.y - (surface.top - rtPrintDepth(surface, position))) <= RT_PRINT_NEAR) {
            return true;
        }
    }
    return false;
}

// How far along a ray from a point in a print it climbs out over the surface's top, plus
// RT_PRINT_CLEAR above it, or below 0 at the snow that stops it first, as -t
float rtPrintExit(RtPrint print, vec3 origin, vec3 direction)
{
    if (direction.y <= 1e-3) {
        // Along or into the floor: the print's walls or floor stop it within a step
        return -RT_PRINT_STEP;
    }
    float climbed = (print.top - origin.y + RT_PRINT_CLEAR) / direction.y;
    float reach = (print.top - origin.y) / direction.y;
    float step = max(RT_PRINT_STEP, reach / float(RT_PRINT_STEPS));
    for (float t = step; t < reach; t += step) {
        vec3 at = origin + direction * t;
        if (at.y < print.top - rtPrintDepth(print, at)) {
            return -t;
        }
    }
    return climbed;
}

#endif
