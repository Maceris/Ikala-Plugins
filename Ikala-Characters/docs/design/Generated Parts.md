# Generated parts

partgen (`tools/partgen`) turns a written brief into a fitted, rigged part: a picture (SDXL with ControlNet, guided
by a mannequin render), a mesh (TRELLIS.2), a fit in headless Blender per kind of part, clothing forms, and editor
captures for review. Its output is an ordinary part definition, the same as a hand-made one would be; rule files,
prompts and limits stay in `tools/partgen` and never reach content.

## Line up from the picture, not the mesh

TRELLIS keeps neither the picture's up nor its front for a piece on its own, and fitting a piece to the skin could
turn it the wrong way round. Pieces are lined up from the picture's outline, the piece's open end and which way it
sticks out, then placed. Accessories are turned to the picture the same way before their socket fit.

## Push the fitted mesh; never rebuild it per form

The first clothing forms rebuilt each garment as a shell for each form. That took 20-60 minutes a mesh and lost its
UVs, so its baked textures no longer fit. Forms now move the one fitted mesh out (morph targets), keeping its UVs and
topology. Normals turn with the faces they move with, or pushed clothing kept the unpushed shading.

## Export morph targets whole

The engine's glTF importer reads no sparse accessors, so morph targets are exported whole.

## Armor is made from the skin

Gloves, boots and pauldrons kept as generated meshes didn't sit right on the hand, foot or shoulder. They are made
from the mannequin's own skin instead, pushed out onto the generated piece and cut at its ends, with the piece baked
onto it for color and detail. Gloves and boots are body parts, a part per side, the right mirrored from the left;
the mannequins are symmetric to under a millimeter.

## Each body variant gets its own fit

Parts are fitted to each body variant against its own radii. Body parts are carried to the other body through cages,
which leaves a few folded faces; shell layers and armor are built from each body's own skin, so they aren't carried.
A hand-made placement is kept only for the variant whose mesh it was made with: female hats once sat 15 cm low on a
placement left over from another mesh.

## Hats find the crown ring

A hat's crown is measured at the innermost ring that goes all the way round, not the narrowest slice: a turned-up
brim or a crown's points made a narrow slice that scaled a sun hat three times too big.

## Helmets fit by their inside

A helmet is sized by its cavity, found with rays cast out from its axis: the smallest size whose inside holds the
skull from the top of the head down to the brow, a little to spare each way round. Sizing its outside to the head
and stretching it down to the chin made every helmet as tall as a great helm: a kettle helm came out 53 cm wide on a
19 cm head. Measured from inside, brims, knobs, crests and the shell's thickness don't count, and a helmet reaches as
far down as its own shape goes. The cavity's top is the median of rays cast up from a ring round the axis, not one up
the axis itself, which went into a kettle helm's hollow knob and made the head fit inside the knob. The cavity must
hold the whole head wherever the helmet covers it, not only the skull above the brow: checked only that far, a kettle
helm's dome ended over the ears, which poked through it. A solid mesh with no cavity still falls back to the outside
fit.

## Bake before pushing out of the skin

A piece fitted without a skin shell, like a helmet, is baked from the generated mesh first and pushed out of the skin
after. Pushed first, the moved vertices' bake rays started off the generated surface and picked up whatever lay
there: a kettle helm's brim and a made-up emblem smeared along the bottom of its dome near the ears. The push only
moves vertices, so the texture follows by the UVs.

## Gray garments and the painted area

Where a picture painted a garment is told by color against the gray render of the mannequin it was painted over, and a
garment built from the skin is cut there. Gray metal on the gray mannequin, at about its lightness, can't be told
apart that way: a chainmail shirt, a breastplate and leggings came out 53-66% holes and were built in scattered pieces
that folded over each other and into the body. So:

- Neutral regions are opened up again (for the bare neck in a shirt's collar) only where they are also about as light
  as the render, for a garment that isn't colored; opening every neutral region cut a gray garment full of holes.
- A painted area more than a quarter holes, once closed over its gaps, stops the fit with a message, rather than build
  a garment from it. Garments that came out whole leave 5-11%.
- A skin-tight garment shaded like the mannequin's skin can take its layer's whole mask instead (`"fit": {"wholeMask":
  true}` on its brief).

Painting over a mannequin of a loud color, like magenta, would make the painted area easy to find, but the picture is
inpainted over that render: the mannequin's skin left inside the mask, and the reflections on metal and satin, would take
the color into the garment's texture. It needs a test batch before it replaces the gray.

## Unreached garment texels take their neighbors' colors

A garment's sides and back are colored from the front picture projected through it, and texels whose projection
falls too far outside the garment's outline take the colors of the nearest texels it does reach, on the garment in
3D. One typical color for all of them made a flat, lighter patch with speckled edges on the back of a blazer's
shoulder, which projects onto the neck in the picture.

## Occlusion is baked from the fitted mesh

Garments, extensions and body parts take ambient occlusion from their own fitted mesh, not the generated one.
TRELLIS.2's sheets have an inner side a few millimeters from the outer one, and a furry part is a hollow wall a few
centimeters thick: occlusion rays from the inner face meet the outer one right away, so a fox tail baked from the
generated mesh came out black in patches. The fitted mesh loses the generated one's fine creases in its occlusion, which
its normal map still shows.

## Hollow parts are filled before they are reduced

The generated mesh is remeshed into one closed surface before it is reduced, and a hollow part remeshed as it was kept
a wall facing into its hollow, joined to the outside through gaps in the generated surface: a third of a fox tail's
faces, never seen, spending its triangles and texels. Deleting the faces that looked inward cut holes where that wall
joined the outside. So the part is filled in voxels first: the voxels its surface passes through are grown a few
voxels to close the gaps, everything the outside can't reach is filled, and the fill is shrunk back. The fill, shrunk
two voxels more, is remeshed together with the generated surface, which keeps the outside. Remeshed on its own, the
fill's voxel steps rippled over a hat's crown and a wing's membrane. Parts that weren't hollow, like hats, horns and
wings, come out within about a percent of before.

## Fur is the mesh's own surface

Fur isn't grown or drawn in layers (see "No fur geometry" in Ikala-Graphics' docs/design/Lighting.md): a furry part's
shape is its fitted mesh, its tufts are in the normal map, and its look is its material's. TRELLIS.2 gives fur a texture
that is mostly see-through, and the fit drops see-through faces lying over a solid surface, meant for a clear shell
around a part. Its ray inward from a fox or lion tail's outside met the far side of the hollow tail, so it dropped a
quarter of each tail's outside, the lion's tufts with it. A surface counts as under a face only if it faces the same way.

A brief says `"material": "fur"` for a furry part, which gives its material slot the `ikala:mat/fur` template. Material
templates hold the shading a part's textures don't: how much light scatters under the surface and how much it catches at
grazing angles. Fur takes a third subsurface, as the soft coat the user picked has, and some sheen. That coat was also
anisotropic, which stretches highlights along the surface's tangent; a fitted part's tangents follow its texture layout,
which runs any way across the fur, so anisotropy waits for a layout combed along the part.

## Backs come from a back picture

The front picture's blur makes a garment's back a smeared copy of its front: no seams, quilting or drape of its own,
and front detail like a belt's tassel printed through. When a garment has a picture from behind, its back is colored
from that the way its front is from the front picture, and the sides blend the two. The back picture is the
mannequin's back render edited to wear the garment, with the front picture as a second reference, so it lines up with
the back camera as the front does with the front one and goes straight onto the part. A multi-view model painting six
views from the part's geometry (MV-Adapter) was tried first: it sharpened fronts but made backs up, a robe orange in
front and cream behind, gray patches where it imagined the body showing through, and different on every seed. The
edited backs matched their fronts in color and kind for all six garments tried. The back picture's cut-out only
reaches as far as the front's painted area seen from behind, so a back that dressed more of the mannequin, like a
collar on a skirt's bare neck, adds nothing. A back picture is made from the pick after review rather than for every
picture, since only the fitted one needs a back, and the fit stage makes any a garment lacks, so a fit never falls
back to the front's blur only because a step was skipped.

## Tints match across bodies

Tint groups are found per mesh by color, so the same hat on two bodies could put its band on different palette
channels. Variants after the first take the guide's channels by color (`--match-tints`). Small but distinct colors
keep their own group, or a tricorn's trim merged into its felt.

## Rigid accessories are cut where hidden

Generated accessories are closed solids. Faces more than 3 cm inside the body are cut before decimating, which saves
triangles where they can't be seen. Cutting closer would show holes when a hat rests out on hair.

## The capture editor stays in sync

Captures run the asset editor headless from its own folder, and an old copy of the plugins there once loaded stale
resources. partgen copies the asset editor's build in (`editorSource`) before each capture run, and the editor exits
when its script ends.
