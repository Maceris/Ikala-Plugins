# Asset index

The workbench keeps one index of every file under a list of roots (`AssetIndex`, run by `AssetIndexService`): each
file's type, its ID where it has one, what it references, what references it, which copy of an ID wins, and the
references that resolve to nothing. The browser, thumbnails and reference viewer read the same index.

## Roots are a list the user keeps

A root is a content folder, a plugin's `data` folder whose files have IDs (`textures/block/stone.ika` in the
Lotomation plugin is the texture `lotomation:block/stone`, and `overrides/<ns>/` replaces another namespace's file),
or any other folder, like an unshipped `art` folder. The editor only knows the installed plugins' content folders
on its own, and the game's plugin isn't installed in the editor, so the roots are a list kept in `gui.ini`
(`[Saved][Asset roots]`), started from the installed content folders and changed in the file list, which also jumps to
any of them. Content roots are read in the list's order, a later one's file winning over an earlier one's with the
same ID, as the game reads its folders.

The saved list is read when the workbench is first drawn, not when it is made: plugins are made before `gui.ini` is
read, so saved state read then is always empty.

## Types know files; the index knows none

An `AssetType` matches files, says where IDs of it live (`kind()` and `extensions()`), and reads a file's references.
`EditorTypes` are the editor's own: textures, models and render materials, the sources that make them
(`.material.yml`, model files), texture graphs and instances, shared parameter files and images. `GameTypes` read the
game's content through Factory-Core, and are registered only while it is loaded: water looks (`looks/water`, a
biome's water optics), block looks, blocks, game materials, items, tags, a type for each world generation kind
(`density`, `terrain style` and so on) and every other content file. A content file's references are the reference
fields its schema declares (`Schema.references` in Ikala-Core: a `reference` field, or a text list that refers to a
kind, nested ones too), labeled by their schema path like `tags[0]` or `density.args[1].id`, so the References
panel, the validation log and renames all see the same names. The schema's kind folder picks the type an ID
resolves to; a `#` name, a group like a biome tag that files join, names no file. A few the game makes up are added
by hand: a look's model as the game reads it (`cube_all` when none is named, none for a fluid, whose shape is made in
code), and a block's look of the same ID. The first type matching a file wins, so water looks come before block
looks; files none matches are of type `file`.

A reference is by ID, resolved through the content roots as `ContentFolders.find` does (last root first, its own
files or its `overrides/<ns>/`); by path, as a graph names its subgraphs, shared files and images; or a file a source
makes, looked for under the made type's folder in any content root. A source's made file not existing yet isn't a
problem; any other reference resolving to nothing is, as is a file whose references can't be read.

## Scans are incremental and in the background

A scan walks the roots (skipping `.git`, `.gradle`, `build` and `out`) and reuses an earlier snapshot's entry for a file
whose root, size and time are unchanged, so after the first scan only changed files are read. Each scan is saved to
`<cache>/asset-index.yml`, which the next run starts from. Scans run on one low-priority thread: soon after a
`WatchService` sees a change in any watched folder, and every 10 seconds anyway, as watching can miss changes on
some drives. A `Snapshot` never changes, so the UI reads the latest one without locks.

## In the workbench

The file list shows the roots (jump, add the folder shown, remove it) and how much is indexed; the Validation panel,
beside the Outliner, lists what every check found (see below); and the properties of any open file end with its
references: its type and ID, every folder providing that ID with the winner marked, what it uses (missing ones in the
error color) and what uses it, each a link to the file.

## The Assets panel

The Assets panel (`AssetBrowser`) shows the index: the roots and their folders as a tree beside a `VirtualGrid` of
tiles or rows, so only what is in view is made. It finds files by type, namespace, folder and fuzzy text
(`AssetSearch`: the query's letters in order in the name or ID, runs, word starts and early matches first), and keeps
collections (`AssetCollections`) in the state folder: saved searches, which find again each time, and hand-picked sets
of files. If that file can't all be read, the next change first moves it aside with `.unreadable` added to its name, so
nothing in it is lost. A click selects a tile, which is what a slot's "use selected" will take; a double click opens
it; a drag carries its path as `asset-file`; right-click adds it to a set or takes it out. Tags wait for something to
give them.

Textures and images have thumbnails (`Thumbnails`), made on the CPU in the background as their tiles are shown: tiled
3x3 at a whole-number scale, pixel-sharp, so seams show, or one tile shrunk when that is too big. A thumbnail's file
name hashes the file's path, size and time, those of what it uses, and a version, so a change makes a new one; using
one marks it, and the folder keeps under 64 MiB by dropping the least recently used. Tiles upload their thumbnail
when first drawn, and a new search lets go of those no longer shown.

Materials, models and looks are rendered (`ThumbnailStudio`): a second `SceneView`, never drawn in a panel, at the
thumbnail's size, supersampled and without the debug outline, shows one file at a time from a queue (the newest asked
first, a tile scrolled away dropping its request) and captures it into the same cache once its textures are in. A
thumbnail frames its subject, not the floor around it: a material's ball fills the square, and anything else is
framed whole, by its bounding sphere, so a box's corners aren't cut off. A model stands on its floor and a look is its
block. A render
material holds only how a surface reflects, its color coming from the texture a look pairs it with, so it is shown on
the sphere, untextured, in the average color of the texture of a look that uses it (found in the index): averaged in
linear light without cut-out pixels, opaque, and given as sRGB, as base colors are. A texture laid out for a block's
faces looks wrong wrapped on a ball; the average is a quick reference to the color instead. One no look uses is
shown plain. A render that fails isn't asked for again until its key changes.

## Slots

A slot (`AssetSlot`) is the widget for an asset reference, drawn in place by panels that draw with IkGui each frame,
like the material editor. It shows the file it names with its thumbnail, or the loaded texture, and its name; a file
that isn't there is named in red with a red outline. It takes a file dragged from the Assets panel, one found with
its picker (a fuzzy search of the index), or the Assets panel's selection (the `<` arrow), and only files of its
types in the index. Open opens the file in the workbench, and Clear empties the slot, also when it holds a texture
with no file, as a block's material loaded from its `.ika` does ("no file").

The material editor's four texture slots take textures and images. A texture file holds a normal map beside its
colors, so the normal slot names a texture file with the `#normal` mark, as looks do. The editor keeps the file each
slot names apart from the texture loaded, so a texture that is missing or fails to load still shows, and saving keeps
its name. A material saved on another drive than its textures names them by file name only, as no path leads there.

## The look editor

Opening a block's look shows it in its context scene in the 3D view, with a strip above the picture (`LookEditor`):
the look's model, texture and render material in slots side by side, and Save and Revert. Those slots take only files
with a content ID, which the look names. A change builds the scene again from the look as edited, keeping the camera
and lighting, so it shows before it is saved. Each slot's Details button picks what the Look section of the properties
shows: the model's ID and file; the texture's picture, and Open graph when a texture graph makes it; or the render
material's values, edited on the material the scene draws, so they show at once. Unsaved values are kept when the
scene is built again with the same material.

Saving writes only the look's keys that changed, in place, keeping its layout, comments and the keys as written (a
fluid's `model:"fluid"` is read as the default cube but stays as it is). An edited render material is written to its
`.ika`, and to the art source that makes it, if one does, with only the values that differ from the defaults, as
hand-written sources are. Thumbnails follow on save, as their keys change with the files. Opening a look teaches the
game's content lookup the index's content roots, so a look's IDs resolve in any of them, not only installed plugins
and folders files were opened from.

## The Details panel

The Details panel, a tab beside Properties, edits the values of the files selected in the Assets
panel, where ctrl-click and shift-click pick several. Each kind of file with values has a `Schema`
(Ikala-Core's `util.schema`): its fields, their kinds, defaults, ranges and meanings. The game's
content kinds (blocks, items, block looks, water looks) are declared in Factory-Core's
`ContentSchemas`, and game materials in Ikala-Content's `ContentLoader`, beside the readers that read through them, so the game and the
editor read files the same way; render materials' are `MaterialText.SCHEMA`. An `AssetValues` reads
and writes a kind: `GameValues` through `KvtSchemas` for content files, `MaterialValues` for render
materials in either form, writing the other form the index links it to by "makes" too.

The panel makes a control per field from its kind: text, a choice, a flag, a slider for a number
with a range or a box without one, a list with its entries and a picker of IDs of the kind it names
(names shared by every plugin for tags and game materials), and a row of numbers for a color. Files
of one kind show each field once, with a dash where they differ; an edit sets it on all of them. A
value other than its default has a Reset. Save writes each changed file with only the values that
differ from the defaults; edits wait, unsaved, while other files are selected, and the panel says
how many. Problems found reading the files, like unknown fields, are listed under the fields.

World generation files are one value each, their kind's root field from Factory-Core's
`WorldgenSchemas`, and show as a collapsible tree: objects, lists and maps open to their fields, a
typed node has a Type combo that swaps its fields, a union (a density as a number, a file's ID or a
node) picks which it is, lists add and remove entries, and maps add keys. Any value can go back to
its default or be taken out where it may be left out. Nested fields edit one file at a time.

Texture instances and shared parameter files take their fields from graph parameters
(`GraphValues`): a scalar is a number with its slider's range, a switch a flag, a seed a whole
number, a choice a choice, a texture text, and a color a color picker (`COLOR`). An instance's
fields are its settings (parent, seed, texture, model, content and maps folders) and every parameter
its graph reads, own or shared, each defaulting to its parent's value, resolved down the chain of
instances above it; Reset takes an override out, so the parent's value shows through, and saving
writes the instance's own format, only what it overrides. Instances of one parent edit together. A
shared parameter file's fields are its parameters' values, Reset going back to the kind's starting
value; a parameter's kind, range and options stay the Texture Graph panel's to change.

Content files save in place (`KvtSchemas.edit` on `KvtText`, which knows where each value is in the
text): only the values that changed are written, a value replaced where it is, a key added before
its object's closing brace or taken out with its comma, a list whose length changed rewritten in
its place, and numbers keep how they were written (a float stays `0.5F`). Hand-laid-out files keep
their layout and comments.

## Undo and saving

Every editor's edits go on one undo stack, the workbench's `EditHistory`, in the order they were
made: the Details panel's, the look editor's (its pieces and its render material's values) and the
graph tool's, with its shared parameter values. Ctrl+Z and Ctrl+Y (or Ctrl+Shift+Z), and the Undo and Redo buttons in the top bar,
undo and redo the last edit wherever it was made; a text field being typed in keeps them for its own
text. A step knows how to undo itself: the Details panel keeps each field's value before and after,
which is enough as values are replaced, never changed in place; the look editor keeps the look, or
a copy of the material's values; a graph step undoes through the graph's own `GraphHistory`, which
keeps copies of the graph and tells the stack of each edit it records. Changes to the same thing
while a control is held join one step, so a slider's drag undoes in one go. Steps that can't be
undone any more are forgotten: a graph's when another is opened, a look's when another look is
opened or it is reverted, a file's when its edits are reverted.

A file is unsaved while it differs from what was saved, so undoing back to it is saved again; a
graph's history remembers the step it was saved at. Unsaved files have an asterisk on their tiles
in the Assets panel, and Save all in the top bar (Ctrl+Shift+S) saves every one, each through its
editor, listing them in its tooltip; shared parameter files with values not saved are among them.
A new graph needs a file chosen first. Back, with files unsaved, asks in the top bar whether to save
them all, discard them or stay; opening another graph, instance or look over one with edits asks
whether to save them and open, discard them and open, or cancel, and opening the same file again
shows it as it is. A render material edited both in Details and in the look editor is saved by
neither until one of them is saved or reverted, as each writes the whole file. A graph opened with
nodes of unknown types left out isn't saved over its file, which would lose them for good.

Text files are written to a temporary file beside them that then replaces them, so a failed write
leaves the old file; KVT files are parsed again before they are written, so an edit never leaves a
file the game can't read.

## The validation log

The Validation panel lists what every check found in the indexed files, errors first, each in the
error or warning color: references that resolve to nothing and files the index couldn't read, from
the index itself; and, from `FileChecks`, each file with values read through its schema (unknown
fields are warnings, values that can't be used errors, each on its field), texture graphs and
instances (they read, their shared parameters and parents read, their nodes evaluate, and a texture
that ships is what the graph builds, compared like a bake; out of date is a warning naming
`bin/buildTextures`), and `.ika` containers through the container viewer's validator. Containers
over the viewer's size limit are left out, as they are read whole.

The checks run on a low-priority thread after each scan whose files changed, whether or not the
panel is in front. Each file's findings are kept by its time, so a run reads only changed files;
graphs and instances read other files, so they run again when any file changes. Files edited in the
Details panel and not saved are checked again from their edits, replacing their schema findings,
so an edit that breaks a value shows at once. Filters for errors and warnings and a search narrow
the list. Clicking an entry opens the file where it opens, selects it in the Assets panel, and
outlines the field at fault in the Details panel, scrolling to it; fields the schema doesn't know
have no row, so only the entry names them.

## Renames

Rename... on a tile's menu, F2 in the Assets panel, or a tile dropped on a folder in its tree opens the rename
dialog (`RenameDialog`): the file's new path under its root, and below it what will happen. `Renames.plan` works it
out without touching anything: the files moved (a block takes its look of the same ID along; a texture image takes
its `.normal`, `.orm` and other map images), every file that names one of them rewritten, and a moved graph's or
instance's own relative paths (its data and maps folders, subgraphs, images, shared parameters, parent) rebased from
its new folder. References come from the index, so only indexed folders are rewritten: there are no redirects, and
an ID's change warns that code and plugins that aren't indexed may name it. A rename can't leave its root or change
the file's type (a block stays under `blocks/`, a graph keeps `.texgraph.yml`), can't take a path that exists, and
waits while any file it touches has edits not saved.

Content files are rewritten in place through `KvtText`, at the reference's path; an ID keeps the form it was written
in, a short name staying short while the namespace doesn't change, and a suffix like `#normal` staying. Graphs,
instances and shared parameter files are rewritten a scalar at a time, keeping their layout and quotes. A reference
the game makes up (a block's look, a look's default model) has nothing written to rewrite, so the dialog warns that
the file will lose it instead. `Renames.apply` checks each file is as planned, writes the rewrites, then moves the
files, putting back what it did if a step fails. A rename isn't on the undo stack (the user chose this): the dialog
asks first, and the undo history is cleared after, as its steps name files by their old paths. The workbench then
forgets what Details read of the touched files, scans again, selects the file at its new path and reopens it if it
was open.

## The tile menu

Beside Open, Show references and Rename, a tile's menu (`AssetActions`, with the workbench's `actions`) has Copy
name (the file's ID, or its path under its root, to the clipboard), Reveal in Explorer (Explorer on Windows, Finder
on macOS, the folder elsewhere), Create look from texture for a shipped texture with an ID (a block look at
`looks/block/<the texture's path>` naming it, with the default cube model), and Duplicate. A graph's or instance's
duplicate is a variant: a child instance beside it with a texture name of its own (`<texture>_variant`), so baking it
doesn't overwrite its parent's; a game material's is a child naming it as its parent. Other files with values
(material sources, blocks, looks, items and the rest) get a plain copy, `<name>_copy`. A made file takes the next free
number when its name is taken, never replacing a file, and is selected and opened; F2 renames it.

## The References panel

The References panel (`ReferenceViewer`) answers "what uses this" and "what does this use" for one file at a time,
picked with Show references on a tile's menu or in an open file's properties. It is a read-only graph in the graph
editor: the file in the middle, what uses it on the left, what it uses on the right, each a node with its thumbnail.
The middle node has a pin per reference, named by what the reference is (`model`, `texture`, `material`, numbered when
one repeats), as an input takes one link; the other nodes' pin says what kind of file they are. Users are sorted by
type, so looks sit together, and a side longer than 8 wraps into more columns, out from the middle; past 40 a side,
the toolbar counts the rest. A click on a node puts its file in the middle, Back returns to the one before, and Open
opens the middle file in the workbench. A missing reference is a red node titled with the name that failed to
resolve. A file several folders provide says in a bubble which it overrides, or which overrides it. The graph is
rebuilt when the index changes, and framed to fit the panel when a file is shown or the panel changes size.
