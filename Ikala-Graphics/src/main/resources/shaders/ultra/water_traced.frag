#version 460
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_ray_query : require

// Ultra quality's water surface, see water_main.glsl: what it mirrors traced
#define WATER_TRACED
#include "water_main.glsl"
