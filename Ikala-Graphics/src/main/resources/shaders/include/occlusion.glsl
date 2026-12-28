#ifndef OCCLUSION_GLSL
#define OCCLUSION_GLSL

// Testing bounds against the depth pyramid, for culling instances (cull.comp) and level of detail
// clusters (lod_cull.comp). DepthPyramidMath has the test in Java, with tests; keep them in step.
// Includers enable GL_EXT_buffer_reference.

// What the occlusion test needs
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer View {
    // The projection x view matrix the pyramid was drawn with, moved into render space
    mat4 projectionView;
    // The size of the depth buffer the pyramid was built from
    ivec2 size;
    // How many levels the pyramid has
    int levels;
    // FLAG_OCCLUSION and FLAG_PYRAMID_VALID
    uint flags;
    // The view being drawn: cull.comp only keeps its instances, 0 for the world
    uint viewID;
};

// Every level of the depth pyramid, the farthest depth under each texel
layout(set = 0, binding = 0) uniform sampler2D pyramid;

// Set in the view flags when the scene is culled by occlusion
const uint FLAG_OCCLUSION = 1;
// Set in the view flags when the pyramid holds a depth buffer
const uint FLAG_PYRAMID_VALID = 2;

// How far in front of the eye in clip space w a box's corners must be for it to be projected
const float MIN_CLIP_W = 1e-5;

// The pixel a screen coordinate falls in, kept on screen
int toPixel(float coordinate, int size)
{
    return int(clamp(floor(coordinate), 0.0, float(size - 1)));
}

// The pyramid texel a depth pixel is under at a level, along one axis
int texelAt(int pixel, int size, int level)
{
    return min(pixel >> (level + 1), max(1, size >> (level + 1)) - 1);
}

// Whether a render space box is hidden behind what the pyramid of a view saw
bool occluded(View view, vec3 center, vec3 extents)
{
    vec2 low = vec2(1e30);
    vec2 high = vec2(-1e30);
    float nearest = 1e30;
    for (int i = 0; i < 8; ++i) {
        vec3 sides = vec3(
            (i & 1) == 0 ? -1.0 : 1.0, (i & 2) == 0 ? -1.0 : 1.0, (i & 4) == 0 ? -1.0 : 1.0);
        vec4 clip = view.projectionView * vec4(center + extents * sides, 1.0);
        // Reaching behind the eye, it may be all around it
        if (clip.w <= MIN_CLIP_W) {
            return false;
        }
        vec3 ndc = clip.xyz / clip.w;
        low = min(low, ndc.xy);
        high = max(high, ndc.xy);
        nearest = min(nearest, ndc.z);
    }

    // Device y points up and pixel rows go down
    ivec2 size = view.size;
    int x0 = toPixel((low.x * 0.5 + 0.5) * float(size.x), size.x);
    int x1 = toPixel((high.x * 0.5 + 0.5) * float(size.x), size.x);
    int y0 = toPixel((0.5 - high.y * 0.5) * float(size.y), size.y);
    int y1 = toPixel((0.5 - low.y * 0.5) * float(size.y), size.y);

    // The finest level where the rectangle is under at most 2 x 2 texels
    int level = 0;
    while (level < view.levels - 1
            && (texelAt(x1, size.x, level) - texelAt(x0, size.x, level) > 1
                || texelAt(y1, size.y, level) - texelAt(y0, size.y, level) > 1)) {
        level += 1;
    }
    float farthest = 0.0;
    for (int y = texelAt(y0, size.y, level); y <= texelAt(y1, size.y, level); ++y) {
        for (int x = texelAt(x0, size.x, level); x <= texelAt(x1, size.x, level); ++x) {
            farthest = max(farthest, texelFetch(pyramid, ivec2(x, y), level).r);
        }
    }
    return nearest > farthest;
}

#endif
