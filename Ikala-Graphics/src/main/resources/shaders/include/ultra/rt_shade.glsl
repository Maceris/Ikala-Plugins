// The light a traced ray brings back, for Ultra quality's diffuse light and reflections: the sky's
// where it hits nothing, else the light the surface it hits gives off toward it. Include after
// lighting.glsl (with the occupancy and environment sets), rt_scene.glsl and ultra_gbuffer.glsl.

// The most luminance one ray brings back, so a ray that finds a small bright spot doesn't leave a
// speck the filters can't spread
const float RT_MAX_LUMINANCE = 64.0;

// What the sky's light is scaled by, see lightSurface
vec3 rtSkyScale()
{
    vec3 ambientColor = ambientLight.intensity * ambientLight.color;
    return environmentScale.w > 0.5
        ? environmentScale.rgb
        : ambientColor / max(dot(environmentAverage(), ENVIRONMENT_LUMINANCE), 1e-4);
}

// The light the sky sends along a world direction, blurred as a surface that rough reflects it
vec3 rtSkyRadiance(vec3 direction, float roughness)
{
    if (environmentEnabled != 0) {
        return rtSkyScale() * environmentSpecular(direction, roughness) + glowSpecular(direction);
    }
    return ambientLight.intensity * ambientLight.color;
}

// The irradiance over pi the sky gives a surface facing a world direction, unblocked
vec3 rtSkyIrradiance(vec3 normal)
{
    if (environmentEnabled != 0) {
        return rtSkyScale() * environmentDiffuse(normal) + glowDiffuse(normal);
    }
    return ambientLight.intensity * ambientLight.color;
}

// The light a surface the ray hit gives off back along it: its average color, as far stand-ins
// draw it, lit by the sun through a shadow ray toward a point on its disk picked by u, and by the
// sky as open as the sky map says, for light that bounced more than once; the sky it mirrors, as
// open, by its reflectance head on, so metals seen in reflections aren't black; plus its own glow
vec3 rtHitRadiance(RtGeometry geometry, RtHit hit, vec3 origin, vec3 direction, float sunRadius,
    vec2 u)
{
    Material material = materials[hit.material];
    vec3 albedo = material.average.rgb * (1.0 - material.averageMetallic);
    vec3 at = origin + direction * hit.t;
    vec3 hitOrigin = at + hit.normal * rtOffset(length(at));
    vec3 irradiance = vec3(0.0);
    vec3 toSun = normalize(mat3(invViewMatrix) * -directionalLight.direction);
    float facing = dot(hit.normal, toSun);
    if (facing > 0.0 && directionalLight.intensity > 0.0) {
        vec3 sunDirection = coneDirection(toSun, sunRadius, u);
        float visible = rtVisibility(geometry, hitOrigin, sunDirection, 10000.0, RT_MASK_SHADOW);
        irradiance += directionalLight.color * directionalLight.intensity * facing * visible;
    }
    float open = skyVisibility(at, hit.normal);
    irradiance += PI * rtSkyIrradiance(hit.normal) * open;
    vec3 f0 = mix(vec3(0.04), material.average.rgb, material.averageMetallic);
    vec3 mirrored = f0 * rtSkyRadiance(reflect(direction, hit.normal), material.average.a) * open;
    return albedo / PI * irradiance + mirrored + material.emissive;
}

// A ray's light kept under RT_MAX_LUMINANCE
vec3 rtClampRadiance(vec3 radiance)
{
    float luminance = dot(radiance, vec3(0.2126, 0.7152, 0.0722));
    return luminance > RT_MAX_LUMINANCE ? radiance * (RT_MAX_LUMINANCE / luminance) : radiance;
}
