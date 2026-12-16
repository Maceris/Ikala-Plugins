#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_EXT_ray_query : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require

// Ultra quality's nearest smooth pane at each pixel, see GlassFront in translucent_main.glsl: drawn
// over the translucent list before it, with no targets, keeping each pixel's least distance
#define TRANSLUCENT_TRACED
#define TRANSLUCENT_FRONT
#define RT_GI
#include "translucent_main.glsl"
