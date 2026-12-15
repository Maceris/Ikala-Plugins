#ifndef LIGHT_STRUCT_GLSL
#define LIGHT_STRUCT_GLSL

// Must match LightType.getShaderValue()
const uint LIGHT_TYPE_POINT = 0;
const uint LIGHT_TYPE_SPOT = 1;
// Light.flags: it moved since last frame, or is new
const uint LIGHT_MOVED = 1;

// A point light or spotlight, with the position and direction in view space
struct Light {
    vec3 position;
    float range;
    vec3 color;
    float intensity;
    vec3 direction;
    float cosOuter;
    // A spotlight's cosine where it starts to fade; a point light's radius in meters, the ball its
    // light comes from (0 for a point), see lightRadius
    float cosInner;
    uint type;
    // The point shadow map it uses, or -1 for none, see PointShadows
    int shadowMap;
    // LIGHT_MOVED
    uint flags;
};

// How far from its middle a light shines from, in meters: a point light's ball, as a glowing
// medium's stand-in light has. Nearer than that, it is no brighter: a uniform ball's light outside
// it falls off as a point's at its middle does, and inside it the falloff would only lie.
float lightRadius(Light light)
{
    return light.type == LIGHT_TYPE_POINT ? light.cosInner : 0.0;
}

#endif
