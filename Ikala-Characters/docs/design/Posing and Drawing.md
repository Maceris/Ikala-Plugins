# Posing and drawing

## A few fixed body plans

Characters come from a fixed set of body plans (biped first; quadruped, avian biped and blob planned), each with its
own rig. Variety comes from parts, sliders, materials, accessories and animation styles, not from a variable number
of limbs. A fixed rig per plan means one animation set per plan, retargeted to its variants, and any part made for a
plan animates correctly in any design of it. Extras that some designs have and others don't (tails, wings, capes)
are optional extension chains on the plan, skipped when no part uses them.

Legless and many-legged creatures don't fit the plans; they are meant to come from rig templates with procedural
locomotion, so they don't force the plans to grow.

## Poses are computed per character

The target is low hundreds of animated characters on screen, with secondary motion, foot IK and look-at on each.
Those make every pose different, so poses are computed per character rather than shared between characters playing
the same clip. Clips are rotation-only tracks plus scaled root motion, which is what lets one clip drive every
variant of a plan whatever its proportions.

Hair, capes, tails and wings swing on spring chains (stiffness, damping, gravity, collision capsules). Real cloth
simulation was set aside: springs cover the parts made so far, and cloth would only be needed if robes and long hair
show they fall short.

## Skinned meshes have their own render path

Ikala-Graphics' standard instances are culled and drawn on the GPU from one instance table, and its older compute
skinning path wrote posed vertices into that geometry. Characters get their own path instead (`SkinnedRenderer`):
their meshes live in their own geometry buffers, each instance carries a palette of bone matrices its owner sends
each frame, and the vertex shader skins them. There are few skinned instances next to the world's, so they are culled
on the CPU and drawn with one indirect draw, which keeps per-frame posing out of the world's GPU-driven tables. The
compute path stays for props and machines.

Graphics knows nothing about characters: a skinned instance is meshes, a palette, bounds and a mask of hidden regions.
The look stack, wear rules and parts stay in Ikala-Characters.

## Mitten hands

Hands are mittens, as in City of Heroes: a thumb chain and one combined finger chain. That keeps the bone count down
and makes gloves and hand parts cheap to make and fit. Rings, if drawn at all, are small rigid meshes or decals, and
may clip into the hand.

## Games build only what is worn

The editor builds every part a design could wear, so choosing one loads nothing, and moves the worn ones as choices
change. A game builds a character from its design and equipment once (`CharacterBuilds`), reading only the worn parts:
a crowd of characters each holding every part's meshes wouldn't fit in memory. The two builds share their rules, as
static helpers both call, rather than share a code path; a test checks a layer the game pushed out over a bulky arm
lands vertex for vertex where the editor puts it. A layer worn in a form it has no mesh of its own for shows the
thickest thinner form's mesh, or its plain one, in both.

Animators are built the same way for both (`CharacterAnimations`): a plan's clips are read once, off the calling
thread, and shared by every character of that plan, since a crowd of one rig would otherwise read and bind the same
clip files per character.

A game moves its characters each frame (`ShownCharacter.moveTo`). The position and facing are replaced together,
never changed in place, since the updater thread reads them to place effects.

## Games read baked files

A game reads no glTF and moves nothing onto a rig at runtime: for each glTF file a build names, it reads the `.ika`
file beside it (`x.glb` gives `x.ika`) that the bake wrote, already on its rig, with its tint masks (`CharacterBake`,
`CharacterSections`). Keeping the baked file beside its source means definitions keep naming `file#mesh`, and the
bake is one file in, one file out. The editor still reads glTF files, so parts can be tried before they are baked;
`-Dikala.characters.raw=true` has a game do the same.

A baked file holds what reading the glTF file gives, not something new: images keep their encoded PNG or JPEG bytes,
and materials their glTF factors and image indices. The graphics `TEXR` section stores uncompressed RGBA with every
mip, which suits 16x16 block art but would make a 2K character texture about 20 MB, and the graphics `MATL` section
has no tint mask. A test reads a baked file back field for field, and the editor-to-game check runs the game on baked
files against the editor on glTF files.

Bakes run by hand, like other exports. Each baked file records a hash of what it was made from (the glTF file, its
tint masks, and the loaded rigs and rig maps) and the bake's version, and a bake skips files whose hash and version
still match. Raise `CharacterBake.BAKE_VERSION` when what a build reads from a glTF file changes.
