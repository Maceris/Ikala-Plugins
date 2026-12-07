#version 460
#extension GL_GOOGLE_include_directive : require
#extension GL_EXT_buffer_reference : require

// The fur layer's top for skinned meshes, drawn with scene_fur.frag

#define FUR_LAYER
#include "scene_skinned_vertex.glsl"
