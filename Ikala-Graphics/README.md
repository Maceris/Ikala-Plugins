# Ikala-Graphics

This plugin adds graphics functionality backed by LWJGL libraries.

See src/main/resources/licenses for licenses.

This README gives an overview of what exists. How to use each part, and its limits, is in the
[docs](docs/README.md); why each part is built the way it is lives in the design notes in
[docs/design](docs/design/README.md).

## Features

The renderer is Vulkan 1.3 only. Plugins use it through a `GraphicsContext`, from
`GraphicsManager.forPlugin(pluginName)`. Everything made through a context belongs to that plugin
and is released when the plugin unloads, so a plugin never frees GPU resources by hand and a
reloaded plugin starts clean. Each part of the API is a method on the context:

| Call          | What it provides                                                                                               |
|---------------|----------------------------------------------------------------------------------------------------------------|
| `textures()`  | Load textures (`load(path, colorSpace)`, DDS or stb images) as handles; color or data, switchable later.       |
| `meshes()`    | Register meshes and models for drawing, or `registerBakeable` for meshes that sections place.                  |
| `instances()` | Place, move, rotate, scale and remove models in the world, set their materials and animations.                 |
| `lights()`    | Point and spot lights with color, intensity, range, cone and whether they cast shadows.                        |
| `sections()`  | Terrain: many placements of bakeable meshes per 16^3 section, baked into a few compact meshes.                 |
| `lods()`      | Level of detail worlds, from a prebuilt DAG (`add`) or built live from the plugin's sections (`fromSections`). |
| `debug()`     | Debug shapes (lines, arrows, boxes, spheres) and labels, for one frame or kept until removed.                  |
| `ui()`        | The retained mode UI: surfaces, themes, YAML specs, scripts and tools.                                         |

World positions are doubles on the CPU and relative to the camera on the GPU, so worlds can be
large without jitter. Handles are safe to keep after what they name is gone; using a stale handle
does nothing.

### User interface

See [User Interface](docs/User%20Interface.md).

- **IkGui:** a Java port of [Dear ImGui](https://github.com/ocornut/imgui) (Omar Cornut, MIT) for
  tools and debug views, drawn with signed distance field shapes and checked against a port of its
  test suite.
- **Retained UI:** game UI as trees of nodes on surfaces, laid out flexbox style, built in Java,
  YAML specs or IkalaScript, with themes, dockable panels, and automation for tests.
- **Preview views:** small scenes drawn into textures for tools.
- **Graph editor:** node graph editing for node and pin types the caller registers, with undo and
  a diff-friendly YAML format.

### Scene

See [Scene Features](docs/Scene%20Features.md).

- **Meshes, instances and sections:** models in a shared geometry arena drawn by GPU-driven culling;
  terrain sections baked on workers from flat arrays of placements.
- **Soft surfaces:** snow, sand or ash on top of sections, pressed by footprints and tracks near the
  camera, refilling and rising over time.
- **Level of detail:** far sections drawn from a live cluster DAG, cached on disk; far leaves, glass
  and water drawn from voxel bricks.
- **Lighting:** physically based sun, sky and point and spot lights, with shadows, ambient occlusion,
  colored shadows through glass, and thousands of lights through lightcuts.
- **Fog and smoke:** height fog, the sky's haze, and local media volumes.
- **Particles:** GPU particles for effects, weather and spray, from Java or `*.effect.yml` files.
- **Ultra quality:** real-time path tracing through hardware ray tracing, switched on and off
  while running, on devices that support it.
- **Water:** height-field water tiles whose color comes from what they hold, with wind waves,
  swell, flow, ripples, shores, spray and underwater views.
- **Debugging:** the Graphics Debug window, debug shapes and labels, and G-buffer filter views.

### Tools

- **[Gate benchmark](docs/Gate%20Benchmark.md):** draws a made-up world at a view distance and
  measures GPU and CPU frame times, with presets for every landscape and many startup options for
  turning features on and off.

## Rendering techniques

An outline; [Rendering Techniques](docs/Rendering%20Techniques.md) has the details and every
reference.

- **Pipeline:** deferred shading, linear HDR tone mapped with Khronos PBR Neutral, bindless textures
  and materials, GPU-driven culling with two-phase Hi-Z occlusion.
- **Terrain sections:** faces hidden by neighbors dropped by coverage masks before baking.
- **Level of detail:** a cluster DAG cut per frame by projected error, after Nanite, with
  simplification after Liu, Zhang and Yuksel 2025 and an octree of region cells for live worlds.
- **Distant leaves, glass and water:** voxel bricks walked by DDA, hashed alpha testing, and SGGX
  coverage volumes for parts finer than a level's resolution.
- **Lighting and shadows:** the Disney BRDF; clustered light culling with lightcuts (Walter et al.
  2005) and stochastic lightcuts (Yuksel 2019) for visibility; cascaded sun shadows; moment shadow
  maps through glass; point light shadows within a budget; an occupancy volume for ambient occlusion
  and light rays, sampled in proportion to light and filtered after SVGF; GTAO contact occlusion.
- **Transparency and anti-aliasing:** weighted blended OIT with a voxel transmittance volume, and
  temporal anti-aliasing that follows moving instances and skinned meshes by motion vectors.
- **Volumetric fog:** froxels with energy-conserving integration, and media shaded analytically.
- **Ultra:** ray queries from compute against per-mesh bottom level structures built and compacted
  over frames and a top level structure made on the GPU each frame; ray-traced sun shadows with
  soft penumbras from the sun's disc.
- **Particles:** one GPU pool simulated in compute, drawn as billboards or splatted into the fog.
- **Water:** a bio-optical model for color and clarity, wave profiles after Water Surface Wavelets,
  a wave amplitude grid for shores and flow, and Snell's window under water.
- **Soft surfaces:** a scrolling deformation field and displaced patches near the camera, with
  glints from procedural facets.
