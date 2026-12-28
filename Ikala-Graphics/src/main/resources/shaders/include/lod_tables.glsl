#ifndef LOD_TABLES_GLSL
#define LOD_TABLES_GLSL

// The level of detail world and cluster tables, see LodCullMath, which has the layouts in Java;
// keep them in step. Includers enable GL_EXT_buffer_reference.

// Where the camera is for each level of detail world or instance of a model
struct World {
    // xyz: from its frame to render space, w: an instance's scale
    vec4 renderOffset;
    // xyz: the observer in its frame, w: the size in pixels under which coverage volumes draw as
    // their shells
    vec4 eye;
    // xyz: the camera's grid step from the world's origin, rounded down
    ivec4 cameraGrid;
    // xyz: the rest of the camera's position past that step, in units
    vec4 cameraFraction;
    // x: what its clusters are colored by, y: 1 if it is drawn, z: threshold bits, w: pixels per
    // unit bits
    uvec4 info;
    // An instance's turn, a quaternion
    vec4 rotation;
    // x: 1 + the model's first cluster entry (0 for a world), y: its cluster count, z: the
    // instance's first pair, w: how many of its material remaps there are
    uvec4 model;
    uvec4 remapFrom;
    uvec4 remapTo;
};

// One cluster: a world's draws' instances are their clusters' entries
struct Cluster {
    vec4 tight;
    vec4 bound;
    // The same for every cluster of a group
    vec4 parentBound;
    // x: error bits, y: parent error bits, z: mesh slot, w: the slot's generation
    uvec4 info;
    // x: world slot + 1 (0 for an empty entry), y: cell slot, z: parent's cell slot (all ones for a
    // root), w: section slot for a leaf (all ones above the leaves)
    uvec4 place;
    // x: streaming unit slot, y: its children's unit slot (all ones for a leaf), z: level, w: flags
    uvec4 unit;
};

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer Worlds {
    World worlds[];
};

layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer Clusters {
    Cluster clusters[];
};

// An instanced draw's instance: the bit that marks it, its world slot from INSTANCE_SHIFT, and its
// cluster's index in the model below, see LodCullMath.drawId
const uint INSTANCED = 0x80000000u;
const uint INSTANCE_SHIFT = 16;
const uint CLUSTER_MASK = 0xFFFFu;

// Grid steps per unit, see LodVertex
const float STEPS_PER_UNIT = 1024.0;

#endif
