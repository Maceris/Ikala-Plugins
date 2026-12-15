#ifndef MEDIA_GRID_GLSL
#define MEDIA_GRID_GLSL

// Ultra's media grid, see MediaGrid: when a frame has many balls of smoke, they are splatted into
// three grids around the camera instead of each being a box rays test, and rays march the grids.
// Every level is RT_GRID_SIZE voxels a side, each twice the last's, the finest about a meter. A
// voxel holds the smoke's density, its density times its albedo and its density times its
// anisotropy, in fixed point so balls add to it with atomics. Each brick of RT_GRID_BRICK voxels a
// side keeps the most density in it and the voxels around it, so rays skip empty bricks and
// trilinear samples never see more than their brick's most. The header says where the levels are
// and the box, in coarsest voxels, that holds every ball, so rays that miss it pay nothing. The
// grid is made afresh every frame, as smoke moves every frame: ultra/rt_media.comp splats the balls
// and ultra/rt_media_bricks.comp finds the bricks' most. Albedo is kept as its average, so smoke in
// the grid is gray to rays. MediaGrid has the layout in Java; keep them in step.

const uint RT_GRID_LEVELS = 3u;
const int RT_GRID_SIZE = 64;
const int RT_GRID_BRICK = 4;
const int RT_GRID_BRICKS_PER_SIDE = RT_GRID_SIZE / RT_GRID_BRICK;
const uint RT_GRID_BRICKS = uint(RT_GRID_BRICKS_PER_SIDE * RT_GRID_BRICKS_PER_SIDE
    * RT_GRID_BRICKS_PER_SIDE);
const uint RT_GRID_VOXELS = uint(RT_GRID_SIZE * RT_GRID_SIZE * RT_GRID_SIZE);
// A voxel's channels: density, density times albedo, density times (anisotropy + 1) / 2
const uint RT_GRID_CHANNELS = 3u;
// The fixed point scale of the channels
const float RT_GRID_SCALE = 4096.0;

layout(buffer_reference, std430, buffer_reference_align = 16) buffer RtGrid {
    // Each level's least corner in render space, and its voxels' size in meters
    vec4 levels[RT_GRID_LEVELS];
    // The box holding every ball, in the coarsest level's voxels: the least x, y and z, whether
    // any ball is in the grid, then the most x, y and z, inclusive, and padding
    int occupied[8];
    // Each brick's most density, per meter, by level then brick
    float brickMax[RT_GRID_LEVELS * RT_GRID_BRICKS];
    // Each voxel's channels, by level, then z, y and x, then channel
    uint voxels[];
};

// Where a voxel's first channel is
uint rtGridVoxel(uint level, ivec3 voxel)
{
    return ((level * uint(RT_GRID_SIZE) + uint(voxel.z)) * uint(RT_GRID_SIZE) + uint(voxel.y))
        * uint(RT_GRID_SIZE) * RT_GRID_CHANNELS + uint(voxel.x) * RT_GRID_CHANNELS;
}

// Where a brick is
uint rtGridBrick(uint level, ivec3 brick)
{
    return level * RT_GRID_BRICKS + uint((brick.z * RT_GRID_BRICKS_PER_SIDE + brick.y)
        * RT_GRID_BRICKS_PER_SIDE + brick.x);
}

// The most steps a march takes, empty bricks skipped included
const int RT_GRID_MAX_STEPS = 128;
// Past this optical depth a march stops: nothing gets through
const float RT_GRID_OPAQUE_DEPTH = 7.0;

// A level's voxel coordinates of a render space point, its x below 0 if the level doesn't hold it
vec3 rtGridLocal(vec4 level, vec3 point)
{
    vec3 voxel = (point - level.xyz) / level.w;
    return all(greaterThanEqual(voxel, vec3(0.0))) && all(lessThan(voxel, vec3(RT_GRID_SIZE)))
        ? voxel : vec3(-1.0);
}

// A level's channels at a point in its voxel coordinates, trilinear over voxel middles: density
// per meter in x, and with channels, density times albedo in y and density times (anisotropy + 1)
// / 2 in z
vec3 rtGridSample(RtGrid grid, uint level, vec3 voxel, bool channels)
{
    vec3 p = voxel - 0.5;
    ivec3 base = ivec3(floor(p));
    vec3 f = p - vec3(base);
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = ivec3(i & 1, (i >> 1) & 1, (i >> 2) & 1);
        ivec3 at = base + corner;
        if (any(lessThan(at, ivec3(0))) || any(greaterThanEqual(at, ivec3(RT_GRID_SIZE)))) {
            continue;
        }
        vec3 weights = mix(1.0 - f, f, vec3(corner));
        float weight = weights.x * weights.y * weights.z;
        if (weight <= 0.0) {
            continue;
        }
        uint index = rtGridVoxel(level, at);
        sum.x += weight * float(grid.voxels[index]);
        if (channels) {
            sum.y += weight * float(grid.voxels[index + 1u]);
            sum.z += weight * float(grid.voxels[index + 2u]);
        }
    }
    return sum * (1.0 / RT_GRID_SCALE);
}

// The optical depth of the grid's smoke along a ray over [0, tMax], marched a voxel a step from u
// of the way into each, finest level first, skipping empty bricks. With channels, gathered holds
// the depth times albedo in x, times (anisotropy + 1) / 2 in y, and times how far along in z.
float rtGridMarch(RtGrid grid, vec3 origin, vec3 direction, float tMax, float u, bool channels,
    out vec3 gathered)
{
    gathered = vec3(0.0);
    if (grid.occupied[3] == 0 || tMax <= 0.0) {
        return 0.0;
    }
    vec4 levels[RT_GRID_LEVELS];
    for (uint l = 0u; l < RT_GRID_LEVELS; ++l) {
        levels[l] = grid.levels[l];
    }
    // Clipped to the box that holds every ball
    vec4 coarse = levels[RT_GRID_LEVELS - 1u];
    vec3 boxMin = coarse.xyz
        + vec3(grid.occupied[0], grid.occupied[1], grid.occupied[2]) * coarse.w;
    vec3 boxMax = coarse.xyz
        + vec3(grid.occupied[4] + 1, grid.occupied[5] + 1, grid.occupied[6] + 1) * coarse.w;
    vec3 safe = mix(direction, vec3(1e-6), lessThan(abs(direction), vec3(1e-6)));
    vec3 inverse = 1.0 / safe;
    vec3 tA = (boxMin - origin) * inverse;
    vec3 tB = (boxMax - origin) * inverse;
    vec3 near = min(tA, tB);
    vec3 far = max(tA, tB);
    float t = max(max(near.x, near.y), max(near.z, 0.0));
    float tEnd = min(min(far.x, far.y), min(far.z, tMax));
    float depth = 0.0;
    for (int i = 0; i < RT_GRID_MAX_STEPS && t < tEnd; ++i) {
        vec3 point = origin + direction * t;
        uint level = 0u;
        vec3 voxel = vec3(-1.0);
        for (; level < RT_GRID_LEVELS; ++level) {
            voxel = rtGridLocal(levels[level], point);
            if (voxel.x >= 0.0) {
                break;
            }
        }
        if (level == RT_GRID_LEVELS) {
            break;
        }
        float size = levels[level].w;
        ivec3 brick = clamp(ivec3(floor(voxel)) / RT_GRID_BRICK, ivec3(0),
            ivec3(RT_GRID_BRICKS_PER_SIDE - 1));
        if (!(grid.brickMax[rtGridBrick(level, brick)] > 0.0)) {
            // On to where the ray leaves the brick
            vec3 least = levels[level].xyz + vec3(brick * RT_GRID_BRICK) * size;
            vec3 leaves = max((least - origin) * inverse,
                (least + float(RT_GRID_BRICK) * size - origin) * inverse);
            t = max(min(min(leaves.x, leaves.y), leaves.z), t) + 1e-3 * size;
            continue;
        }
        float step = min(size, tEnd - t);
        float at = t + u * step;
        vec3 value = rtGridSample(grid, level, (origin + direction * at - levels[level].xyz) / size,
            channels);
        float crossed = value.x * step;
        depth += crossed;
        if (channels) {
            gathered += vec3(value.y * step, value.z * step, crossed * at);
        }
        t += size;
        if (depth > RT_GRID_OPAQUE_DEPTH) {
            break;
        }
    }
    return depth;
}

#endif
