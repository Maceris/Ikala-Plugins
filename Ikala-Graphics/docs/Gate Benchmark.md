# Gate benchmark

The gate benchmark measures how long the renderer takes to draw a made-up world at a view distance.
It builds a deterministic synthetic terrain out to a radius, bakes every section with something in it,
waits for everything to be on the GPU, then turns the camera once around while recording how long each
frame takes on the GPU (from timestamps around each render stage) and on the CPU. It passes if the GPU's
95th percentile frame is within 8 ms. With `-Dikala.benchmark.gate=true` it also checks level of detail
cuts for cracks from several views, times edits until they are drawn, and reloads the world from the
level of detail cache.

It can be run from the Benchmark section of the Graphics Debug window, or from the command line.

Ready-made runs, `GatePresets.PRESETS`, pair a world with its scene options and places to look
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

The *Traced* runs measure Ultra's path tracing one effect at a time, each with the camera held still
so runs compare frame for frame, and a fixed exposure where the light is dim. They draw at Ultra,
and put the quality back when their world goes; `-Dikala.benchmark.quality=high` runs one at High
instead, to compare.
- *Traced: bounce light* (`rt-bounce`): a closed stone room lit only by the sun through a hole in
  its roof (`.room=bounce`). All but one patch of floor is lit by light bouncing off it, the far
  corners by two bounces or more, so it measures the traced diffuse light and the radiance cache.
- *Traced: glowing blocks* (`rt-lamps`): the same room closed, at night, lit only by two glowing
  lamp blocks and no lights (`.room=lamps`): light from emissive surfaces alone.
- *Traced: many lights* (`rt-lights`): huts at night under a torch every 6 blocks, each light
  shadowed by rays where it is sampled.
- *Traced: fog and smoke* (`rt-media`): huts in fog under a low sun, with the test smoke, glowing
  sphere and fog bank (`.smoke`).
- *Traced: dense smoke* (`rt-smoke`): a square of thick smoke emitters among the huts under a low
  sun (`.denseSmoke`), thousands of overlapping balls of smoke, which rays cross through the media
  grid.
- *Traced: reflections* (`rt-mirrors`): the shading test's tori, mirror smooth to rough, with the
  test water tiles behind them.
- *Traced: far level of detail* (`rt-far`): the hills out to 512 m with level of detail under a low
  sun, so far hills shade each other by rays through their level of detail.
- *Clouds* (`clouds`): the same hills under a half covered sky (`.clouds=0.5`), the clouds' shadows on
  the slopes. Not traced on its own: add `-Dikala.benchmark.quality=ultra` to see them in Ultra.

Skinned characters have no traced run yet: the gate's worlds hold none.

Weather, particle effects, the water body, fog, haze and the sky are changed from the debug window
while the world is kept, see below, or as startup properties for timing: for every water feature at
once, run the island with `.wind=12,30`, `.loopWaves=6`, `.ripples=0,40,1,0.05,1` and
`.weather=rain`, and add `.turnAt=0,-3,72` to time it from under the sea, by the glass dome.

## Command line options

These are Java system properties, given before `-jar`:

| Option | Default | What it does |
| --- | --- | --- |
| `-Dikala.benchmark=<recipe>` | not set | Runs the benchmark at startup. `<recipe>` is the world: `TERRAIN` (hills, caves, plants and trees, tuned to the expected load), `CHECKERBOARD` (a block in every other cell, the worst case for face culling), `CAVES` (rock full of caves under a solid roof, the worst case for occlusion) `GLASS` (walls of clear and tinted glass every few blocks, the worst case for transparency), `ISLAND` (a small hilly island in a wide sea, its water drawn as water tiles; see `.waterBody`) or `JUMBLE` (the hills, their top six blocks an even mix of cubes, slabs, stairs of every shape and facing, glass panes, lecterns and chests, the worst case for face culling and level of detail on real shapes). |
| `-Dikala.benchmark.preset=<id>` | not set | Runs a ready-made run at startup, by its id (`island`, `rt-bounce` and so on), when no recipe is named. Other options still apply; `.keep=true` keeps its world. |
| `-Dikala.benchmark.room=<bounce or lamps>` | not set | In the `HUTS` recipe, clears the huts near the origin and lays a closed stone room 13 blocks square inside and 5 high, with a plank floor and roof: `bounce` opens a hole 3 blocks square in its roof, so the sun lights a patch of floor in the middle; `lamps` puts glowing lamp blocks in the middle of its ceiling and in a corner of its floor. The camera's corner is `.turnAt=-5,3,5 .heading=40 .pitch=12`. |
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
| `-Dikala.benchmark.bloom=false` | `true` | Turns bloom off: no glow around what is much brighter than its surroundings. |
| `-Dikala.benchmark.bloomStrength=<0..1>` | `0.04` | How much of the blurred image bloom blends in. |
| `-Dikala.benchmark.translucentShadows=false` | `true` | Turns shadows through glass and other see-through surfaces off, for comparing. |
| `-Dikala.benchmark.contactAo=false` | `true` | Turns contact ambient occlusion off, for comparing. |
| `-Dikala.benchmark.contactAoView=true` | `false` | Shows contact ambient occlusion alone, white where nothing nearby is in the way. |
| `-Dikala.benchmark.visibilitySampling=false` | `true` | Traces the strongest few lights without a shadow map and lets the rest shine through, instead of picking which march occupancy rays at random, in proportion to their light. `.raysPerPixel=<n>` sets how many rays, and `.rayView=true` shows the share of their light that gets through, filtered. `.visibilityFilter=false` leaves it noisy, and `.visibilityHistoryView=true` shows the filter's history. |
| `-Dikala.benchmark.lightColors=random` | torch orange | Gives the scattered torches (`.lights`) and the grid's random colors, from their own seed so the torches stay where they are. |
| `-Dikala.benchmark.torchGrid=<spacing>` | off | Puts a torch over every column this many blocks apart within the radius, up to 64,512, to stress dense lights. |
| `-Dikala.benchmark.lightCuts=false` | `true` | Tests every light against every cluster instead of listing lightcuts. `.lightCutError=<share>` sets the share of a cluster's light a merged group may bring (default `0.02`). |
| `-Dikala.benchmark.leakTest=true` | off | Closes the hut nearest the origin (or `x,z`) with a plank roof, puts a torch without a shadow map 0.3 m outside its east wall, as a sconce holds one, and another standing on its roof, and stands the camera inside by the west wall looking east. Any torch light inside came through a wall or the roof a block thick. Use HUTS at night, as `.sunUp=-30`; `.turnAt` moves the camera and lets it turn as usual. |
| `-Dikala.benchmark.hutWall=true` | off | Puts a row of torches inside the east wall of the hut nearest the origin (or `x,z`) and another just outside it, to check light through walls. `.movingTorch=<seconds>` adds a torch walking along the west wall and back over that time. |
| `-Dikala.benchmark.thinWalls=true` | off | Clears the huts near the origin and lays sets for light through shapes thinner than a block, each with a torch without a shadow map. Two rows of plank walls with a doorway and a door panel 3/16 thick: a row along x, its torches 1 m out on the -z side, and a row along z, its torches on the -x side, each with sets shut, open, starting shut and starting open, hinged on either side. A row of stair walls along x, their torches 0.5 m out on the -z side: stairs turned to leave a tunnel through each block, the same upside down, and stairs climbing toward the torch with no way through, each with a plank screen 4 blocks behind to catch what comes through. The camera looks down on them from high up. Use HUTS at night, as `.sunUp=-30`. |
| `-Dikala.benchmark.doorToggle=<seconds>` | off | With `.thinWalls`, opens the shut doors and shuts the open ones every so many seconds, baking their sections again. |
| `-Dikala.benchmark.fog=<density>[,<falloff>,<base>,<anisotropy>]` | not set | Turns the scene's fog on with this density (per meter) and, optionally, height falloff (per meter), base height and anisotropy. |
| `-Dikala.benchmark.clouds=<coverage>[,<bottom>,<top>,<density>]` | not set | Puts still clouds under the physical sky: the coverage from 0 to 1, the layer's bottom and top in meters (1500 and 3500) and its densest extinction per meter (0.05). Needs `-Dikala.benchmark.physicalSky=true`. |
| `-Dikala.benchmark.haze=true` | `false` | Adds the physical sky's haze to the fog; it only shows with a physical sky (`-Dikala.benchmark.physicalSky=true`). |
| `-Dikala.benchmark.smoke=<x>,<y>,<z>` | not set | Places test media there: a column of white smoke drifting up, a glowing orange sphere 25 m along -x and a fog bank in front. |
| `-Dikala.benchmark.particles=<x>,<y>,<z>` | not set | Places test particle emitters: a fountain there, sparks 6 m along x, smoke puffs 6 m along -x, thick smoke drawn in the fog volume 8 m along -z and a fire 6 m along z. |
| `-Dikala.benchmark.denseSmoke=<x>,<y>,<z>` | not set | Places a square of 25 thick smoke emitters 2 m apart around that point, each making 40 puffs a second: thousands of overlapping smoke balls, the worst case for rays through smoke. |
| `-Dikala.benchmark.fxTest=<x>,<y>,<z>` | not set | Places emitters moving as a character's effects do, round a point 1.5 m over that one: a blade swung at about 20 m/s at its tip leaving a trail swept along its line, sparks thrown off its tip with its velocity, an aura whose motes go along with it, and a bar of particles spinning in place. |
| `-Dikala.benchmark.movers=<x>,<y>,<z>` | not set | Places boxes moving on their own 1 m over that point: 8 crates circling it at 5 m/s, 5 m out, and a row of 5 spinning boxes, to check motion vectors and ghosting. `.taaView=true` shows the history each pixel keeps. |
| `-Dikala.benchmark.shadingTest=<x>,<y>,<z>` | not set | Places four rows of 5 upright tori along x from that point, 3.6 m apart, to look at materials on a curved surface: dark blue velvet from no sheen to full sheen; 4 m behind it along z, brown fibers wound around each torus from none to all of their light scattered between fibers; 4 m in front of the velvet, polished steel, and 4 m behind the fibers, glossy red paint, each from a mirror to roughness 0.5, for reflections. |
| `-Dikala.benchmark.motionVectors=false` | `true` | Turns motion vectors off, so TAA and the visibility filter follow the camera alone. |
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
| `-Dikala.benchmark.pitch=<degrees>` | the scene's | How far the camera looks down while measuring, in degrees; negative looks up. |
| `-Dikala.benchmark.heading=<degrees>` | the scene's | Which way the camera faces while measuring, in degrees: 0 faces -z, 90 faces +x. |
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
| `-Dikala.benchmark.runTorch=<m/s>` | off | Carries a lantern without a shadow map at that speed past the hut nearest the origin: along z, 5 m west of its middle, from 8 m south of it for 24 m, then from the start again, so the hut's shadow from its occupancy rays sweeps over the ground. It moves 1/60 s a frame while measuring, not by the clock, so runs show it in the same places on the same frames. `.runTorchStill=<frame>` holds it where it is on that frame instead, for a settled picture to compare. With `.hutWall` and `.raysPerPixel=2` it is sampled among the wall's torches, through the visibility filter; alone it is traced every frame. |
| `-Dikala.benchmark.sequence=<folder>,<every>,<count>` | none | Saves every so many measured frames, up to a count, as `seq_000.png` and on in the folder. |
| `-Dikala.benchmark.exposure=<EV100>` | the scene's | A fixed exposure value, so runs compared pixel by pixel aren't off by adaptation; 8 suits the running torch at night. |
| `-Dikala.benchmark.shot=<file.png>` | none | Saves the frame measuring starts on, without the window in front, and hides plugin menus that would cover it. |
| `-Dikala.benchmark.shotEnd=<file.png>` | none | Saves the first frame after measuring stops, the camera where the turn left it. |
| `-Dikala.benchmark.view=<x>,<y>,<z>,<pitch>,<yaw>` | not set | Places the camera there once the world is loaded, its pitch and yaw in radians. |
| `-Dikala.benchmark.ripples=<x>,<z>,<radius>,<strength>,<seconds>` | not set | Disturbs the water at x, z every so many seconds, its ripples starting that high in meters over that radius, to watch them spread and reflect off shores. |
| `-Dikala.benchmark.water=<x>,<y>,<z>` | not set | Places test water tiles with a corner there, on the ground at y: a 3 by 3 grid of 6 m tiles 12 m apart (between the `HUTS` recipe's huts at 9,1,9), clear ocean, green and muddy water along z, 0.5, 2 and 6 m deep along x. |
| `-Dikala.benchmark.quality=<low, medium, high or ultra>` | the saved quality | Draws at that quality; `ultra` traces rays, and falls back to `high` on a device without ray tracing. |
| `-Dikala.benchmark.switchQuality=<quality>` | not set | Switches to that quality halfway through measuring, to test switching while drawing, as turning Ultra off. |
| `-Dikala.benchmark.diffuseView=true` | `false` | With `ultra`, shows the traced diffuse light alone, filtered, as it lights a white surface. |
| `-Dikala.benchmark.ultraDiffuse=false` | `true` | With `ultra`, lights surfaces from the sky's estimate, as `high` does, instead of tracing the diffuse light. |
| `-Dikala.benchmark.specularView=true` | `false` | With `ultra`, shows the traced reflections alone, filtered, as a mirror would show them; black where the surface is too rough to trace them. |
| `-Dikala.benchmark.ultraReflections=false` | `true` | With `ultra`, reflects the sky map, dimmed by the traced diffuse light, instead of tracing reflections. |
| `-Dikala.benchmark.ultraRadianceCache=false` | `true` | With `ultra`, traced light bounces once, lit beyond by the sky map, without the radiance cache. |
| `-Dikala.vulkan.rayTracing=false` | `true` | Not a benchmark option: leaves ray tracing off on a device that has it, so Ultra isn't offered. |
| `-Dikala.vulkan.validation=false` | `true` | Not a benchmark option: runs without the Vulkan validation layers. Their checks can cost milliseconds of CPU a frame, so time the CPU without them, and keep them for correctness runs. |

For example, from the asset editor's folder:

```sh
java -Dikala.benchmark=TERRAIN -Dikala.benchmark.radius=12 -jar Ikala-Core-0.6.0.jar
```

## Results

Results are logged and shown in the Graphics Debug window. Each report has:
- the world, radius, light count, seed and resolution;
- the load: sections in range, sections with content, placements and triangles;
- the average, 95th percentile and worst time for the whole GPU frame, the CPU, and each render stage;
- whether it passed.

## In the Graphics Debug window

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
