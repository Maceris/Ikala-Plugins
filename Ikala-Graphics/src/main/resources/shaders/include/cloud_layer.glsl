#ifndef CLOUD_LAYER_GLSL
#define CLOUD_LAYER_GLSL

// Where the clouds' layer is, see Clouds and clouds.glsl: shape holds the bottom and top world
// heights in meters, the coverage from 0 to 1 and the extinction per meter in its thickest parts;
// noiseOffset what is added to a render space point for its place in the noise, wrapped to the
// noise's period, and in w the camera's world height in meters. CloudMath writes it.
struct CloudLayer {
    vec4 shape;
    vec4 noiseOffset;
};

// The planet's radius in meters, for how the layer curves down toward the horizon. Match
// BOTTOM_RADIUS in atmosphere.glsl.
const float CLOUD_PLANET_RADIUS = 6360000.0;
// The lowest the sun is taken to be for the clouds' shadow, its direction's height, so a low sun's
// shadows stay on the map. Match CloudMath.
const float CLOUD_SHADOW_LOW_SUN = 0.05;

bool cloudsOn(CloudLayer layer)
{
    return layer.shape.z > 0.0 && layer.shape.w > 0.0;
}

// The world height of a render space point, the planet curving away below it
float cloudHeight(CloudLayer layer, vec3 p)
{
    return p.y + layer.noiseOffset.w + dot(p.xz, p.xz) / (2.0 * CLOUD_PLANET_RADIUS);
}

// Where a point is in the layer, from 0 at its bottom to 1 at its top
float cloudFraction(CloudLayer layer, float height)
{
    return (height - layer.shape.x) / (layer.shape.y - layer.shape.x);
}

// How far across a point moves per meter it climbs toward the sun, for the clouds' shadow map,
// which holds each sun ray at the height of the layer's middle
vec2 cloudShadowSlope(vec3 toSun)
{
    return toSun.xz / max(toSun.y, CLOUD_SHADOW_LOW_SUN);
}

#endif
