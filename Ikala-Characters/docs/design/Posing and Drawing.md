# Posing and drawing

## A few fixed body plans

Characters come from a fixed set of body plans (biped first; quadruped, avian biped and blob planned), each with its
own rig. Variety comes from parts, sliders, materials, accessories and animation styles, not from a variable number
of limbs. A fixed rig per plan means one animation set per plan, retargeted to its variants, and any part made for a
plan animates correctly in any design of it. Extras that some designs have and others don't (tails, wings, capes)
are optional extension chains on the plan, skipped when no part uses them.

A part file carries the skeleton it was made on, and it goes on a plan's rig if its bones are some of the rig's,
under the same parents; the rig's other bones stand at the rig's rest. A rig can then gain bones, like a socket for
something hung at the hip, without every part made before it being fitted again: parts aren't weighted to bones
they don't have, and the rig is complete when it poses them. Renaming or moving a bone still turns away the files
made with the old one, since their weights and clips would land on the wrong bone. An exact match was required at
first, and two sockets added to the rig left every existing part and the mannequin unreadable until they were
rebuilt.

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

Characters are posed less often the farther they stand (`PoseDetail`): every tick up close, every second and fourth
tick farther out, and every eighth when the camera can't see them, from how the renderer last saw each one. Unseen
characters are still posed, since their shadows may show and they shouldn't come back into view in an old pose.
Springs stop past a distance and for unseen characters, and start over when they swing again. Ticks are staggered
per character, so a crowd posed every fourth tick doesn't land on one tick. In a crowd of two hundred this took
posing down by about a third; skipping finger and face bones was left out, since nothing but the clips moves them.

## Skinned meshes have their own render path

Ikala-Graphics' standard instances are culled and drawn on the GPU from one instance table, and its older compute
skinning path wrote posed vertices into that geometry. Characters get their own path instead (`SkinnedRenderer`):
their meshes live in their own geometry buffers, each instance carries a palette of bone matrices its owner sends
each frame, and the vertex shader skins them. There are few skinned instances next to the world's, so they are culled
on the CPU and drawn with one indirect draw, which keeps per-frame posing out of the world's GPU-driven tables. The
compute path stays for props and machines.

Each shadow cascade gets its own list of skinned draws, culled against that cascade's box, rather than every cascade
drawing every caster. A crowd spread over a few hundred meters lands mostly in one cascade, so one shared list drew
each character about three times; per-cascade lists took a dressed crowd's shadow time down by a third. The cascades
are only known once the shadow stage runs, so the lists are written there, from a copy of the commands kept in memory:
reading them back from the mapped buffer cost more than the culling saved.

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

What a game character's worn parts hide is taken out of its meshes when it is built, rather than hidden by the
region mask in the vertex shader as the editor does. Its worn parts never change, so the hidden triangles would only
be fetched, skinned and clipped in every pass, and a body part a shirt covers whole, like the torso, would still be a
mesh and a draw. Dropping them took a fifth of a dressed crowd's triangles and a third of its draws. The editor
keeps the mask, since it puts parts on and takes them off without building again.

A game build also makes two reduced levels of detail of each part (`CharacterLevels`), on the build thread, from the
meshes left after hidden triangles are dropped and layers pushed out: those differ from the baked files, so levels
made offline per part wouldn't fit them, and making them per build covers every part, generated or hand-made. They are
simplified with Ikala-Graphics' `SkinnedSimplifier`, which keeps open borders put so a part's levels still meet the
next part's. A character is drawn at the level its size on screen calls for, with a margin so it doesn't flicker
between levels; Graphics reports the size and only swaps the instance's meshes. The editor has no levels, as it
changes parts live. `-Dikala.characters.level=N` draws every game character at one level, to check how a level looks
up close.

Past those, a character is one mesh in one material, so one draw: its parts reduced further and merged, each colored by
its average look with the look's tints applied, rather than impostors, which would need drawing again for every pose
and look. The averages are texels of two small palette images, color and roughness with metalness, and every vertex of
a part sits at the middle of its texel. Its texture coordinates then don't change across a triangle, so the GPU always
reads the full-size image and never a mip level that blends neighboring parts. This needs nothing new from the
skinned shaders, which have no vertex colors. The tints are the build's, so a character tinted on its own after
building shows the build's colors at this level. Held items and decals are left off.

Animators are built the same way for both (`CharacterAnimations`): a plan's clips are read once, off the calling
thread, and shared by every character of that plan, since a crowd of one rig would otherwise read and bind the same
clip files per character.

A game moves its characters each frame (`ShownCharacter.moveTo`). The position and facing change in place, so moving
allocates nothing, and together, under a lock the updater thread takes to copy them when it places effects.

## Games and the editor read baked files

A game reads no glTF and moves nothing onto a rig at runtime: for each glTF file a build names, it reads the `.ika`
file beside it (`x.glb` gives `x.ika`) that the bake wrote, already on its rig, with its tint masks (`CharacterBake`,
`CharacterSections`). Keeping the baked file beside its source means definitions keep naming `file#mesh`, and the
bake is one file in, one file out. The editor reads the same baked files, so what it shows is what a game shows. To
try parts before they are baked, the editor's Content tab switches to reading the glTF files, as
`-Dikala.characters.raw=true` does for any program; the switch is for the whole program, and the game's own UI
never offers it. The Content tab also bakes the changed files, and the editor shows them once they are baked.

A baked file holds what reading the glTF file gives, not something new: images keep their encoded PNG or JPEG bytes,
and materials their glTF factors and image indices. The graphics `TEXR` section stores uncompressed RGBA with every
mip, which suits 16x16 block art but would make a 2K character texture about 20 MB, and the graphics `MATL` section
has no tint mask. A test reads a baked file back field for field, and the editor-to-game check passes with both sides
on baked files and with the editor on glTF files.

Bakes run by hand, like other exports. Each baked file records a hash of what it was made from (the glTF file, its
tint masks, and the loaded rigs and rig maps) and the bake's version, and a bake skips files whose hash and version
still match. Raise `CharacterBake.BAKE_VERSION` when what a build reads from a glTF file changes.

## One editor, also the game's character creator

The game's character creator is the character editor, opened without its authoring tools
(`CharacterEditor.openCreator`): no Content tab, no Equipment or Align tab, no bone view and no name to save as. It
builds the same way and shows what a game shows. Its Save checks the design as a player's and hands it to the game,
which keeps it as text by name (`PlayerDesigns`), a design definition written out whole with the ID
`player:design/look`, rather than as `DesignCodec`'s numbers: a server keeps it in the player's file, and numbers
would point at other parts once content is added. Clients read it against what they have loaded, and a design that
no longer reads, like one naming a part that is gone, shows the game's own design in its place.
