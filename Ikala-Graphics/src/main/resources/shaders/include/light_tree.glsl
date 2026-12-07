#ifndef LIGHT_TREE_GLSL
#define LIGHT_TREE_GLSL

// The light tree for lightcuts, built each frame by LightHierarchy. A group of lights is also a
// merged light in the lights buffer, at lightCount plus its index. ShaderBindings.LightTreeNode
// has the layout in Java; keep them in step.

// Marks a child that is a light rather than another group
const uint LIGHT_TREE_LEAF = 0x80000000u;
// A group that holds a spotlight or a light with a shadow map, so it always splits
const uint LIGHT_TREE_MUST_SPLIT = 1u;

struct LightTreeNode {
    // The center of the box around the group's lights, in view space
    vec3 center;
    // The radius of the sphere around that box
    float radius;
    // How far the farthest reaching light reaches
    float range;
    // The total of its lights' intensity times the luminance of their color
    float power;
    // The children: groups, or lights marked with LIGHT_TREE_LEAF
    uint left;
    uint right;
    // LIGHT_TREE_MUST_SPLIT
    uint flags;
};

#endif
