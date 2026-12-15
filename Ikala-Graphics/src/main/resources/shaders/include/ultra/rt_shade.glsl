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

// How far short of a light a shadow ray stops, so a torch's own stick doesn't shadow it; as
// ultra_light.comp's LIGHT_FIXTURE_CLEARANCE
const float RT_LIGHT_CLEARANCE = 0.12;

// The irradiance at a render space point facing a render space normal from one light, picked down
// the light tree from root by u in proportion to each group's power over its squared distance, as
// stochastic lightcuts do, through a shadow ray from origin, over the chance of picking it: on
// average, the light from every light
vec3 rtLightIrradiance(RtGeometry geometry, vec3 at, vec3 normal, vec3 origin, uint root, float u)
{
    mat3 toView = transpose(mat3(invViewMatrix));
    vec3 viewAt = toView * (at - invViewMatrix[3].xyz);
    uint child = root;
    float chance = 1.0;
    // The tree is at most 64 deep, the bits of its sort keys
    for (int depth = 0; depth < 64 && (child & LIGHT_TREE_LEAF) == 0; ++depth) {
        LightTreeNode group = lightTree[child];
        float left = treeWeight(group.left, viewAt);
        float right = treeWeight(group.right, viewAt);
        if (left + right <= 0.0) {
            return vec3(0.0);
        }
        float share = left / (left + right);
        if (u < share) {
            child = group.left;
            chance *= share;
            u = u / share;
        } else {
            child = group.right;
            chance *= 1.0 - share;
            u = (u - share) / (1.0 - share);
        }
        u = clamp(u, 0.0, 0.99999);
    }
    if ((child & LIGHT_TREE_LEAF) == 0 || chance <= 0.0) {
        return vec3(0.0);
    }
    Light light = lights[child & ~LIGHT_TREE_LEAF];
    vec3 apart = light.position - viewAt;
    float distance = length(apart);
    if (distance >= light.range || distance < 1e-4) {
        return vec3(0.0);
    }
    vec3 toLight = apart / distance;
    float facing = dot(toView * normal, toLight);
    if (facing <= 0.0) {
        return vec3(0.0);
    }
    float intensity = scaleIntensity(distance, light.range) * light.intensity;
    if (light.type == LIGHT_TYPE_SPOT) {
        float spotAlpha = dot(-toLight, normalize(light.direction));
        if (spotAlpha <= light.cosOuter) {
            return vec3(0.0);
        }
        float fadeWidth = light.cosInner - light.cosOuter;
        if (fadeWidth > 0.0) {
            intensity *= clamp((spotAlpha - light.cosOuter) / fadeWidth, 0.0, 1.0);
        }
    }
    float visible = rtVisibility(geometry, origin, mat3(invViewMatrix) * toLight,
        max(distance - RT_LIGHT_CLEARANCE, 0.0), RT_MASK_SHADOW);
    return light.color * intensity * facing * visible / chance;
}

// The light a surface the ray hit gives off back along it: its average color, as far stand-ins
// draw it, lit by the sun through a shadow ray toward a point on its disk picked by u, by one of
// the lights picked by w when there is a light tree, and by the sky as open as the sky map says,
// for light that bounced more than once; the sky it mirrors, as
// open, by its reflectance head on, so metals seen in reflections aren't black; plus its own glow
vec3 rtHitRadiance(RtGeometry geometry, RtHit hit, vec3 origin, vec3 direction, float sunRadius,
    vec2 u, bool lightTreeBuilt, uint lightRoot, float w)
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
    if (lightTreeBuilt) {
        irradiance += rtLightIrradiance(geometry, at, hit.normal, hitOrigin, lightRoot, w);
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
