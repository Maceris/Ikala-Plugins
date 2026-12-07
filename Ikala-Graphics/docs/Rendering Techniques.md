# Rendering techniques

What the renderer does and the work it builds on.

## Pipeline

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

## Terrain sections

- Faces hidden by neighbors are dropped by 16x16 coverage masks per face, by material class (opaque,
  cut out, translucent), before baking. Background: Lysenko, *Meshing in a Minecraft Game* (0fps,
  2012).
- Per-face material variants, chosen by the face's direction after rotation.

## Level of detail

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

## Distant leaves, glass and water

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

## Lighting and shadows

- The Disney principled BRDF (Burley, *Physically-Based Shading at Disney*, SIGGRAPH 2012).
- Sheen as a layer over it (Zeltner, Burley and Chiang, *Practical Multiple-Scattering Sheen Using
  Linearly Transformed Cosines*, SIGGRAPH 2022), with the fits MaterialX uses: what the layer
  reflects, the rest doesn't get. `SheenMath` mirrors it in Java.
- Fibers, for materials with the `fiber` flag (Karis, *Physically Based Hair Shading in Unreal*,
  SIGGRAPH 2016, after Marschner et al., *Light Scattering from Human Hair Fibers*, SIGGRAPH 2003):
  the R, TT and TRT paths off a fiber lying along the tangent, with the subsurface's share of the
  light scattered between fibers as a normalized wrapped diffuse. Ambient light uses fits to the
  paths summed over the sphere. `FiberMath` mirrors it in Java.
- Fur as a shell of strands marched per pixel: the mesh pushed out by the fur's length is drawn
  after the rest of the scene, and each pixel steps down its eye ray through a field of tapering,
  leaning strands, one to a cell of a grid in texture coordinates, placed by a PCG hash (Jarzynski
  and Olano, *Hash Functions for GPU Rendering*, JCGT 2020). The first strand met writes the
  g-buffer and its depth and is lit as a fiber along the strand; a ray that meets none is
  discarded. The steps start at a new point each frame for temporal antialiasing to average.
  `FurMath` mirrors the field in Java.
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
  Where an occluding tap lands on something moving, the pixel is marked: it takes a third slice, and
  TAA keeps only a few frames there, so the darkening follows a character's feet (after VRRT).
  Its multi-bounce fit multiplies into the material's occlusion, so it dims ambient and sky light
  and, through Lagarde's term, reflections. It multiplies with the occupancy AO: that one's first
  sample sits 1.5 m out, so they cover different distances. About 0.04 to 0.13 ms at 1920 x 1017.

## Transparency and anti-aliasing

- Order-independent transparency weighted by a voxel transmittance volume (Drobot 2025), after
  weighted blended OIT (McGuire and Bavoil, JCGT 2013).
- Temporal anti-aliasing: Halton(2,3) jitter, depth-based reprojection, Catmull-Rom history, and
  variance clipping in YCoCg (Karis, *High Quality Temporal Supersampling*, SIGGRAPH 2014; Yang, Liu
  and Salvi, *A Survey of Temporal Antialiasing Techniques*, 2020). Depth rejection of history taps
  is from VRRT (Olejnik, SIGGRAPH 2026). Glass and water make history more reactive.
- Motion vectors for instances and skinned meshes: each writes where its surface was last frame, seen
  through last frame's camera, from last frame's model matrix and bone palette. TAA and the visibility
  filter add that move to the camera's reprojection, and a surface moving on its own keeps fewer
  frames of history and clips tighter the faster it moves (the survey's speed-weighted blending).

## Volumetric fog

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

## Particles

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

## Water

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

## Soft surfaces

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
