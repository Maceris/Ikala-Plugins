#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_EXT_ray_query : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require

// Ultra quality's translucent surface, see translucent_main.glsl: what smooth panes mirror traced
#define TRANSLUCENT_TRACED
#define RT_GI
#include "translucent_main.glsl"
