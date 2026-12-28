#ifndef LIGHTING_GLSL
#define LIGHTING_GLSL

// Lighting a surface: the Disney BRDF, the sun with its filtered shadow cascades, the point lights
// and spotlights light_cull.comp sorted into the surface's cluster, and ambient light; fog is laid
// over it afterward, see fog.glsl. All in
// view space, in linear light. AmbientMath has the ambient reflection in Java, with tests.

#include "color.glsl"
#include "light_inputs.glsl"
#include "translucent_shadow.glsl"
#include "water_map.glsl"
#include "water_optics.glsl"
#ifdef ENVIRONMENT_SET
#include "environment.glsl"
#endif

// How many lights in one cluster show as full red on the heat map. Must match
// DebugVisualizers.HEAT_MAP_FULL.
const float HEAT_MAP_FULL = 32.0;
// How much of the heat map color covers the lit color
const float HEAT_MAP_OPACITY = 0.6;
// How far to move a point out along its normal before looking it up in a shadow map, in texels of
// that map, so a lit surface doesn't shadow itself
const float NORMAL_OFFSET_TEXELS = 1.5;
// How much of each cascade's slice, at its far end, blends into the next cascade, or for the last
// one into no shadow, so the change in detail doesn't show as a line
const float CASCADE_BLEND = 0.1;
// How far below the highest thing over it a point must be before it loses sky light, in meters,
// and over how many meters below that it goes from all of it to none. Match SkyOcclusion.
const float SKY_BIAS = 0.5;
const float SKY_FADE = 4.0;
// How far to move a point out along its normal before looking it up in the sky map, in meters, so
// a pit's walls look up through the pit rather than into the ground beside it
const float SKY_NORMAL_OFFSET = 0.25;
const float PI = 3.1415926535897932384626433832795;
// How strong a fully specular dielectric's reflection is head on, per unit of the material's
// specular value: 0.5 gives 4%. Matches AmbientMath.DIELECTRIC_SPECULAR_SCALE.
const float DIELECTRIC_SPECULAR_SCALE = 0.08;
// How much a clearcoat reflects head on, as a dielectric with an index of refraction of 1.5
const float CLEARCOAT_SPECULAR = 0.04;
// The smallest N.V used for ambient light, so surfaces seen edge on don't divide by nothing
const float MIN_N_DOT_V = 1e-4;
// How squarely a shading normal must at least face the eye, see lightSurface
const float MIN_FACING = 0.02;
// The average of Schlick's Fresnel over the hemisphere is F0 + (1 - F0) / 21
const float FRESNEL_AVERAGE_DIVISOR = 21.0;
// The roughness from which a reflection's ray through the occupancy volume no longer counts, the
// ambient occlusion covering what hides a lobe that wide
const float REFLECTION_ROUGHNESS = 0.8;

float sqr(float x) {
    return x * x;
}

// The clearcoat's distribution of microfacets, Burley's generalized Trowbridge-Reitz with an exponent
// of 1. Its log is the natural one, which makes the facets' projected area come to 1
float generalizedTrowbridgeReitz1(float angleHalf, float a) {
    float a2 = a * a;
    return (a2 - 1) / (PI * log(a2) * (1 + (a2 - 1) * sqr(angleHalf)));
}

float generalizedTrowbridgeReitzAnisotropic(float angleHalf, float HdotX, float HdotY, float ax, float ay) {
    return 1 / (PI * ax * ay * sqr(sqr(HdotX / ax) + sqr(HdotY / ay) + sqr(angleHalf)));
}

float smithGGX(float angle, float a) {
    float a2 = sqr(a);
    float angle2 = sqr(angle);
    return 1 / (angle + sqrt(a2 + angle2 - a2 * angle2));
}

float smithGGXAnisotropic(float angleView, float VdotX, float VdotY, float ax, float ay) {
    return 1 / (angleView + sqrt(sqr(VdotX * ax) + sqr(VdotY * ay) + sqr(angleView)));
}

float schlickFresnel(float angle) {
    float m = clamp(1 - angle, 0 , 1);
    float m2 = sqr(m);
    return m2 * m2 * m;// pow(m, 5)
}

// The sun's solid angle, in steradians, which sets how many facets of a surface catch it at once
const float SUN_SOLID_ANGLE = 6.8e-5;
// The most a glint brightens the highlight over its average, short of a half float's range
const float MAX_GLINT_SCALE = 10000.0;

// The color a surface reflects specularly head on: a dielectric reflects a little, tinted toward its
// base color by its specular tint, and a metal reflects its base color
vec3 specularColor(vec3 baseLinear, Material material) {
    float baseLuminance = 0.3 * baseLinear.x + 0.6 * baseLinear.y + 0.1 * baseLinear.z;
    vec3 baseTint = baseLuminance > 0 ? baseLinear / baseLuminance : vec3(1);
    return mix(
        material.specular * DIELECTRIC_SPECULAR_SCALE * mix(vec3(1), baseTint, material.specularTint),
        baseLinear, material.metallic
    );
}

// The specular lobe of disneyBRDF alone, for a light toward toLightDirection: the microfacets'
// distribution, Fresnel and shadowing, from the color reflected head on
vec3 disneySpecular(vec3 colorSpecular0, Material material, vec3 toViewDirection,
    vec3 toLightDirection, vec3 normal, vec3 x, vec3 y)
{
    float angleLight = dot(normal, toLightDirection);
    float angleView = dot(normal, toViewDirection);
    vec3 halfVector = normalize(toLightDirection + toViewDirection);
    float angleHalf = dot(normal, halfVector);
    float aspect = sqrt(1 - material.anisotropic * 0.9);
    float aspectX = max(0.001, sqr(material.roughness) / aspect);
    float aspectY = max(0.001, sqr(material.roughness) * aspect);
    float specularDistribution = generalizedTrowbridgeReitzAnisotropic(
        angleHalf, dot(halfVector, x), dot(halfVector, y), aspectX, aspectY
    );
    // Fresnel goes by the angle between the light and the microfacet normal, L.H, not N.H
    float fresnelHalf = schlickFresnel(dot(toLightDirection, halfVector));
    vec3 specularFresnel = mix(colorSpecular0, vec3(1), fresnelHalf);
    float specularShadowing = smithGGXAnisotropic(angleLight, dot(toLightDirection, x), dot(toLightDirection, y), aspectX, aspectY);
    specularShadowing *= smithGGXAnisotropic(angleView, dot(toViewDirection, x), dot(toViewDirection, y), aspectX, aspectY);
    return specularDistribution * specularFresnel * specularShadowing;
}

// A cell of the world at a level of size, 2^level meters a side, from a point in render space.
// Cells finer than a meter count from the camera's whole meters times how many fit in one, so they
// keep their precision far from the world's origin.
ivec3 glintCell(vec3 renderPosition, int level) {
    vec3 local = renderPosition + cameraFraction.xyz;
    if (level < 0) {
        int per = 1 << -level;
        return ivec3(floor(local * float(per))) + cameraCell.xyz * per;
    }
    return (ivec3(floor(local)) + cameraCell.xyz) >> level;
}

// A well mixed hash of a glint cell and its level, after Jarzynski and Olano's pcg3d
uint glintHash(ivec3 cell, int level) {
    uvec3 v = uvec3(cell) * 1664525u + 1013904223u + uint(level) * 0x9E3779B9u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z;
    v.y += v.z * v.x;
    v.z += v.x * v.y;
    return v.x ^ v.y ^ v.z;
}

// How many facets of a cell catch the sun, drawn from its hash, for a count expected on average:
// below one, one or none with that chance; above, a normal draw around it, which is how the
// binomial count looks there
float glintCount(float expected, uint hash) {
    float u = (float(hash & 0xFFFFu) + 0.5) / 65536.0;
    if (expected < 1.0) {
        return u < expected ? 1.0 : 0.0;
    }
    float v = (float(hash >> 16u) + 0.5) / 65536.0;
    float z = sqrt(-2.0 * log(u)) * cos(2.0 * PI * v);
    return max(0.0, floor(expected + sqrt(expected) * z + 0.5));
}

// Sheen: a layer of fine fibers over the surface, as on velvet, felt and wool (Zeltner, Burley and
// Chiang, "Practical Multiple-Scattering Sheen Using Linearly Transformed Cosines", 2022). Its lobe
// is a clamped cosine stretched by a linear transform, whose two coefficients, and the layer's
// albedo, come from Zeltner's fits to his tables as MaterialX has them (ltc-sheen). The layer
// reflects its color times that albedo, and what it doesn't reflect reaches the surface under it.
// SheenMath has the same in Java, with tests.

// The fits hold for roughness from 0.01 to 1
const float SHEEN_MIN_ROUGHNESS = 0.01;

// How much light the sheen layer reflects, for its roughness, seen at an angle; the fit dips a
// hair below zero when nearly smooth
float sheenAlbedo(float nDotV, float roughness)
{
    float x = nDotV;
    float y = roughness;
    float s = y * (0.0206607 + 1.58491 * y) / (0.0379424 + y * (1.32227 + y));
    float m = y * (-0.193854 + y * (-1.14885 + y * (1.7932 - 0.95943 * y * y))) / (0.046391 + y);
    float o = y * (0.000654023 + (-0.0207818 + 0.119681 * y) * y) / (1.26264 + y * (-1.92021 + y));
    return clamp(exp(-0.5 * sqr((x - m) / s)) / (s * sqrt(2.0 * PI)) + o, 0.0, 1.0);
}

// The sheen's lobe times the cosine toward the light, without its albedo, which integrates to
// about 1 over the hemisphere
float sheenLobe(vec3 toLight, vec3 toView, vec3 normal, float nDotV, float roughness)
{
    // Turned so the view lies in the x z plane
    vec3 x = toView - normal * nDotV;
    float lengthSquared = dot(x, x);
    x = lengthSquared > 1e-8 ? x * inversesqrt(lengthSquared)
        : normalize(cross(normal, abs(normal.z) < 0.999 ? vec3(0, 0, 1) : vec3(1, 0, 0)));
    vec3 y = cross(normal, x);
    vec3 w = vec3(dot(toLight, x), dot(toLight, y), dot(toLight, normal));
    float aInv = (2.58126 * nDotV + 0.813703 * roughness) * roughness
        / (1.0 + 0.310327 * nDotV * nDotV + 2.60994 * nDotV * roughness);
    float bInv = sqrt(1.0 - nDotV) * (roughness - 1.0) * roughness * roughness * roughness
        / (0.0000254053 + 1.71228 * nDotV - 1.71506 * nDotV * roughness
            + 1.34174 * roughness * roughness);
    // Back to the clamped cosine, whose density scales by the transform's determinant
    vec3 original = vec3(aInv * w.x + bInv * w.z, aInv * w.y, w.z);
    float originalSquared = dot(original, original);
    return max(original.z, 0.0) / PI * sqr(aInv / originalSquared);
}

// The sheen's color: white, or toward the base color's hue by its tint, no brighter than white
vec3 sheenColor(vec3 baseLinear, Material material)
{
    float luminance = 0.3 * baseLinear.x + 0.6 * baseLinear.y + 0.1 * baseLinear.z;
    vec3 tint = luminance > 0 ? baseLinear / luminance : vec3(1);
    return min(mix(vec3(1), tint, material.sheenTint), vec3(1));
}

// How much of the light the sheen layer takes, seen at an angle: what it reflects, and what the
// surface under it doesn't get
float sheenCover(Material material, float nDotV)
{
    return material.sheen > 0.0
        ? material.sheen * sheenAlbedo(max(nDotV, 1e-4), max(material.roughness, SHEEN_MIN_ROUGHNESS))
        : 0.0;
}

// Fibers, such as fur, after Karis ("Physically Based Hair Shading in Unreal", 2016): Marschner's
// three paths off a fiber, R reflected off its surface, TT through it and TRT in and back out,
// each a Gaussian in the angle along the fiber times a fit around it. Light scattered between many
// fibers takes the subsurface's share of it, spread as Karis's wrapped diffuse, normalized, in the
// base color. The fiber's color is how much light a pass through it keeps; the roughness widens
// the highlights along it. Its result includes the cosine toward the light. FiberMath has the same
// in Java, with tests.

const float FIBER_IOR = 1.55;
// How far the scales on a fiber's surface tilt its highlights toward the root, in radians
const float FIBER_SHIFT = 0.035;
const float FIBER_MIN_ROUGHNESS = 1.0 / 255.0;

// Whether a surface is lit as fibers: its material says so and it has a tangent to lie along
bool isFiber(Material material, vec3 tangent)
{
    return (material.flags & MATERIAL_FLAG_FIBER) != 0 && dot(tangent, tangent) > 1e-6;
}

float fiberGaussian(float width, float x)
{
    return exp(-0.5 * x * x / (width * width)) / (sqrt(2.0 * PI) * width);
}

float fiberFresnel(float cosTheta)
{
    float f0 = sqr((1.0 - FIBER_IOR) / (1.0 + FIBER_IOR));
    return f0 + (1.0 - f0) * pow(1.0 - clamp(cosTheta, 0.0, 1.0), 5.0);
}

// The light fibers along fiber send toward toView, lit from toLight, times the cosine
vec3 fiberBSDF(vec3 baseLinear, Material material, vec3 toLight, vec3 toView, vec3 fiber)
{
    float sinThetaL = clamp(dot(fiber, toLight), -1.0, 1.0);
    float sinThetaV = clamp(dot(fiber, toView), -1.0, 1.0);
    float cosThetaD = cos(0.5 * abs(asin(sinThetaV) - asin(sinThetaL)));
    vec3 aroundL = toLight - sinThetaL * fiber;
    vec3 aroundV = toView - sinThetaV * fiber;
    float cosPhi = dot(aroundL, aroundV)
        * inversesqrt(dot(aroundL, aroundL) * dot(aroundV, aroundV) + 1e-4);
    float cosHalfPhi = sqrt(clamp(0.5 + 0.5 * cosPhi, 0.0, 1.0));
    float roughness2 = sqr(clamp(material.roughness, FIBER_MIN_ROUGHNESS, 1.0));
    float sinSum = sinThetaL + sinThetaV;

    // R, white, specular 0.5 the usual
    vec3 single = vec3(fiberGaussian(roughness2 * sqrt(2.0) * max(cosHalfPhi, 1e-3),
            sinSum + 2.0 * FIBER_SHIFT)
        * 0.25 * cosHalfPhi
        * fiberFresnel(sqrt(clamp(0.5 + 0.5 * dot(toView, toLight), 0.0, 1.0)))
        * 2.0 * material.specular);

    // TT, with refraction's index for the path's plane after Marschner
    float a = 1.0 / (1.19 / cosThetaD + 0.36 * cosThetaD);
    float h = cosHalfPhi * (1.0 + a * (0.6 - 0.8 * cosPhi));
    float f = fiberFresnel(cosThetaD * sqrt(clamp(1.0 - h * h, 0.0, 1.0)));
    single += fiberGaussian(0.5 * roughness2, sinSum - FIBER_SHIFT)
        * exp(-3.65 * cosPhi - 3.98) * sqr(1.0 - f)
        * pow(baseLinear, vec3(0.5 * sqrt(max(1.0 - sqr(h * a), 0.0)) / cosThetaD));

    // TRT
    f = fiberFresnel(cosThetaD * 0.5);
    single += fiberGaussian(2.0 * roughness2, sinSum - 4.0 * FIBER_SHIFT)
        * exp(17.0 * cosPhi - 16.78) * sqr(1.0 - f) * f * pow(baseLinear, vec3(0.8 / cosThetaD));

    // Between fibers: wrapped around the normal facing the eye, softened toward Kajiya and Kay's
    // light across the fiber, over 4 pi / 3 so it sums to 1 over the sphere
    vec3 facing = normalize(aroundV + 1e-4 * toView);
    float wrapped = clamp((dot(facing, toLight) + 1.0) / 4.0, 0.0, 1.0);
    float spread = mix(wrapped, 1.0 - abs(sinThetaL), 0.33) * 3.0 / (4.0 * PI);
    return mix(single, baseLinear * spread, clamp(material.subsurface, 0.0, 1.0));
}

// How much of the ambient light, the same from every direction, fibers reflect toward the eye:
// fits to fiberBSDF's paths summed over the sphere, R, TRT and half of TT, as the body under
// the fibers hides about half the light that would pass through them, and the share scattered
// between fibers in the base color
vec3 fiberAmbient(vec3 baseLinear, Material material)
{
    vec3 single = vec3(0.14 * material.specular) + 0.05 * pow(baseLinear, vec3(0.8))
        + 0.44 * sqrt(baseLinear);
    return mix(single, baseLinear, clamp(material.subsurface, 0.0, 1.0));
}

vec3 disneyBRDF(vec3 baseColor, Material material, vec3 toViewDirection, vec3 toLightDirection, vec3 normal,
    vec3 x, vec3 y)
{
    // This expects the toViewDirection, toLightDirection, and normal to be normalized
    float angleLight = dot(normal, toLightDirection);
    float angleView = dot(normal, toViewDirection);
    // Grazing light adds nothing, and leaving it out keeps L + V from being zero below
    if (angleLight <= 0 || angleView < 0) {
        return vec3(0);
    }

    // Normalized, or the distribution below is divided by |L + V|^4 / 16, which goes toward zero for
    // a light behind a surface seen nearly edge on
    vec3 halfVector = normalize(toLightDirection + toViewDirection);
    float angleHalf = dot(normal, halfVector);
    float angleDifference = dot(toLightDirection, halfVector);

    vec3 baseLinear = sRGBToLinear(baseColor);
    vec3 colorSpecular0 = specularColor(baseLinear, material);

    float fresnelLight = schlickFresnel(angleLight);
    float fresnelView = schlickFresnel(angleView);
    float FD90 = 0.5f + 2 * material.roughness * angleDifference * angleDifference;
    float diffuseFresnel = mix(1.0, FD90, fresnelLight) * mix(1.0, FD90, fresnelView);

    // Flattens retro-reflection based on roughness
    float subsurfaceFD90 = angleDifference * angleDifference * material.roughness;
    float subsurfaceFresnel = mix(1.0, subsurfaceFD90, fresnelLight) * mix(1.0, subsurfaceFD90, fresnelView);
    // 1.25 scale to preserve albedo
    float subsurfaceScaled = 1.25 * (subsurfaceFresnel * (1 / (angleLight + angleView) - 0.5) + 0.5);

    vec3 specular = disneySpecular(colorSpecular0, material, toViewDirection, toLightDirection,
        normal, x, y);
    float fresnelHalf = schlickFresnel(angleDifference);

    // The sheen layer over the rest, its lobe divided by the cosine the caller multiplies by
    float cover = sheenCover(material, angleView);
    vec3 sheen = cover > 0.0
        ? sheenColor(baseLinear, material) * cover
            * sheenLobe(toLightDirection, toViewDirection, normal, max(angleView, 1e-4),
                max(material.roughness, SHEEN_MIN_ROUGHNESS)) / angleLight
        : vec3(0);

    float clearcoat = 0.0f;
    if (material.clearcoat > 0) {
        float clearcoatDistribution = generalizedTrowbridgeReitz1(angleHalf, mix(0.1, 0.001, material.clearcoatGloss));
        float clearcoatFresnel = mix(CLEARCOAT_SPECULAR, 1.0, fresnelHalf);
        float clearcoatShadowing = smithGGX(angleLight, 0.25) * smithGGX(angleView, 0.25);
        clearcoat = 0.25 * material.clearcoat * clearcoatDistribution * clearcoatFresnel * clearcoatShadowing;
    }

    return sheen + (1.0 - cover) * (
        (1/PI) * mix(diffuseFresnel, subsurfaceScaled, material.subsurface) * baseLinear
            * (1 - material.metallic)
        + specular
        + clearcoat);
}

// How bright the sun's highlight is at a point against its average, from the facets facing halfway
// between the sun and the eye. The surface holds glintDensity facets a square meter, mirrors
// turned as the material's roughness spreads them. In a cell of the world as wide as a pixel, and
// at least a facet's spacing, how many catch the sun is drawn from the cell's hash, over how many
// are expected, so it averages to 1. A cell no wider than a pixel keeps a glint a point where the
// surface is seen edge on, as a facet is. Cells of the two sizes around the patch's
// blend, so nothing pops as the eye moves away. The directions are in any one space.
float glintScale(Material material, vec3 renderPosition, float pixel, vec3 normal, vec3 toView,
    vec3 toLight)
{
    vec3 halfVector = normalize(toLight + toView);
    float nDotH = max(dot(normal, halfVector), 0.0);
    float vDotH = max(dot(toView, halfVector), 1e-4);
    float a2 = sqr(max(0.001, sqr(material.roughness)));
    float distribution = a2 / (PI * sqr(nDotH * nDotH * (a2 - 1.0) + 1.0));
    // The share of the facets, by area, that turn the sun's disk toward the eye
    float catching = distribution * nDotH * SUN_SOLID_ANGLE / (4.0 * vDotH);
    float spacing = inversesqrt(max(material.glintDensity, 1.0));
    float level = log2(max(pixel, spacing));
    int low = int(floor(level));
    float blend = level - float(low);
    float scale = 0.0;
    for (int i = 0; i < 2; ++i) {
        float size = exp2(float(low + i));
        float expected = max(material.glintDensity * size * size * catching, 1e-12);
        uint hash = glintHash(glintCell(renderPosition, low + i), low + i);
        scale += (i == 0 ? 1.0 - blend : blend)
            * min(glintCount(expected, hash) / expected, MAX_GLINT_SCALE);
    }
    return scale;
}

// Inverse square, windowed to reach exactly zero at the light's range. Matches LightRange.falloff.
float scaleIntensity(float distance, float range) {
    float attenuation = 1.0f / sqr(distance);
    float ratio = distance / range;
    float r2 = sqr(ratio);
    float cutoff = clamp(1 - sqr(r2), 0.0, 1.0);
    return attenuation * cutoff;
}

// Whether a light reaches a point, and how strongly before anything in the way: its falloff with
// distance and, for a spotlight, toward the edge of its cone. toLight is the direction to it from the
// point, in view space. Not a point exactly at the light, which has no direction to it.
bool lightReaches(Light light, vec3 toLight, float distance, out float intensity) {
    intensity = 0.0;
    if (distance >= light.range || distance <= 0.0) {
        return false;
    }
    intensity = scaleIntensity(max(distance, lightRadius(light)), light.range) * light.intensity;
    if (light.type == LIGHT_TYPE_SPOT) {
        float spotAlpha = dot(-toLight, normalize(light.direction));
        if (spotAlpha <= light.cosOuter) {
            return false;
        }
        // Full strength inside the inner angle, fading linearly to nothing at the outer angle
        float fadeWidth = light.cosInner - light.cosOuter;
        if (fadeWidth > 0.0) {
            intensity *= clamp((spotAlpha - light.cosOuter) / fadeWidth, 0.0, 1.0);
        }
    }
    return true;
}

vec3 calcLightColor(vec3 baseColor, Material material, vec3 lightColor, float lightIntensity, vec3 viewPosition,
    vec3 toLightDirection, vec3 normal, vec3 tangent, vec3 bitangent)
{
    vec3 toViewDirection = normalize(-viewPosition);
    if (isFiber(material, tangent)) {
        // The fibers' model has the cosine in it. The body under them hides light from well behind
        // it, as the shadows not every light casts would.
        return fiberBSDF(sRGBToLinear(baseColor), material, toLightDirection, toViewDirection,
                normalize(tangent))
            * smoothstep(-0.3, 0.1, dot(normal, toLightDirection)) * lightColor * lightIntensity;
    }
    vec3 brdf = disneyBRDF(baseColor, material, toViewDirection, toLightDirection, normal, tangent, bitangent);
    float lightScaling = dot(normal, toLightDirection);
    return brdf * lightColor * lightScaling * lightIntensity;
}

// Light positions and directions, the surface position, and the normals are all in view space
vec3 calcLight(vec3 baseColor, Material material, Light light, vec3 viewPosition,
    vec3 normal, vec3 tangent, vec3 bitangent)
{
    vec3 directionToLight = light.position - viewPosition;
    float distance = length(directionToLight);
    vec3 toLightDirection  = normalize(directionToLight);
    float intensity;
    if (!lightReaches(light, toLightDirection, distance, intensity)) {
        return vec3(0);
    }

    return calcLightColor(baseColor, material, light.color, intensity, viewPosition, toLightDirection,
                   normal, tangent, bitangent);
}

vec3 calcDirLight(vec3 baseColor, Material material, DirectionalLight light, vec3 viewPosition, vec3 normal,
    vec3 tangent, vec3 bitangent)
{
    return calcLightColor(baseColor, material, light.color, light.intensity, viewPosition, normalize(-light.direction),
        normal, tangent, bitangent);
}

// Karis's fit to the split-sum environment BRDF ("Physically Based Shading on Mobile", 2014): the
// scale (x) and bias (y) that turn the color at normal incidence into how much light the surface
// reflects specularly. The bias is kept at or above zero; the fit dips a fraction of a percent
// below it on rough surfaces seen head on.
vec2 environmentBRDF(float roughness, float nDotV) {
    const vec4 c0 = vec4(-1, -0.0275, -0.572, 0.022);
    const vec4 c1 = vec4(1, 0.0425, 1.04, -0.04);
    vec4 r = roughness * c0 + c1;
    float a004 = min(r.x * r.x, exp2(-9.28 * max(nDotV, MIN_N_DOT_V))) * r.x + r.y;
    return vec2(-1.04 * a004 + r.z, max(1.04 * a004 + r.w, 0.0));
}

// The two parts of how much ambient light a surface reflects toward the viewer, see
// ambientReflectance: what single scattering reflects, through the surface's lobe around the
// mirror direction, and returned, what more bounces and the diffuse reflect, from all over the
// hemisphere. Specular by the split sum with multiple scattering compensated after Fdez-Aguera ("A
// Multiple-Scattering Microfacet Model for Real-Time Image-based Lighting", 2019), so rough
// surfaces don't lose the light that bounces more than once; the diffuse gets what the specular
// doesn't reflect, and metals have none.
vec3 ambientParts(vec3 baseLinear, Material material, float nDotV, out vec3 singleScatter) {
    vec3 f0 = specularColor(baseLinear, material);
    vec2 scaleBias = environmentBRDF(material.roughness, nDotV);
    // Single scattering, for white and for this color. The fit can give a color more than white at
    // grazing angles on smooth surfaces, where its scale goes negative, so it is kept to white's.
    float singleWhite = scaleBias.x + scaleBias.y;
    singleScatter = min(f0 * scaleBias.x + scaleBias.y, vec3(singleWhite));
    float missed = 1.0 - singleWhite;
    // What the missed light does over more bounces, by the average Fresnel
    vec3 average = f0 + (1.0 - f0) / FRESNEL_AVERAGE_DIVISOR;
    vec3 multiScatter = singleScatter * average / (1.0 - missed * average) * missed;
    vec3 specular = singleScatter + multiScatter;
    vec3 diffuse = (1.0 - specular) * baseLinear * (1.0 - material.metallic);
    // The sheen layer over it all reflects its share, spread like the diffuse
    float cover = sheenCover(material, nDotV);
    singleScatter *= 1.0 - cover;
    return (diffuse + multiScatter) * (1.0 - cover) + sheenColor(baseLinear, material) * cover;
}

// How much of the ambient light, the same from every direction, a surface reflects toward the
// viewer: both parts of ambientParts.
vec3 ambientReflectance(vec3 baseLinear, Material material, float nDotV) {
    vec3 singleScatter;
    vec3 spread = ambientParts(baseLinear, material, nDotV, singleScatter);
    return singleScatter + spread;
}

// The cluster a pixel is in, from where it is on the screen and how far in front of the camera
uint findCluster(vec2 screen, float depth) {
    uint slice = 0;
    if (depth >= FIRST_SLICE_DEPTH) {
        slice = min(1 + uint(floor(log(depth / FIRST_SLICE_DEPTH) * clusterLogScale)), CLUSTERS_Z - 1);
    }
    uvec2 tile = min(uvec2(screen * vec2(CLUSTERS_X, CLUSTERS_Y)), uvec2(CLUSTERS_X - 1, CLUSTERS_Y - 1));
    return tile.x + CLUSTERS_X * (tile.y + CLUSTERS_Y * slice);
}

// From blue for one light, through green, to red at HEAT_MAP_FULL or more
vec3 heatColor(uint count) {
    float heat = clamp(float(count) / HEAT_MAP_FULL, 0.0, 1.0);
    return heat < 0.5
        ? mix(vec3(0, 0, 1), vec3(0, 1, 0), heat * 2.0)
        : mix(vec3(0, 1, 0), vec3(1, 0, 0), heat * 2.0 - 1.0);
}

// How much of a shadow map lets the sun through at a point, filtered over a 3 by 3 grid of
// bilinear taps, which read a 4 by 4 block of texels with four gathers
float filteredVisibility(int map, vec2 uv, float depth) {
    vec2 size = vec2(textureSize(bindlessTextures[nonuniformEXT(map)], 0));
    vec2 texel = uv * size - 0.5;
    vec2 base = floor(texel);
    vec2 fraction = texel - base;

    // Whether each texel of the 4 by 4 block from base - 1 lets the sun through
    float lit[4][4];
    for (int gy = 0; gy < 2; ++gy) {
        for (int gx = 0; gx < 2; ++gx) {
            // Between texels base - 1 + 2g and base + 2g, so the gather reads those four
            vec2 at = (base + vec2(2 * gx, 2 * gy)) / size;
            vec4 stored = textureGather(bindlessTextures[nonuniformEXT(map)], at, 0);
            vec4 through = step(vec4(depth), stored);
            // Gathers come back as (left, bottom), (right, bottom), (right, top), (left, top),
            // counting rows up from the lower one
            lit[2 * gx][2 * gy + 1] = through.x;
            lit[2 * gx + 1][2 * gy + 1] = through.y;
            lit[2 * gx + 1][2 * gy] = through.z;
            lit[2 * gx][2 * gy] = through.w;
        }
    }
    float sum = 0.0;
    for (int y = 0; y < 3; ++y) {
        for (int x = 0; x < 3; ++x) {
            sum += mix(
                mix(lit[x][y], lit[x + 1][y], fraction.x),
                mix(lit[x][y + 1], lit[x + 1][y + 1], fraction.x),
                fraction.y);
        }
    }
    return sum / 9.0;
}

// How much of the sun reaches a point through one cascade, from 0 in full shadow to 1, filtered as
// filteredVisibility does. Below 0 if the point is outside the cascade's shadow map.
float cascadeVisibility(vec3 renderPosition, vec3 renderNormal, int idx) {
    CascadeShadow cascade = cascadeShadowSplits[idx];
    vec3 offset = renderNormal * (cascade.texelSize * NORMAL_OFFSET_TEXELS);
    vec4 shadowMapPosition = cascade.projViewMatrix * vec4(renderPosition + offset, 1);
    // The shadow maps aren't drawn with a flipped viewport, and Vulkan depth is already [0, 1]
    vec3 ndc = shadowMapPosition.xyz / shadowMapPosition.w;
    vec2 uv = ndc.xy * 0.5 + 0.5;
    if (any(lessThan(uv, vec2(0))) || any(greaterThan(uv, vec2(1)))) {
        return -1.0;
    }
    // Further toward the sun than the map reaches, nothing can shadow it; past its far end,
    // nothing was drawn
    if (ndc.z <= 0.0 || ndc.z >= 1.0) {
        return 1.0;
    }
    int map = idx == 0 ? shadowMap0Index : (idx == 1 ? shadowMap1Index : shadowMap2Index);
    float visibility = filteredVisibility(map, uv, ndc.z);
    // What moves is drawn into its own map at the same place; either can block the sun
    if (cascade.dynamicMapIndex >= 0) {
        visibility *= filteredVisibility(cascade.dynamicMapIndex, uv, ndc.z);
    }
    return visibility;
}

// What of the sun gets through the see-through surfaces and smoke in front of a point in one
// cascade, per color, from its translucent maps, see translucent_shadow.glsl; below 0 outside the
// cascade. A point in a medium, like the fog, takes the medium share, a surface the bound.
vec3 cascadeTransmittance(vec3 renderPosition, vec3 renderNormal, int idx, bool medium) {
    CascadeShadow cascade = cascadeShadowSplits[idx];
    vec3 offset = renderNormal * (cascade.texelSize * NORMAL_OFFSET_TEXELS);
    vec4 shadowMapPosition = cascade.projViewMatrix * vec4(renderPosition + offset, 1);
    vec3 ndc = shadowMapPosition.xyz / shadowMapPosition.w;
    vec2 uv = ndc.xy * 0.5 + 0.5;
    if (any(lessThan(uv, vec2(0))) || any(greaterThan(uv, vec2(1)))) {
        return vec3(-1.0);
    }
    if (cascade.translucentMaps < 0 || ndc.z <= 0.0 || ndc.z >= 1.0) {
        return vec3(1.0);
    }
    int absorbanceMap = cascade.translucentMaps >> 16;
    vec4 absorbance = texture(bindlessTextures[nonuniformEXT(absorbanceMap)], uv);
    // Nothing see-through on the way, so the moments needn't be read
    if (absorbance.w <= TRANSLUCENT_MIN_ABSORBANCE) {
        return vec3(1.0);
    }
    int momentMap = cascade.translucentMaps & 0xFFFF;
    vec4 moments = texture(bindlessTextures[nonuniformEXT(momentMap)], uv) / absorbance.w;
    float share = medium ? translucentShareInFrontMedium(moments, ndc.z)
        : translucentShareInFront(moments, ndc.z);
    return exp(-absorbance.rgb * share);
}

// The cascade a point within the shadow distance is in, and how much of the next one to blend in, 0
// outside the last part of the cascade's slice
int cascadeAt(vec3 viewPosition, out float blend) {
    // The splits get further away (more negative in view space), so use the last one we're past
    int idx = 0;
    for (int i = 0; i < NUM_CASCADES - 1; i++) {
        if (viewPosition.z < cascadeShadowSplits[i].splitDistance) {
            idx = i + 1;
        }
    }
    float sliceStart = idx == 0 ? 0.0 : -cascadeShadowSplits[idx - 1].splitDistance;
    float sliceEnd = -cascadeShadowSplits[idx].splitDistance;
    float blendStart = sliceEnd - CASCADE_BLEND * (sliceEnd - sliceStart);
    float depth = -viewPosition.z;
    blend = depth > blendStart ? (depth - blendStart) / (sliceEnd - blendStart) : 0.0;
    return idx;
}

// What of the sun gets through the see-through surfaces and smoke in front of a point, per color,
// blended between cascades as sunVisibility is. Past the shadow distance, all of it. Medium is for
// points in the fog, see cascadeTransmittance.
vec3 sunTransmittance(vec3 viewPosition, vec3 renderPosition, vec3 renderNormal, bool medium) {
    float depth = -viewPosition.z;
    if (depth >= -cascadeShadowSplits[NUM_CASCADES - 1].splitDistance) {
        return vec3(1.0);
    }
    float blend;
    int idx = cascadeAt(viewPosition, blend);
    vec3 through = cascadeTransmittance(renderPosition, renderNormal, idx, medium);
    if (through.x < 0.0) {
        return vec3(1.0);
    }
    if (blend > 0.0) {
        vec3 next = idx + 1 < NUM_CASCADES
            ? cascadeTransmittance(renderPosition, renderNormal, idx + 1, medium) : vec3(1.0);
        if (next.x >= 0.0) {
            through = mix(through, next, blend);
        }
    }
    return through;
}

// How far below its surface a point under water may lie under the bottom the map gives, in meters,
// since a cell's bottom is the lowest of its corners
const float WATER_BOTTOM_SLACK = 0.25;

#ifdef WATER_CAUSTICS
// Caustics: the sun's light under water bunched into bright lines and thinned between them by the
// waves above, for Ultra quality. The real waves are too costly to read here, so a few stand-in
// ripples bend the sun instead. A ray entering where the surface slopes lands shifted by about
// (1 - 1 / n) of the slope per meter of depth; where the shifted rays crowd together the light is
// brighter by how much the area they cover shrinks, 1 over the determinant of the map from where
// they enter to where they land (as Evan Wallace's WebGL water has it). Each lit point walks back
// to where its ray entered, so the light is moved about, not added. Deeper, the pattern fades, as
// the sun's disc and the waves' many lengths blur it in real water.

// The caustics' clock, in seconds, wrapping at CAUSTIC_PERIOD; the shader sets it
float causticTime = 0.0;
// The stand-in ripples repeat over this many meters, and their pattern over this many seconds
const float CAUSTIC_TILE = 16.0;
const float CAUSTIC_PERIOD = 32.0;
const int CAUSTIC_WAVES = 10;
// Each ripple: its whole number of crests across the tile along x and z, 0.44 to 0.62 m apart, and
// its steepest slope
const vec3 CAUSTIC_WAVE[CAUSTIC_WAVES] = vec3[](vec3(24.0, 10.0, 0.07), vec3(-12.0, 25.0, 0.07),
    vec3(7.0, -30.0, 0.06), vec3(-27.0, -14.0, 0.06), vec3(33.0, -9.0, 0.05),
    vec3(-5.0, -36.0, 0.05), vec3(18.0, 22.0, 0.07), vec3(-31.0, 6.0, 0.06),
    vec3(14.0, -27.0, 0.06), vec3(-20.0, -25.0, 0.05));
// The depth over which the pattern fades by e, in meters, and the most a spot is brightened
const float CAUSTIC_FADE_DEPTH = 6.0;
const float CAUSTIC_BRIGHTEST = 5.0;
// From how far away to how far the pattern fades out, in meters, before its ripples are finer
// than the pixels
const float CAUSTIC_FAR_START = 30.0;
const float CAUSTIC_FAR_END = 90.0;
// Standard gravity, for how fast ripples of a length run
const float CAUSTIC_GRAVITY = 9.81;

// The stand-in ripples' slope at a world place along x and z, and their curvature there
vec2 causticSlope(vec2 at, out mat2 curvature)
{
    vec2 slope = vec2(0.0);
    curvature = mat2(0.0);
    for (int i = 0; i < CAUSTIC_WAVES; ++i) {
        vec2 k = CAUSTIC_WAVE[i].xy * (2.0 * PI / CAUSTIC_TILE);
        float wavenumber = length(k);
        // Deep water's speed for the length, rounded so the pattern repeats over the period
        float turns = round(sqrt(CAUSTIC_GRAVITY * wavenumber) * CAUSTIC_PERIOD / (2.0 * PI));
        float phase = dot(k, at) - turns * 2.0 * PI / CAUSTIC_PERIOD * causticTime;
        float amplitude = CAUSTIC_WAVE[i].z / wavenumber;
        slope += amplitude * cos(phase) * k;
        curvature -= amplitude * sin(phase) * outerProduct(k, k);
    }
    return slope;
}

// How much brighter the sun is on a point a depth under the surface, whose sun ray, were the
// surface flat, would have entered the water at a world place along x and z kept within
// CAUSTIC_TILE of the origin, seen from a distance
float waterCaustics(vec2 straight, float depth, float distance)
{
    float shown = exp(-depth / CAUSTIC_FADE_DEPTH)
        * (1.0 - smoothstep(CAUSTIC_FAR_START, CAUSTIC_FAR_END, distance));
    if (shown <= 0.0) {
        return 1.0;
    }
    float spread = depth * (1.0 - 1.0 / WATER_INDEX);
    // Where the ray that lands here entered: entry + spread * slope(entry) = straight
    mat2 curvature;
    vec2 entry = straight;
    for (int step = 0; step < 2; ++step) {
        entry = straight - spread * causticSlope(entry, curvature);
    }
    causticSlope(entry, curvature);
    mat2 landing = mat2(1.0) + spread * curvature;
    float bunched = 1.0 / max(abs(determinant(landing)), 1.0 / CAUSTIC_BRIGHTEST);
    return mix(1.0, bunched, shown);
}
#endif

// What of the sun (rgb of the first) and of the sky (rgb of the second) the water above a point
// lets down to it, 1 for a point out of the water or past the water map: the sun's beam fades by the
// water's extinction along its refracted way down, and the sky's diffuse light as it does through
// the water column, (a + b_b) / WATER_DOWNWELLING_COSINE per meter, as the fog volume's water does.
// So anything under water is lit through it, seen from above or from below; the water's surface
// then only takes off what lies between it and the eye. Lights under water are left as they are.
void waterAbove(vec3 renderPosition, out vec3 sunThrough, out vec3 skyThrough) {
    sunThrough = vec3(1.0);
    skyThrough = vec3(1.0);
    if (all(equal(waterMapAddress, uvec2(0)))) {
        return;
    }
    WaterMap map = WaterMap(waterMapAddress);
    ivec2 cell = ivec2(floor(renderPosition.xz - map.cornerCamera.xy));
    if (any(lessThan(cell, ivec2(0))) || any(greaterThanEqual(cell, ivec2(map.size)))) {
        return;
    }
    vec4 water = map.cells[cell.y * map.size + cell.x];
    float height = renderPosition.y + map.cornerCamera.z;
    if (water.w <= 0.0 || height >= water.x || height <= water.y - WATER_BOTTOM_SLACK) {
        return;
    }
    float depth = water.x - height;
    WaterBodyOptics body = map.bodies[int(water.z)];
    vec3 extinction = body.absorption.rgb + body.scattering.rgb;
    vec3 toSun = normalize(mat3(invViewMatrix) * -directionalLight.direction);
    float muSun = waterRefractedCosine(max(toSun.y, 0.0));
    sunThrough = exp(-extinction * depth / max(muSun, 1e-3));
#ifdef WATER_CAUSTICS
    // Where the sun's ray down to it entered the water, along its bent way, in world meters kept
    // within the caustics' tile
    vec2 bent = toSun.xz / WATER_INDEX;
    ivec2 wrapped = ((cameraCell.xz % int(CAUSTIC_TILE)) + int(CAUSTIC_TILE)) % int(CAUSTIC_TILE);
    vec2 entry = vec2(wrapped) + cameraFraction.xz + renderPosition.xz
        + bent * depth / max(muSun, 0.05);
    sunThrough *= waterCaustics(entry, depth, length(renderPosition));
#endif
    skyThrough = exp(-(body.absorption.rgb + body.backscattering.rgb) / WATER_DOWNWELLING_COSINE
        * depth);
}

// How much of the sun reaches a point, from 0 in full shadow to 1. Past the shadow distance,
// nothing is shadowed.
// The optical depth of the clouds toward the sun above a render space point, from their shadow map:
// the whole layer's below it, the part above it inside it, none above it or off the map
float cloudShadowDepth(vec3 renderPosition) {
    if (cloudShadowIndex < 0) {
        return 0.0;
    }
    float height = cloudHeight(clouds, renderPosition);
    if (height >= clouds.shape.y) {
        return 0.0;
    }
    vec3 toSun = normalize(mat3(invViewMatrix) * -directionalLight.direction);
    float middle = 0.5 * (clouds.shape.x + clouds.shape.y);
    vec2 uv = (renderPosition.xz + cloudShadowSlope(toSun) * (middle - height) - cloudShadow.xy)
        / cloudShadow.z;
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) {
        return 0.0;
    }
    float depth = textureLod(bindlessTextures[nonuniformEXT(cloudShadowIndex)], uv, 0.0).r;
    return depth * clamp((clouds.shape.y - height) / (clouds.shape.y - clouds.shape.x), 0.0, 1.0);
}

// How much of the sun's light the clouds let through to a render space point
float cloudSunlight(vec3 renderPosition) {
    return exp(-cloudShadowDepth(renderPosition));
}

// How much of the sun reaches a point by the shadow cascades alone, without the clouds
float sunMapVisibility(vec3 viewPosition, vec3 renderPosition, vec3 renderNormal) {
    float depth = -viewPosition.z;
    float shadowDistance = -cascadeShadowSplits[NUM_CASCADES - 1].splitDistance;
    if (depth >= shadowDistance) {
        return 1.0;
    }
    float blend;
    int idx = cascadeAt(viewPosition, blend);
    float visibility = cascadeVisibility(renderPosition, renderNormal, idx);
    if (visibility < 0) {
        return 1.0;
    }
    if (blend > 0.0) {
        float next = idx + 1 < NUM_CASCADES ? cascadeVisibility(renderPosition, renderNormal, idx + 1) : 1.0;
        if (next >= 0) {
            visibility = mix(visibility, next, blend);
        }
    }
    return visibility;
}

// How much of the sun reaches a point: the shadow cascades, times what the clouds let through
float sunVisibility(vec3 viewPosition, vec3 renderPosition, vec3 renderNormal) {
    return sunMapVisibility(viewPosition, renderPosition, renderNormal)
        * cloudSunlight(renderPosition);
}

// How much of the sky reaches a point, from 0 well under cover to 1 in the open, from how far below
// the highest thing over it the point is, averaged over a 4 by 4 block of the sky map's texels with
// four gathers so the edges of cover are soft
float skyVisibility(vec3 renderPosition, vec3 renderNormal) {
    if (skyMapIndex < 0) {
        return 1.0;
    }
    vec4 at = skyProjViewMatrix * vec4(renderPosition + renderNormal * SKY_NORMAL_OFFSET, 1);
    vec3 ndc = at.xyz / at.w;
    vec2 uv = ndc.xy * 0.5 + 0.5;
    if (any(lessThan(uv, vec2(0))) || any(greaterThan(uv, vec2(1)))) {
        return 1.0;
    }
    vec2 size = vec2(textureSize(bindlessTextures[nonuniformEXT(skyMapIndex)], 0));
    vec2 base = floor(uv * size - 0.5);
    float sum = 0.0;
    for (int gy = 0; gy < 2; ++gy) {
        for (int gx = 0; gx < 2; ++gx) {
            vec2 gather = (base + vec2(2 * gx, 2 * gy)) / size;
            vec4 stored = textureGather(bindlessTextures[nonuniformEXT(skyMapIndex)], gather, 0);
            // Depth grows downward from the map's eye, so below the top is positive
            vec4 covered = (vec4(ndc.z) - stored) * skyDepthRange;
            vec4 shade = smoothstep(vec4(SKY_BIAS), vec4(SKY_BIAS + SKY_FADE), covered);
            sum += dot(vec4(1.0) - shade, vec4(0.25));
        }
    }
    return sum / 4.0;
}

// The point shadow atlases' layout, see PointShadows
const float POINT_ATLAS_SIZE = 4096.0;
const float POINT_TILE_SIZE = 512.0;
const int POINT_TILES_ACROSS = 8;
const float POINT_GUARD_TEXELS = 3.0;
// How far to move a point out along its normal before looking it up in a point shadow map, in
// texels of the face at that distance
const float POINT_NORMAL_OFFSET_TEXELS = 1.5;

// How much of a point light reaches a surface past what its shadow map holds, from 0 to 1: the
// face looking toward the point, filtered like the sun's maps, times the layer of what moves
float pointVisibility(Light light, vec3 renderPosition, vec3 renderNormal) {
    if (light.shadowMap < 0 || pointAtlasIndex < 0) {
        return 1.0;
    }
    PointShadowMap map = pointShadowMaps[light.shadowMap];
    float distance = length(renderPosition - map.center.xyz);
    // A texel of a face is about twice the distance over the tile's size wide
    float texel = 2.0 * distance / (POINT_TILE_SIZE - 2.0 * POINT_GUARD_TEXELS);
    vec3 at = renderPosition + renderNormal * (texel * POINT_NORMAL_OFFSET_TEXELS);
    vec3 d = at - map.center.xyz;
    vec3 a = abs(d);
    int face = a.x >= a.y && a.x >= a.z ? (d.x > 0 ? 0 : 1)
        : (a.y >= a.z ? (d.y > 0 ? 2 : 3) : (d.z > 0 ? 4 : 5));
    vec4 clip = map.faces[face] * vec4(at, 1);
    vec3 ndc = clip.xyz / clip.w;
    if (ndc.z <= 0.0 || ndc.z >= 1.0) {
        return 1.0;
    }
    int tile = map.info.x + face;
    vec2 origin = vec2(tile % POINT_TILES_ACROSS, tile / POINT_TILES_ACROSS) * POINT_TILE_SIZE;
    vec2 uv = (origin + (ndc.xy * 0.5 + 0.5) * POINT_TILE_SIZE) / POINT_ATLAS_SIZE;
    float visibility = filteredVisibility(pointAtlasIndex, uv, ndc.z);
    if (map.info.y != 0 && pointDynamicAtlasIndex >= 0) {
        visibility *= filteredVisibility(pointDynamicAtlasIndex, uv, ndc.z);
    }
    return visibility;
}

// Whether a light's visibility comes from its point shadow map rather than a ray
bool usesShadowMap(Light light)
{
#ifdef RT_LIGHTS
    return false;
#else
    return light.shadowMap >= 0;
#endif
}

// The blue noise threshold at a pixel this frame, from 0 to 1: the tile's value shifted by the
// golden ratio a frame, in fixed point so it keeps its precision however many frames pass
float blueNoise(ivec2 pixel)
{
    if (blueNoiseIndex < 0 || pixel.x < 0) {
        return 0.5;
    }
    ivec2 size = textureSize(bindlessTextures[nonuniformEXT(blueNoiseIndex)], 0);
    float threshold = texelFetch(bindlessTextures[nonuniformEXT(blueNoiseIndex)], pixel % size, 0).r;
    float shift = float(frameNumber * 2654435769u) * (1.0 / 4294967296.0);
    return fract(threshold + shift);
}

// Three blue noise thresholds at a pixel this frame, from 0 to 1, from three places in the tile,
// each shifted a frame by its own step of the R3 sequence (Roberts 2018), so over frames a pixel's
// three fill a cube evenly rather than lying on a line, as one golden ratio step for all three
// would leave them
vec3 blueNoise3(ivec2 pixel)
{
    if (blueNoiseIndex < 0 || pixel.x < 0) {
        return vec3(0.5);
    }
    ivec2 size = textureSize(bindlessTextures[nonuniformEXT(blueNoiseIndex)], 0);
    vec3 threshold = vec3(
        texelFetch(bindlessTextures[nonuniformEXT(blueNoiseIndex)], pixel % size, 0).r,
        texelFetch(bindlessTextures[nonuniformEXT(blueNoiseIndex)], (pixel + ivec2(37, 59)) % size,
            0).r,
        texelFetch(bindlessTextures[nonuniformEXT(blueNoiseIndex)], (pixel + ivec2(59, 13)) % size,
            0).r);
    vec3 shift = vec3(frameNumber * uvec3(3518319154u, 2882110345u, 2360945575u))
        * (1.0 / 4294967296.0);
    return fract(threshold + shift);
}

// How much a light or group of the light tree could light a point, for picking among them: power
// over the squared distance, no nearer than the group's radius or NEAREST_STRENGTH_DISTANCE
float treeWeight(uint child, vec3 viewPosition)
{
    if ((child & LIGHT_TREE_LEAF) != 0) {
        Light light = lights[child & ~LIGHT_TREE_LEAF];
        vec3 apart = light.position - viewPosition;
        float squared = max(dot(apart, apart), NEAREST_STRENGTH_DISTANCE * NEAREST_STRENGTH_DISTANCE);
        return light.intensity * dot(light.color, STRENGTH_LUMINANCE) / squared;
    }
    LightTreeNode node = lightTree[child];
    vec3 apart = node.center - viewPosition;
    float near = max(node.radius, NEAREST_STRENGTH_DISTANCE);
    return node.power / max(dot(apart, apart), near * near);
}

#ifdef OCCUPANCY_SET
#include "occupancy.glsl"
// How much of the light from the lights the last lit surface marched rays for got through, from 0
// to 1, or -1 when none did, for the rays view
float lastRayVisibility = -1.0;
// Whether lightSurface looks around in the occupancy volume: for ambient occlusion, the reflection
// and light rays. A caller turns it off for a surface too hidden behind others for those to show;
// it is then lit as if nothing nearby were in the way.
bool occupancyDetail = true;
// Whether lights without a shadow map past the ray budget are sampled in proportion to their light,
// see lightSurface; a caller with a pixel to draw blue noise for turns it on
#ifdef RT_SUN
// The sun's visibility at the pixel being lit, traced by Ultra quality, or below 0 for the shadow
// cascades' to stand
float rtSunVisible = -1.0;
#endif
#ifdef RT_GI
// The diffuse light reaching the pixel being lit, over pi, traced and filtered by Ultra quality,
// see gi_trace.comp; below 0 for the sky and occupancy volume's estimate to stand
vec3 rtDiffuseLight = vec3(-1.0);
// The light the pixel's specular lobe gathers, traced and filtered, see gi_reflect.comp; below 0
// where it isn't traced
vec3 rtSpecularLight = vec3(-1.0);
// Smoother than this, reflections are traced, fading in from RT_SPECULAR_FADE; must match
// gi_reflect.comp's SPECULAR_ROUGHNESS
const float RT_SPECULAR_ROUGHNESS = 0.6;
const float RT_SPECULAR_FADE = 0.45;
#endif
#ifdef RT_LIGHTS
// Ultra quality traces the light rays through the scene's acceleration structures instead of
// marching the occupancy volume, for every light, point shadow map or not: how many rays a pixel,
// and how much of a light reaches a point from a point near it, which the shader defines
int rtLightRays = 1;
float rtLightVisibility(vec3 renderPosition, vec3 renderGeometric, vec3 renderLight,
    float lightRadius);
#endif
bool stochasticRays = false;
// The pixel whose blue noise the samples start from, or negative for the middle threshold
ivec2 noisePixel = ivec2(-1);
// Whether the sampled lights' light is left out of lightSurface's color for the visibility filter
// to add back, see VisibilityFilter: their unshadowed light goes to sampledLight and the noisy
// share of it that gets through to sampledVisibility. sampledLight stays black where nothing was
// sampled.
bool splitVisibility = false;
vec3 sampledLight = vec3(0.0);
float sampledVisibility = 1.0;
// Whether a sampled ray crossed a box of surfaces changed lately, so the filter starts over there
bool sampledChanged = false;
// The share of the sampled lights' light from lights that moved, so the filter keeps a shorter
// history the more of it moves
float sampledMovingShare = 0.0;

// Whether the segment from a point to a light crosses a box of surfaces changed lately, in render
// space, see changedBoxes
bool crossesChange(vec3 from, vec3 to)
{
    vec3 direction = to - from;
    // No axis exactly flat, so the slabs never take zero times infinity
    direction = mix(direction, vec3(1e-6), lessThan(abs(direction), vec3(1e-6)));
    vec3 inverse = 1.0 / direction;
    for (int i = 0; i < changedBoxCount; ++i) {
        vec3 t0 = (changedBoxes[2 * i].xyz - from) * inverse;
        vec3 t1 = (changedBoxes[2 * i + 1].xyz - from) * inverse;
        vec3 near = min(t0, t1);
        vec3 far = max(t0, t1);
        float enter = max(max(near.x, near.y), max(near.z, 0.0));
        float leave = min(min(far.x, far.y), min(far.z, 1.0));
        if (enter <= leave) {
            return true;
        }
    }
    return false;
}

// A point in a ball of radius 1, from three numbers in [0, 1), uniform over its volume
vec3 ballPoint(vec3 u)
{
    float z = 1.0 - 2.0 * u.x;
    float r = sqrt(max(0.0, 1.0 - z * z));
    float phi = 2.0 * PI * u.y;
    return vec3(r * cos(phi), r * sin(phi), z) * pow(u.z, 1.0 / 3.0);
}

// Where a ray from a point toward a light that shines from a ball (see lightRadius) ends: aimed at
// a point in the ball picked by u, so over many rays its shadows soften as a ball that big softens
// them, and stopping where it enters the ball, so a glowing medium's stand-in light isn't dimmed
// again by the medium itself. From inside the ball, where it starts.
vec3 lightBallEntry(vec3 from, vec3 middle, float radius, vec3 u)
{
    vec3 toward = middle + ballPoint(u) * radius - from;
    float reach = length(toward);
    vec3 fromMiddle = from - middle;
    float c = dot(fromMiddle, fromMiddle) - radius * radius;
    if (c <= 0.0 || reach <= 0.0) {
        return from;
    }
    vec3 direction = toward / reach;
    float b = dot(fromMiddle, direction);
    return from + direction * max(-b - sqrt(max(b * b - c, 0.0)), 0.0);
}

// How much of a light at renderLight reaches a point, by ray: traced in Ultra quality, else
// marched through the occupancy volume. renderLight.w is the light's radius, see lightBallEntry.
float lightRayVisibility(vec3 renderPosition, vec3 renderGeometric, vec4 renderLight)
{
#ifdef RT_LIGHTS
    return rtLightVisibility(renderPosition, renderGeometric, renderLight.xyz, renderLight.w);
#else
    vec3 end = renderLight.xyz;
    if (renderLight.w > 0.0) {
        end = lightBallEntry(renderPosition, end, renderLight.w, blueNoise3(noisePixel));
    }
    return occupancyRayVisibility(renderPosition, renderGeometric, end);
#endif
}

// Where a visibility ray toward a listed light goes. A real light is itself; a merged group walks
// down the tree to one of its lights, each step picking a child in proportion to its weight, so
// over many pixels and frames every light of the group is tested about as often as it matters
// (stochastic lightcuts, Yuksel 2019). The walk's random number is u, from 0 to 1, rescaled at each
// step so one number makes every pick. Its radius, see lightRadius, is in w.
vec4 rayTarget(uint index, vec3 viewPosition, float u)
{
    if (index < uint(lightCount)) {
        return vec4(lights[index].position, lightRadius(lights[index]));
    }
    uint node = index - uint(lightCount);
    // The tree is at most 64 deep, the bits of its sort keys
    for (int depth = 0; depth < 64; ++depth) {
        LightTreeNode group = lightTree[node];
        float left = treeWeight(group.left, viewPosition);
        float right = treeWeight(group.right, viewPosition);
        float chance = left + right > 0.0 ? left / (left + right) : 0.5;
        uint next;
        if (u < chance) {
            next = group.left;
            u = u / chance;
        } else {
            next = group.right;
            u = (u - chance) / (1.0 - chance);
        }
        u = clamp(u, 0.0, 0.99999);
        if ((next & LIGHT_TREE_LEAF) != 0) {
            Light leaf = lights[next & ~LIGHT_TREE_LEAF];
            return vec4(leaf.position, lightRadius(leaf));
        }
        node = next;
    }
    return vec4(lights[index].position, lightRadius(lights[index]));
}
#endif

// Occlusion as light that bounces between nearby surfaces leaves it, so bright surfaces darken less:
// Jimenez et al.'s 2016 fit, for the surface's albedo, per channel, so the light kept takes the
// albedo's color, as it does bouncing between snow, say
vec3 multiBounce(float visible, vec3 albedo)
{
    vec3 a = 2.0404 * albedo - 0.3324;
    vec3 b = -4.7951 * albedo + 0.6417;
    vec3 c = 2.7552 * albedo + 0.6903;
    return max(vec3(visible), ((visible * a + b) * visible + c) * visible);
}

// Light a surface, in linear light. Positions, normals and tangents are in view space, except the
// render space position for the shadow lookup.
//
// geometricNormal: the surface's own normal, without normal maps, for looking around it in the
// occupancy volume
// occlusionTint: the color of the light the occlusion keeps, averaging 1, which the diffuse ambient
// light takes on, see multiBounce; 1 for none
// screen: where the pixel is on the screen, from 0 to 1, y down, to find its cluster
// clusterLights: how many lights the pixel's cluster lists, for the heat map
vec3 lightSurface(vec4 baseColor, Material material, vec3 viewPosition, vec3 renderPosition,
    vec3 normal, vec3 geometricNormal, vec3 tangent, vec3 bitangent, vec3 occlusionTint,
    vec2 screen, out uint clusterLights)
{
    // A bumped normal can lean away from the eye on a surface seen at a slant, which the BRDF reads
    // as unlit; turn it toward the eye until it faces it, as the bump's slope would hide its back
    vec3 toView = normalize(-viewPosition);
    float facing = dot(normal, toView);
    if (facing < MIN_FACING) {
        normal = normalize(normal + (MIN_FACING - facing) * toView);
    }
    // Only the directional light casts shadows, and in full shadow none of it arrives
    vec3 renderNormal = normalize((invViewMatrix * vec4(normal, 0)).xyz);
    float sunVisible = sunVisibility(viewPosition, renderPosition, renderNormal);
    // Past the cascades' reach, the sky map is all that can tell the sun is covered
    float sky = skyVisibility(renderPosition, renderNormal);
    if (-viewPosition.z >= -cascadeShadowSplits[NUM_CASCADES - 1].splitDistance) {
        sunVisible = min(sunVisible, sky);
    }
#ifdef RT_SUN
    // Ultra quality traced the sun's visibility for this pixel itself, see ultra_light.comp
    if (rtSunVisible >= 0.0) {
        sunVisible = rtSunVisible;
    }
#endif
    vec3 sun = calcDirLight(baseColor.xyz, material, directionalLight, viewPosition, normal, tangent,
        bitangent);
    bool sunShows = sunVisible > 0.0;
#if defined(RT_SUN) && defined(OCCUPANCY_SET)
    // The filtered traced sun needs its light as if nothing were in the way, see below
    sunShows = sunShows || rtSunVisible >= 0.0 && splitVisibility;
#endif
    if (material.glint > 0.0 && sunShows) {
        // Part of the highlight comes as glints: brighter where facets catch the sun, none where
        // they don't, the same on average
        vec3 toLight = normalize(-directionalLight.direction);
        float lit = dot(normal, toLight);
        if (lit > 0.0) {
            vec3 specular = disneySpecular(specularColor(sRGBToLinear(baseColor.rgb), material),
                material, toView, toLight, normal, tangent, bitangent);
            // How wide a pixel is at this distance, a meter in front of the eye scaled out
            float pixel = -viewPosition.z * 2.0 * abs(invProjectionMatrix[1][1])
                / float(textureSize(bindlessTextures[nonuniformEXT(depthSamplerIndex)], 0).y);
            float scale = glintScale(material, renderPosition, pixel, normal, toView, toLight);
            sun += material.glint * (scale - 1.0) * specular * directionalLight.color
                * directionalLight.intensity * lit;
        }
    }
    vec3 color = sun * sunVisible;
    if (sunVisible > 0.0) {
        color *= sunTransmittance(viewPosition, renderPosition, renderNormal, false);
    }
    vec3 sunUnderWater;
    vec3 skyUnderWater;
    waterAbove(renderPosition, sunUnderWater, skyUnderWater);
    color *= sunUnderWater;
#if defined(RT_SUN) && defined(OCCUPANCY_SET)
    // A traced sun's ray is noisy in the penumbra, so with the visibility filter its light is left
    // out with the sampled lights', all of it as if nothing were in the way, and its share that
    // gets through joins theirs below
    bool sunSampled = rtSunVisible >= 0.0 && splitVisibility;
    vec3 sunLight = vec3(0.0);
    if (sunSampled) {
        sunLight = sun * sunTransmittance(viewPosition, renderPosition, renderNormal, false)
            * sunUnderWater;
        color = vec3(0.0);
    }
#endif

#ifdef OCCUPANCY_SET
    vec3 renderGeometric = normalize((invViewMatrix * vec4(geometricNormal, 0)).xyz);
    // The strongest light from lights without a shadow map, strongest first, to march rays for
#ifdef RT_LIGHTS
    int rayBudget = min(rtLightRays, OCCUPANCY_MAX_RAYS);
#else
    int rayBudget = occupancyEnabled != 0 && occupancyDetail
        ? min(occupancyRays, OCCUPANCY_MAX_RAYS) : 0;
#endif
    int rayCount = 0;
    uint rayLights[OCCUPANCY_MAX_RAYS];
    vec3 rayLit[OCCUPANCY_MAX_RAYS];
    float rayStrength[OCCUPANCY_MAX_RAYS];
    // Every light that could march a ray: how many, their light and their summed luminance
    uint candidates = 0;
    vec3 candidateLit = vec3(0.0);
    float candidateStrength = 0.0;
    float movingStrength = 0.0;
    // Whether one shines from a ball, whose rays go to random points over it, see lightBallEntry
    bool ballCandidate = false;
#endif

    // Only the lights light_cull.comp found can reach this pixel's cluster, some of them merged
    // groups standing in for many
    uint cluster = findCluster(screen, -viewPosition.z);
    clusterLights = clusterData[cluster];
    uint firstIndex = CLUSTER_COUNT + cluster * MAX_LIGHTS_PER_CLUSTER;
    for (uint i = 0; i < clusterLights; ++i) {
        uint index = clusterData[firstIndex + i];
        Light light = lights[index];
        vec3 lit = calcLight(baseColor.xyz, material, light, viewPosition, normal, tangent, bitangent);
        if (!any(greaterThan(lit, vec3(0)))) {
            continue;
        }
        if (usesShadowMap(light)) {
            lit *= pointVisibility(light, renderPosition, renderNormal);
        }
#ifdef OCCUPANCY_SET
        else if (rayBudget > 0) {
            // Keep it among the strongest, in order, if it is strong enough
            float strength = dot(lit, RAY_LUMINANCE);
            ++candidates;
            candidateLit += lit;
            candidateStrength += strength;
            ballCandidate = ballCandidate || lightRadius(light) > 0.0;
            if ((light.flags & LIGHT_MOVED) != 0) {
                movingStrength += strength;
            }
            if (rayCount < rayBudget || strength > rayStrength[rayCount - 1]) {
                int at = min(rayCount, rayBudget - 1);
                while (at > 0 && rayStrength[at - 1] < strength) {
                    rayLights[at] = rayLights[at - 1];
                    rayLit[at] = rayLit[at - 1];
                    rayStrength[at] = rayStrength[at - 1];
                    --at;
                }
                rayLights[at] = index;
                rayLit[at] = lit;
                rayStrength[at] = strength;
                rayCount = min(rayCount + 1, rayBudget);
            }
        }
#endif
        color += lit;
    }
#ifdef OCCUPANCY_SET
#ifdef RT_LIGHTS
    // Traced rays toward points over the lights' sources are noisy even for few lights, so they
    // always go to the visibility filter
    bool sampleRays = stochasticRays && candidates > 0;
#else
    // Rays toward points over a ball are noisy too, so a ball's go to the filter as well
    bool sampleRays = stochasticRays && (candidates > uint(rayCount) || ballCandidate);
#endif
    if (sampleRays && candidateStrength > 0.0) {
        // More lights than rays: the share of their light that gets through, estimated without
        // bias from rays toward lights picked in proportion to their light. The picks are points
        // spread evenly along the running sum, starting at the pixel's blue noise, so a light
        // with more than a point's share is traced once for all its points, and the walk ends at
        // the last point.
        float spacing = candidateStrength / float(rayBudget);
        float next = blueNoise(noisePixel) * spacing;
        float running = 0.0;
        float through = 0.0;
        float last = 1.0;
        int picked = 0;
        for (uint i = 0; i < clusterLights && picked < rayBudget; ++i) {
            Light light = lights[clusterData[firstIndex + i]];
            if (usesShadowMap(light)) {
                continue;
            }
            // The same light, the same order and the same sums as the first walk
            vec3 lit = calcLight(baseColor.xyz, material, light, viewPosition, normal, tangent,
                bitangent);
            if (!any(greaterThan(lit, vec3(0)))) {
                continue;
            }
            float strength = dot(lit, RAY_LUMINANCE);
            running += strength;
            if (next < running) {
                // Where the first point falls in this light's share is as random as the point, so
                // it picks which of a merged group's lights the ray goes to
                float within = clamp((next - (running - strength)) / strength, 0.0, 0.99999);
                vec4 target = rayTarget(clusterData[firstIndex + i], viewPosition, within);
                vec3 renderLight = (invViewMatrix * vec4(target.xyz, 1)).xyz;
                last = lightRayVisibility(renderPosition, renderGeometric,
                    vec4(renderLight, target.w));
                if (splitVisibility && !sampledChanged && changedBoxCount > 0) {
                    sampledChanged = crossesChange(renderPosition, renderLight);
                }
                while (picked < rayBudget && next < running) {
                    through += last;
                    ++picked;
                    next += spacing;
                }
            }
        }
        // Rounding can leave the last point just past the end of the sum
        through += float(rayBudget - picked) * last;
        float visible = through / float(rayBudget);
        if (splitVisibility) {
            color -= candidateLit;
            sampledLight = candidateLit;
            sampledVisibility = visible;
            sampledMovingShare = movingStrength / candidateStrength;
        } else {
            color -= candidateLit * (1.0 - visible);
        }
        lastRayVisibility = visible;
    } else {
        // Take away what the volume keeps from reaching the surface
        float rayLight = 0.0;
        float rayThrough = 0.0;
        for (int r = 0; r < rayCount; ++r) {
            // The middle of a merged group, by weight, so the same light every frame
            // Toward the middle of a ball: nothing smooths rays toward points spread over it here
            vec4 target = rayTarget(rayLights[r], viewPosition, 0.5);
            vec3 renderLight = (invViewMatrix * vec4(target.xyz, 1)).xyz;
            float through = lightRayVisibility(renderPosition, renderGeometric,
                vec4(renderLight, 0.0));
            color -= rayLit[r] * (1.0 - through);
            rayLight += rayStrength[r];
            rayThrough += rayStrength[r] * through;
        }
        lastRayVisibility = rayLight > 0.0 ? rayThrough / rayLight : -1.0;
    }
#ifdef RT_SUN
    if (sunSampled) {
        // One share for all the sampled light, each part's weighted by how bright it is
        float sunStrength = dot(sunLight, RAY_LUMINANCE);
        float lightsStrength = dot(sampledLight, RAY_LUMINANCE);
        float total = sunStrength + lightsStrength;
        if (total > 0.0) {
            sampledVisibility =
                (sampledVisibility * lightsStrength + rtSunVisible * sunStrength) / total;
            sampledMovingShare *= lightsStrength / total;
            sampledLight += sunLight;
        }
    }
#endif
#endif
    // Ambient light arrives equally from everywhere the sky can be seen, and dimly under cover, less
    // what is in the way nearby
#ifdef OCCUPANCY_SET
    vec3 bentGeometric = renderGeometric;
    float open = occupancyDetail
        ? occupancyAmbient(renderPosition, renderGeometric, bentGeometric) : 1.0;
#else
    float open = 1.0;
#endif
    float nDotV = max(dot(normal, normalize(-viewPosition)), MIN_N_DOT_V);
    vec3 ambientColor = ambientLight.intensity * ambientLight.color;
    float ambientVisible = mix(skyLightFloor, 1.0, sky) * open * material.occlusion;
    vec3 ambient;
#ifdef ENVIRONMENT_SET
    if (environmentEnabled != 0) {
        // The sky's light, scaled by the sun for the physical sky, else so its average is the
        // ambient light
        vec3 scale = environmentScale.w > 0.5
            ? environmentScale.rgb
            : ambientColor / max(dot(environmentAverage(), ENVIRONMENT_LUMINANCE), 1e-4);
        vec3 worldNormal = mat3(invViewMatrix) * normal;
        vec3 reflected = mat3(invViewMatrix) * reflect(normalize(viewPosition), normal);
        // Diffuse sky light comes from where the sky shows: the shading normal turned as the bent
        // normal leans from the geometric one
        vec3 diffuseNormal = worldNormal;
        float reflectionVisible = 1.0;
#ifdef OCCUPANCY_SET
        if (occupancyAoReach > 0.0 && environmentOcclusion != 0 && occupancyDetail) {
            diffuseNormal = normalize(worldNormal + bentGeometric - renderGeometric);
            // Smooth surfaces mirror what is along the reflection; rough ones spread past it,
            // which the ambient occlusion covers
            if (material.roughness < REFLECTION_ROUGHNESS) {
                float seen = occupancyReflectionVisibility(renderPosition, renderGeometric, reflected);
                reflectionVisible = mix(seen, 1.0, material.roughness / REFLECTION_ROUGHNESS);
            }
        }
#endif
        vec3 mirrored = vec3(0.0);
        vec3 spread = isFiber(material, tangent)
            ? fiberAmbient(sRGBToLinear(baseColor.rgb), material)
            : ambientParts(sRGBToLinear(baseColor.rgb), material, nDotV, mirrored);
        // Lagarde's specular occlusion: what hides the hemisphere hides more of a narrow lobe
        float ao = open * material.occlusion;
        float specularVisible = clamp(
            pow(nDotV + ao, exp2(-16.0 * material.roughness - 1.0)) - 1.0 + ao, 0.0, 1.0);
        // The sky's own glow, which does not follow the sun, adds to it
        vec3 diffuseLight = mix(skyLightFloor, 1.0, sky)
            * (scale * environmentDiffuse(diffuseNormal) + glowDiffuse(diffuseNormal)) * ao;
#ifdef RT_GI
        // Traced, it holds what the sky map and occupancy volume stand in for; the material's own
        // occlusion and the contact occlusion still darken the small creases it is too coarse for
        if (rtDiffuseLight.r >= 0.0) {
            diffuseLight = rtDiffuseLight * material.occlusion;
        }
#endif
        vec3 skyReflected = scale * environmentSpecular(reflected, material.roughness)
            + glowSpecular(reflected);
        vec3 reflectedLight = mix(skyLightFloor, 1.0, sky) * skyReflected * specularVisible
            * reflectionVisible;
#ifdef RT_GI
        if (rtDiffuseLight.r >= 0.0) {
            // The sky's reflection, hidden as much as the traced diffuse light finds the sky hidden
            // from the surface, by Lagarde's specular occlusion
            vec3 skyDiffuse = scale * environmentDiffuse(worldNormal) + glowDiffuse(worldNormal);
            float seen = clamp(dot(rtDiffuseLight, ENVIRONMENT_LUMINANCE)
                / max(dot(skyDiffuse, ENVIRONMENT_LUMINANCE), 1e-6), 0.0, 1.0) * material.occlusion;
            reflectedLight = skyReflected * clamp(pow(nDotV + seen,
                exp2(-16.0 * material.roughness - 1.0)) - 1.0 + seen, 0.0, 1.0);
        }
        if (rtSpecularLight.r >= 0.0) {
            float traced = 1.0 - smoothstep(RT_SPECULAR_FADE, RT_SPECULAR_ROUGHNESS,
                material.roughness);
            reflectedLight = mix(reflectedLight, rtSpecularLight * material.occlusion, traced);
        }
#endif
        ambient = spread * diffuseLight * occlusionTint + mirrored * reflectedLight;
    } else
#endif
    {
        vec3 ambientArriving = ambientColor * ambientVisible;
#ifdef RT_GI
        if (rtDiffuseLight.r >= 0.0) {
            ambientArriving = rtDiffuseLight * material.occlusion;
        }
#endif
        ambient = ambientArriving * occlusionTint
            * (isFiber(material, tangent)
                ? fiberAmbient(sRGBToLinear(baseColor.rgb), material)
                : ambientReflectance(sRGBToLinear(baseColor.rgb), material, nDotV));
    }
    // Light the surface gives off isn't shadowed or occluded
    vec3 finalColor = ambient * skyUnderWater + color + material.emissive;

    return finalColor;
}

#endif
