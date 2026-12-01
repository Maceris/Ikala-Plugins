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
onto it for color and detail. A pair is one shell and its mirror; the mannequins are symmetric to under a millimeter.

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
the axis itself, which went into a kettle helm's hollow knob and made the head fit inside the knob. A solid mesh with
no cavity still falls back to the outside fit.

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
