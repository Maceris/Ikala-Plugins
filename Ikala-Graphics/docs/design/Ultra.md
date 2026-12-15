# Ultra

Ultra is the path-traced quality: lighting, shadows, reflections, volumetrics and transparency answered by rays
through hardware ray tracing, at 60 frames a second on an RTX 3080 class GPU at 1920 by 1080. Lower qualities
stay the raster renderer and pay nothing for Ultra. The milestone plan, its steps and the frame budget are in the
Graphics design doc's "Ultra path tracing" milestone tab.

## Ray queries from compute, not a ray tracing pipeline

Rays are traced with `VK_KHR_ray_query` from compute shaders, and the acceleration structures come from
`VK_KHR_acceleration_structure`; `VK_KHR_ray_tracing_pipeline` isn't used.

- The raster g-buffer stays the first hit. Every ray Ultra traces is a secondary ray from a known surface, and
  for those a compute pass can sort, compact and budget its own work, which the ray tracing pipeline's
  scheduling hides.
- There is no shader binding table to keep in step with materials. A hit is the instance's custom index (its
  model mesh), the primitive and the barycentrics, and the shader reads the vertices from the geometry arenas by
  address, as raster shaders do.
- The RTX 3080 has no hardware shader execution reordering, so the ray tracing pipeline's reordering hint would
  do nothing on the target GPU anyway; coherence comes from sorting rays ourselves.

## No vendor SDKs

Denoising, upscaling and resampling are in-house GLSL, not DLSS, NRD or FSR binaries: the plugin ships as one jar
for every vendor, the techniques are published (ReSTIR, ReBLUR/A-SVGF, SHaRC-style hash grids), and owning them
means they can use what this renderer knows, like the occupancy volume and LOD.

## Available only where the device ray traces

The ray tracing extensions and the `accelerationStructure` and `rayQuery` features are optional: a device
without them still runs every other quality, and the Ultra choice isn't offered on it. This covers MoltenVK
without a Mac-specific check. `-Dikala.vulkan.rayTracing=false` turns ray tracing off on a device that has it, for
comparing.

## Switching while running

Ultra is made when chosen and freed when left (`UltraRenderer`), with the device idle in between: its shaders
compile (or come from the SPIR-V cache), and the stage lists are made again. Turning it on or off is a hitch of
milliseconds, not a restart. What it needs from the always-present renderer is small and free when Ultra is off:
the geometry arenas' buffers are usable as build inputs, the scene color is usable as a storage image, and the
arenas tell a listener when a mesh changes.

## Acceleration structures follow the geometry arenas

- **One bottom level structure per mesh**, built from the mesh's range in its arena: the baked arena's 16-bit
  positions are read as `R16G16B16A16_SNORM`, so baked meshes need no float copy, and the instance transform
  scales them back. Built for fast tracing and compacted a few frames later, once the GPU has said how small
  each can be.
- **Builds are spread over frames** by a triangle budget (`GraphicsSettings.ultraBuildTriangles`), so turning
  Ultra on over a loaded world, or a world streaming in, doesn't stall a frame.
- **One top level structure a frame**, made on the GPU from the instance table after the instance transforms,
  in camera-relative render space like everything else. Instances are masked by kind (opaque, cut out,
  see-through, models), and cut out ones aren't forced opaque, so shadow rays alpha test them.

## Sun shadows by ray

The first thing Ultra traces is the sun: one ray a pixel toward a point on the sun's disc picked by blue noise,
so penumbras widen with distance to the occluder as they do in life. It replaces the shadow cascades' answer
in the same lighting code, so everything else about a surface's light stays the same as in the other
qualities.
