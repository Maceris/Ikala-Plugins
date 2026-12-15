#ifndef RT_MASKS_GLSL
#define RT_MASKS_GLSL

// Ray tracing instance masks, by what kind of mesh an instance draws. An instance's mask is also
// cut down by its own visibility mask, see InstanceTable.VISIBILITY_MASK_SHIFT. Match TopLevel.

// Baked opaque blocks
const uint RT_MASK_OPAQUE = 0x01u;
// Baked cut out blocks, alpha tested in the ray query loop
const uint RT_MASK_CUTOUT = 0x02u;
// Baked translucent blocks: glass and the like
const uint RT_MASK_TRANSLUCENT = 0x04u;
// Standard meshes: models, machines, items
const uint RT_MASK_MODEL = 0x08u;
// Skinned meshes, like characters, posed this frame, see SkinnedGeometry. Rays that shade what they
// hit leave them out: their hits have no mesh entry to shade from
const uint RT_MASK_SKINNED = 0x10u;

// What rays that shade their hits see: everything solid or cut out but skinned meshes
const uint RT_MASK_SHADED = RT_MASK_OPAQUE | RT_MASK_CUTOUT | RT_MASK_MODEL;

// What casts shadows: everything solid or cut out; translucent surfaces tint instead
const uint RT_MASK_SHADOW = RT_MASK_SHADED | RT_MASK_SKINNED;

#endif
