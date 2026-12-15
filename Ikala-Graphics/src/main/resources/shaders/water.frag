#version 460
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require
#extension GL_EXT_buffer_reference : require

// A water surface, see water_main.glsl; ultra/water_traced.frag is Ultra quality's, which traces
// what the surface mirrors
#include "water_main.glsl"
