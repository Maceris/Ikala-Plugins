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

## Rays out of prints climb through the field

The acceleration structures hold a soft surface's flat top as its section baked it, while near the camera the
displaced patches draw it pressed in (see Deformable Surfaces). A ray from a print's floor would hit that flat top
from below, and the print would be black. So a ray that starts inside a print (`rt_prints.glsl`) first marches the
deformation field, half a texel a step, until it is over the top, and goes on from just above it. The print's walls
stop it on the way, and a closest-hit ray takes the wall as its hit, with the surface's material. Building patches
into the acceleration structures was the other way, but they change with every step, and rays from elsewhere still
see the flat top, as the far tops and the cached shadows do.

## Light under snow: Burley's profile over the field

A material's scatter distance is the size d of Burley's normalized diffusion profile (Christensen and Burley 2015),
one for red, green and blue. Light that goes in at one point comes back out spread around it, blue farthest in
snow. Ultra draws it on the pressable surfaces near the camera (`rt_scatter.glsl`). The deformation field there
gives the surface's shape around a pixel, so four samples are taken over the field, at radii from the profile's
closed-form inverse (Golubev 2019). From each, a shadow ray goes toward the sun along the pixel's own sun ray. The
pixel gets the profile-weighted difference between the light at the samples and the light at itself, a control
variate, so evenly lit snow keeps the traced sun exactly and costs only the samples' noise at shadow edges.

- **Rays, not the shadow cascades.** Looking the samples up in the cascades costs no rays, but at a profile a few
  centimeters wide the cascades are too coarse and too soft. Their edges also don't lie where the traced sun's do,
  so the difference drew bright and dark stripes along every shadow edge and teeth on print walls.
- **The same sun direction for the pixel and its samples**, so the difference comes from the geometry, not from
  which point of the sun's disk each ray picked.
- **Only where the pixel's normal agrees with the field's.** Side faces of a snow layer lie within reach of the top
  but aren't on it, and drew bright combs.
- **Random walks, screen-space blurs and ReSTIR subsurface scattering were left out.** A random walk needs the
  inside of the volume, which the height field doesn't give. A screen-space blur bleeds across depth edges and loses
  what is off screen. ReSTIR is far more machinery than a few rays on the snow near the camera need.
- It costs about 0.7 ms of the lighting pass at 1080p with snow filling the view. Nothing else in Ultra filters it,
  so penumbras on snow are a little noisy.

## Light shadows by ray, filtered as a ratio

Lights' shadows are traced too, every light alike, with or without a point shadow map. Rather than resample
lights (ReSTIR), Ultra keeps the other qualities' ratio estimator (Heitz et al. 2018): the light from every light
the pixel's cluster lists is summed exactly, as if nothing were in the way, and rays toward lights picked in
proportion to their light estimate the share that gets through, which the visibility filter smooths and
multiplies back in. The sun's ray joins the same share, weighted by its light, so its penumbra is smoothed
with the rest.

- Exact unshadowed light means the only noise is visibility, which the filter handles well and which stays
  correct under any number of lights. ReSTIR's reuse is for when the lights' light itself is too costly to sum;
  the light tree and clusters already keep that sum small here.
- Each ray goes to a point over a 5 cm ball around the light, about a flame, for soft shadows, and stops 12 cm
  short, so a torch's own stick doesn't shadow it.
- Traced rays hold where the occupancy volume can't: the thin walls test (`.thinWalls`) shows no light through
  3/16 thick door panels, which the occupancy rays let through.
- **Ray offsets:** positions rebuilt from depth lose precision with the square of the distance, about 7 mm at
  34 m with the 1 cm near plane. Starting rays 0.2% of the distance off the surface, as the occupancy rays do,
  is the least that left no rows of grazing rays to the ground wrongly shadowed.

## Diffuse light traced at half resolution, filtered as in SVGF

The light surfaces get from everything around them, which the other qualities estimate from the sky map,
the occupancy volume and ambient occlusion, is traced. Each pixel of a half size image sends one ray over the
hemisphere in proportion to the cosine, so the rays' mean is the irradiance over pi.

- **What a ray brings back:** where it hits nothing, the sky map blurred to about half roughness. Where it hits
  a surface, that surface's light toward the ray: its average color (the color far stand-ins draw with) times
  the sun through a shadow ray, plus the sky as far as the occupancy volume shows it there, plus its own glow.
  One bounce, then, with the sky standing in for the rest. A ray brings back no more than a set luminance, so
  a rare bright hit doesn't leave a speck the filters can't spread.
- **Half resolution:** a quarter of the rays, and the light changes slowly over a surface. The lighting pass
  upsamples it per pixel from the four half size pixels around it, weighted by distance from the pixel's
  plane and agreement of normals, so edges don't bleed.
- **Filtering:** as SVGF (Schied et al. 2017). A temporal pass keeps each pixel's history where its surface
  was last frame, found through last frame's depth and the motion vectors, with luminance moments for a
  variance. Then four edge-avoiding a-trous passes at steps of 1, 2, 4 and 8, each stopping at plane
  distance, normal and luminance beyond what the variance explains.
- **Cost:** the a-trous passes first read full size depth and normals at every tap and took 0.9 ms (2.9 ms at
  the 95th percentile); the temporal pass now writes each half size pixel's position and packed normal to a
  guide image, and with a 3 by 3 kernel they take 0.2 ms. Tracing takes 0.1 ms in a closed hut and 0.35 ms over
  forest, whose leaves are alpha tested in the ray query's candidate loop.
- **Closed rooms are dark:** a sealed hut in daylight (`.leakTest`) comes out nearly black, as it should,
  where the other qualities' estimate lets in warm light.
- **Light from lights bounces too:** a hit is lit by one light, picked down the light tree in proportion to
  each group's power over its squared distance, as stochastic lightcuts pick a ray's light, through a shadow
  ray, over the chance of picking it. Ultra builds the tree over any number of lights for this; culling still
  uses it only from 1,024 lights, where it starts to pay. At night, walls facing away from torches get the
  light the lit grass throws back, where they were black.
- **Noise:** each half size pixel reads its own blue noise texel. Reading the full size pixel's, every other
  texel, wasn't blue noise and left a grid. The upsample weighs a half size texel as centered on the two full
  pixels it stands for; weighing it as at the first of them copied its noise onto every even pixel and
  averaged it on the odd ones, another grid. The a-trous luminance test reads a 3 by 3 blur of the variance,
  as SVGF does.
- A hit also mirrors the sky by its reflectance head on, as open as the sky map says, so metal seen in a
  reflection or bounce isn't black: the inside of a steel torus, mirroring its far side, showed rows of black
  dots without it.

### Radiance cache, for light that bounced more than once

- A hash table of world space cells holds the light surfaces give off (`RadianceCache`,
  `radiance_cache.glsl`), as NVIDIA's SHaRC and other hash grid caches do. A cell is a quarter meter near
  the camera and grows with distance to about a sixteenth of it, up to 64 m, so each covers about as much
  of the screen. Each holds one face direction, so the two sides of a thin wall never share light: the
  sealed hut stays black.
- Cells are hashed from whole cells counted from the world's origin, built from the camera's whole meters
  and the fraction, never a large float, so they stay put as the camera moves anywhere in the world.
- Every diffuse ray adds the light it found at its hit to the hit's cell, with fixed point atomics. A pass
  before tracing folds each cell's frame of samples into a running mean over up to 32 frames, one frame
  one sample, and frees cells no ray touched for 120 frames. 2^19 cells, 24 MiB; 0.04 ms.
- At a hit, the light from everything but the sun and the picked light is one more cosine ray, lit by
  the cache where it lands: every bounce the cache has gathered, where before it was the sky map. Where
  the cell is empty, its average color under the sky map.
- The pixel keeps its own first hit's sample. Taking the cell's mean instead where rays went far enough,
  as SHaRC does, left blocks where neighbors disagreed about it, which the filters kept. The cache lookup
  is jittered across the surface within about a cell, so cell edges turn into noise the filters smooth.
- The bounce ray doubles the diffuse trace: 0.34 to 0.69 ms over terrain at radius 8, whole frame about
  5.3 ms. `.ultraRadianceCache=false` turns the cache off.
- Not yet: steadier light from lights; one sample a hit still leaves faint blotches near torches.

## Reflections traced the same way, for smooth surfaces

Surfaces smoother than roughness 0.6 send one ray a half size pixel along a direction their GGX lobe reflects
the view into, picked from the normals the view sees (Heitz 2018, by Dupuy and Benyoub's spherical caps), so
the rays' mean is what the lobe gathers: what the other qualities read from the sky map. Rays bring back what
the diffuse light's do, and the same temporal and a-trous passes filter them, in a specular mode:

- **Less history the smoother the surface:** from 2 frames for a mirror to all 32 by roughness 0.4. A smooth
  surface's reflection slides across it as the view moves, which reprojecting by the surface would smear, and
  a narrow lobe leaves little noise to average.
- **Less spread the smoother the surface:** the a-trous taps reach at most 16 half size pixels per unit of
  roughness, so a mirror isn't blurred, and count less across differences in roughness and, more sharply than
  for diffuse light, in normals.
- Traced reflections fade in below roughness 0.6, from 0.45. Rougher surfaces keep the sky map's reflection,
  hidden by Lagarde's specular occlusion as much as the traced diffuse light finds the sky hidden: no light
  in a closed room's rough walls from a sky they can't see.
- Most blocks are rough, so in a block world reflections cost little: 0.07 ms over forest, 0.09 ms with the
  shading test's steel and paint tori in view.
- `.shadingTest` places rows of steel and red paint tori from a mirror to roughness 0.5; `.specularView=true`
  shows the reflections alone, and `.ultraReflections=false` turns them off.
- `.diffuseView=true` shows the filtered light alone, as it lights white; `.ultraDiffuse=false` turns it off
  to compare.

## Fog lit by rays

- The fog's froxels keep their shadow cascades for the sun, which are cheap and as sharp as a froxel
  needs; past the last cascade, a shadow ray toward the sun's middle. Inside the cascades a second ray
  sees only the media (smoke is out of Ultra's maps, see Media in rays).
- Lights without shadow maps lit the fog through walls: at night every torch in a hamlet hazed the whole
  view. Ultra sums those lights unshadowed, picks two by their share of the sum (from one random number
  and its half turn, so they spread over the lights), and traces a shadow ray toward each: the sum times
  what they see, as the ratio estimator lights surfaces. The fog's own blending of frames averages the
  picks. Light now leaves huts by their doorways, in shafts. One pick left orange blotches in fog lit by
  a grid of torches. Lights with shadow maps keep them, times a ray through the media alone.
- The light from all around: High lights fog with the sky's light, dimmed by how open the sky is. Ultra
  traces two rays a froxel a frame, a random way and its opposite (so ground and sky each get one), 64 m,
  reading the radiance cache where they hit and the sky map where they don't, and adds how much that
  differs from the sky those ways to the sky's average. In the open the difference is nothing, so open
  fog stays as High lights it and doesn't flicker; in a hut the fog glows with the light its walls send
  back, and in a sealed cave it goes dark. One ray a froxel showed the cache's bright patches as speckle.
- `fog_inject.comp` and Ultra's `ultra/fog_inject_traced.comp` share `fog_inject_main.glsl`; the traced
  one defines `FOG_TRACED`. FogRender compiles it the first time Ultra is on, so starting in High never
  pays for it. Fog with smoke under a low sun (`rt-media`): 0.4 to 1.1 ms between runs; a torch grid at
  night: 0.29 ms.

## Media in rays

Fog, smoke and medium volumes only existed in the froxels, so every other ray saw through them: a lake
mirrored a far shore crisp while the real one was hazed, and smoke threw no shadow from a torch.
Camera rays stay with the froxels, as shipped games keep them; everything else sees the media.

- **Segments:** every ray that returns light (water and glass mirrors, reflections, the diffuse light's
  rays) passes what it found through the media on its way, `rtThroughMedia` in `ultra/rt_media.glsl`:
  L = T L_hit + (1 - T) S, with S the media's own light averaged by their optical depth along it. Height
  fog and haze have closed forms, lit at one point; each medium is lit at one point too, as the froxels
  light it (the cascades, then sky visibility past them, the same multiple scattering terms, its glow).
  The average conserves energy whatever order the media come in, so the ray needs no sorting.
- **Media as boxes:** smoke particles and medium volumes are boxes in one bottom level structure built
  each frame (`MediaGeometry`, fast build, no compaction, its own top level instance under mask
  `RT_MASK_MEDIA`). `ultra/rt_media.comp` writes the particles' boxes and table entries on the GPU, one
  thread a particle slot, NaN boxes for the rest; the volumes come from the CPU. When there are none the
  instance is left out, so rays pay nothing.
- **Transmittance:** shadow rays meet a box as a candidate, multiply T by exp(-tau) over the part inside
  it and never commit, so order doesn't matter; they stop once T is under 1e-3. Smoke balls have the
  closed form of their (1 - (d/r)^2)^2 profile; volumes without noise are their shape shrunk by half the
  soft edge; noisy ones march 2 to 8 jittered steps. All stay in [0, 1], which the filters need. Rays
  from froxels skip the medium they start in: the froxel's light already counts its own.
- **Smoke out of the maps:** in Ultra smoke leaves the translucent shadow maps, since rays carry it.
  Surfaces get it from the traced sun, froxels from the media-only ray.
- **Particles:** billboard particles are lit once a frame each; Ultra's `ultra/particle_light_traced.comp`
  traces the sun past the cascades, the media inside them, and one ray each toward up to 8 lights (a
  particle has no frames to average a sampled light over). 0.04 ms against High's 0.03.
- **Glowing media:** stand-in lights light the world from them (see Lighting); the diffuse light's rays
  leave the media's glow out (`RT_MEDIA_NO_EMISSION`) so it isn't counted twice. Mirrors and
  reflections keep it.
- **Cost:** the media structure's build added 0.05 ms in the `rt-media` scene; the rest is within the
  noise of runs.

### A grid for dense smoke

A box per ball stops paying off once balls overlap: a ray through a cloud of thick smoke meets every
box in it as a candidate. In `rt-smoke` (25 thick smoke emitters, thousands of balls) Ultra took 31 ms a
frame, the diffuse light alone 21 ms, against High's 6. Shipped games march grids for dense media, so
past a few hundred balls Ultra does too.

- **The grid:** `MediaGrid`, three levels of 64^3 voxels at 0.5, 1 and 2 m around the camera, snapped to
  the world so still smoke stays still as the camera moves. A voxel holds the density, the density times
  the albedo's average and times the anisotropy, in fixed point so balls add with atomics. Made afresh
  each frame, as smoke moves each frame: a fill, the splat, then `ultra/rt_media_bricks.comp`, one
  thread a brick of 4^3 voxels, keeps each brick's most density with the voxels around it.
- **One home a ball:** `ultra/rt_media.comp` splats a ball the coarsest level holds into the grid and
  leaves its box empty; balls past it stay boxes. A ball goes to the finest level that holds all of it
  and the finer ones it reaches into, as rays read the finest level holding a point. Each voxel takes
  the ball's density at its middle, scaled so the voxels sum to the ball's mass; a ball smaller than a
  voxel goes to the voxels around its middle by trilinear weights, so small puffs don't vanish.
- **Rays:** clipped to the box that holds every ball, then a voxel a step, finest level first,
  trilinear, jittered within the step, skipping bricks with nothing in them; at most 128 steps, stopping
  at optical depth 7. Shadow rays march it only once the ray query found nothing solid. Segments light
  it as one medium at the depth weighted middle of what they crossed, shaded toward the sun by a march
  from there.
- **Froxels:** the fog's sun ray leaves the grid out, and a march toward the sun from the froxel goes
  into the depth its multiple scattering terms use, in place of the balls' own depth: light diffuses
  through a cloud instead of being cut off at its edge.
- **When:** past 384 volumetric particles alive, off again below 256, so the look doesn't flicker near
  the line. A puff or two stays exact as boxes.
- **Look:** gray to rays (the albedo is kept as its average), and close to the boxes: the side away from
  the sun reads a little lighter. `rt-smoke`: 4.8 ms a frame against 31 with boxes; the ray tracing
  build, which now holds the grid's fill, splat and bricks, takes 0.34 ms either way.

### Clouds

Clouds are drawn the same at every quality (see Lighting); Ultra's rays take them in through what the
raster passes leave, rather than marching them again.

- **Sun rays:** a traced sun ray stops at the world's geometry, a few hundred meters out, never the
  clouds 2 km up. Every traced sun (`ultra_light.comp` for the screen, `rt_shade.glsl` at diffuse and
  reflection hits, particles past the cascades) multiplies in the clouds' shadow map, as the cascades'
  `sunVisibility` does for High. Froxels and media segments get it the same way.
- **Sky:** rays that leave the world read the environment cube, which holds the clouds as captured, so
  reflections and bounced light see them and dim under cover. The capture is coarse (a cube of 128 a
  face) and steps every 500 m of drift; sharp mirrors of the sky show clouds softer than the sky does.
- **Not marched by rays:** a reflected ray's clouds come from the cube rather than a march of their own,
  which would cost the full cloud march again per ray, for detail only mirror flat water would show.
- **Cost:** the `clouds` preset (the hills of `rt-far` under a half covered sky) takes 9.1 ms a frame
  in Ultra against `rt-far`'s 7.9; the cloud pass is 0.77 ms of it, the rest the view and sun differing.

## Water mirrors what is around it

- The water reflected the sky map alone, so lakes under trees and the sea by an island showed gray sky.
  Ultra's water traces a ray along the mirror direction of the waves' normal from every water pixel,
  in the surface's own draw (`ultra/water_traced.frag`, sharing `water_main.glsl` with `water.frag`,
  built the first time Ultra is on). Where it hits nothing, the sky map, with no guess at how open
  the sky is; the reflection fades back to the old sky reflection only for very rough water.
- Hits are shaded as the traced diffuse light's are, through `rtHitRadiance`: the sun's middle, the
  sky as open as the sky map says, glow, and one light picked down the light tree by the pixel's
  blue noise, through a shadow ray, which the frames average. Their color is the texture's at the
  hit (`RtHit` carries texture coordinates now), at a level of detail from the ray's footprint, so
  reflections show blocks, not average colors.
- The light tree's top goes in the push constants after the geometry (`TRACED_LIGHT_ROOT_OFFSET`),
  `TRACED_NO_TREE` for none. Picking down the tree needed only `treeWeight` and `blueNoise`, which
  moved out of `lighting.glsl`'s occupancy block so shaders without the occupancy set have them.
- The radiance cache was the other choice for lighting hits, as Lumen's surface cache is: smoother,
  but its cells are as big as a block a few meters away and hold the sun too, so sharp reflections
  would show cell edges and lose the sun's crisp shadows. A torch-lit wall is small enough that one
  pick a pixel among a few lights settles under TAA.
- Picking the ray from the GGX normals the view sees, a different one each frame, blurred as
  waves too fine to see do, but left speckle TAA didn't settle where bright sky and dark trees meet;
  the waves' own normals already vary the mirror ray from pixel to pixel.
- 1.0 ms over a lake in the hills against 0.54 ms in High; 1.0 ms over the island's sea.
- The view into the water is traced too: from above, the view bent by the waves' normal (Snell's
  law) is followed by ray to what it reaches, up to 64 m, and the path's length through the water
  is the ray's, replacing High's screen color shifted by the tilt and depth over the cosine. Where
  the screen saw the point the ray reached (its depth there agrees within 2% or 5 cm), the screen's
  color stands, already lit as everything on screen is, its fog taken back off; where it didn't,
  off the screen or behind something in front of the water, the hit is shaded by ray, dimmed by the
  water above it. Pool floors look raised and fill out to the near wall, as real water shows them.
  Seen through a side or from under the water, the older ways stand. 0.24 ms more over the lake.
- The bottom level structures' builds and compactions take a stack frame each: hundreds in one frame
  ran LWJGL's stack out.

## Caustics under water

- Sunlit pool floors and shallow lake beds show the bright, moving network of lines real water
  throws, in Ultra's light pass only (`WATER_CAUSTICS` in `lighting.glsl`, defined by
  `ultra_light.comp`): `waterAbove` multiplies the sun that reaches a point under water by them.
- Tracing them, sending rays from the sun through the waves and gathering where they land, is what
  offline renderers do and still too costly here, and the real waves (spectra, profiles, the wave
  grid) are too costly to read per lit pixel. So ten stand-in ripples, 0.44 to 0.62 m long, repeating
  over a 16 m tile and a 32 s period, bend the sun instead.
- The brightness is physical for those ripples: a ray entering where the surface slopes lands
  shifted by about (1 - 1 / n) of the slope per meter of depth, and the light at a point is 1 over
  the determinant of the map from entry to landing (the area the rays crowd into, as Evan Wallace's
  WebGL water has it). Each lit point walks back to where its ray entered, two fixed-point steps,
  before measuring it. Measuring at the straight-down entry point instead brightened the floor on
  average and showed soft blobs; walking back only moves light about and draws the lines.
- The pattern fades with depth (by e every 6 m, as the sun's disc and the many wave lengths blur it
  in real water) and between 30 and 90 m away, before its lines are finer than the pixels. At most
  5 times brighter. About 0.03 ms over the lake view.
- The clock is Ultra's light pass's own push constant, not the light uniforms, so High is untouched.

## Glass mirrors what is around it

- Smooth translucent surfaces trace the same mirror ray as water, in their own draw
  (`ultra/translucent_traced.frag`, sharing `translucent_main.glsl`), shaded the same way, and hand it
  to `lightSurface` as `rtSpecularLight`, which already fades it in by roughness as the traced
  reflections of opaque surfaces do. Lights reach its hits as they do water's. Only the panes in front, where enough light gets through for
  them to show (`occupancyDetail`), trace.
- Glass reflects 4% head on, so this mostly shows at grazing angles and against dark or bright
  surroundings. 0.8 ms more on the GLASS gate, the worst case of a pane every few blocks.

## Glass seen through by ray

- A flat pane shifts the view sideways by a little of its thickness and leaves it parallel, but
  glass blocks are a meter thick: seen at a slant, the view shifts by most of that, straight lines
  behind bend toward the edges, and the ground under the glass shows through its side. So Ultra
  traces the view through smooth glass and bends it at every face.
- The order-independent blend has no nearest layer to replace the scene behind from. A draw over
  the translucent list before the shading one (`ultra/translucent_front.frag`, no targets) keeps the
  distance to each pixel's nearest smooth pane, by atomic min of its float bits. In the shading
  draw that pane traces the whole way on; panes behind it discard themselves, as the trace has
  crossed them; rough panes in front of it, and particles, blend as before.
- The view bends in at the pane by its normal (index 1.5), then goes on through the translucent
  mask too, which only these rays ask for: at each glass face it bends in or out (turning back
  where it can't leave) and is tinted by the face, `(1 - a) + a * color`, for up to 6 faces, then
  straight on. The front pane keeps its own lit color over its share, as on High, so it looks the
  same and only what shows through changes.
- What the view reaches comes from the screen where the screen saw that same point: the scene's
  color is copied before the translucent draw (into the water's copy, which the water is done
  with), and its fog and water are already on it. Elsewhere it is shaded by ray, fogged to the
  pane. Rays don't see water's surface, so off the screen a lake bed behind glass shows dry.
- Glass behind the water is drawn before the water reads its copy, so it keeps the raster's
  straight view (`PerFrameData.transparencyBehindWater`).
- A material flag (`MATERIAL_FLAG_TRANSLUCENT`) tells rays a face is glass, so glass models bend the
  view too, though they cast traced shadows as opaque models.
- Cost on the GLASS gate, 1080p: 0.1 ms more, as the panes behind the nearest no longer shade
  themselves. The view through many panes is clearer than High's, where each pane adds its own lit
  color: here only the nearest does, and the rest tint.

## Skinned meshes in rays

- Characters and other skinned meshes are posed for rays every frame: `ultra/rt_skin.comp` skins the
  shadow casting parts `SkinnedRenderer` packed into render space, and one bottom level structure
  (`SkinnedGeometry`), a geometry per part, is built over them from scratch, for speed rather than
  tracing. A refit would follow parts that come, go and bend every frame badly. It joins the top
  level structure as one instance with no transform.
- Vertices of regions an instance hides get a NaN position, which leaves their triangles out, as
  the raster moves them outside the clip volume.
- Every ray sees them: shadows, diffuse light, reflections, water and glass. The instance's custom
  index is a sentinel (`RT_SKINNED_INDEX`) that sends a hit to the frame's skinned part table instead
  of the model mesh list. The table the posing shader reads doubles as that: a header of addresses
  (instances, draw records, vertices, indices, posed positions), then per part its vertices, draw
  record, posed vertices and first index, in the order of the structure's geometries, so the hit's
  geometry index finds its part.
- A hit takes its corners from the posed positions, its texture coordinates from the skinned
  vertices, its material from the draw record and its tint colors through the part's tint mask, as
  `scene.frag` does. Decals are left out of hits.
- `RtGeometry` grew a ninth address (`UltraLighting.GEOMETRY_SIZE`), now the frame's `RtExtras`
  buffer, which lists the skinned part table (0 when no part is in the frame's structure) and the
  level of detail cell table. `TracedLight`'s push constants are full at 128 bytes, so further
  tables go in that buffer rather than in `RtGeometry`.
- Skinned parts take 1 Mi vertices a frame at most; past that, the rest cast no traced shadow.
- In first person the player's own body, drawn for shadows only, casts a traced shadow with legs and
  arms as sharp as the sun's disc allows, and shows in water and glass.
- Models animated by `AnimationRender`'s pose copies have no model mesh entry (culling can't draw
  them), so they aren't in the top level structure at all: no traced shadows or hits. Nothing uses
  that path now (characters are skinned, creatures move rigid models), so it waits until something
  does; it would take their pose copies as one more fast-built structure, as skinned parts do.

## Level of detail in rays

- A world drawn by live level of detail keeps its opaque section meshes only near edits, while the
  level of detail catches up, so without its clusters the rays would see no opaque ground at all:
  sun shadows, bounces and reflections would pass through hills.
- `LodRenderer.rayCut` works out the cut the raster draws, from the camera, a few thousand clusters
  a frame so it never costs a hitch. It reads unit slots without handing new ones out: handing them
  out changed what the raster streamed, and a far hill vanished.
- The cut's clusters go into one bottom level structure per 32 m of space (`LodRayGeometry`), placed
  as instances at the bucket's corner. Buckets rather than level of detail cells: one coarse cell
  held 571 thousand triangles over the whole world, and any change rebuilt all of it. A bucket is
  built again only when the fingerprint of its clusters changes, within a budget of triangles a
  frame.
- A compute pass copies each bucket's clusters out of the arena into its own buffer: float
  positions for the build, the raw vertices and the indices for hits. Hits decode level of detail
  vertices as `scene_lod.vert` does (projected texture coordinates, averaged looks for far groups),
  and clusters may stream out from under a built structure without breaking it. The copy costs
  about 40 bytes a vertex beside the arena's.
- Cut-out clusters, such as a model level of detail world's far leaves, go into buckets of their
  own, built without the opaque flag and placed with the cut-out mask, so rays test their texture
  as they do baked cut-out blocks; averaged far groups with no texture cover. Coverage volumes stay
  out of rays.
- Live level of detail bakes only opaque blocks. Far cut-out blocks, such as a forest's leaves past
  the volume distance, are volume bricks instead, which rays see as below.

## Volume bricks in rays

- Past the volume distance, sections' cut-out and translucent blocks are drawn as volume bricks,
  not meshes, so without them rays pass through far forests: no shadows from far trees on the
  ground between them, no far trees in reflections, no shade under them in the diffuse light.
- `BrickGeometry` builds one structure of boxes a frame, one box a brick, fast-built as the media's
  are, joined to the top level structure as one instance with its own custom index
  (`RT_BRICKS_INDEX`) and the cut-out mask. Rays see last frame's draw list: the structures are
  built early in a frame and the list is written after the lighting.
- A box bounds only its brick's solid cells, which the CPU works out from the cell masks as the
  brick goes in its slot. Bricks with no solid cells, such as plants (density, not blocks) and
  water, get no box: rays see solid voxels only, as the depth pass draws them.
- A ray that meets a box walks the brick a voxel at a time as `volume_depth.frag` does, skipping
  empty cells, until a voxel with a material shows a face its texture covers; holes in a leaf's
  texture let the ray on. Shadow rays stop there; closest-hit rays make it a procedural hit and
  keep the face's normal, material and texture coordinates.
- The table rays read (`RtBricks`, in `RtExtras`) holds the slots' cell masks' and materials'
  addresses and each brick's draw; the atlas itself is in the volume stage's set, out of the rays'
  reach, so "solid" is "has a material".
- Cost, 1080p: on the hills gate with the camera over the trees, 1.9 ms more (fog's rays 0.9, the
  diffuse light 0.6, sun shadows 0.2, the build 0.15), about 0.85 ms of it the leaves' texture
  reads. The far hills preset has no trees, so no solid bricks and no cost. What shows is modest:
  far trees mostly shade other far trees, which the volume pass draws itself; it is the ground in
  the gaps, the shafts in the fog and far trees seen in water and glass that change.

## Measuring

- The gate benchmark's *Traced* presets each hold the camera still on one effect: bounce light in a
  closed room lit through a hole in its roof, the same room lit by glowing blocks only, many lights
  at night, fog and smoke under a low sun, reflections on tori and water, and far level of detail.
  Ultra and High compare on the same frames with `-Dikala.benchmark.quality`.
- Measuring waits until rays see the level of detail drawn: building its structures costs GPU time
  that is not the steady frame's.
- Timings of the lighting pass varied 0.8, 1.45 or 2.0 ms between runs of one scene. The slow runs
  loaded their pipelines from the driver's disk shader cache, the fast ones compiled them fresh, so
  one run is not enough to believe a cost.

## In the game

- `-Dikala.graphics.quality=ultra` starts the game in a quality over the player's choice, for checks
  and measurements: headless runs otherwise keep the defaults. Ultra falls back to High without ray
  tracing.
- Lotomation's seed 1 world around its spawn, 1920x1080, headless: Ultra's GPU frame is 2.6 to 4.3 ms
  at the 95th percentile at noon over hills and trees, 3.6 ms at night, 3 ms over freshly
  generated ground after a 400 m flight (a single 15.6 ms frame while it loaded). 60 fps leaves
  room to spare at full resolution, so Ultra renders at the output's size, without a lower render
  scale and upscaling.
