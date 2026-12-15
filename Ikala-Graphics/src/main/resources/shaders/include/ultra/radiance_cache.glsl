#ifndef RADIANCE_CACHE_GLSL
#define RADIANCE_CACHE_GLSL

// Ultra quality's radiance cache: the light surfaces give off, kept in world space cells hashed
// into a fixed table (as NVIDIA's SHaRC and other hash grid caches do), so a ray that hits a
// surface can read what many rays and frames found there instead of one noisy sample. Cells are a
// quarter meter near the camera and grow with distance, so each covers about as much of the
// screen, and each holds one face direction, so the two sides of a thin wall never share. Rays add
// their samples with atomics; radiance_cache_resolve.comp folds each frame's into a running mean
// and forgets cells no ray has touched for a while. RadianceCache has the layout in Java; keep them
// in step.

// One cell: this frame's sum of samples, fixed point, and how many (accumulated); the running mean
// and how many frames it holds (resolved); its key, 0 for a free slot; frames since it was last
// added to
struct RadianceCell {
    uvec4 accumulated;
    vec4 resolved;
    uint key;
    uint age;
    uint unused0;
    uint unused1;
};

// How many cells the table holds, a power of 2
const uint RC_CAPACITY = 1u << 19;
// How many slots after a cell's own a key may be found in
const uint RC_PROBES = 8u;
// The fixed point scale of the sums, and the most a sample's channel adds, so a frame's sums fit
const float RC_SCALE = 4096.0;
const float RC_MAX_CHANNEL = 16.0;
// A cell is about this share of its distance from the camera across, between these sizes, all
// powers of 2 meters
const float RC_CELL_PER_DISTANCE = 1.0 / 16.0;
const int RC_MIN_LEVEL = -2;
const int RC_MAX_LEVEL = 6;

// A 32 bit hash (PCG, as Jarzynski and Olano 2020 recommend)
uint rtHash(uint value)
{
    uint state = value * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

// The cell a render space point facing a direction is in: its slot and key. cameraMeters and
// cameraWithin place render space in the world: the camera's whole meters and where in them it is.
void rcCell(vec3 renderPosition, vec3 normal, ivec3 cameraMeters, vec3 cameraWithin,
    out uint slot, out uint key)
{
    float distance = max(length(renderPosition), 1e-3);
    int level = clamp(int(floor(log2(distance * RC_CELL_PER_DISTANCE))), RC_MIN_LEVEL,
        RC_MAX_LEVEL);
    float size = exp2(float(level));
    // In whole cells from the world's origin, without adding the camera's meters to a float: cells
    // under a meter split each meter evenly, and bigger ones take the camera's meters apart into
    // whole cells and the meters left over
    ivec3 cell;
    if (level < 0) {
        cell = cameraMeters * (1 << -level) + ivec3(floor((renderPosition + cameraWithin) / size));
    } else {
        int metersPerCell = 1 << level;
        ivec3 whole = ivec3(floor(vec3(cameraMeters) / float(metersPerCell)));
        ivec3 left = cameraMeters - whole * metersPerCell;
        cell = whole + ivec3(floor((renderPosition + cameraWithin + vec3(left)) / size));
    }
    vec3 a = abs(normal);
    uint face = a.x >= a.y && a.x >= a.z ? (normal.x >= 0.0 ? 0u : 1u)
        : a.y >= a.z ? (normal.y >= 0.0 ? 2u : 3u) : (normal.z >= 0.0 ? 4u : 5u);
    uint hash = rtHash(uint(cell.x) + rtHash(uint(cell.y) + rtHash(uint(cell.z)
        + rtHash(uint(level - RC_MIN_LEVEL) * 6u + face))));
    slot = hash & (RC_CAPACITY - 1u);
    key = rtHash(hash + 0x9e3779b9u) | 1u;
}

// How big a cell is around a render space point, in meters
float rcCellSize(vec3 renderPosition)
{
    float distance = max(length(renderPosition), 1e-3);
    return exp2(float(clamp(int(floor(log2(distance * RC_CELL_PER_DISTANCE))), RC_MIN_LEVEL,
        RC_MAX_LEVEL)));
}

// The table by its address, for shaders that read it without binding it, see RtExtras
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RcCells {
    RadianceCell cells[];
};

// The light the cell a render space point facing a direction is in gives off, averaged (rgb), and
// over how many frames (a), 0 for none yet, from the table by its address
vec4 rcLookup(RcCells table, vec3 renderPosition, vec3 normal, ivec3 cameraMeters,
    vec3 cameraWithin)
{
    uint slot;
    uint key;
    rcCell(renderPosition, normal, cameraMeters, cameraWithin, slot, key);
    for (uint i = 0u; i < RC_PROBES; ++i) {
        uint index = (slot + i) & (RC_CAPACITY - 1u);
        if (table.cells[index].key == key) {
            return table.cells[index].resolved;
        }
    }
    return vec4(0.0);
}

#ifdef RC_SET
layout(std430, set = RC_SET, binding = RC_BINDING) buffer RadianceCacheCells {
    RadianceCell rcCells[];
};

// The slot holding a key, looking from its own slot, or -1 if it isn't there
int rcFind(uint slot, uint key)
{
    for (uint i = 0u; i < RC_PROBES; ++i) {
        uint index = (slot + i) & (RC_CAPACITY - 1u);
        if (rcCells[index].key == key) {
            return int(index);
        }
    }
    return -1;
}

// The slot holding a key, taking a free one for it if it isn't there yet, or -1 if they're full
int rcClaim(uint slot, uint key)
{
    for (uint i = 0u; i < RC_PROBES; ++i) {
        uint index = (slot + i) & (RC_CAPACITY - 1u);
        uint held = rcCells[index].key;
        if (held == key) {
            return int(index);
        }
        if (held == 0u) {
            held = atomicCompSwap(rcCells[index].key, 0u, key);
            if (held == 0u || held == key) {
                return int(index);
            }
        }
    }
    return -1;
}

// Add a sample of the light a cell gives off
void rcAdd(int index, vec3 radiance)
{
    uvec3 fixedPoint = uvec3(clamp(radiance, vec3(0.0), vec3(RC_MAX_CHANNEL)) * RC_SCALE + 0.5);
    atomicAdd(rcCells[index].accumulated.x, fixedPoint.x);
    atomicAdd(rcCells[index].accumulated.y, fixedPoint.y);
    atomicAdd(rcCells[index].accumulated.z, fixedPoint.z);
    atomicAdd(rcCells[index].accumulated.w, 1u);
}

// The light a cell gives off, averaged (rgb), and over how many frames (a), 0 for none yet
vec4 rcRead(int index)
{
    return rcCells[index].resolved;
}
#endif

#endif
