#version 460
#extension GL_EXT_buffer_reference : require
#extension GL_EXT_buffer_reference_uvec2 : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_GOOGLE_include_directive : require

// A translucent surface, see translucent_main.glsl; ultra/translucent_traced.frag is Ultra
// quality's, which traces what smooth panes mirror
#include "translucent_main.glsl"
