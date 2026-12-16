#ifndef RT_SCATTER_GLSL
#define RT_SCATTER_GLSL

// Light under a soft surface, as in snow: sunlight that goes in at one point comes back out spread
// around it, by Burley's normalized diffusion profile (Christensen and Burley 2015), whose size d
// the material's scatter distance gives for red, green and blue. BurleyMath has the profile in Java.
//
// Ultra quality draws it only on the pressable surfaces near the camera, where the deformation
// field gives the surface's shape around a pixel: the profile is sampled over the field, and from
// each sample a ray is traced toward the sun along the pixel's own sun ray, so the samples and the
// pixel see the same point of the sun's disk. What is added is how much the light around the pixel
// differs from the light at it, weighed by the profile, so a surface lit evenly keeps the traced sun
// as it is, while light spills over shadow edges and into the walls and floors of prints, more for
// blue than red. The shadow cascades, which would cost no rays, are too coarse and too soft at the
// profile's size of a few centimeters, and their edges don't lie where the traced sun's do. Needs
// lighting.glsl, rt_scene.glsl and rt_prints.glsl.

// How many points around a pixel the profile is sampled at
const int RT_SCATTER_SAMPLES = 4;
// How far out samples reach, in d, and how much of the profile lies within it: keep in step with
// BurleyMath.REACH
const float RT_SCATTER_REACH = 12.0;
const float RT_SCATTER_KEPT = 1.0 - (0.25 * exp(-RT_SCATTER_REACH) + 0.75 * exp(-RT_SCATTER_REACH / 3.0));
// The least a sample's normal may point up as the samples are weighed for the surface's slope, so
// the walls of prints don't weigh without bound
const float RT_SCATTER_MIN_UP = 0.25;
// How far apart the field is read either side of a sample to find its normal, in meters
const float RT_SCATTER_SLOPE = 1.0 / DEFORM_TEXELS_PER_METER;
// How closely a pixel's own normal must agree with the field's for the pixel to be on the drawn
// surface, not a baked side face beside it, as a cosine
const float RT_SCATTER_SAME_FACE = 0.7;
// The R3 sequence's steps (Roberts 2018), spreading a pixel's samples over the cube of choices
const vec3 RT_SCATTER_R3 = vec3(0.8191725134, 0.6710436067, 0.5497004779);

// The radius over d past which a share of the light comes back out: what lies past x is
// 0.25 e^-x + 0.75 e^(-x/3), a cubic in e^(-x/3) that Cardano's formula solves, see BurleyMath
float burleyRadius(float share)
{
    float root = sqrt(4.0 * share * share + 1.0);
    // The second cube root's argument is always negative
    float y = pow(2.0 * share + root, 1.0 / 3.0) - pow(root - 2.0 * share, 1.0 / 3.0);
    return -3.0 * log(max(y, 1e-12));
}

// How likely a radius is per meter for profiles of size d, each channel's own
vec3 burleyRadialDensity(float r, vec3 d)
{
    return (exp(-r / d) + exp(-r / (3.0 * d))) / (4.0 * d);
}

// A point on the soft surface over where another is along x and z, and its normal there, in render
// space, from the field beside it
vec3 rtScatterPoint(RtPrint surface, vec3 position, out vec3 normal)
{
    float h = RT_SCATTER_SLOPE;
    float depth = rtPrintDepth(surface, position);
    float dx = rtPrintDepth(surface, position + vec3(h, 0.0, 0.0)) - depth;
    float dz = rtPrintDepth(surface, position + vec3(0.0, 0.0, h)) - depth;
    // The height is the top less the depth, so the normal leans along the depth's slope
    normal = normalize(vec3(dx, h, dz));
    return vec3(position.x, surface.top - depth, position.z);
}

// How much of the sun falls on a point of the surface, per its light head on, by a ray toward it
// from just off the surface
float rtScatterSun(RtGeometry geometry, vec3 at, vec3 normal, vec3 toSun, float offset)
{
    float facing = dot(normal, toSun);
    if (facing <= 0.0) {
        return 0.0;
    }
    return facing * rtVisibility(geometry, at + normal * offset, toSun, 10000.0, RT_MASK_SHADOW);
}

// The share of the sun's light head on that the profile moves to a point of a soft surface from
// around it, less what it moves away, per channel: the profile's sum over the surface of the light
// around the point, less the light at the point, sampled. toSun is the direction the pixel's own
// sun ray took, and seen what that ray found, 0 to 1; geometric is the pixel's own normal; offset
// is how far off the surface rays start, and d the profile's size, in meters.
vec3 rtScatter(RtGeometry geometry, RtPrint surface, vec3 position, vec3 geometric, vec3 toSun,
    float seen, float offset, vec3 d, ivec2 pixel)
{
    d = max(d, vec3(1e-4));
    vec3 normal;
    vec3 at = rtScatterPoint(surface, position, normal);
    if (dot(normal, geometric) < RT_SCATTER_SAME_FACE) {
        // A side face of the surface's block, near its top but not on it
        return vec3(0.0);
    }
    float here = seen * max(dot(normal, toSun), 0.0);
    vec3 noise = blueNoise3(pixel);
    vec3 sum = vec3(0.0);
    for (int i = 0; i < RT_SCATTER_SAMPLES; ++i) {
        vec3 u = fract(noise + float(i) * RT_SCATTER_R3);
        // A channel's profile picked at random, then a radius by its distribution, within reach
        float channel = d[min(int(u.x * 3.0), 2)];
        float r = max(burleyRadius(1.0 - u.y * RT_SCATTER_KEPT), 1e-4) * channel;
        float angle = 2.0 * PI * u.z;
        vec3 there = rtScatterPoint(surface, at + vec3(cos(angle) * r, 0.0, sin(angle) * r), normal);
        // How likely the point was over the plane, of the three channels' radii, each within reach
        vec3 inReach = step(vec3(r), RT_SCATTER_REACH * d);
        vec3 radial = burleyRadialDensity(r, d) * inReach / RT_SCATTER_KEPT;
        float likely = (radial.x + radial.y + radial.z) / (3.0 * 2.0 * PI * r);
        // The profile at the distance through the surface, over its area there
        float apart = max(length(there - at), 1e-4);
        vec3 profile = burleyRadialDensity(apart, d) / (2.0 * PI * apart);
        vec3 weight = profile / (likely * max(normal.y, RT_SCATTER_MIN_UP));
        sum += weight * (rtScatterSun(geometry, there, normal, toSun, offset) - here);
    }
    return sum / float(RT_SCATTER_SAMPLES);
}

#endif
