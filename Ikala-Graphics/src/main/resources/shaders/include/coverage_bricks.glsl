#ifndef COVERAGE_BRICKS_GLSL
#define COVERAGE_BRICKS_GLSL

// Coverage volumes' bricks, see CoverageBricks: each brick is words of four uints, a header, a
// 512-bit mask of which of its voxels hold anything, then only those voxels, in order. A brick's
// boxes carry where it starts in the brick table, in words.

#extension GL_EXT_buffer_reference : require

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer Bricks {
    uvec4 words[];
};

// Match CoverageBricks
const int BRICK_SIDE = 8;
// Words of a brick before its voxels: the header, then the mask
const uint BRICK_HEAD_WORDS = 5u;

// A brick's voxel, by its place in the brick, x fastest, or all zero where it holds nothing
uvec4 brickVoxel(Bricks bricks, uint brick, int place)
{
    uint bit = uint(place) & 31u;
    uint word = uint(place) >> 5u;
    uint quarter = word >> 2u;
    uvec4 mask = bricks.words[brick + 1u + quarter];
    uint bits = mask[word & 3u];
    if (((bits >> bit) & 1u) == 0u) {
        return uvec4(0u);
    }
    // How many voxels the brick holds before this one: the quarters before, from the header, then
    // this quarter's uints before, then this uint's bits below
    uint rank = 0u;
    if (quarter > 0u) {
        uvec4 header = bricks.words[brick];
        rank = quarter == 1u ? (header.y & 0xFFFFu) : (quarter == 2u ? header.y >> 16u : header.z);
    }
    for (uint i = 0u; i < (word & 3u); ++i) {
        rank += uint(bitCount(mask[i]));
    }
    rank += uint(bitCount(bits & ((1u << bit) - 1u)));
    return bricks.words[brick + BRICK_HEAD_WORDS + rank];
}

// A voxel's SGGX matrix from its compact form: sigmas and correlations
mat3 sggx(uvec4 voxel)
{
    vec4 a = unpackUnorm4x8(voxel.z);
    vec4 b = unpackUnorm4x8(voxel.w);
    vec3 sigma = a.xyz;
    float rxy = a.w * 2.0 - 1.0;
    float rxz = b.x * 2.0 - 1.0;
    float ryz = b.y * 2.0 - 1.0;
    float xy = rxy * sigma.x * sigma.y;
    float xz = rxz * sigma.x * sigma.z;
    float yz = ryz * sigma.y * sigma.z;
    return mat3(sigma.x * sigma.x, xy, xz, xy, sigma.y * sigma.y, yz, xz, yz, sigma.z * sigma.z);
}

// The most voxels a ray crosses in a brick
const int BRICK_MAX_STEPS = 3 * BRICK_SIDE;

// Walk a brick a voxel at a time (Amanatides and Woo 1987) along a ray, which is in the brick's
// voxels, to where the light stopped so far, as an optical depth, passes a threshold. The voxels'
// microflakes face along the model's axes, so the direction is needed in those too, of length 1;
// scale is the model's, as their density is per unit of the model. False where the ray misses the
// brick or gets through it; else how far along the ray it stops, and the voxel there with its
// matrix.
bool brickWalk(Bricks bricks, uint brick, vec3 origin, vec3 direction, vec3 modelDirection,
    float scale, float threshold, out float hit, out uvec4 data, out mat3 S)
{
    // No component exactly 0, which would make 0 times infinity where the ray lies in a face
    vec3 safe = mix(direction, vec3(1e-20), equal(direction, vec3(0.0)));
    vec3 inverse = 1.0 / safe;
    vec3 low = -origin * inverse;
    vec3 high = (vec3(float(BRICK_SIDE)) - origin) * inverse;
    vec3 nearest = min(low, high);
    vec3 farthest = max(low, high);
    float enter = max(max(nearest.x, nearest.y), max(nearest.z, 0.0));
    float leave = min(min(farthest.x, farthest.y), farthest.z);
    if (!(enter < leave)) {
        // Missed, or not a number
        return false;
    }

    vec3 point = origin + direction * enter;
    ivec3 voxel = clamp(ivec3(floor(point)), ivec3(0), ivec3(BRICK_SIDE - 1));
    // An axis the ray doesn't move along steps as its divisor does, so its next plane is far ahead: a
    // step of 0 would put it behind, and the walk would leave the first voxel out
    ivec3 step = ivec3(sign(safe));
    vec3 delta = abs(inverse);
    vec3 next = (vec3(voxel) + max(vec3(step), vec3(0.0)) - origin) * inverse;
    float depth = 0.0;
    float t = enter;
    for (int i = 0; i < BRICK_MAX_STEPS; ++i) {
        float exit = min(min(next.x, next.y), min(next.z, leave));
        data = brickVoxel(bricks, brick,
            voxel.x + BRICK_SIDE * (voxel.y + BRICK_SIDE * voxel.z));
        float density = unpackHalf2x16(data.x).x;
        if (density > 0.0) {
            S = sggx(data);
            float extinction = density * sqrt(max(dot(modelDirection, S * modelDirection), 0.0));
            // Lengths in the model's units
            float through = extinction * (exit - t) / scale;
            if (depth + through >= threshold) {
                hit = t + (threshold - depth) / max(extinction, 1e-6) * scale;
                return true;
            }
            depth += through;
        }
        if (exit >= leave) {
            break;
        }
        t = exit;
        if (next.x <= next.y && next.x <= next.z) {
            voxel.x += step.x;
            next.x += delta.x;
        } else if (next.y <= next.z) {
            voxel.y += step.y;
            next.y += delta.y;
        } else {
            voxel.z += step.z;
            next.z += delta.z;
        }
        if (any(lessThan(voxel, ivec3(0))) || any(greaterThanEqual(voxel, ivec3(BRICK_SIDE)))) {
            break;
        }
    }
    return false;
}

#endif
