# Lighting

Direct lighting is fully dynamic, with nothing baked into blocks. Lighting stays physically based: caves come out
very dark, and that is accepted as what reaches them. Artistic touches come only at the end.

## Physical units, pre-exposed

Light is given in physical units: the sun, moon and stars in lux (full sun 100,000), point and spot lights in candela,
and emitting surfaces, particles, media, the ambient sky and the sky's glow in cd/m^2 (a screen a few hundred).
Exposure is a camera's, in EV100 (a sunny day about 14.8), or stops of compensation while it adapts.

Half floats can't hold daylight and moonlight in the same units, so every light is multiplied by the scene's
pre-exposure as it is uploaded, and the exposure divides it back out (`LightUnits`, `Scene.preExposure`). At the
reference pre-exposure, 3/100,000, full sun comes to 3 on the GPU, the scale the shaders were tuned at. While the
exposure adapts, the renderer picks the pre-exposure itself (below). Things kept across frames are stored at the reference scale and scaled when drawn: a level
of detail bake's emission page is multiplied by its page material's emission, which is itself pre-exposed. Particles
take their light when they spawn. Light ranges and their cutoff are measured at the reference scale, so a light reaches
as far whatever the pre-exposure.

## Automatic exposure

The eye adapts to what is in view, not to the sky: a room lit by ceiling panels is about ten stops dimmer than a sunny
field and should still read as a lit room. `auto_exposure.comp` meters absolute luminance, the pre-exposure taken out,
and the exposure takes three quarters of the stops between the adapted luminance and a bright day away
(`ExposureMath`): the room shows two and a half stops darker than the field, a moonlit night darker still, and night
stays dark without a floor or a night knob. Full adaptation was tried and made a dusk forest look like day.

- **Absolute, not relative:** metering the pre-exposed color with limits a few stops either side of it tied the eye to
  whatever pre-exposure the game set. Lotomation set it from the sky, so a lamp-lit room by day sat under the
  meter's darkest bin and drew near black. The absolute curve is the one Lotomation had built by hand for nights
  out of a sky-driven pre-exposure and a compensation, so outdoor days and nights look as they did.
- **Pre-exposure follows the eye:** the CPU reads the adapted luminance back a frame or two late and pre-exposes the
  next frames so it lands near 0.03 on the GPU, keeping dim rooms and nights in the half floats' precision. It
  never goes below the reference, above 128, or so high that the directional light passes 100 on the GPU, since a
  dim room's pre-exposure would take sunlight through a window, and the sun's disk, past what half floats hold;
  the sky also clamps to the half float maximum. It moves at most two stops a second, so history buffers (TAA, fog,
  the visibility filter) see small changes rather than rescaling.
- **Compensation is the player's:** `GraphicsSettings.exposureCompensation`, the Exposure compensation option, shifts
  the shown exposure by whole and half stops for taste and screens. It changes nothing about the light.

## Many lights: clustered culling

Players will place hundreds of torches, lamps and glowing machines. The view frustum is split into a 3D grid of
clusters; a compute pass assigns each light to the clusters it touches, and deferred lighting reads only its
pixel's cluster list. Lights are owner-tagged handles like instances; the game decides which blocks emit light.
Under `LightHierarchy.MIN_LIGHTS` (1,024) lights each cluster tests every light, which is exact and cheapest
there; from that many on it takes a lightcut of a light tree instead (below).

## Many lights: lightcuts

A torch on every block (the gate's `.torchGrid=1`, 12,851 torches) overflowed clusters' 256 lights and made the
light pass the frame's biggest cost by looping over them. Keeping each cluster's strongest 256 (a strength
histogram, then a second pass) fixed the squares along cluster tiles but not the cost; it stays as the path with
`GraphicsSettings.lightCuts` off.

- **Tree:** `LightHierarchy` builds a binary tree on the CPU each frame, splitting Morton-sorted world positions
  where the codes first differ (Karras 2012), so it doesn't change as the camera moves. Its inputs are worked out
  again rather than read back from the mapped lights buffer, which cost about 35 ms a frame. The middle split
  holds up for torch grids; bottom-up grouping by similarity is the option if mixed light sizes sample poorly.
- **Merged lights:** each group is also a light after the real ones, at its lights' intensity-weighted center
  with their total intensity, so lights, fog and particles shade it unchanged. Walter's choice of the brightest
  light's position put equal torches' groups at a corner, doubling the error and leaving seams between clusters
  that cut the tree differently.
- **Cut (Walter et al. 2005):** per cluster, a max heap of groups ordered by power over the squared distance to
  the cluster box's nearest point; split the strongest until 256 entries or every merged group could bring at
  most `lightCutError` (2%) of the cluster's total. Groups holding a spotlight or a shadowed light always split.
  The heap lives in local memory, so at 200 lights the tree costs 0.09 ms against 0.03 ms; the paths tie near
  1,000 lights, hence `MIN_LIGHTS`. A cut error of 0.005 would bring tile-edge steps from 1.5 to 1.49 times the
  nearby gradient, at 3 ms more on the full grid.
- **Results on the torch grid:** frame 16.5 to 6.7 ms with strongest-8 rays (25.4 to 13.4 ms with sampling),
  within 0.7% of cut error 0; 1,000 scattered lights are within 0.1% at the same frame time.

## Light visibility

Lights without a shadow map are shadowed by occupancy rays. Tracing only each pixel's strongest 8 lights showed
blocks and stripes where groups of torches straddle a wall, since which 8 win changes from pixel to pixel.

- **Sampler:** `lightSurface` keeps the exact unshadowed sum U of those lights and sends `occupancyRaysPerPixel`
  rays to lights drawn in proportion to their luminance, stratified along the running weight, so their mean
  visibility estimates V = sum(w v) / sum(w) without bias; a pixel with that many lights or fewer is exact. A
  ray toward a merged light walks down the tree by power over squared distance to the point (Yuksel's stochastic
  lightcuts, 2019), reusing where the sample fell in the light's share as its random number. The unshadowed sum
  stays deterministic, so lit open areas have no noise. Random numbers: a 64 x 64 void-and-cluster blue noise
  tile shifted by the golden ratio each frame.
- **Filter:** a pass of its own on the single V channel, not TAA's, since V holds no texture to blur; the sun
  and point shadow maps are deterministic and stay out of it. `VisibilityFilter` reprojects with TAA's depth
  match; history (V, its second moment, a count up to 32 and U's luminance) blends by max(1/count, 0.05) and drops
  when U's luminance doubles or halves, the depth match fails, or a sampled ray crosses a box whose surfaces
  changed in the last 4 frames; it keeps fewer frames (down to 3) the more of the light comes from lights that
  moved. Four 3 x 3 a-trous passes (steps 1, 2, 4, 8) stop at depth planes, normals and V differences over the
  variance of the mean. About 0.35 ms at 1920 x 1017, from the five full-screen passes rather than the taps.
- **Without history:** translucent surfaces, water and particles keep the deterministic strongest-N rays.
- **Known limits:** shadows detach from fast occluders near a light (carried torches), and very low light leaves
  unstable noise.
- **No varying ray count:** spending more rays where history is short (after VRRT, Olejnik 2026) was built and
  measured, then taken out. It matched a settled reference a little better with a lantern carried at a run, but
  rays are a small part of the light stage: 1 to 8 rays a pixel moved the 200-light HUTS scene from 2.10 to
  2.30 ms and GLASS and JUMBLE not at all. The cost is shading's walks over each cluster's lights. Temporal
  gradients weren't needed either: the running lantern looked fine, and moving characters and crates aren't in
  the occupancy volume, so nothing filtered follows them. Revisit if rays get expensive (longer-reaching lights, a
  larger occupancy volume, a higher budget). The gate's `.runTorch` test stays.
- **No GI:** cone tracing through the occupancy volume was planned as the cross-platform GI and dropped once
  visibility and lightcuts were built. A path-traced mode would map well onto baked sections (a BLAS per
  section, rebuilt on rebake) but MoltenVK has no ray tracing, so it would be Windows and Linux only.

## Glowing media light the world

A medium volume's glow (`MediumVolume.emission`) only lit itself toward the camera: a glowing cloud over a fire
left the ground under it dark. `MediumLights` gives each glowing volume that reaches the view a stand-in point
light at its middle, added after the placed lights in `LightCull`, so it joins the clusters, the light tree and
the visibility sampler like any light.

- **How bright:** a ray across a uniform medium sends back e (1 - exp(-s L)) for glow e per unit of extinction s
  over a chord L. Over the volume's mean projected area A (a quarter of a convex shape's surface) with its mean
  chord V / A, that is I = e A (1 - exp(-s V / A)): all of its glow, e s V, while it is thin, its glowing face,
  e A, once it is thick. Within 5% of a ball's exact integral at every thickness (`MediumLightsTest`). The soft
  edge counts as half its width of medium and the noise as half its strength off the density, their means.
- **A ball, not a point:** a point light at the middle of a 6 m cloud would blaze in the fog and on whatever is
  inside it. The light keeps the radius of a ball that looks as big, sqrt(A / pi), and nothing nearer than that
  gets brighter: outside a uniform ball its light falls off exactly as a point's at its middle. Point lights have
  no cone, so the light struct's `cosInner` holds the radius for them (`lightRadius` in `light_struct.glsl`)
  rather than growing every light by 16 bytes for the few that use it.
- **Soft shadows:** rays toward a ball light aim at a point in the ball and stop where they enter it
  (`lightBallEntry`), so its shadows soften as a ball that big softens them and the medium doesn't dim its own
  light twice (the intensity already counts what it absorbs). Those rays always go to the visibility filter,
  even for one light. Their three random numbers step by the R3 sequence (Roberts 2018) a frame, each from its
  own place in the blue noise tile: with one golden ratio step for all three a pixel's samples lie on a line
  through the ball and never average out, which left a fixed grain in the penumbra.
- **No shadow maps** for stand-in lights: they move with the media and are soft anyway.
- **Content:** a fire with a gameplay light and a glowing medium over it gets both lights. Give content a light
  or a glowing medium, not both.

## Shadows: a budget, and caching what doesn't move

- **Point and spot lights:** a per-frame budget of cube maps (`GraphicsSettings.pointShadowBudget`, 8 by default),
  spent through a lightcut-style tree on the most important lights, with lights close together sharing a map. What
  doesn't move is cached per face and redrawn only when something in reach changes; what moves draws every frame
  into a second layer.
- **Sun:** the near cascade follows the view; the middle and far cascades stay put in the world and redraw only when
  they step, the sun moves 0.25 degrees, or something inside changes (`ShadowInvalidation`), with moving casters in
  a per-frame layer.
- **Cascade splits stay logarithmic from the 0.01 m near plane.** Past the middle cascade (about 13 m at a 192 m
  view distance) moving things get about 20 cm texels, which shows as diagonal bands near a turned crate's
  contact edge. Starting the spacing at 1 m (splits 8.7, 38 and 192 m) removed them but cost the shadow stage
  0.47 to 0.83 ms at the 95th percentile and 1.7 to 2.7 ms worst on a TERRAIN walk, so the bands were left.
- **Moving meshes are alpha tested in point light shadows,** as in the sun's, so a flat cut out figure casts its own shape
  rather than its quad's. Every standard mesh goes through the one alpha testing pipeline, as in the cascades. Baked
  sections aren't, so their leaves still cast the shadows of whole quads from point lights.
- Lights past the shadow budget would shine through walls, which a block game shows at once, so occupancy rays stop
  them (below).

## Sky light underground

A top-down sky occlusion map of what doesn't move dims sky light under cover, down to
`GraphicsSettings.skyLightFloor`, and stands in for the sun's shadow past the cascades. The sky (a skybox, an HDR map
or the physical sky) lights the scene through a prefiltered cube and spherical harmonics, with occupancy AO along
bent normals and short reflection rays. The physical sky's strength is separate from ambient. Caves whose ceiling
is beyond the view distance get daylight; see the open question on a sky-occlusion input.

## Occupancy volume

Three toroidal clipmap levels of 128^3 voxels (1, 2 and 4 m), voxelized on the GPU from baked meshes and far
sections' bricks. It gives large-scale AO and short visibility rays toward the 8 strongest lights at each pixel
without a shadow map per light. A changed box says what changed (a surface, level of detail, a swap within its
error), and the occupancy volume takes only surfaces, since it is voxelized from sections alone.

Lights without a shadow map sample it for their visibility, see light visibility above.

## Contact ambient occlusion

The occupancy volume's finest voxels are 1 m, too coarse for the creases between blocks: seen from above in
shade, a terraced slope read as one flat lawn. Contact AO fills that in from the depth buffer.

- GTAO (Jimenez et al. 2016) over the alternatives: it integrates the cosine-weighted visible arc per slice, so it
  is the same ambient occlusion the rest of the lighting means, not a darkening to tune by eye, and it costs about
  what SSAO does. Its multi-bounce fit keeps bright blocks from going grey in their creases. The fit is per
  channel, and the diffuse ambient light takes its color: the light kept is grey times a tint averaging 1, so a
  tinted surface's creases keep its color, as light bouncing between its own faces does. Averaging the channels
  to one grey value, as it was first written, turned creases in colored surfaces grey.
- Half resolution, 2 slices of 4 steps each way, out to 1 m. Block creases are wide, and TAA averages the noise,
  which turns every frame. About 0.04 ms from 15 m up and 0.13 ms close to walls at 1920 x 1017.
- The upsample weighs the 4 half resolution texels by how near their depth is, so occlusion doesn't bleed across
  edges onto what is behind them.
- It multiplies with the occupancy AO rather than taking the smaller. The occupancy AO's first sample counts 1.5
  voxels out (1.5 m at the finest level), past contact AO's 1 m, so the two see different distances and the product
  is the visibility of both. Captures with the minimum instead were nearly the same (0.06% of pixels more than 8
  levels apart), so nothing was being counted twice.
- Specular occlusion comes through the material's occlusion and Lagarde's term, as for baked AO. A bent cone from
  GTAO would need a 4 channel target for reflections in 1 m creases, which barely show.
- Preview views don't run it; they draw single models, without the world's creases.
- Occlusion cast by something moving would trail behind it, since the still ground under it keeps a long TAA
  history. Only taps that occlude (above the surface's own plane and raising the horizon) are checked against the
  motion target, so open ground fetches nothing extra; a hit marks the pixel in a second channel, adds a slice,
  and caps TAA's history there without tightening its clip, which would make the ground's texture flicker. About
  0.01 ms with movers on screen.

## Temporal anti-aliasing

TAA runs on the final HDR color. The light visibility filter is a separate pass on a single channel, because the
visibility ratio holds no texture to blur, and the deterministic sun and point shadow maps stay out of both.

Motion vectors cover only what moves on its own: the camera's own move is already exact from depth, so the g-buffer's
motion target holds the surface's move beyond it, and is 0 for everything else. Only the standard and skinned
pipelines write it; terrain, baked sections, LOD worlds and volumes leave it alone with a per-attachment write mask
(which needs the independentBlend feature) instead of writing zeros, so still geometry costs no extra bandwidth.
Instances keep their last transform in a GPU motion history table the transform shader reads and rewrites, tagged
with the slot's generation so a new instance in a reused slot doesn't take the old one's move. Skinned instances
carry last frame's palette and model matrix, packed after this frame's; one not packed last frame takes this
frame's, so it doesn't jump. Models posed by the animation compute pass get only their rigid move.

History on a moving surface is worth less than on a still one: it is resampled from a new place every frame, and
its edges cross other surfaces whose depth test can pass by chance. So a fast surface keeps at most a few frames
and clips tighter, which trades a little aliasing in motion, where it is hard to see, for no trails.

## Shadows through glass

Moment shadow maps for see-through casters, as in Smolder (Mueller 2026): per sun cascade, translucent maps at
1024^2 (RGBA32F moments of depth weighted by absorbance, RGBA16F absorbance per color plus its average),
reconstructed with Peters and Klein's 4-moment Hamburger bound, so a receiver between two panes takes only the
front one. 32-bit moments, because 16-bit needs the optimized quantization; about 72 MB.

- A pane passes (1 - a) + a c per color, the same as the transparent pass shows white light through it; far
  bricks' see-through voxels cover 1 - exp(-extinction * length) the same way, up to their first solid voxel.
- One culled list of translucent meshes in any cascade, drawn into each cascade's maps additively; the near
  cascade every frame, cached ones only when they redraw; nothing while the scene has no see-through material.
- Surfaces, fog, particles, bricks and the water's surface all take the transmittance, so fog behind stained
  glass is colored.
- Volumetric particles' smoke goes into the same maps, so it shades the ground, billboards and other smoke. Each
  ball is a square facing the sun whose absorbance and depth moments are integrated along each line through it,
  in closed form for its (1 - (d/r)^2)^2 profile, as Smolder treats volumes, rather than put at one depth. While
  smoke is alive every cascade's maps are drawn each frame, since it moves: about 0.1 ms.
- Points in a medium (fog froxels, particles) take the share halfway between the bound and the bound plus the
  weight at their own depth. Inside a smooth spread like a smoke ball the bound alone lags far behind (16% of a
  ball in front of its middle instead of 50%); the midpoint follows it within a few percent. Surfaces keep the
  bound, since at a pane's own depth the midpoint would shade the pane by half of itself.
- The fog already shades each froxel by the balls it lies in, exactly and with their multiple scattering, so it
  divides those balls' own optical depth toward the sun back out of the maps' transmittance and takes only the
  other balls and the glass from them.
- Under water, the light stage dims the sun along its refracted path by the water's extinction and the sky by
  (a + b_b) / 0.8 per meter, from the water map. Past the water map (128 m) bottoms aren't dimmed on the light's
  way down; far bottoms are mostly hidden by the view path anyway.

## Transparency costs

- Each transparent stage is timed on its own, behind the water too.
- Zero transmittance, as in AVBOIT: a translucent surface, particle or brick with under 1/256 of the light
  reaching it from in front is dropped before it is lit. `OitCullDepth` writes the scene's depth brought forward to
  where each tile's light runs out, and the transparent stage tests against it, so hidden layers aren't shaded.
- Lighting detail falls with the light in front of a surface, as Smolder lowers its lighting rate: AO looks only
  along the normal below 0.5, and below 0.3 nothing reads the occupancy volume. The first wall of glass keeps full
  detail. On the GLASS recipe this took the GPU from 10.0/12.4 to 4.8/5.4 ms.

## Sheen and fibers

Sheen was Burley's, a grazing term added on top of the rest, which gives more light than arrives
on a bright surface with full sheen. Zeltner's sheen (2022) is a layer: what it reflects, from its
albedo fit, is taken from the surface under it, so velvet keeps its energy. Its lobe is a linearly
transformed cosine, cheap to evaluate, and MaterialX's fits are Apache 2.0. Ambient light uses the
same layering, with the sheen's albedo standing in for its lobe.

Fur and hair are lit as fibers, not surfaces, when a material has the `fiber` flag: Karis's 2016
model of Marschner's three paths. It was picked over Kajiya and Kay, which isn't physically based
and has no forward scattering, and over Chiang's 2016 model, which needs tables or sums of
lobes per path for a cost the fur budget doesn't have. Checked in `FiberMathTest`, a white fiber's
paths sum to about 1 over the sphere. Karis's diffuse for light scattered between fibers is added
on top of the paths and sums past 1, so here it takes a share of the light instead, the
subsurface, and is normalized: no share keeps a lone strand's look, a full share a soft coat in
the base color, and neither gains energy.

Karis lights fibers by ambient light as one light from across the fiber, widened. That swings
from a third to almost nothing as the view tilts along the fiber, far from what the paths give
summed over the sphere. Ambient light uses fits to those sums instead: R, TRT and half of TT, as
the body under the fibers hides about half the light that would pass through them.

The material keeps its fields: the base color is the fibers' color, the roughness their highlights'
width along them, the specular the reflected highlight's strength, the subsurface the scattered
share. The flag is a bit in the asset's existing flags, so the format's version stays. Fibers lie
along the tangent; a mesh without tangents is lit as a surface. Light from well behind the surface
fades out, as the body under the fibers would hide it from lights that cast no shadows.

## No fur geometry

Fur is drawn as the mesh's own surface with the ordinary material: its shape comes from the mesh
and its look from anisotropy and subsurface, which read as a soft coat at no extra cost. Fur grown
from the mesh was built and taken out again. A layer pushed out by the fur's length and marched per
pixel through strands on a texture grid, even as a medium with stochastic transparency, looked like
cutout flakes on a clear shell rather than hair. Sixteen shells drew combed strands, but as a thin
noisy skin far less deep than a coat, at 0.50 ms on the gate's fur cuffs against a budget of about
0.3 ms; a coat deep enough to look real would take many times that. Strands and fur casting its own
soft shadows were ruled out from the start.

## Clouds

`Scene.setClouds` puts a layer of clouds under the physical sky, at every quality: coverage, the
layer's bottom and top (1500 to 3500 m by default), its densest extinction and a wind they drift with.
They follow Schneider's Nubis (SIGGRAPH 2015 to 2017) and Hillaire's Frostbite clouds (2016): a march
through noise at half resolution, rather than a mesh or a skybox texture, so they move, light by the sun
of any hour and throw shadows.

- **Noise:** `cloud_noise.comp` fills three textures once, the first time clouds are drawn, all tiling:
  shape (128^3, Perlin noise sharpened by Worley noise, with Worley noise at three frequencies for the
  billows), detail (32^3, Worley noise, eroding the edges up close) and weather (256^2, where clouds
  gather and how tall they grow). They live in the environment's descriptor set, which every pass that
  sees clouds already binds. The world's offset into them is wrapped to a 120 km period all three tile
  in, so floats stay small however far the camera goes.
- **Coverage means coverage:** the Perlin-Worley and weather noise fall in narrow bands (most of the
  shape noise between 0.56 and 0.77), so a plain remap left a coverage of 0.5 almost overcast. Both are
  spread to 0 to 1 when the noise is made, and the shape's threshold for a cover was fitted to the noise
  so about that share of the layer's columns hold cloud: 0.2 gives 23%, 0.5 gives 53%, 0.8 gives 83%,
  closing into overcast at 1. The weather noise sways the cover from place to place by up to half,
  fading by 1 - coverage^2, so a full cover is overcast everywhere rather than broken where the
  weather noise is low (the fit was made with the full sway, so covers past about 0.6 come out a little
  cloudier than it says).
- **Light:** each step sees the sun through the atmosphere at its height and through the cloud toward
  it (six steps, spaced wider as they go); two Henyey-Greenstein lobes (0.8 forward, -0.3 back, a quarter
  back) and three of Wrenninge's octaves for light scattered more than once; and the sky from all around,
  half as much at the bases. Light diffuses deep through a cloud where the octaves die out, so a slab of
  optical depth d also lets 1 / (1 + 3/4 (1 - g) d) of the sun through spread evenly (Bohren 1987, g =
  0.85 for droplets): without it a thick cloud's base went black, where real ones are gray. No powder
  term: it darkens edges to look right rather than by any physics. The sun goes out of a step once the
  planet hides it there, which the transmittance table alone doesn't know: just after sunset the clouds,
  2 km up, still catch it red, and later only the sky's glow lights them, so at night they are dark.
- **The sky:** `clouds.frag`, half resolution, only where a pixel shows sky, 64 steps jittered by blue
  noise each frame, which the anti-aliasing averages; the skybox puts them over the sky and sun before
  the fog in front. The air between dims them toward the sky's color by the distance to their weighted
  middle, so far clouds fade into haze. The layer curves down with the planet, so it meets the horizon.
- **Shadows:** `cloud_shadow.frag` looks down on 16 km of the layer around the camera, 512^2 texels, each
  the optical depth along the sun ray through the layer's middle height there. A point slides along the
  sun's slope to that height to find its ray and takes the part of the depth above it, so the shadow
  works from the ground to inside the layer. The map is centered where the camera's sun ray crosses the
  layer and snapped to its texels, so shadows don't crawl. `sunVisibility` multiplies it in, so every
  surface, water, particle and froxel the sun lights gets it.
- **Inside them:** when the layer comes within the view distance, the froxels hold the clouds as fog,
  with their depth toward the sun going into the multiple scattering terms as other media's does, and
  the sky's march starts where the froxels end. Flying up through them works at any quality.
- **Sky light:** the environment capture marches them too (32 steps, four toward the sun), so the sky's
  light dims and greys under a covered sky. It is captured again whenever the clouds over the camera
  are 500 m from where they were, by the wind or by moving.
- **Cost:** 0.8 ms in the gate's `clouds` preset at 1920x1080, the shadow map and the sky together,
  at High and Ultra alike.

## Conventions

y is flipped in the projection and depth runs 0 to 1. Colors are authored in sRGB and decoded exactly; lighting is
linear HDR in physical units, pre-exposed on upload, tone mapped once, with partial auto-exposure.
