# Scene features

How plugins put things in the scene and what each feature does and doesn't do. Everything here
goes through a plugin's `GraphicsContext` (see the [README](../README.md)). How each is drawn is in
[Rendering Techniques](Rendering%20Techniques.md), and why in the [design notes](design/README.md).

## Meshes and instances

Models are uploaded into a shared geometry arena and drawn by
GPU-driven culling, resulting in a few indirect draws per pass regardless of object count.

## Sections

A plugin hands over flat arrays of placements, positions, rotations and the faces
their neighbors hide (worked out with `Faces`), to be baked into a HLOD. Bakes run on workers,
and a rebaked section keeps drawing its old bake until the new one is ready.

## Soft surfaces

A section can carry a `SurfaceLayer`, a height field over its columns for
snow, sand or ash: each column's top and depth in the game's height steps, a material, an
optional refill rate and whether stamps may press it, plus a ring of the neighbors' tops. It bakes
into the section as flat tops with short side faces where a surface stands above its neighbor, so
far levels of detail show it too. A surface belongs to the section of the block under it, so its
top may stand past the section's top. A section holds one surface a column; a roof and the ground
under it each have their own only when they are in different sections. Graphics knows nothing of
snow: the game decides which columns hold a surface, how deep, and when it grows.

### Prints

`surfaces().stamp(SurfaceStamp.ellipse(...))` (or `capsule`, `box`, with an optional
rim from `withRim`) presses a shape into the surfaces under it for a frame. The game sends its
feet, bodies and wheels every frame they touch a surface; stamps aren't saved. Prints show only
within about 32 m of the camera, where surfaces are drawn as displaced patches; farther out, and
in far levels of detail and cached shadows, a surface is undisturbed, and prints that leave the
64 m window around the camera are lost. A stamp presses only a surface whose span its height is
within a quarter meter of, so a roof and the ground under it keep their own prints, never deeper
than the surface; the deepest press stays, so where prints on a roof and under it share a column,
only the deeper shows. Prints fill back in at `setRefillRate(material, metersPerSecond)` or a
column's own rate, and none do until given one.

### Rising surfaces

When a column's top changes, `setBlendTime(material, seconds)` eases the
drawn top to its new height, with prints rising in it at the same depth. Each change is a rebake
of the section, so the game should batch its steps: one step over a region every few tens of
seconds while it snows, not every column every few seconds.

### Surface looks

A `Material`'s `pressedTint`, `pressedSmoothing` and `pressedDepth` give
packed snow its darker, bluer and smoother look, blended in by how deep a print is, and `glint`
and `glintDensity` (facets a square meter) make the sun sparkle on it. Material YAML files and the
material editor set them.

A `Material`'s `sheen` is a soft glow at grazing angles, for cloth such as velvet, and `fiber`
lights it as fibers such as fur lying along the mesh's tangent: the base color is the fibers'
color, the roughness how wide their highlights are along them, the specular how strong the
reflected highlight is (0.5 the usual), and the subsurface how much of the light scatters between
fibers, 0 for a lone strand's look to 1 for a soft, even coat.

A `Material` with a `furLength` above 0, in meters, grows fur over the mesh, lit as fibers. The
`furDensity` is how many strands grow across the width of its texture, the `furThickness` a
strand's width at its root against the space between strands, the `furLean` how far strands lean
along the comb at their tips against their length, and the `furRootTint` how much darker a
strand's color is at its root. The optional `fur` texture, linear, gives the fur's length against
`furLength` in red, how much of the skin grows strands in green, and the comb's direction in
texture coordinates in blue and alpha (0.5 none); without it strands lean along the tangent. Fur
casts the shadow of the mesh under it, not of its strands. Models drawn from a list, such as
animated ones, get no fur; skinned meshes do. A `SkinnedPart`'s `withFurScales` scales its fur's
length per joint of the skeleton, 0 to 1, blended by the skin weights, so clothing over some bones
presses the fur there down while the rest keeps its full length.

```java
graphics.surfaces().setRefillRate(snow, 0.002f);
graphics.surfaces().setBlendTime(snow, 4);
graphics.surfaces().stamp(SurfaceStamp.ellipse(x, top, z, 0.14f, 0.06f, heading, 0.12f)
        .withRim(0.04f, 0.015f));
```

## Level of detail

`lods().fromSections()` makes a live LOD world that the plugin's sections
feed as they bake. Far away, a section's opaque regions are drawn from simplified clusters instead
of its own meshes. Built cells are cached on disk in the application's cache folder (see
`lod-cache-folder`, `lod-cache-max-mb`), and compiled shaders beside them (`shader-cache-folder`).

## Volume bricks

Past the volume distance (96 m), a section's cut out and see-through meshes,
like leaves, glass and water, are drawn from a 16^3 voxel brick instead of meshes. Farther out,
coarse bricks with 2 m or 4 m voxels each stand in for 8 or 64 sections, so foliage reaches the
horizon at large view distances (`GraphicsSettings.coarseBricks`, on by default).

## Lighting

Physically based, with a sun, sky light, point and spot lights, shadows, transparency and
anti-aliasing (see [Rendering Techniques](Rendering%20Techniques.md)). Lights come from `lights()`
with color, intensity, range, cone and whether they cast shadows. `GraphicsSettings` holds the
switches and budgets; the main ones, all on by default:

| Setting | What it does |
| --- | --- |
| `lightCuts`, `lightCutError` | From 1,024 lights, clusters list a cut of a light tree; a merged group may bring at most this share (0.02) of a cluster's light. Fewer lights are each tested, and a cluster keeps its 256 strongest. |
| `pointShadowBudget` | The most point light cube shadow maps a frame (8), each shared by one light or a tight group of lights. |
| `occupancyLightRays`, `occupancyRaysPerPixel` | Lights without shadow maps are stopped by walls through rays marched in the occupancy volume (8 a pixel). |
| `visibilitySampling`, `visibilityFilter` | Those rays go to lights picked in proportion to their light, and the noisy result is filtered; off, the strongest few are traced and the rest shine through. |
| `translucentShadows` | Colored shadows through glass and other see-through surfaces. |
| `occupancyAo`, `contactAo`, `contactAoRadius` | Ambient occlusion from the occupancy volume, and from the depth buffer out to 1 m. |
| `skyOcclusion` | Dims ambient light where something stands above, so caves and rooms aren't lit like open ground. |
| `taa` | Temporal anti-aliasing. |
| `motionVectors` | TAA and the visibility filter follow moving instances and skinned meshes; off, they follow the camera alone, for comparing. |

## Fog and smoke

The scene's `Fog` is height fog of a density, color (albedo), falloff, base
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

## Particles

GPU particles for effects, weather and spray, which game logic never reads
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

## Water

Plugins place water as height-field tiles through `graphics.water()`: a `WaterTile`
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

## Debug views

The Graphics Debug window shows frame timings, lights, LOD colorings, volume
sources, G-buffer views and benchmark controls; see
[Gate Benchmark](Gate%20Benchmark.md#in-the-graphics-debug-window).

## Debug labels

`graphics.debug().label(new DebugLabel(point, text))` pins text to a point in
the world for a frame, and `addLabel()` keeps it until removed. Labels are drawn by the GUI over
the scene, centered where the point shows, the same size at any distance and never hidden, while
the debug stage is in the pipeline. The sphere demo names its rows with them.

## Graphics Manager

The `GraphicsManager` class provides utilities for managing graphical windows.

### Icon

The icon defaults to `textures/game_icon.png`, but can be changed in the configuration.

### Filters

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
