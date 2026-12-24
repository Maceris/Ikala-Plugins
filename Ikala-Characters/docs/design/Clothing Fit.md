# Clothing fit

## Fixed forms, not per-part fits

Clothing goes over bulky body parts (armored arms, a robot leg) through a few fixed shells over the body, not through
a fit made for each pair of parts. With n body parts and m garments, per-pair fits would be n x m meshes to make and
keep; fixed forms are one target per garment and one measurement per body part.

Each form is a share of each slot's radius: tight 0, padded 0.1, armored 0.25, bulky 0.45. A slot's radius is the
median distance of the mannequin's surface from its long axis, and each body variant gives its own. Shares replaced
fixed distances: a fixed bulky distance added about half to a torso's radius but more than doubled a forearm's, so
sleeves ballooned while jackets barely moved.

## Replace or layer

Boots and gloves are body parts that fill the foot and hand slots, not layers over them. A piece that encloses a slot
with nothing beyond it hides the whole of what is under it, so drawing it as a layer only cost hidden regions, a
standoff and poke-through to fix for skin no one sees; as a body part nothing is under it. Pieces that still show the
body (shirts, belts, helmets) stay layers. Closed helmets are layers too: their visors show the face, and taken out,
the head left an empty helm (see Generated Parts). A body part can also cover slots beyond
those it fills, like a knee boot over the lower leg; on those it is clothing, stacking among the layers by its own
order, so it tucks pants in or hangs under them. Its wrist or ankle seam stays open, hidden under the cuff or shaft,
rather than welding to a ring no one sees. An item's body part takes a slot only where it can replace what is there
(`replaces`, by tag), so gloves made for human hands don't go over claws, and a layer goes over only the body parts it
names the same way, so a closed helmet made for human heads doesn't go over a snout; the look stack's rule is otherwise the same,
so taking the boots off brings the feet back.

## Body parts have size limits

Fixed forms only work if body parts stay inside the bulkiest one, so a part on a clothed slot (torso, pelvis, arms,
legs) is checked after it is shaped: most of its surface must lie within 0.45 of the slot's radius. A part past it is
reined in (how far it stands out scaled down per slot, eased across seams) rather than rejected, down to a floor a
brief can lower; past that it is rejected and regenerated slimmer.

"Most of its surface" is weighed by area, each vertex counting for a third of the triangles round it. Counting
vertices let thin rods TRELLIS left on a talon leg decide its standoff: reducing the part kept many vertices on them
and few on the smooth shank, so they were a twentieth of its points and a sliver of its surface. Weighed by area, the
armored plate leg needed reining in a little further, and its brief lowers the floor.

A part's size is one of those forms, set by its brief (`"size"`) before it is made, and the limit it is reined in to;
left out, it is the bulkiest form and the part's size is the thinnest it fits in. Sizes replace a `bare` flag that kept
all clothing off a part too bulky for it: that refused clothing made for such parts too, and in a game it refused
items. Now, in the editor only, a part locks out clothing over its slots that only fits over thinner forms
(`fitsOver`, like `tight` for tights), and leather armor made for bulky arms still goes on. A game never refuses
clothing or armor items: it fits them by form and standoffs and hides what is underneath. Layers list the slots they
really cover (`covers`), so a tight t-shirt still goes over bulky forearms.

## Unclothed slots

Some body parts no form fits round. A digitigrade leg bends back from the knee to a heel raised 10-15 cm behind
where a human shin is, two to three times the bulky form's limit, and reined in that far it is a human shin again. Such
a part lists the slots it fills that take no clothing (`unclothed`, like `lowerLeg.L`), and the size check skips
them. Clothing worn over the rest of the body leaves those slots off: pants end at the knee on that leg and stay whole
on the other.

A game still never refuses an item. When a look is put together, a covering part's triangles skinned mostly to an
unclothed slot's own bones (more than half their corners' weight) are dropped, before what covers the body is worked
out, so the leg isn't hidden under pants that are no longer there. Only the slot's own bones count, not those hanging
from it, so leaving the lower leg unclothed doesn't take a boot's foot. The editor shows every candidate garment whole
and works out what covers the body once, so a body part's triangles on its unclothed slots are never hidden, and the
worn garments are trimmed the same way as they are shown. In the editor, clothing covering only unclothed slots, like
greaves over that leg, is locked out, as clothing hanging past a stump is.

Unclothed slots don't size the clothing over the rest of the body, and clothing isn't pushed out for them: the leg's
form counts only over the slots it leaves clothed. The cut follows the garment's skinning, so it lands where the
garment's weights pass from the thigh to the shin, a little below the knee, as an open hem; the garment isn't closed
there.

## Per-slot targets, pushed by standoffs

A garment pushed out whole for one bulky arm floated off the waist and neck, so a layer carries one morph target per
body slot (`form:<slot>`), easing to nothing within 8 cm of the slot. When a look is put together, each slot's target
is scaled by how far the body part worn there stands out, and a vertex takes the largest of its slots' moves.

"How far it stands out" is the part's recorded standoff on that slot, a high percentile of its surface, not its form's
whole share. Using the form's share pushed a sleeve out for a few lumps; the percentile follows the bulk. Layers others
go over have a reach (shirts 0.25, jackets 0.6), and partgen pulls a garment in to it, so stacked layers each move out
by the ones under them and don't run into each other.

## Standoffs by side

One number per slot widened a sleeve all the way round for a lump on one side of a limb. So each slot is split into
four sides round its long axis, a body part records its standoff on each, and a layer carries one target per slot and
side (`form:<slot>:<side>`). Four sides, not eight: four fixed the cases seen, and each side multiplies the targets
a garment carries (a shirt went from about 9 to 34).

- **Anatomical names.** Ventral and dorsal everywhere (a foot's sole and top, since its long axis runs forward), then
  lateral and medial on paired slots, left and right on slots on the middle line. Lateral means away from the
  body's middle, so a left and a right arm share names and a mirrored part's standoffs need no swapping. On an arm in
  the rest pose lateral is its top, which "left" or "up" would only describe by accident of the pose. Dorsal and
  ventral also stay the back and the belly on a body plan that stands horizontally, where anterior would not.
- **Smooth sides.** A garment vertex belongs to each side by the squared share of its offset across the axis lying
  that way, so the four add up to 1 and ease from one side to the next with no step at their edges. A slot's sides'
  targets then add up to its whole move, and old garments with one target per slot still read as a slot with one
  side.
- **A side at 0 stays 0.** A side with no standoff of its own takes its slot's, so a side measured as 0 is kept as 0
  rather than dropped, or it would take the slot's standoff and push out anyway.
- **Measured against the nearest skin.** Each vertex counts for the slot whose skin is nearest of the whole mannequin,
  not of the slots the part fills. A leg's top reaching past the hip seam was measured from the thigh mesh's edge and
  read as a 5 cm lump on the inner thigh; by side it pushed jeans out at the crotch.
- **Overhangs.** Vertices nearest a neighboring slot (one sharing a seam) give that slot a standoff, like an arm's
  shoulder plate over the torso, but only past a small threshold, and with sides too sparse to measure at 0: an
  overhang is on one side, so the slot's whole standoff would push the rest of it out for nothing.

## Accessories rest on what is worn

Accessories are fitted to each body variant on the bare mannequin, and moved out at runtime along their socket's
resting direction by the standoffs of the body part and layers under them: a hat rises for hair or a helmet, a
backpack sits on a jacket. Fitting each accessory over every combination of what could be worn under it would be the
same n x m problem as clothing.

Hats and helmets follow the head size slider. The slider scales the cranium's shape bone, and shape scales pass to
no other bone, so a hat on its socket under the head bone stayed put while the skull grew through it. A socket may
instead name a shape bone it follows, and its bone then takes that bone's scale about the shape bone's own frame:
the hat grows and rises exactly as the skull under it does, in the skinning palette, with no work per mesh. Only a
socket on a bone of its own may follow, or everything else on its bone would be scaled too; that is also why
helmets are weighted to the head_top socket's bone rather than the head's.

A head body part rests a hat by its own measures at the socket, not its standoff. A head's standoff is how far its
furthest point stands out, which on a wolf is the snout tip, nearly twice the head's radius: a hat raised by it
floated a head's height above the crown. Its standoffs by side don't serve either, since they lie round the head's
up axis and the snout is on its front side, at the height of the mouth rather than the brim. So partgen measures,
for each socket resting on a slot the part fills, how much higher the part is than the mannequin along the socket's
resting direction (the highest of rays round the socket's line, so a crest counts) and how much wider it is
across, at a height halfway from the slot's middle to the socket. The plan's rest says which axes accessories on it
grow along: hats across and front to back, glasses across, horns not at all, as the horns socket sits on the head
bone in the middle of the head, where the head is widest by its snout. The growth is about the socket, after the
accessory's own placement, in the character's axes.

Horns are an accessory on the head's `horns` socket, and hats and helmets hide that socket, as a helmet hides hair.
Fitting a hat round horns would be the same n x m problem again, with shapes far more varied than heads; a look
that wants both, like a horned helm, is one accessory with its horns built in. The socket sits on the head bone and
rests on the head slot, so horns move out for a higher head the way hats do.

## The covering decides what it hides

A layer hides the skin and layers under it that it covers, so they don't poke through it and aren't drawn for
nothing. What it covers is worked out from the covering's own mesh when a look is built (`PartRegions`), rather than
from slots or a flag on the part: a short ray along each triangle's normal must hit the covering, and the triangle's
middle must be hidden from every side, which means fewer than 3 of 32 rays over a 70 degree cone get out without
crossing the covering. So a wrist inside a loose cuff seen at an angle, a neck in a collar, or a face behind a helm's
eye slits stays drawn, while a forearm deep in a sleeve, however bulky the form, is hidden. Only the one covering
counts for each test; a jacket over a shirt hides what the jacket closes in itself. The middle rather than the
corners, because a coarse mesh's long triangles, like a forearm's from elbow to wrist, reach the cuff with a corner
though most of each is deep in the sleeve. A few stray rays may get out through small holes in a generated mesh,
which is why 3 are needed. It runs on the assembled rest mesh, after forms and standoffs but before proportions, and
costs a few tens of milliseconds a look; replacements hide nothing, they are the body part.

Coverage is the only way a part hides skin: there are no named body regions, like the scalp or ears, for parts or
items to list. Names would need every body mesh, generated ones included, tagged with them, or per-plan rules that
pick triangles by bone and blur where regions meet; and the skin a part should hide is the skin it covers, which
coverage already finds, on whatever body and in whatever form the look is built with.
