# Deformable Surfaces

Soft layers that take prints and fill back in, like snow, sand, mud or ash. Graphics offers a general height-field
layer; Lotomation uses it for snow first. Graphics knows nothing about snow: the game decides which cells hold a
surface, how deep, its save format, snowfall and which things stamp it (Lotomation's `docs/design`, Snow).

## API: a height field per section, in the game's steps

A section can carry a `SurfaceLayer`: per column a top, a depth, a material, an optional refill rate and a pressable
flag, plus a ring of the neighbors' tops for side faces across section borders. Heights come in the game's own steps
(Lotomation's 1/16 m) and change like block edits, through a rebake.

- **A surface belongs to the section of the block under it.** Its top may stand past the section's top, because the
  empty section above isn't composed. One surface a column a section, so a roof and the ground under it are two
  surfaces only when they are in different sections.
- **It bakes into the section** as flat tops and short side faces, so far LOD, volume bricks, shadows and the sky's
  occlusion see it with no extra path.
- **Stamps are client-only and sent every frame.** Graphics doesn't save prints; prints that leave the window are
  lost, which is accepted.

## Deformation is near-only (user decision)

Prints show only within about 32 m of the camera. Everywhere else a surface counts as undisturbed at its full height:
flat tops past the patches, far LOD, cached shadow cascades, point shadows, the sky occlusion map and the occupancy
volume. Nothing outside the window reads the deformation field, so no other system has to know about it.

Only a section's own bake marks its pressable tops for patches to replace; a live level of detail world's clusters
don't. So a section feeding a live world that has pressable surfaces and lies within the patches' reach is an
override, as a freshly edited section is: it draws its own opaque blocks there and the level of detail hides its
leaves. Carrying the marks into clusters instead was not chosen: simplification merges the tops with the faces around
them, and at 32 m the level of detail draws level 0 anyway.

## The field: one atomicMax buffer that scrolls

2048 by 2048 texels over 64 m (3 cm each, 16 MiB) in a storage buffer reached by device address, rather than an
R32UI image: the same `atomicMax`, no descriptor sets, and patches read it with their own bilinear taps. It scrolls
toroidally, clearing only rows and columns that come into view. A texel packs the press depth (biased so a rim is
negative) over the height it was pressed at.

- **The deepest press wins.** Standing still doesn't dig deeper and stamp order doesn't matter, so stamps need no
  sorting and one compute pass draws them all.
- **Stacked surfaces keep their own prints.** A stamp presses only a surface whose span its height is within 0.25 m
  of, and no deeper than the surface. The accepted cost: a texel holds one print, so where prints on a roof and on
  the ground under it share a column, only the deeper shows. The gate's `.roofTest` checks this.
- **Refill and clearing skip all work until something is pressed**, so a world with no prints pays nothing. A texel
  whose surface is gone clears at once.

## Drawing: patches near, flat tops far

Pressable columns near the camera draw as pre-tessellated patches displaced in the vertex shader, in rings of 32,
16 and 8 quads a column, instanced through the GPU-driven path with no vertex buffer. Hardware tessellation is ruled
out (slow, seams between factors), and so are mesh shaders (MoltenVK lacks them).

- **No cracks:** a finer patch edge follows its coarser neighbor's line, and an edge stays at full height where the
  neighbor isn't the same pressable surface. Baked tops inside the window are hidden by vertex flags rather than
  rebaked, so moving the camera costs no bakes.
- **Normals per pixel from the field's bilinear slope.** Vertex normals faceted print walls into stairs.
- **Shadows:** only the near sun cascade draws patches, so prints shade themselves there. Cached cascades and point
  shadows leave pressable tops out and keep inward shadow-only copies of the sides, so a raised cap still casts its
  whole shadow.

## Rising: ease the drawn top, bake only the target

When a top changes, the drawn top eases to the new height over the material's blend time, and prints rise with it
at the same depth. The column table carries each top's ease offset, and patches and baked tops share one rule at
column corners, so nothing cracks mid-ease. Far LOD bakes only the target height.

- **The game must batch height steps** (one step over a region every few tens of seconds while it snows): each step
  is a rebake.
- The scene pass reads ease offsets only while some blend is running (a header flag), since the lookup cost about
  0.1 ms on every baked vertex otherwise.

## Material: physically based pressed look and glints

A material's pressed look (tint, smoothing, and the depth that reaches it fully) blends in by press depth: packed
snow is darker, a little blue and smoother. Glints are part of the sun's highlight: each world-fixed cell about a
pixel wide draws a count of facets facing the half vector from the material's facet density, divided by the count
expected, so they average to the smooth highlight and stay energy conserving.

- **Wrapped diffuse is left out (user decision)** to keep lighting energy conserving; the print walls it would light
  are mostly in the sun's shadow, and the material's subsurface value softens the diffuse light already.
- Glints come from the sun only, for now; other lights shade the highlight smoothly.
- **Light under the surface:** a material's scatter distance spreads sunlight under it by Burley's profile. Only
  Ultra draws it, by rays from samples over the field near the camera (see Ultra). The other qualities have no rays
  to find the light around a pixel, and the shadow cascades are too coarse at a few centimeters.
