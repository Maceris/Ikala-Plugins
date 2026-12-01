# Clothing fit

## Fixed forms, not per-part fits

Clothing goes over bulky body parts (armored arms, a robot leg) through a few fixed shells over the body, not through
a fit made for each pair of parts. With n body parts and m garments, per-pair fits would be n x m meshes to make and
keep; fixed forms are one target per garment and one measurement per body part.

Each form is a share of each slot's radius: tight 0, padded 0.1, armored 0.25, bulky 0.45. A slot's radius is the
median distance of the mannequin's surface from its long axis, and each body variant gives its own. Shares replaced
fixed distances: a fixed bulky distance added about half to a torso's radius but more than doubled a forearm's, so
sleeves ballooned while jackets barely moved.

## Body parts have size limits

Fixed forms only work if body parts stay inside the bulkiest one, so a part on a clothed slot (torso, pelvis, arms,
legs) is checked after it is shaped: most of its surface must lie within 0.45 of the slot's radius. A part past it is
reined in (how far it stands out scaled down per slot, eased across seams) rather than rejected, down to a floor a
brief can lower; past that it is rejected and regenerated slimmer. A part meant to be worn without clothing, like
arms covered in spikes, is briefed `bare: true` instead and left as it is; the wear rules then keep layers that cover
its slots off it. Layers list the slots they really cover (`covers`), so a t-shirt still goes over spiked forearms.

## Per-slot targets, pushed by standoffs

A garment pushed out whole for one bulky arm floated off the waist and neck, so a layer carries one morph target per
body slot (`form:<slot>`), easing to nothing within 8 cm of the slot. When a look is put together, each slot's target
is scaled by how far the body part worn there stands out, and a vertex takes the largest of its slots' moves.

"How far it stands out" is the part's recorded standoff on that slot, a high percentile of its surface, not its form's
whole share. Using the form's share pushed a sleeve out for a few lumps; the percentile follows the bulk. Layers others
go over have a reach (shirts 0.25, jackets 0.6), and partgen pulls a garment in to it, so stacked layers each move out
by the ones under them and don't run into each other.

The standoff is one number per slot, so a lump on one side of a limb still widens a sleeve all the way round;
directional standoffs are the planned fix.

## Accessories rest on what is worn

Accessories are fitted to each body variant on the bare mannequin, and moved out at runtime along their socket's
resting direction by the standoffs of the body part and layers under them: a hat rises for hair or a helmet, a
backpack sits on a jacket. Fitting each accessory over every combination of what could be worn under it would be the
same n x m problem as clothing. Hats keep their crown width; they don't widen for a bigger head yet.
