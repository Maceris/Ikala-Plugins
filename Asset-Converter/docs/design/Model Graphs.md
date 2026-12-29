# Model graphs

Model graphs (`com.ikalagaming.converter.modelgraph`) build block meshes from recipes: short YAML files, or graphs
saved by the workbench's Model Graph panel, that say which boxes, planes and voxels a block is made of. They build
to ordinary `.ika` meshes with a `MESH` section and, for meshes with more than one material, a `SLOT` section, so the
game reads them like any other mesh. Lotomation keeps its recipes in `art/models/block` and the built meshes in
`plugins/Lotomation/data/models/block`.

## One grid, in sixteenths of a meter

Recipe numbers are steps of 1/16 m, the size of a texel on a 16x16 block texture, so every edge of a mesh falls on a
pixel boundary of its texture. The origin cell runs 0 to 16 on each axis from its low corner, the same frame as
collision boxes, and a recipe describes the block facing north (-z); the game turns placed blocks. A recipe may set
`cells: [x, y, z]` for a footprint bigger than one cell (a chair is `[1, 2, 1]`): parts must stay inside it, and
faces are split at cell boundaries so the game can cull each cell's outside faces as it does for whole blocks.

Inside, the library counts in quarter steps (1/64 m). Voxel, lathe, cluster and field parts may set `resolution: 2`
or `4` for 1/32 m or 1/64 m voxels, and their own numbers may then be halves or quarters; anything finer is an
error. Because every part is on the one 1/64 m grid, a fine part and a coarse one hide and merge each other's faces
like any two parts. A fine part's UVs are scaled by its resolution so one texel still covers one voxel face, and
`uv: meters` keeps 16 texels per meter instead.

## Recipes

```yaml
block model: 1                       # format version
include: furniture.parts.yml         # optional shared parts beside the recipe
slots: [frame, cushion]              # material slots, in order; default [main]
cells: [1, 2, 1]                     # optional footprint in cells
parameters:                          # whole numbers, usable in any number below
  seat: 7
variants:                            # optional: each combination is its own mesh
  stage: [0, 1, 2, 3]
name: berry_bush_{stage}             # optional; the file name when there are no variants
budget: 2000                         # optional triangle budget the report warns past
parts:
  - name: leg
    box: {from: [2, 0, 2], to: [4, seat, 4]}
    slot: frame
    mirror: [x, z]
```

- **Numbers** are whole numbers or quoted expressions of parameters: `+ - * /`, `min`, `max`, comparisons, `and`,
  `or`, `not` and `test ? a : b`, which can also pick a slot name. Division that isn't exact is an error rather than
  a silent step off the grid. A parameter or variant value may be a real number (`0.012`, `7 / 2`), for nodes that
  take sizes in meters; a grid number that uses one is an error unless it lands on the part's grid, so a part of
  resolution 2 can take `7.5`. Real formulas (`RealExpression`) also have `abs`, `sqrt`, `floor`, `ceil`,
  `clamp`, `mix`, and `sin` and `cos` of degrees.
- **Variants** are a list of values, each set as a parameter, or a map from a value's name to the top-level keys it
  overrides (`shape: {straight: {}, inner: {parts: [...]}}`). Several keys give every combination, and `{key}` in
  `name` is replaced by the value. Variants are for shapes; which one a placed block shows is the game's choice.
  A value's parts are named in that value's own scope, so `straight` and `corner` may each have a `rail`. A value's
  top-level part named like a top-level base part replaces it for that value, and `remove: [pole]` in a value
  leaves base parts out of it; naming any other base part is an error.
- **Errors** name the file, line and part, as in `chair.model.yml:14: part leg: ...`.

### Shapes

| Key | What it makes |
|---|---|
| `box` | `from` and `to` corners; six faces |
| `plane` | one axis-aligned rectangle (`axis`, `at`, `from`, `to`), `facing` `"+"`, `"-"` or `both` (the default) |
| `diagonal` | a vertical plane between two ground points (`start`, `end`) from one height to another |
| `cross` | two diagonal planes through the footprint's diagonals, like a grass tuft |
| `voxels` | a list of `boxes` filled into a voxel grid |
| `spots` | boxes of one `size` at `count` of a list of places, picked by `seed` |
| `lathe` | stacked rings around a `center` (`layers` of from, to and radius), solid or with a `wall`; with `sides` (a multiple of 4, 8 to 128) the rings are smooth, and `axis` may lay them along x or z |
| `cluster` | `count` boxes of one `size` scattered by `seed` in a box (`in`), as voxels, for leaves |
| `field` | voxels in a box (`in`) wherever a formula reaches its `threshold`; see below |
| `frame` | four bars of a `width` around a rectangle, open along an `axis` |
| `panel` | a box flush to a `face` of the origin cell, standing out by its `depth` (1 unless set) |
| `steps` | a box cut into `count` steps climbing `toward` a side, rising along `up` (`+y` unless set) |
| `group` | a list of parts, so one copy setting copies them all |
| `union`, `subtract`, `intersect` | two or more parts combined into one voxel part |

Planes are parts like any other, not a special case, so a hanging sign or a sprout needs nothing extra. Combined
parts are voxels, because voxel sets combine exactly where boxes would need clipping.

### Parts

Every part has a `name`, unique in the recipe, which report lines and errors use. Besides its shape it may set:

- `slot`, the material slot its faces belong to, and `slots` per face (`{+y: top, -y: top}` gives a log's ends
  their own). One part per region that may take its own material.
- `uv: part` to start its texture at its own low corner, so a cushion doesn't look cut from the seat's planks.
- `hides: false` so it doesn't hide the faces of parts it touches, as leaves need. Boxes and voxels hide by
  default; planes don't.
- `if`, an expression; the part is left out when it is false (growth stages, variant shapes).
- `repeat: {count, step}`, `array: {count: [x, y, z], step: [x, y, z]}`, `mirror: [x, z]` and `turn` (one of
  the 24 cube rotations) to copy it, applied in that order. Copies are named `rung.1`, `post.2.1` (an array's place
  along each axis whose count is over 1), `leg.x`, `leg.z`, `leg.xz` and so on, so the report still names each.

A `.parts.yml` file (`model parts: 1`) holds parameters and parts several recipes share. `include` reads it, and
`use: leg` takes one of its parts, with any keys given beside `use` replacing the shared part's.

### Fields

A field part fills each voxel of its box where `value`, sampled at the voxel's middle, reaches `threshold`. It makes
chunky organic shapes, rocks, rubble, canopies, snow piles, while every vertex stays on the grid. Values use the
texture graphs' formula language, since they are per-voxel floats, not whole numbers: x, y and z in meters from
the model's origin, px, py and pz in steps, the parameters, the slot names, and named fields declared at the top
(`fields: {lump: {noise: gradient, size: 6, octaves: 2, seed: 3}}`), which are 3D value, gradient, simplex,
ridged or white noise, or `cells` (Worley) noise. `paint` may pick a slot per voxel (`py > 10 ? snow : stone`).
`keep` is `grounded` (the default, pieces touching the floor), `largest` or `all`, and voxels hanging on by an edge
or corner are dropped. Values come from hashing lattice points with the seed, so a field gives the same voxels
every run; fields don't wrap, since a rock doesn't tile.

### Distance fields

Field nodes, in the node editor only, make signed distance fields in meters (`modelgraph/field`): shapes (sphere,
ellipsoid, rounded box, capsule with a radius at each end, sweep along a smooth curve through points, and a cone
curled into a hook by its `curl`), smooth union, subtract and intersect with a blend radius, moves, turns, scales,
mirrors and repeats, bend, twist and taper along an axis, displacement by the noise kernel, and paint, which picks
slots by a formula of x, y and z. Each shape has a slot, and a blend's surface takes the slot of the shape that
decides it there. Organic shapes are built this way: toes, claws, hocks, horns, tails.

Every field is a bound on the distance to its surface: it changes by at most a meter per meter, so a box whose
middle is further from the surface than half its diagonal holds none of it, and meshing can skip it. Shapes and
blends are like that by nature (an ellipsoid's distance is scaled down to be), a scale multiplies by its smallest
factor, and a bend, twist, taper or displacement divides by the most it stretches space within the field's box and
a margin past it (`Operations.READ_MARGIN`). Bends follow true arcs from their start, so a bent capsule keeps its
thickness; one curling round a center its shape reaches past, or through half a turn, is refused. Each field also
has a box holding its surface. The method is that of worldgen's density shapes in Factory-Core, not their code, so
worldgen's golden hashes never move.

Voxelize fills a part's voxels whose middles are inside a field, each with the slot the field gives there, then
tidies and keeps voxels as a `field` part does: a rock or a root shaped smoothly still comes out on the grid at its
part's resolution. Its box is the one set, or the field's own grown to whole voxels.

Fields are a second kind of value beside parts rather than a replacement for the grid: voxels are one primitive among
boxes, planes and lathes, and nothing outside Voxelize and Merge on grid assumes the grid. The graph has no editing
operations on triangle meshes (extrude, bevel, subdivide, mesh booleans): they are a large body of fragile code,
fields cover the organic shapes while grid parts cover the hard ones, and booleans happen on fields or voxels, where
they are exact. Field nodes are fixed shapes and operations, each keeping a distance bound; a node taking a formula of
the distance itself would lose the bound that lets meshing skip empty space, so one is added only when a part needs
it.

### Meshing fields

Mesh from Field (`model/surface`, `mesh/FieldMesher`) meshes a field off the grid, for character parts; a block output
refuses its mesh, since blocks stay on the grid. It uses surface nets: a vertex in each grid cell the surface passes
through, at the mean of the surface's crossings of the cell's edges, pulled onto the surface along the field's gradient
but kept in its cell, and a quad across each grid edge the surface crosses, wound from inside to outside. The box is the
field's own grown by two spacings, so its faces are always outside and the surface always closes. Boxes of cells are
skipped when the field's distance at their middle is more than their half diagonal, which the distance bound makes
safe, so the work goes as the surface's area.

The spacing is 2 mm unless set. Finer boxes add grid lines through their span rather than meshing a second grid, so
there is one grid and no cracks where the spacing changes; the extra lines cross the whole part, but only cells at the
surface cost anything. A claw tip in a finer box keeps its point to within that box's spacing.

The quads are then reduced by Ikala-Graphics' quadric simplifier (`lod/Simplifier`) up to the error, a quarter of the
spacing unless set; vertices in finer boxes are locked, and borders between slots are seams that only slide along
themselves. Each triangle takes the slot the field gives at its middle. Normals come from the field's gradient; texture
coordinates are left at 0, as partgen unwraps character parts itself. If finer boxes ever fail to keep a tip sharp,
dual contouring is the fallback; it isn't built, as none has needed it.

### Character parts

A graph ending in a Part Output makes a character part rather than a block (`ModelEvaluator.part`): its mesh, off the
grid, with the part's slots and a color for each, which partgen bakes as the part's tint groups. `BuildParts` (and the
asset editor's `bin/buildParts`) writes it as `<graph name>.glb` beside the graph (`export/PartExport`, through the
small reader and writer in `export/Glb`): one mesh in the mannequin's space, glTF's y up, a material for each slot
that has triangles, and the mannequin's seam rings as point groups in the scene's extras. Files a graph names are
relative to the graph's folder, which the evaluator is given.

The Body node gives the mannequin's slots as a field, from a reference partgen's `mannequin` command writes: each slot's
skin, or the skin pushed out to a clothing form, is welded, capped across its open seams with a fan from each ring's
middle, and becomes an exact distance (`field/MeshField`): the nearest triangle through a tree of boxes, signed by the
angle-weighted pseudonormal of the nearest face, edge or corner. Slots are joined by a sharp union, as their skins are
separate closed pieces. A part built on the body, like a leg grown from the knee, starts where the body's seam does.

The Part Output also holds what partgen's brief needs: `covers`, the mannequin's slots the part fills; `unclothed`,
those of them clothing never covers; `channels`, the palette channel each slot's color takes, like `skin, eyes`;
what the part hides (`hidesLayers`, `none` for nothing its rule would hide, and `hidesSockets`); further sliders it
`locks`; the tags of the body parts it `replaces` when worn as an item; `material` (`fur` or `standard`); a
description; and tags. `buildParts --brief
<file> <graph>` writes the brief, a body part whose `source` is the graph, named for it, and `partgen.py graph
<graph>` builds and fits it at once, replacing any brief of its name in its batch.

## Meshing

Meshing is a node: Merge on grid takes the parts and gives a mesh, which the block output takes. Values on links are
parts or a mesh (`recipe/Geometry`), each pin taking one kind, so a mesh made another way can't reach a block's
output without passing for the grid. The mesher emits every face as a rectangle in its plane, hides the parts of faces that touch a part that hides,
merges what is left per plane, direction and cell into as few rectangles as it can among faces of the same slot and
UV origin, and splits edges where another rectangle's corner meets them so no T-junction is left. Meshes come out
closed where the parts are closed, which the tests check edge by edge. Triangles are sorted by slot, and the `SLOT`
section gives each slot's name and triangle range; a look gives each slot a material.

A lathe with `sides` is a round part (`grid/Round`, meshed by `mesh/RoundWriter`): an N-sided prism per layer whose
flats touch the layer's square, so its bounds are still on the grid while its side vertices are not. Round parts on
one axis line with the same sides and wall form a column: touching layers of the same radius, slot and UV origin
merge into one band even across parts, a cap is drawn only where the neighboring band doesn't cover it, and two
round parts overlapping on one axis line are an error. Round parts don't hide or get hidden by box faces and can't
be combined as voxels. Their sides' u runs along the circumference in meters and v along the axis, so a 16x16
texture keeps its texel size.

UVs are positions: a face's UV is where it is, in meters, along the axes block textures already use, measured from
the model's origin or the part's corner. A material texture therefore tiles once per meter, parts next to each other
continue one pattern like blocks in a wall, and an oak chair and the oak planks block share one texture.

### Lines

A Lines node after Merge on grid draws edges the way a pen would, for models that should look inked. A recipe has it as
`lines`:

```yaml
slots: [wood, flame, ink]
lines: {slot: ink, width: 0.01, without: [flame]}     # also angle: 35 and outline: true
```

It adds plain triangles in a slot of their own (`mesh/EdgeLines`): a strip on each face along every edge where faces turn more than
`angle` degrees, and a copy of the mesh, bigger by a line's width and turned inside out. Of that only the far side is seen, which makes
a line around the whole. So the lines are lit like everything else and need nothing from the renderer. On faces less than four lines wide
they get thinner. The lines are off the grid; what the report says about the grid is about the mesh without them.

## Building

`./gradlew buildModels` in Ikala-Asset-Editor, or `bin/buildModels <recipes> <meshes>` without gradle, builds every
`*.model.yml` and `*.modelgraph.yml` under the first folder to an `.ika` per variant at the same place under the
second. Files whose bytes wouldn't change are left alone, so a build commits nothing new unless a mesh changed.

- `--check` writes nothing, and fails listing every mesh that is missing or out of date.
- Names after the two folders build only those recipes.
- `--preview <folder>` also writes a thumbnail PNG per mesh there (`--preview-size`, 128 unless set), drawn on the
  CPU by `IconRaster` (Ikala-Graphics). Each slot shows the texture its recipe's `preview:` map picks (a slot name
  to a texture graph, whose baked color map is used, or a PNG, as a path relative to the recipe), or a flat color.
- The report gives each mesh's vertices, triangles, slots, finest grid step, triangles per part, and the collision
  boxes its cells would have, and warns past a budget.

Built meshes are committed (in LFS) like every `.ika`; the game's build doesn't run recipes.

## The node editor

A recipe compiles into the same graph the node editor edits: each part is a shape node, copies are mirror, repeat
and turn nodes, `if` is a condition node, and every part feeds one Merge on grid node through join nodes of up to
eight inputs, whose mesh goes to the Block output. The evaluator only ever runs
graphs, so a text recipe and a graph saved from the editor can't build differently; each example recipe, opened as
a graph and saved, builds byte for byte the meshes its text did. The evaluator caches each node's parts by its type,
settings and inputs, and by the time and size of a reference file it reads, so a change runs again only the nodes
below it.

Graph files of format 1 ended in a Model output that took parts and meshed them itself. They are read as format 2
has them, with a Merge on grid node where the output was and the output moved right, and saved as format 2; the
committed meshes they build don't change.

The workbench's Model Graph panel opens either kind of file from the file browser. A recipe opens as a graph to be
saved as `<name>.modelgraph.yml` beside it; the panel doesn't write recipes back, since a graph can hold what no
recipe text would. Saving refuses to overwrite a file it couldn't read whole. B, M and R add a box, a mirror and a
repeat; the properties panel edits the selected node, or with nothing selected shows the model and its slots.
The add list groups nodes into shapes, transforms, combining nodes and the output, and its entries, the selected
node and each of its settings say what they do in a tooltip or under the node's title.

- **3D preview.** The model shows in the 3D view, each slot as its own mesh, and when the editor is visible 
  changes will be reflected in the live graph. Moving a node, or adding one that isn't linked, leaves the parts as 
  they were and builds nothing. The variant list picks which variant shows; it is evaluated last, so its nodes'
  pictures are the ones kept.
- **Cells.** A model may fill more than one cell, as a door fills `1, 2, 1` (the output's `cells`). With nothing
  selected the properties panel gives the size in cells beside the part and triangle counts, and the 3D view's
  Cells overlay, on unless turned off, outlines every whole cell the model fills, inner edges too.
- **Node pictures.** With Pictures on, each node shows a small picture of its parts, drawn on the CPU from above the
  front right corner at the footprint's scale, so every node's picture is at the same size and shows where its
  parts sit in the block. A few are drawn a frame, and only for nodes whose parts changed.
- **Slot looks.** Each slot can be shown with a texture graph or a material file, picked in the properties panel.
  A texture graph's first face is made in memory in the background, and made again when its file changes, with the
  new pixels going into the same textures: editing the texture in the Texture Graph panel and saving it updates the model
  without building the mesh again. The picks are saved in the graph file under `preview:`, as paths relative to it;
  the build ignores them. Saving them as a game look waits on per-slot looks in the game.
- **Character parts.** A graph with a Part Output is made on a background thread (`workbench/PartPreview`), since
  meshing a field takes seconds; edits made while one runs are made after it, the newest only, and the panel shows
  the last finished part and errors meanwhile. Fields mesh no finer than 4 mm and without finer boxes unless Full
  detail is on, so a leg updates in about a second rather than thirteen. The part stands where it is made, in the
  mannequin's space, on a floor sized to it, with its reference drawn over it as lines: each slot's edges, each
  clothing form's and the seam rings, so a part can be lined up with where it joins. Node pictures are drawn on the
  same thread, framed by each node's own bounds, a field meshed about 24 cells across its longest side.
- **Dragging points.** With a node selected whose points are plain numbers, like a sweep's, the 3D view draws a
  handle at each, dragged in the plane facing the camera through where it started (`workbench/PointHandles`); the
  node's points are set once, when the drag ends, as one edit. Points don't follow transforms after the node, so
  they line up only with nodes whose output reaches the part unmoved.
- **Send to partgen.** Saves the graph and runs `partgen.py graph` on it (`workbench/PartgenSender`), found as the
  first folder up from the graph holding `partgen.py`, with the Python of the ComfyUI folder partgen's config names;
  `-Dikala.partgen.dir` and `-Dikala.partgen.python` override them. What partgen printed is kept beside the graph in
  `<name>.partgen.log`, and its last line shows in the status line.
