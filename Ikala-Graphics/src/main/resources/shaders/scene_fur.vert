#version 460
#extension GL_GOOGLE_include_directive : require

// The fur layer's top for meshes in the full vertex format, drawn with scene_fur.frag

#define FUR_LAYER
#include "scene_vertex.glsl"
