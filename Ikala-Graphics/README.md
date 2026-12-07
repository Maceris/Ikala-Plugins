# Ikala-Graphics

This plugin adds graphics functionality backed by LWJGL libraries.

See src/main/resources/licenses for licenses.

This README says what exists and how to use it. Why each part is built the way it is lives in the design notes
in [docs/design](docs/design/README.md).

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

### Immediate mode UI (IkGui)

`IkGui` is a Java port of [Dear ImGui](https://github.com/ocornut/imgui) (Omar Cornut, MIT), with
its API and behavior: windows, docking, tables, menus, popups, drag and drop, text input, plots and
the rest, plus `IkGuiDemo`. It draws through its own Vulkan stage with signed distance field
shapes and bindless textures. Use it for tools and debug views:

```java
public class MyWindow extends GuiWindow {
    public MyWindow() { super("My Window", 0); }

    @Override
    public void draw(int width, int height) {
        IkGui.begin(title, windowOpen, windowFlags);
        IkGui.text("Hello");
        IkGui.end();
    }
}

WindowManager windows = GraphicsManager.getWindowManager();
windows.addWindow(context, "my-window", new MyWindow());
windows.show("my-window"); // windows start hidden
```

Its behavior is checked against a port of the
[Dear ImGui test suite](https://github.com/ocornut/imgui_test_engine) (MIT); the test engine
itself isn't copied.

### Retained mode UI

Game UI is a tree of nodes on `Surface`s, laid out by a flexbox-style engine (rows, columns, grids,
overlays, scrolling, sizes that fit, grow or take a share) and drawn through IkGui. A UI can be
built three ways, all making the same nodes:

- **Java**, through `context.ui().surface(id)` and node builders.
- **YAML specs** (`context.ui().loadSpec(path)` then `open(spec, bindings)`): templates with
  parameters, imports, `{name}` bindings to live values, `@KEY` translations and `$token` theme
  references.
- **IkalaScript**, through `context.ui().scripts()`, for flat event scripts with `file#label` entry
  points.

Tools can show small scenes through preview views: `context.previews().create(width, height)` gives a
`PreviewView` with its own `Scene` (camera, lights, sky, exposure), models placed with `place`, and a texture
for `IkGui.image` or the retained `Image` node. The renderer draws one preview a frame on frames without the
world, after `requestFrames()`, and `capture(path)` saves one to PNG. Lights, debug shapes, level of detail
worlds and particles can be given to one preview, and a preview can show a g-buffer view or be supersampled.
See docs/design/Preview Views.md.

Node graphs are edited with `ui.graph.GraphEditor`: the caller registers node types and pin types
(`NodeTypes`, `PinTypes`) and the editor draws the graph on a `Canvas`, links pins by type (through a
conversion node where one is registered), selects, moves, copies, pastes and deletes, and undoes every
edit through `GraphHistory`. Reroutes, named reroutes, comment frames, collapsing, hidden pins,
comments, aligning, finding and a minimap come with the editor. `GraphFile` reads and writes graphs
as diff-friendly YAML. See docs/design/Graph Editor.md.

Tools use `Panel`s (`context.ui().panel(id, title)`, or `panel:` in place of `surface:` in a spec):
titled windows the user moves, resizes, docks and drags out of the main window, with the layout saved
in `gui.ini`. A `DockSpace` node (`type: dock-space` in specs) holds them, starting from a `DockLayout`
of splits and a center, and goes back to it on `resetLayout()`. Panels added to a layout later dock
where it says, even in a saved layout, and `bringToFront()` picks a panel's tab. Any node that
submits an item can have a tooltip, a context menu, a drag source and a drop target.

Themes (`loadTheme`, `useTheme`, `addStyles`) give tokens, variants and per-type defaults with
hovered, held, focused, selected and disabled states. Plugins add tools to the editor's menu with
`registerTool`. The `ui.automation` package drives UIs with real input from tests, finding nodes
by selectors. Nodes that draw things which aren't nodes, like a graph editor's pins and links, name
points with `points(...)` for steps to move, click and drag at; steps can also hold keys and read
tooltips.

A plugin's drawing that throws, such as an `Immediate` node's content, a `GuiWindow` or the
toolbar, doesn't end the frame or the editor: IkGui is unwound to where it was, the error is logged
once with the plugin's name, and what threw stops drawing (a surface or window is hidden until its
plugin shows it again, a toolbar is removed). Actions fired from the UI and posted changes were
already run this way.

### Scene rendering

- **Meshes and instances:** models are uploaded into a shared geometry arena and drawn by
  GPU-driven culling, resulting in a few indirect draws per pass regardless of object count.
- **Sections:** a plugin hands over flat arrays of placements, positions, rotations and the faces
  their neighbors hide (worked out with `Faces`), to be baked into a HLOD. Bakes run on workers,
  and a rebaked section keeps drawing its old bake until the new one is ready.
- **Soft surfaces:** a section can carry a `SurfaceLayer`, a height field over its columns for
  snow, sand or ash: each column's top and depth in the game's height steps, a material, an
  optional refill rate and whether stamps may press it, plus a ring of the neighbors' tops. It bakes
  into the section as flat tops with short side faces where a surface stands above its neighbor, so
  far levels of detail show it too. A surface belongs to the section of the block under it, so its
  top may stand past the section's top. A section holds one surface a column; a roof and the ground
  under it each have their own only when they are in different sections. Graphics knows nothing of
  snow: the game decides which columns hold a surface, how deep, and when it grows.
- **Prints:** `surfaces().stamp(SurfaceStamp.ellipse(...))` (or `capsule`, `box`, with an optional
  rim from `withRim`) presses a shape into the surfaces under it for a frame. The game sends its
  feet, bodies and wheels every frame they touch a surface; stamps aren't saved. Prints show only
  within about 32 m of the camera, where surfaces are drawn as displaced patches; farther out, and
  in far levels of detail and cached shadows, a surface is undisturbed, and prints that leave the
  64 m window around the camera are lost. A stamp presses only a surface whose span its height is
  within a quarter meter of, so a roof and the ground under it keep their own prints, never deeper
  than the surface; the deepest press stays, so where prints on a roof and under it share a column,
  only the deeper shows. Prints fill back in at `setRefillRate(material, metersPerSecond)` or a
  column's own rate, and none do until given one.
- **Rising surfaces:** when a column's top changes, `setBlendTime(material, seconds)` eases the
  drawn top to its new height, with prints rising in it at the same depth. Each change is a rebake
  of the section, so the game should batch its steps: one step over a region every few tens of
  seconds while it snows, not every column every few seconds.
- **Surface looks:** a `Material`'s `pressedTint`, `pressedSmoothing` and `pressedDepth` give
  packed snow its darker, bluer and smoother look, blended in by how deep a print is, and `glint`
  and `glintDensity` (facets a square meter) make the sun sparkle on it. Material YAML files and the
  material editor set them.

  ```java
  graphics.surfaces().setRefillRate(snow, 0.002f);
  graphics.surfaces().setBlendTime(snow, 4);
  graphics.surfaces().stamp(SurfaceStamp.ellipse(x, top, z, 0.14f, 0.06f, heading, 0.12f)
          .withRim(0.04f, 0.015f));
  ```
- **Level of detail:** `lods().fromSections()` makes a live LOD world that the plugin's sections
  feed as they bake. Far away, a section's opaque regions are drawn from simplified clusters instead
  of its own meshes. Built cells are cached on disk in the application's cache folder (see
  `lod-cache-folder`, `lod-cache-max-mb`), and compiled shaders beside them (`shader-cache-folder`).
- **Volume bricks:** past the volume distance (96 m), a section's cut out and see-through meshes,
  like leaves, glass and water, are drawn from a 16^3 voxel brick instead of meshes. Farther out,
  coarse bricks with 2 m or 4 m voxels each stand in for 8 or 64 sections, so foliage reaches the
  horizon at large view distances (`GraphicsSettings.coarseBricks`, on by default).
- **Lighting:** physically based, with a sun, sky light, point and spot lights, shadows,
  transparency and anti-aliasing (see below). `GraphicsSettings` holds the switches and budgets.
- **Fog and smoke:** the scene's `Fog` is height fog of a density, color (albedo), falloff, base
  height and anisotropy, optionally with the physical sky's haze so far land fades into the sky.
  Plugins place local media, like smoke, fog banks or steam, through `graphics.media()`: a
  `MediumVolume` is a box, sphere or cylinder with a soft edge, a density, albedo, emission,
  anisotropy, and noise drifting with the wind. `add()` returns a `MediumHandle` to `update()` or
  `remove()` it; a plugin's volumes are removed when it unloads, and a scene holds up to 256.

  ```java
  MediumHandle smoke = graphics.media().add(
          MediumVolume.of(MediumVolume.Shape.CYLINDER, chimneyTop, new Vector3f(1.5f, 6, 0))
                  .withNoise(2, 4, 0.7f, new Vector3f(0, 2, 0)));
  ```
- **Particles:** GPU particles for effects, weather and spray, which game logic never reads
  back. A `ParticleEffect` says what an emitter spawns and how its particles move, collide and
  look; build one in Java, or write it as a YAML file (`*.effect.yml`, see `ParticleEffectLoader`
  for every key) and load it with `graphics.particles().loadEffect()`, which reloads it when the
  file changes. `spawn()` places an emitter and returns an `EmitterHandle` to `move()`, `burst()`
  or `stop()`; a plugin's emitters and effects go when it unloads. For effects on moving things,
  as on a character's bones: a frame's spawns spread along the way the emitter moved (`teleport()`
  skips that); `moveLine(from, to)` spawns along a segment, sweeping between frames for weapon
  trails; `orient()` turns the spawn box and direction; and an effect's `follow` (0 to 1) carries
  its particles along with the emitter, its `inheritVelocity` gives them the emitter's velocity. `ParticleSamples` has a few to
  start from, and the asset workbench's particle viewer (its Particles button, or opening an
  effect file) shows one on a stage with walls, glass, a roof and fog, with time controls and a
  repeatable measurement.

  ```yaml
  rate: 20000
  lifetime: [1.6, 2]
  speed: [8, 10]
  direction: [0, -1, 0]
  size: 0.03
  color: [0.95, 0.97, 1, 1]
  collision: die
  spawnBox: [24, 16, 24]
  aroundCamera: true          # weather: the box follows the camera; none falls under cover
  stretch: 0.012              # streaks along the motion
  splashCount: 2
  splash:
    rate: 0
    lifetime: [0.2, 0.35]
    speed: [1, 2]
    acceleration: [0, -9.81, 0]
    size: 0.015
  ```
- **Water:** plugins place water as height-field tiles through `graphics.water()`: a `WaterTile`
  is a grid of up to 64 by 64 cells with the surface's height at each corner, which cells hold
  water, optionally the bottom's height, and a `WaterBody`, what the water holds: chlorophyll,
  dissolved organic matter and sediment, which set its color and clarity. Game water of blocks,
  levels and slopes is just heights. `add()` returns a `WaterHandle` to `update()` or `remove()`
  it; a plugin's tiles are removed when it unloads. A tile can flow (`withFlows`, a speed along x
  and z at each corner), and a `WaterBody` carries its wind (`withWind(speed, direction, fetch)`)
  and a swell from storms far away (`withSwell(new Swell(height, period, direction, spread))`).
  `disturb(position, radius, strength)` starts ripples, as a stone dropped in does, and
  `paintWaves(position, radius, direction, strength)` sets the wind's waves over a patch by hand for
  a frame, so painting along a path every frame sends waves along it.

  ```java
  WaterHandle pond = graphics.water().add(
          WaterTile.flat(corner, 1, 16, 16, 0.875f, WaterBody.ofChlorophyll(3)));
  ```
- **Debug views:** the Graphics Debug window shows frame timings, lights, LOD colorings, volume
  sources, G-buffer views and benchmark controls.
- **Debug labels:** `graphics.debug().label(new DebugLabel(point, text))` pins text to a point in
  the world for a frame, and `addLabel()` keeps it until removed. Labels are drawn by the GUI over
  the scene, centered where the point shows, the same size at any distance and never hidden, while
  the debug stage is in the pipeline. The sphere demo names its rows with them.

## Rendering techniques

What the renderer does and the work it builds on.

**Pipeline**

- Deferred shading into a G-buffer, linear HDR lighting, tone mapped once with
  [Khronos PBR Neutral](https://github.com/KhronosGroup/ToneMapping). Colors are authored in sRGB
  and decoded exactly: color textures load as `_SRGB` formats the GPU decodes and filters in linear
  light, data textures such as normal maps as `_UNORM`, and either can be switched while loaded.
- DDS textures load with their stored mip levels, block compressed (BC1 to BC7) as they are; their
  average colors, kept for distant drawing, come from a small level decoded on the CPU.
- Bindless textures and materials in storage buffers; one fixed set of global bindings.
- GPU-driven culling: a compute pass culls instances, sections and LOD clusters by frustum and
  two-phase Hi-Z occlusion against a depth pyramid, and writes indirect draws with counts.
- Normals and tangents packed as octahedral directions (Cigolle et al., *A Survey of Efficient
  Representations for Independent Unit Vectors*, JCGT 2014).

**Terrain sections**

- Faces hidden by neighbors are dropped by 16x16 coverage masks per face, by material class (opaque,
  cut out, translucent), before baking. Background: Lysenko, *Meshing in a Minecraft Game* (0fps,
  2012).
- Per-face material variants, chosen by the face's direction after rotation.

**Level of detail**

- A cluster DAG cut per frame by projected error, after Nanite (Karis, Stubbe and Wihlidal,
  *Nanite: A Deep Dive*, SIGGRAPH 2021) and batched multiresolution meshes (Ponchio, dissertation,
  2008). Clusters are grouped by a METIS-style graph partition (Karypis and Kumar 1998), and group
  borders are locked so levels never crack.
- A group's error is the two-sided distance between its output
  and its children, plus the children's largest, and spheres grow to hold the children's
  (Ponchio's saturation), so each cluster can decide on its own whether it is in the cut.
- Live worlds keep the DAG as an octree of region cells: a 64 m cell builds its own DAG with its
  boundary planes locked, a parent carries on from its children's top clusters, and a change
  rebuilds only its cell and those above it. Cell grids are offset differently at each level, so
  every area ends up under one root. Near the camera, a section whose newest bake the LOD doesn't
  show yet draws its own blocks until the rebuilt cells land.
- Simplification after Liu, Zhang and Yuksel, *Simplifying Textured Triangle Meshes in the Wild*
  (ACM TOG 44(6), 2025): edge collapses with quadric error (Garland and Heckbert 1997), virtual
  edges joining nearby parts, and correspondence to carry materials and attributes up the levels.
  Ideas also from [meshoptimizer](https://github.com/zeux/meshoptimizer) (Kapoulkine).
- Collapse costs weighted by how visible each face is from outside, from fixed hemisphere rays
  (Hoppe 1997), so hidden faces simplify freely.
- Exact planar merging of coplanar faces before building, with Delaunay flips to remove slivers.
- Textured meshes keep normals, tangents and texture coordinates across UV seams; textures are
  projected along each triangle's main axis.
- Far groups, once one texture repeat drops under the error threshold, blend their input's color,
  roughness, metallic and specular per vertex instead of keeping a material per triangle.
- Clusters are streamed on and off the GPU by distance, with a disk cache of built cells.

**Distant leaves, glass and water**

- Per-section voxel bricks in a 3D atlas, walked a voxel at a time (Amanatides and Woo, *A Fast
  Voxel Traversal Algorithm for Ray Tracing*, Eurographics 1987). Solid voxels draw as textured
  faces with a depth pass; see-through voxels go through the transparency volume.
- Surface samples spread by Roberts' R2 low-discrepancy sequence (2018).
- Hashed alpha testing past the first mips, so distant leaves keep their coverage (Wyman and McGuire,
  *Hashed Alpha Testing*, I3D 2017).
- Ideas for the brick format and volumetric shadows from Smolder (Mueller, SIGGRAPH 2026).
- Coverage volumes: parts finer than a group's resolution (far foliage, thin rods, scattered blocks)
  leave its triangles for a voxel volume of SGGX microflakes (Heitz et al. 2015), after Loubet and
  Neyret's hybrid mesh-volume LoDs (Eurographics 2017) and their isotropic self-shadowing (2018).
  Volumes small on screen draw as convex-hull shells whose coverage follows the view angle.
- Coarse bricks for far sections, downsampled from theirs: a coarse voxel is solid when at least half
  its voxels are, and otherwise holds their average extinction, which keeps the light a ray loses
  crossing it. Each level starts where its voxels project under the LOD's pixel threshold, with a
  margin at ring edges, and old bricks stay drawn until their replacements are in.

**Lighting and shadows**

- The Disney principled BRDF (Burley, *Physically-Based Shading at Disney*, SIGGRAPH 2012).
- Ambient specular by the split sum (Karis, *Real Shading in Unreal Engine 4*, SIGGRAPH 2013) with
  multiple-scattering compensation.
- Clustered light culling, 16x9x24 clusters (Olsson, Billeter and Assarsson, *Clustered Deferred
  and Forward Shading*, HPG 2012), each listing up to 256 lights. With
  `GraphicsSettings.lightCuts` (on by default) a cluster lists a lightcut of a light tree (Walter et
  al., *Lightcuts*, SIGGRAPH 2005) instead of every light that reaches it. `LightHierarchy` builds
  the tree on the CPU each frame: lights sorted along a Morton curve through their world positions,
  each group split where its lights' codes first differ (Karras, HPG 2012), so its shape doesn't
  change as the camera moves. Each group is also a merged light after the real ones, at its lights'
  center weighted by intensity, with their total intensity, so the light stage shades it like any
  other light. `light_cull.comp` starts from the whole tree and splits the group that could bring a
  cluster the most light, until the list is full or every merged group could bring at most
  `GraphicsSettings.lightCutError` (2%) of the cluster's light. Groups holding spotlights or lights
  with shadow maps always split. A visibility ray toward a merged light walks down its group to one
  of its lights, picked in proportion to how much each lights the point (stochastic lightcuts,
  Yuksel, *Stochastic Lightcuts*, HPG 2019), so walls between a group's lights still count. Below
  1,024 lights (`LightHierarchy.MIN_LIGHTS`) or with lightcuts off, every light is tested against
  every cluster, which is cheaper there and exact, and a cluster with more than 256 keeps the
  strongest.
- Cascaded sun shadows with PCF; the middle and far cascades are kept in place in the world and
  redrawn only where something changes.
- Colored shadows through glass and other see-through surfaces, and far glass and water voxels:
  each cascade has translucent maps at 1024^2 of the absorbance along each texel's line toward the
  sun, per color, and the power moments of its depths, from which the share in front of a point is
  bounded as in moment shadow mapping (Peters and Klein 2015, the 4 moment Hamburger bound), as
  Smolder does for volumetric shadows (Mueller, SIGGRAPH 2026). So a surface between two panes only
  takes the one in front. A pane passes what it doesn't cover and its color of what it does, as the
  camera sees a white light through it. Surfaces, fog, particles and the water all take it.
  `TranslucentShadowMath` has the math in Java, with tests; `GraphicsSettings.translucentShadows`
  turns it off.
- Point light shadows from a light tree: nearby lights share cube maps, within a per-frame budget.
- A top-down sky occlusion map dims ambient light under cover.
- An occupancy volume around the camera (which voxels hold something static) for ambient
  occlusion and for marching rays toward lights without shadow maps. Visibility is estimated as a
  ratio (Heitz, Hill and McGuire, *Combining Analytic Direct Illumination and Stochastic Shadows*,
  I3D 2018). With `GraphicsSettings.visibilitySampling` (on by default), a pixel with more lights
  than rays picks them in proportion to their light, at points spread evenly along their running
  sum from a blue noise offset, so every light is stopped by walls on average; a light with more
  than a point's share is traced once. Off, the strongest few march rays and the rest shine
  through. The sampled lights' light is then left out of the light stage and the
  noisy share of it that gets through is smoothed by `VisibilityFilter` (on with
  `GraphicsSettings.visibilityFilter`), after Schied et al., *Spatiotemporal Variance-Guided
  Filtering*, HPG 2017: a temporal pass keeps each pixel's mean and mean square over up to 32
  frames, reprojected by depth, then four edge-avoiding 3x3 a trous passes (taps 1 to 8 pixels
  apart) weigh neighbors by plane distance, normal and how noisy the share still is. The last pass
  adds the light times the share back into the scene color. History starts over where the sampled
  light doubles or halves, or where a sampled ray crosses a box whose surfaces changed in the last
  few frames (`OccupancyVolume.getChanges`); where lights that moved this frame give some of the
  sampled light, it keeps fewer frames, down to 3. The debug window's filter history view shows
  how much history each pixel holds and why it started over. About 0.35 ms at 1920 x 1017.
- A 64 x 64 blue noise tile (`BlueNoise` from the Random plugin, void-and-cluster) shifted by the
  golden ratio each frame, for the shaders' random choices (`blueNoise` in `lighting.glsl`).
- Contact ambient occlusion from the depth buffer for the creases the occupancy volume's 1 m voxels
  are too coarse for, such as where a terrace meets the riser above it: ground truth ambient
  occlusion (Jimenez et al., *Practical Real-Time Strategies for Accurate Indirect Occlusion*,
  SIGGRAPH 2016, laid out as in Intel's XeGTAO), 2 slices of 4 steps each way at half resolution
  out to `GraphicsSettings.contactAoRadius` (1 m), noise TAA averages, and a depth-aware upsample.
  Its multi-bounce fit multiplies into the material's occlusion, so it dims ambient and sky light
  and, through Lagarde's term, reflections. It multiplies with the occupancy AO: that one's first
  sample sits 1.5 m out, so they cover different distances. About 0.04 to 0.13 ms at 1920 x 1017.

**Transparency and anti-aliasing**

- Order-independent transparency weighted by a voxel transmittance volume (Drobot 2025), after
  weighted blended OIT (McGuire and Bavoil, JCGT 2013).
- Temporal anti-aliasing: Halton(2,3) jitter, depth-based reprojection, Catmull-Rom history, and
  variance clipping in YCoCg (Karis, *High Quality Temporal Supersampling*, SIGGRAPH 2014; Yang, Liu
  and Salvi, *A Survey of Temporal Antialiasing Techniques*, 2020). Depth rejection of history taps
  is from VRRT (Olejnik, SIGGRAPH 2026). Glass and water make history more reactive.

**Volumetric fog**

- Froxels of 16 px tiles by 128 log slices (Wronski, *Volumetric Fog*, SIGGRAPH 2014), lit by the
  sun through its cascades, the sky, and the clustered point and spot lights with their shadows,
  with a Henyey-Greenstein phase; jittered and blended with the last frame's volume.
- Energy-conserving front-to-back integration (Hillaire, *Physically Based and Unified Volumetric
  Rendering in Frostbite*, SIGGRAPH 2015). Opaque surfaces, the sky, translucent surfaces and volume
  bricks are each fogged at their own depth, so blending translucent layers over one another stays
  right.
- Media shade themselves analytically, without marching: sunlight is dimmed by each shape's chord
  toward the sun and the height fog's closed form, and sky light by how deep inside a volume a
  point is. Light scattered more than once follows Wrenninge's octaves (*Oz: The Great and
  Volumetric*, SIGGRAPH 2013), weighted by albedo and the volume's thickness. `FogMath` has the
  math in Java, with tests.

**Particles**

- One GPU pool with free and alive lists; each frame a compute pass moves every alive particle
  (closed-form motion under constant acceleration and linear drag), a splash pass spawns where
  particles hit the world, and an emission pass spawns each emitter's particles, all sized by
  indirect dispatches. Positions are kept relative to an anchor near the camera, so they stay
  precise anywhere in the world. `ParticleMath` has the math in Java, with tests.
- Billboards are drawn through the transparency passes, weighted by the voxel transmittance like
  any translucent surface, soft where they meet the opaque scene, fogged at their own depth, and
  stretched along their motion for streaks. Lit particles are lit once each, in compute, by the
  sun through its cascades, the sky, and the clustered lights with a Henyey-Greenstein phase.
- Volumetric particles are soft balls splatted into the fog's froxels instead, lit and shaded as
  fog, with their optical depth toward the sun and out to their edges in closed form, for broad
  thick smoke.
- An emitter's spawns spread over the frame along the way it moved and along its line, and its
  spawn box and direction turn with it. Effects that follow their emitter take a link, through
  which the simulation moves their particles by the emitter's move each frame.
- Collisions test the occupancy volume's finest voxels near the camera (baked sections); weather
  around the camera tests the sky occlusion map, so rain and snow stop on roofs, and splashes come
  from the hits.

**Water**

- Drawn over the lit scene and the sky before the transparency passes, with a copy of them and of
  their depth behind it, so glass, particles and fog in front blend over it, and it writes its own
  depth.
- What the water holds gives its absorption, scattering and backscattering at red, green and blue
  through the bio-optical model of Ma et al. 2016 (pure water from Pope and Fry 1997 and Morel 1974,
  phytoplankton from Prieur and Sathyendranath 1981, Mobley's case 1 particles, CDOM and sediment).
- The surface reflects the sky and the sun by Fresnel (GGX highlight). Under it, the bottom is
  dimmed along the view and along the light's way down; the column sends back its deep reflectance
  0.33 b_b / (a + b_b) (Gordon et al. 1975, Morel and Prieur 1977), reached with depth as in
  Maritorena, Morel and Gentili 1994; light leaving the water loses n^2 of its radiance. The air's
  fog the light stage put on the bottom is taken back off. Where tiles of different water meet,
  their optics blend over 8 m either side of the edge, and where tiles in different winds meet, so do
  their waves, with no step or crack at the shared edge. `WaterMath` has the math in Java, with
  tests.
- Wind waves from a `WaterBody`'s wind speed, direction and fetch: the JONSWAP spectrum
  (Pierson-Moskowitz on the open sea), spread as cos^2 about the wind, sampled into periodic 1D
  profiles that a compute pass refills each frame and the surface sums over 16 directions, after
  Water Surface Wavelets (Jeschke et al. 2018). Vertices rise and fall with the waves of 4 m and
  longer; normals come from the profile layer whose shortest waves a pixel can still show, and the
  slopes of the waves left out become roughness (Bruneton, Neyret and Holzschuch 2010), so far water
  doesn't shimmer. Each tile's fetch is limited by its own size, so a pool gets a pool's waves.
  Tiles the observer can't see aren't drawn, and open water far away is drawn with coarser cells
  (2 to 16 m) from the same vertices, the finer tile's edge folded onto the coarser one's, so a
  sea a few kilometers across stays cheap. Waves from 85 to 640 m long have their own 1280 m profiles, so a gale's sea reaches its full
  height. A swell is a narrow JONSWAP spectrum of 8 to 20 s periods spread a few degrees about its
  way, in profiles of its own; the wave grid leaves it alone.
  `WaveMath` has the math in Java, with tests.
- Choppy crests: the vertices also move sideways with the waves (Tessendorf 2001), and the normals
  follow through the inverse Jacobian. Whitecaps cover the share Monahan's measurements give for
  the wind (2.95e-6 U^3.52), drawn per pixel where the Jacobian folds; foam left by breaking crests
  lasts a few seconds in the grid below, carried by the current, as in War Thunder's ocean
  (Tcheblokov 2015).
- A wave amplitude grid around the camera (128 m at 1 m, 16 directions) carries how strong the
  wind's waves are going each way, after Water Surface Wavelets: blocked and reflected by shores,
  built back by the wind behind them, slowed to sqrt(g h) in shallow water and carried along by the
  water's flow, as in the 2023 extension to flowing water. Swell keeps going past the wind that made
  it. The ripples disturbances start leave as rings, reflect and die away. `WaveletMath` has the
  math in Java, with tests.
- Waves calm in shallow water and over the last two cells before land or a step to another level.
  Where the water ends, its sides go down to the bottom, or to lower water, as solid volumes seen
  through and refracting, with streaks of foam where it falls; the water it falls into churns into
  foam and ripples (`WaterMesh`, with tests).
- Under water, the view up shows Snell's window, with total internal reflection of the water's own
  glow past it, and the fog volume fills with the water's medium per color, so things fade toward
  the water's color with distance. Glass, particles and fog behind the water are drawn before it
  and seen through it; those in front, after it.
- Whatever is under water is lit through it, from any view: the light stage dims the sun along its
  refracted way down by the water's extinction, and the sky's light by its diffuse fading,
  (a + b_b) / 0.8 per meter; the surface then takes off only the view's way through the water.
- Spray and splashes through the particles: the wave grid's step records where crests break, where
  falling water lands and where the water is disturbed, and the next frame's splash pass throws up
  the water's effects there: spray, mist and droplets (`WaterEffects`, which
  `graphics.water().setEffects()` replaces). Particles that collide stop at the water's surface, and
  rain splashes there. The grid keeps how hard it rains on each cell from the drops that land, so
  only water out in the rain gets rings: procedural rings spreading at 0.23 m/s near the camera,
  and roughness where they are too small for a pixel.

**Soft surfaces**

- Stamps press into a field of 2048 by 2048 texels over 64 m around the camera, 3 cm each, in a
  storage buffer that scrolls with the camera and clears only what comes into view. A texel keeps
  its press depth and the height of the surface it pressed, written with `atomicMax`, so the deepest
  press wins whatever the order. A compute pass refills every pressed texel at its surface's rate
  from a column table the sections feed, and skips everything until something is pressed.
- Near the camera, pressable tops are drawn as patches without vertex buffers, in rings of 32, 16
  and 8 quads a column, each edge following its coarser neighbor so nothing cracks, displaced by
  the field and lit with normals from its bilinear slope. The flat baked tops they replace are
  hidden there, and the near sun cascade draws the patches, so prints shade themselves.
- A top easing to a new height keeps its offset in the column table, which patches and baked tops
  share at column corners.
- Glints are part of the sun's highlight: each world-fixed cell about a pixel wide holds a random
  count of facets facing the half vector, drawn from the material's facet density, divided by the
  count expected, so they average out to the smooth highlight. Background: Zirr and Kaplanyan,
  *Real-time Rendering of Procedural Multiscale Materials* (I3D 2016).

**Planned**: stochastic lightcuts for light visibility (Yuksel 2019).

## Graphics Manager

The `GraphicsManager` class provides utilities for managing graphical 
windows.


**Icon**

The icon defaults to `textures/game_icon.png`, but can be changed in the configuration.

**Filters**

The filter stage is optional (`RenderConfig.builder(config).withFilter()`). It runs one full-screen
fragment shader over the lit scene before the UI is drawn. The Graphics Debug window's filter view
picks which shader runs:

- *Default*, which copies the scene unchanged;
- debug views of one G-buffer texture: *Base color*, *Normals*, *Tangents*, *Material index* or
  *Depth*;
- *All (split)*, every G-buffer texture side by side.

Picking a debug view turns the stage on if it was off. The shaders are in `shaders/filters`, and
`default.frag` lists the inputs every filter gets: the lit scene as `screenTexture`, the camera's
matrices, the screen size, and the G-buffer textures' bindless slots. There is no API yet for a
plugin to add its own filter, and the `filters-folder` config entry isn't read.

## Gate benchmark

The gate benchmark measures how long the renderer takes to draw a made-up world at a view distance.
It builds a deterministic synthetic terrain out to a radius, bakes every section with something in it,
waits for everything to be on the GPU, then turns the camera once around while recording how long each
frame takes on the GPU (from timestamps around each render stage) and on the CPU. It passes if the GPU's
95th percentile frame is within 8 ms. With `-Dikala.benchmark.gate=true` it also checks level of detail
cuts for cracks from several views, times edits until they are drawn, and reloads the world from the
level of detail cache.

It can be run from the Benchmark section of the Graphics Debug window, or from the command line.

Ready-made runs, `GateBenchmark.PRESETS`, pair a world with its scene options and places to look
from, and keep the world to look around in once measured; the asset editor's main menu lists them
under Benchmarks, and `GateBenchmark.start(preset)` opens one. There is one per landscape, with
every feature in it, and two worst cases:
- *Island*: the sea with wind waves and a figure eight path offshore, the stepped fountain, a glass
  wall with smoke behind it, and a glass dome on the sea floor; views of the shore, the fountain,
  the glass and water, the figure eight and under the sea. The sea reaches 512 m each way.
- *Rough sea*: the island in a gale, 15 m/s with a 2 m, 13 s swell, green water along its coast
  blending into the open sea, which reaches a kilometer each way; views offshore, from above and by
  the coast.
- *Hills*: hills with trees, huts with glass, lakes as water tiles and caves, under a hazy physical
  sky; views from above, from the middle, over a lake and by the huts. *Hills, streaming* is the
  same out to 512 m with level of detail, generated around the camera as it moves: sections and lake
  tiles coming within the view distance are composed nearest first, and those 2 sections past it
  removed, so the camera can fly anywhere and the world is built the way a game streams it.
- *Caves*, and the worst cases *Glass* (transparency) and *Jumble* (culling and level of detail on
  real shapes).

Weather, particle effects, the water body, fog, haze and the sky are changed from the debug window
while the world is kept, see below, or as startup properties for timing: for every water feature at
once, run the island with `.wind=12,30`, `.loopWaves=6`, `.ripples=0,40,1,0.05,1` and
`.weather=rain`, and add `.turnAt=0,-3,72` to time it from under the sea, by the glass dome.

**Command line options**

These are Java system properties, given before `-jar`:

| Option | Default | What it does |
| --- | --- | --- |
| `-Dikala.benchmark=<recipe>` | not set | Runs the benchmark at startup. `<recipe>` is the world: `TERRAIN` (hills, caves, plants and trees, tuned to the expected load), `CHECKERBOARD` (a block in every other cell, the worst case for face culling), `CAVES` (rock full of caves under a solid roof, the worst case for occlusion) `GLASS` (walls of clear and tinted glass every few blocks, the worst case for transparency), `ISLAND` (a small hilly island in a wide sea, its water drawn as water tiles; see `.waterBody`) or `JUMBLE` (the hills, their top six blocks an even mix of cubes, slabs, stairs of every shape and facing, glass panes, lecterns and chests, the worst case for face culling and level of detail on real shapes). |
| `-Dikala.benchmark.radius=<sections>` | `12` | The view distance, in 16-block sections. |
| `-Dikala.benchmark.lights=<count>` | `0` | Scatters this many torches (point lights reaching 10 m) over the ground, the same ones every run, to measure many lights. |
| `-Dikala.benchmark.lod=true` | `false` | Draws far sections through level of detail, built live from the sections, and frees their own opaque meshes on the GPU. Without it every section's meshes stay on the GPU, which dense worlds like `JUMBLE` outgrow past a small radius (the run fails with sections that didn't fit in the baked geometry buffers). |
| `-Dikala.benchmark.average=<true or false>` | `true` | With level of detail, whether far groups blend their materials' looks per vertex. |
| `-Dikala.benchmark.keep=true` | `false` | Keeps the world once the run finishes, so you can fly around it, and hides plugin menus that would cover it. Without this, the app closes when the run finishes. |
| `-Dikala.benchmark.gate=true` | `false` | Runs the full gate after measuring: crack checks, timed edits and a reload from the cache. |
| `-Dikala.benchmark.walk=<m/s>` | `0` | Walks the camera along x while it turns, at this speed, to measure streaming. |
| `-Dikala.benchmark.stream=true` | `false` | Streams the world around the camera once the first one is drawn, as *Hills, streaming* does; with `.walk` and `.seconds` the camera flies past what was first laid out, and the log shows every 2 s how far behind composing and baking are. |
| `-Dikala.benchmark.cracks=<views>` | `4` | With the gate, checks only the first this many views for cracks, 0 to skip them; each takes minutes at a large radius. |
| `-Dikala.benchmark.editCracks=false` | `true` | With the gate, skips the crack check over the edits; the edits are still made and timed. A run that checks nothing reports "Cracks: not checked". |
| `-Dikala.benchmark.coarseBricks=false` | `true` | Turns coarse volume bricks off, for comparing. |
| `-Dikala.benchmark.translucentShadows=false` | `true` | Turns shadows through glass and other see-through surfaces off, for comparing. |
| `-Dikala.benchmark.contactAo=false` | `true` | Turns contact ambient occlusion off, for comparing. |
| `-Dikala.benchmark.contactAoView=true` | `false` | Shows contact ambient occlusion alone, white where nothing nearby is in the way. |
| `-Dikala.benchmark.visibilitySampling=false` | `true` | Traces the strongest few lights without a shadow map and lets the rest shine through, instead of picking which march occupancy rays at random, in proportion to their light. `.raysPerPixel=<n>` sets how many rays, and `.rayView=true` shows the share of their light that gets through, filtered. `.visibilityFilter=false` leaves it noisy, and `.visibilityHistoryView=true` shows the filter's history. |
| `-Dikala.benchmark.lightColors=random` | torch orange | Gives the scattered torches (`.lights`) and the grid's random colors, from their own seed so the torches stay where they are. |
| `-Dikala.benchmark.torchGrid=<spacing>` | off | Puts a torch over every column this many blocks apart within the radius, up to 64,512, to stress dense lights. |
| `-Dikala.benchmark.lightCuts=false` | `true` | Tests every light against every cluster instead of listing lightcuts. `.lightCutError=<share>` sets the share of a cluster's light a merged group may bring (default `0.02`). |
| `-Dikala.benchmark.hutWall=true` | off | Puts a row of torches inside the east wall of the hut nearest the origin (or `x,z`) and another just outside it, to check light through walls. `.movingTorch=<seconds>` adds a torch walking along the west wall and back over that time. |
| `-Dikala.benchmark.fog=<density>[,<falloff>,<base>,<anisotropy>]` | not set | Turns the scene's fog on with this density (per meter) and, optionally, height falloff (per meter), base height and anisotropy. |
| `-Dikala.benchmark.haze=true` | `false` | Adds the physical sky's haze to the fog; it only shows with a physical sky (`-Dikala.benchmark.physicalSky=true`). |
| `-Dikala.benchmark.smoke=<x>,<y>,<z>` | not set | Places test media there: a column of white smoke drifting up, a glowing orange sphere 25 m along -x and a fog bank in front. |
| `-Dikala.benchmark.particles=<x>,<y>,<z>` | not set | Places test particle emitters: a fountain there, sparks 6 m along x, smoke puffs 6 m along -x, thick smoke drawn in the fog volume 8 m along -z and a fire 6 m along z. |
| `-Dikala.benchmark.fxTest=<x>,<y>,<z>` | not set | Places emitters moving as a character's effects do, round a point 1.5 m over that one: a blade swung at about 20 m/s at its tip leaving a trail swept along its line, sparks thrown off its tip with its velocity, an aura whose motes go along with it, and a bar of particles spinning in place. |
| `-Dikala.benchmark.weather=<rain or snow>` | not set | Makes it rain or snow around the camera, stopped by roofs and the ground. |
| `-Dikala.benchmark.waterBody=<ocean, green or muddy>` | `ocean` | What the `ISLAND` recipe's sea holds: clear ocean, a green lake's phytoplankton, or a muddy river's sediment, each with its own wind. |
| `-Dikala.benchmark.wind=<m/s>[,<degrees>[,<fetch>]]` | the body's | The `ISLAND` recipe's sea's wind: its speed 10 m up, the way it blows in degrees from +x toward +z, and how far it has blown over the water in meters (the open sea if not given). 0 for still water. |
| `-Dikala.benchmark.current=<m/s>[,<degrees>]` | not set | Makes the `ISLAND` recipe's sea flow this fast, the way given in degrees from +x toward +z. |
| `-Dikala.benchmark.loop=<circle or infinity>` | not set | Makes the sea off the `ISLAND` recipe's island flow round a circle or a figure eight, to watch waves and ripples carried round bends. |
| `-Dikala.benchmark.loopSpeed=<m/s>` | `1` | How fast the loop flows in its middle; it slows to nothing at its edges, and a negative speed runs it the other way round. |
| `-Dikala.benchmark.loopWaves=<share>` | `0` | Paints waves going along the loop every frame, as tall as this share of the wind's own; 0 for none. |
| `-Dikala.benchmark.fountain=true` | `false` | Adds stepped stone pools to the `ISLAND` recipe's island, water falling off every side of each into the next. |
| `-Dikala.benchmark.glassTest=true` | `false` | Adds a glass wall to the `ISLAND` recipe's island in front of the fountain, a column of smoke behind it and a glass dome on the sea floor, for glass, smoke and water seen through one another. |
| `-Dikala.benchmark.turnAt=<x>,<y>,<z>` | over the middle | Where the camera turns while measuring, as under the sea. |
| `-Dikala.benchmark.swell=<m>,<s>[,<deg>[,<deg>]]` | none | A swell on the sea: height, period, the way it travels and its spread (11 degrees). |
| `-Dikala.benchmark.mixedWater=ocean\|green\|muddy` | none | Every other tile of the `ISLAND` sea holds this water instead, a checkerboard, to see waters blend where they meet. |
| `-Dikala.benchmark.mixedWind=<m/s>[,<degrees>[,<fetch>]]` | none | Every other tile of the `ISLAND` sea in this wind instead, a checkerboard, to see winds meet. |
| `-Dikala.benchmark.surface=<meters>` | none | Snow that deep on every full block with an empty cell above, the highest in each section's columns, as a soft surface layer. |
| `-Dikala.benchmark.stampTest=<x>,<y>,<z>[;<x>,<y>,<z>...]` | none | Presses prints into the surfaces around each point at the height they meet it: a walker's feet on a 4 m circle, a sled's track on a 7 m one, and a crate in the middle. `.refill=<m/s>` (0.002) sets how fast they fill back in. |
| `-Dikala.benchmark.walkFeet=true` | `false` | With `.walk` and `.surface`, a walker's feet press into the surface under the walking camera, a stride apart on alternating sides of its way. |
| `-Dikala.benchmark.roofTest=<x>,<y>,<z>` | none | Lays a plank roof at block y, 13 blocks square about x and z, on pillars at its corners. A roof a section above the ground has its own snow over the ground's, to test stacked surfaces with `.stampTest` points on it and under it. |
| `-Dikala.benchmark.snowRise=<s>[,<blend s>[,<steps>]]` | none | That many seconds after every section is drawn, the `.surface` snow grows that many steps deeper (one), easing up over the blend time. |
| `-Dikala.benchmark.deformShot=<file.png>` | none | Saves the deformation field when the run finishes: red for press depth, green for rims, blue for which surface was pressed. |
| `-Dikala.benchmark.seaReach=<meters>` | the view distance | How far the `ISLAND` sea reaches from the middle, past the land's view distance. |
| `-Dikala.benchmark.coastWater=ocean\|green\|muddy` | none | The `ISLAND` sea's tiles touching the island, and those around them, hold this water. |
| `-Dikala.benchmark.shot=<file.png>` | none | Saves the frame measuring starts on, without the window in front. |
| `-Dikala.benchmark.shotEnd=<file.png>` | none | Saves the first frame after measuring stops, the camera where the turn left it. |
| `-Dikala.benchmark.view=<x>,<y>,<z>,<pitch>,<yaw>` | not set | Places the camera there once the world is loaded, its pitch and yaw in radians. |
| `-Dikala.benchmark.ripples=<x>,<z>,<radius>,<strength>,<seconds>` | not set | Disturbs the water at x, z every so many seconds, its ripples starting that high in meters over that radius, to watch them spread and reflect off shores. |
| `-Dikala.benchmark.water=<x>,<y>,<z>` | not set | Places test water tiles with a corner there, on the ground at y: a 3 by 3 grid of 6 m tiles 12 m apart (between the `HUTS` recipe's huts at 9,1,9), clear ocean, green and muddy water along z, 0.5, 2 and 6 m deep along x. |
| `-Dikala.vulkan.validation=false` | `true` | Not a benchmark option: runs without the Vulkan validation layers. Their checks can cost milliseconds of CPU a frame, so time the CPU without them, and keep them for correctness runs. |

For example, from the asset editor's folder:

```sh
java -Dikala.benchmark=TERRAIN -Dikala.benchmark.radius=12 -jar Ikala-Core-0.6.0.jar
```

**Results**

Results are logged and shown in the Graphics Debug window. Each report has:
- the world, radius, light count, seed and resolution;
- the load: sections in range, sections with content, placements and triangles;
- the average, 95th percentile and worst time for the whole GPU frame, the CPU, and each render stage;
- whether it passed.

**In the Graphics Debug window**

- **Frame timing** shows each render stage's GPU time and the CPU time, over the last 120 frames, at any
  time. *Wait* is how long a frame waits for its fence and swapchain image before recording (where vsync
  and a GPU running behind show), and *Between frames* is the rest of the main loop.
- **Lights** shows how many lights there are, how they were sorted into clusters (the busiest cluster, and
  how many filled their list), a *Lightcuts* toggle, and a *Cluster heat map* that tints each pixel by how
  many lights or merged groups its cluster lists.
- **Benchmark** picks the recipe, radius and number of lights, and has Run and Stop buttons.
  - *Keep world* leaves the finished world in place, and *Remove world* takes it away.
  - *Hide plugin UI* hides plugin menus so the scene behind them can be seen.
  - On the `ISLAND` recipe, *Flowing path* picks a loop for the sea, and while a run is going, the
    *Water* sliders change the wind, the sea's current, and the loop's flow and painted waves.
  - While a world is kept, *View* jumps to the run's places to look from, *Weather* makes it rain
    or snow, *Particle effects* puts a fountain, sparks, smoke and a fire in front of the camera, and
    *Water body* changes what the sea or lakes hold. Fog, haze and the sky are under Scene
    Controls.
