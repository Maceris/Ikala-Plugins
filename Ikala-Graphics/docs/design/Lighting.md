# Lighting

Direct lighting is fully dynamic, with nothing baked into blocks. Lighting stays physically based: caves come out
very dark, and that is accepted as what reaches them. Artistic touches come only at the end.

## Physical units, pre-exposed

Light is given in physical units: the sun, moon and stars in lux (full sun 100,000), point and spot lights in candela,
and emitting surfaces, particles, media, the ambient sky and the sky's glow in cd/m^2 (a screen a few hundred).
Exposure is a camera's, in EV100 (a sunny day about 14.8), or stops of compensation while it adapts.

Half floats can't hold daylight and moonlight in the same units, so every light is multiplied by the scene's
pre-exposure as it is uploaded, and the exposure divides it back out (`LightUnits`, `Scene.preExposure`). At the
reference pre-exposure, 3/100,000, full sun comes to 3 on the GPU, the scale the shaders were tuned at; a game raises it
for a night lit by the moon. Things kept across frames are stored at the reference scale and scaled when drawn: a level
of detail bake's emission page is multiplied by its page material's emission, which is itself pre-exposed. Particles
take their light when they spawn. Light ranges and their cutoff are measured at the reference scale, so a light reaches
as far whatever the pre-exposure.

## Many lights: clustered culling

Players will place hundreds of torches, lamps and glowing machines. The view frustum is split into a 3D grid of
clusters; a compute pass assigns each light to the clusters it touches, and deferred lighting reads only its
pixel's cluster list. Lights are owner-tagged handles like instances; the game decides which blocks emit light.
Light culling tests every light against every cluster; cull against the view first if counts grow.

## Shadows: a budget, and caching what doesn't move

- **Point and spot lights:** a per-frame budget of cube maps (`GraphicsSettings.pointShadowBudget`, 8 by default),
  spent through a lightcut-style tree on the most important lights, with lights close together sharing a map. What
  doesn't move is cached per face and redrawn only when something in reach changes; what moves draws every frame
  into a second layer.
- **Sun:** the near cascade follows the view; the middle and far cascades stay put in the world and redraw only when
  they step, the sun moves 0.25 degrees, or something inside changes (`ShadowInvalidation`), with moving casters in
  a per-frame layer.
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

The planned next steps (stochastic lightcuts for visibility, then GI by cone tracing through this volume) are in
the plan doc.

## Contact ambient occlusion

The occupancy volume's finest voxels are 1 m, too coarse for the creases between blocks: seen from above in
shade, a terraced slope read as one flat lawn. Contact AO fills that in from the depth buffer.

- GTAO (Jimenez et al. 2016) over the alternatives: it integrates the cosine-weighted visible arc per slice, so it
  is the same ambient occlusion the rest of the lighting means, not a darkening to tune by eye, and it costs about
  what SSAO does. Its multi-bounce fit keeps bright blocks from going grey in their creases.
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

TAA runs on the final HDR color. The planned visibility filter for stochastic lightcuts is a separate pass on a
single channel, because the visibility ratio holds no texture to blur, and the deterministic sun and point shadow
maps stay out of both.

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

## Fur

Fur is one layer, the mesh pushed out along its normals by the fur's length and drawn after the
rest of the scene, whose pixels march down to the skin through a field of strands. Stacked shells
were the other choice: tens of draws of the whole mesh, slices that show at the silhouette, and
fins to hide them. Strands as geometry were ruled out, as was fur casting soft shadows of its own:
the budget is about 0.3 ms for fur filling a quarter of the screen. The gate's cuffs cost about
0.05 ms seen from a few meters and 0.11 ms filling much of the screen.

The field lives in texture coordinates, so it follows skinning and stretching for free, and the
density counts strands across the texture's width, not a meter; content paints the length map to
match. Each pixel finds how texture coordinates change a meter along the surface from screen
derivatives, the full two by two, so stretched texturing keeps round strands. Eight steps a ray,
started at a jittered point each frame, give a soft edge that temporal antialiasing smooths and
bound the cost of rays that graze the layer.

A ray that kept going past a curved surface's silhouette as if it were flat met strand roots that
aren't there and drew a dark band. The march bends the skin away under the ray by the surface's
curvature, from how the normal turns across the pixel, and stops a ray once it leaves the top of
the layer.

Strands are lit as fibers along their own direction, the comb bending them as they lean. Their
roots are darkened by the root tint and get less ambient light, through the strands above, but
direct light isn't darkened: the shadow maps see only the mesh, so the fur's own shadowing would be
the soft shadows the budget leaves out.

Clothing over fur presses it down rather than sitting past its full length, so a sleeve over a
furry arm doesn't look padded. The fur layer can't know what is over it, so each skinned part
scales its fur's length per joint, a byte each, blended by the skin weights as the joints'
matrices are. One scale per part wasn't enough: one part often runs past where clothing ends, a
sleeve over the arm and a bare paw, and blending by weight fades the fur back up at the cuff
without a mask. A scale per clothing slot would have needed a slot on every vertex. The character
runtime sets the scales from what is worn over each part.

## Conventions

y is flipped in the projection and depth runs 0 to 1. Colors are authored in sRGB and decoded exactly; lighting is
linear HDR in physical units, pre-exposed on upload, tone mapped once, with partial auto-exposure.
