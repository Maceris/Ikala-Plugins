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

Inside is told by the surface's normal at the nearest point, taken over the whole edge or corner there
(`bodies.Surface`), as clothing does. By the nearest face's own normal, points well clear of a thin ear counted as
inside it: every closed helmet had its walls pulled in to the ears from up to 8 cm away, leaving a dent on each side
and a notch in the rim, and a hood lost cloth that was never in the head.

## Meshes are made at 1024

At 512, TRELLIS sealed a helm's narrow eye slits and painted them on, leaving no opening to fit by. Every part is
reduced to its triangle count afterwards, so the finer mesh costs only the time to make it.

## Gear may have more streaks than a tail

Some TRELLIS meshes come out covered in thin upright spikes, whatever the mesh type, and a new seed clears them. Hats,
helmets, armor and accessories are checked for them as tails and wings are, by how many meters of thin upright triangles
the mesh has, but with a limit of 300 rather than 20. Their own prongs, straps and ridges are thin upright triangles too:
clean ones measure up to 243, and spiky helms 401 and 3496. The limit rests on only those two spiky meshes, so move it
if a good part is refused or a bad one gets through.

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
grazing angles. Fur takes a third subsurface, so light softens in it as in a thick coat, and some sheen. It isn't
anisotropic, though real fur is: that stretches highlights along the surface's tangent, and a fitted part's tangents
follow its texture layout, which runs any way across the fur. Anisotropy needs a layout combed along the part.

## Hands and feet are pictured from the palm and sole

A hand or a paw only looks like one from its palm or its back; from the side it is a blob with a thumb. The mannequin's
hanging hand shows the front camera its edge, so pictures of a bear paw over it came out as furry mittens, tails and
clawed human hands, and the claws never reached the mesh. An isolated hand or foot is pictured on its own, so its
slots can be turned without anything getting in the way: the body part rules turn a hand to show its palm and a foot
its sole, the view a paw's pads, toes and claws are known by. Seen square on, a sole is all TRELLIS gets, and it made a
flat paw-print plaque, so the palm and sole are tilted 40 degrees toward the front to show the part's thickness too.
SDXL draws a paw toes up, and against a guide with its fingers down the fit kept the picture's up and seated the toes
at the wrist, so the turned slots also point their fingers or toes up the picture. The fit lines the mesh up on the
slots turned that way, then turns the result back, and the bake reads the picture through the same turn. The
mannequin's long fingers still steer a picture toward a clawed hand, so a paw with short toes also loosens the guide.
A seam stops the area a picture may paint along the line its ring is seen as, which only holds when the ring is seen
nearly edge on. Seen with the sole, the ankle's ring faces the camera at 40 degrees and its line crossed the sole, so
SDXL painted only the toes; a turned guide shows nothing past its slots, so it skips seams seen that face on.
Not every foot is known by its sole: a hoof is known from the side and a bird's foot by its toes spread in front,
and over a human sole's outline SDXL drew yellow human feet for talons and gray blobs for hooves. A brief sets its own
view in its fit, as it may any rule key: the talons from the front three quarters. A hoof is still unsolved: from the
side a human foot's outline is a shoe's, and turned toes down it is too long for a hoof, so SDXL drew gray lumps.

Human feet and animal feet are different parts. A human foot part is nearly always some manner of shoe, and fits the
foot slot under the human ankle. Hooves, talons and lizard feet hang from no human ankle: an animal's foot ends a long
lower leg, a bird's scaly shank or a horse's cannon, and pictured on their own they came out as a slab with a hole for
the ankle, joined to it by a flat plate, and too long to stand without being crushed. They are generated with the lower
leg, from the knee down, so the part brings its own shank and its foot follows the leg's length.

Animal legs are not generated: taloned feet, digitigrade legs and other legs of an unhuman shape are to be made by
hand. SDXL draws a lone leg of a strange shape only by luck. Over a bird stand-in the talon pictures came right, but
TRELLIS gave their thin toes and hooked talons back as lumps, unrecognizable once fitted. Over a dog's hind leg, a
digitigrade leg came out as often as not as a whole wolf with its head on the open knee, and the legs it did draw
were a shaggy mass from knee to hock over a thin pastern. A hand-made digitigrade leg still needs its lower leg
unclothed (`unclothed`, see Unclothed slots in Clothing Fit.md), and a brief may still say so, so the size check
skips that slot. The stand-ins and the fit steps built for them below stay, for a part they would help.

## Hand-made parts join after the line-up

A body part made by hand, or in a geometry graph, is a mesh already where it goes on the male reference body, its
materials named for what they are (fur, pad, claw). Its brief names it as `source` in place of a picture, and the fit
runs only the back half: `fit_body.py --placed` cuts it at its outer seams without moving or bending it, then it is
shaped, weighted, baked, carried to the female body and mirrored like a generated part. `partgen.py mannequin <slots>`
writes the slots, their seam rings and the bulkiest clothing form over them to model against.

A source may also be a geometry graph (`*.modelgraph.yml`, Asset-Converter's model graphs) ending in a part output.
The fit builds it first with the converter's `BuildParts`, from the asset editor's build, into a glb beside the graph:
the graph is the part's source, and nothing is edited by hand between it and the fit. Its Body node reads the
reference `partgen.py mannequin` writes, so a part built on the body starts at the same seam rings the fit welds.
The reference's seam rings are edges with no faces, which Blender's glTF export leaves out unless told to keep mesh
edges. The graph's glb carries them as point groups in its scene's extras rather than as meshes, since the fit joins
every mesh in a source into one figure.

The reference keeps each slot's skin alone. The head's eyeballs and mouth sit in open sockets inside it, and the
lips curl in through the skin itself, which turned the Body node's distance field inside out round them: closed
by fans, the head's mouth still read as outside 5 cm inside the head, and meshing failed on it. A slot with holes
past its seams (only the head) is filled and rebuilt from 3 mm voxels into one closed surface.

Only body parts are made this way. Layers, accessories and armor fit over a body that varies, each with fit steps of
its own (forms, standoffs, cuts, sockets), which a mesh made against one reference body would skip. A hand-made
part's slot detail, like scales or fur clumps, is baked into its own texture by the fit, so the game reads it exactly
as it reads a generated part and needs no per-slot looks.

A graph's brief can come from the graph itself: its part output says what it covers, what stays unclothed, its
material, description and tags, and `partgen.py graph <graph>` writes that brief into a batch (`graphs` unless set),
replacing any of the same name, keeps it and fits it at once, with no review between. The asset editor's Send to
partgen runs it, so a part is shaped in the editor and fitted without leaving it; a graph's part is the reviewed
thing, seen in the editor before it is sent.

Its colors are its materials': no picture is projected, and each material is a tint group, found by baking every
material in an ID color of its own. Grouping the baked colors, as for a generated part, put black claws and a dark
pad in the gray fur's group, where they took the fur's tint. Every face of a hand-made mesh is its outer surface, so
the bake keeps them all, where it drops a TRELLIS figure's faces that look the other way from the part.

Shaping turns a generated part's faces to look away from the nearest bone before making it solid, since TRELLIS's
faces look either way. A digitigrade leg bends away from the human shin it fills, so its hock and pastern have faces
looking toward that bone; turned over, they thickened the wrong way and left grooves along the leg where they met the
rest, which baked as black stripes of occlusion. A hand-made mesh is trusted to face outward and is not turned.

Painted over the mannequin's lower leg and foot, a bird's leg still came out as a human shin and five-toed foot in
yellow scales: any guide strong enough to place the leg held the human shape, and with the guide too weak to, naming a
bird drew the whole bird. So a brief may name a stand-in (`standIn`, built in `stand_ins.py` from the mannequin's
bones): a mesh of the shape the part should have, like a bird's thin shank and four toes, that takes the slots' place
in the guides the part is painted over and in the slots its figure is lined up on. It meets the knee as wide as the
mannequin is there, so the weld is the usual one. Seen from above, its open top was painted as a bird's head in half
the pictures, so the talon leg is seen from a little above the front three quarters, not more.

TRELLIS left thin rods 5-11 cm off the talon leg, joined to it, which crossed the floor beside its foot. Its picture
never drew them, so a part lined up on a stand-in keeps only what falls on its picture's outline, a little grown, seen
from the guide's view. Keeping what lay near the stand-in instead cut the rods too, but it also cut the toes of a foot
drawn hanging down rather than spread like the stand-in's, and the stumps were rebuilt as a webbed slab. Toes TRELLIS
added that the picture didn't draw are cut as well. Its points are owned by the stand-in's slots, not by the
nearest human bone, since a bird's back toe and talons sit behind and beside the ankle, nearer the shin's bone.

A foot standing on talons curled below its sole may be shrunk further than a leg's fit may be to meet the floor
(a brief's `floorLeast`), and shrunk whole about the ankle rather than along the up axis (`floorWhole`): squashed,
its talons came out blunt stubs. The bake makes the same move on TRELLIS's mesh it bakes from and undoes it to find
each point in the pictures; a moved foot otherwise took its colors from beside itself and lost its black talons to the
yellow. Its talons were too small a share of it to split off as their own colorless group at the usual share, so a
brief may lower it (`tintSplit`); lowered for every part, it split six more, a golem arm and a knit beanie among them.
Shrunk, its bulk sat forward of the female ankle's axis from 10 mm below it, so a weld may
cut as near as 5 mm when no deeper cut goes round the limb. The faces that close a cut's other openings take one texel
each: the fill gave each corner the coordinates of the edge beside it, and a cut across several UV islands stretched
them across the texture.
Pictures painted before the turn keep fitting over the unturned guides they were painted over. For the same reason, a
part on a hand is captured close up from its palm and its back as well as from the side, and one on a foot from above.
The hand's are nearly level: looked at steeply, the hanging hand has the shoulder and body behind it and its arm
running into it end on.

A hand or foot pictured from one side only took the picture's colors there; its sides and back kept TRELLIS's, and a
bear paw's fur was brown where pictured and gray elsewhere. It gets a back picture, as garments do, and is colored from
the two as they are: what faces either camera takes its picture, and the sides blend them. The back picture is the
front picture turned left to right, which is the part's outline seen from the other side, edited into its back with
the front as the reference; its guide is the slots turned the other way round, whose render is the front's turned left
to right too, so the two line up without the mannequin's hand, whose outline a paw doesn't share. A part pictured on
its own takes its colors only from each picture's object as BiRefNet cuts it out, and not from near-white pixels in
it: its painted area takes in the background where the mannequin's long fingers were, round a paw's short toes, which
blurred into the toes' edges as white, and the soft shadow a picture casts on the white below it is gray enough to
pass for the part, which colored a paw's wrist pale.

## Heads are one part, pictured as a bust

A head fills the middle-line `head` slot, so it is one part with no mirror. It is painted over the mannequin framed
on its head and torso, a bust, rather than pictured on its own as limbs are: TRELLIS.2 makes whole objects far more
readily than lone pieces (asked for one leg, it drew a whole wolf), and a bust is one object it can make, which the
fit then cuts at the neck ring like any other part. A brief may picture it on its own instead, as a trophy head seen
from three quarters so a snout shows its length.

The words every other body part keeps out of its pictures, "head" and "face" among them, a head's rule lets back in
(`allow`).

## A head is placed by its picture and its neck

Every other figure is lined up by laying it on the mannequin's skin. For a head that fits the chest well and leaves the
head wrong: TRELLIS.2 sets it on its shoulders its own way, as much as 5 cm too far forward, and the turn that lays the
chest on the mannequin's pitches the head back by 5 to 7 degrees, which also puts the picture's colors in the wrong
places when they are projected back. Leaving the head out of that fit changed nothing, as the body was never what was
off. So a head keeps the turn, size and place its picture shows it with, and only its depth is found, by sliding it
until the figure's neck lies on the mannequin's just below the seam. Its body is thrown away, so how well that fits
doesn't matter.

The neck ring lies level with the underside of the jaw, and a snout or a beak hangs below it. Cut flat at the ring, a
wolf lost its lower jaw and an eagle the end of its beak. The cut is flat only behind a plane that starts just in front
of the neck and leans forward as it goes down; what hangs in front of that plane stays. It leans because a throat
thicker than the mannequin's would otherwise keep a flap below the ring, and so that the chest always lies behind it.

TRELLIS's neck is not the mannequin's either. Bridged as it was, one 3 cm short of the nape met the ring by a flat
shelf, so the bottom of the head eases out or in to the ring first.

Which way a head's faces look is found by which side of each sees out, rather than by the nearest bone as for limbs. A
snout runs off past the head's one bone, and so does the crown at its end, and faces there turned either way left
grooves down the snout and a knob on the crown once thickened.

A head keeps its paint under its tints (`keepPaint`). Clothing's color groups are tinted flat, so a design's color is
the one that shows, but a head's eyes are painted into its texture, and a gray wolf's orange eyes and black nose fell in
one group with its fur and came out flat gray. A head's groups keep their light and dark, and what a group's tint can't
make keeps its own color and isn't recolored. A gray head on a gray mannequin also looked unpainted wherever the two were
the same gray, so all of a head's mask counts as painted (`wholeMask`).

A bust's pictures show bare mannequin below the head, and some leave it running up into the head, like a gray nape
between a lizard's green jaws. That gray is left out, and the head's own colors fill in, unless the head is mostly that
gray itself. What is background comes from the picture's cut-out, not from being white: an eagle's white feathers went
with the background, and the beak's yellow spread over its head in their place.

TRELLIS took a gray wolf for solid metal. A brief can say how metal its part may be (`"fit": {"metal": 0}`); it is not
a rule for every head, as a robot's is.

## A head keeps only the cranium's shape weights

A fitted part copies its weights from the human skin near it, so a wolf's snout took the nose, cheek and jaw shape
bones' weights, and the face sliders made for human faces would stretch it unpredictably. A head keeps only the
cranium's (`keepShapes`): the others' weights go to their parent bones when it is weighted, so those sliders do
nothing on it, and its definition locks them in the editor (`locksSliders`), worked out from which sliders scale only
folded bones. Head size still works, and hats and helmets, rigid on the head top socket that follows the cranium,
still grow with it. A near-human face, like an orc's, can keep more. Jaw and eye bones keep their weights for facial
animation later.

A non-human head hides hair and beards by default, which a brief can undo for a troll; hats and helmets still go on,
resting on the head's measured standoff. Its eyes are painted into its texture with the rest of it. A hand-made head
names its materials' channels, so its eye material can take the design's eye color.

## Closed helmets go over human heads, stretched to hold them

A closed helmet, like a great helm, is a helmet layer, fitted round the head rather than taking its place. Taking its
place was tried: sized by its eye slits it was the right size, but with no head in it the slits showed an empty
inside, and from behind the neck ended in a flat cap under a floating helm. Keeping the head means the helmet has to
hold it, nose and chin included, while its slits stay at the eyes, and one even scale can't do both: sized evenly to
hold the head, a great helm with a long face plate was 44 cm tall, rested on the shoulders and had its slits at the
mouth; sized evenly by its slits, the nose and lips came through its face plate.

So its height is set by its slits, the first openings down its front, at the eye bones and the top of its inside over
the crown, and its width and depth are each the least that hold the head at every height, slid front to back to
clear the nose and the back of the skull. Openings don't count, so the face shows through the visor. Width and depth
may each differ from the height's scale by a limit (`stretch`) before rivets and slits read as ovals; a helmet that
needs more fails its fit, to be regenerated. The first great helm needed its depth 1.47 times its height's scale.

Fitted round the mannequin's head, a closed helmet would clip a snout or a skull's crest, so it goes over human heads
only: a layer's `replaces` names the tags of the body parts it can go over in the slots it covers, as a body part's
names those it can take the place of. Bare parts are tagged `human`. Equipment puts it on only over such a head, and
the editor locks it out over others. Hats, half helms and open-faced helmets go over any head that leaves them room,
and a monstrous head part is its own full head.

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

Silver runes along a skirt's hem came out plain navy: they are as gray as the mannequin, so they were taken for bare
skin and left out of the garment's colors, and what was left was too small a share for a tint of its own. Gray too
narrow to be skin can be kept (a brief's `thinGray`) and the smallest tint group lowered (`tintSmallest`). Both are up
to the brief: the skin at a robe's slit is narrow and gray too, and kept for every garment it would color parts of
most of them.

A skirt on its own has looser limits on how much of it may be inside the body, and how much of the body may show, when
posed (`insideMost` and `showingMost`). Seated or crouched, the lap folds into the belly and the hem into the calves,
and even the skin the skirt is built from, moved out by its gap, goes over the usual inside limit seated. A robe folds
the same way below the waist, but its upper half brings its share down.

## Tints match across bodies

Tint groups are found per mesh by color, so the same hat on two bodies could put its band on different palette
channels. Variants after the first take the guide's channels by color (`--match-tints`). Small but distinct colors
keep their own group, or a tricorn's trim merged into its felt.

Grouping by color counts lightness little, so shading stays in one group, and colorless texels have no hue, so a paw's
glossy black pads and claws fell in one gray group with its dark brown fur. A group whose texels are partly colorless
and partly colored, each a good share, is two materials: the colorless ones are split off. A shaded cloth is colored
light and dark, so it isn't split. The colorless group keeps its texture's lightness under its tint, as its light and
dark are its gloss: tinted flat with its typical color, taken high against baked shadow, the black pads came out gray,
and its gray average had it taken for the mannequin's skin. Each texel then takes the group most of its neighbors in
the texture take, as the fur's pale hairs fell on the colorless side one by one and showed as specks.

## Rigid accessories are cut where hidden

Generated accessories are closed solids. Faces more than 3 cm inside the body are cut before decimating, which saves
triangles where they can't be seen. Cutting closer would show holes when a hat rests out on hair.

## The capture editor stays in sync

Captures run the asset editor headless from its own folder, and an old copy of the plugins there once loaded stale
resources. partgen copies the asset editor's build in (`editorSource`) before each capture run, and the editor exits
when its script ends.
