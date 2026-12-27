# Preview host

The workbench shows the open file through a `PreviewHost`. A host draws what every viewer shares: a toolbar with
the kind of viewer, the file's name and a Capture button, then the viewer's own controls on the same line, and the
viewer's content below. The properties panel shows the viewer's details. A `Viewer` supplies only its content, its
controls, its properties and, if it can, a capture. Showing a viewer closes the one before, which releases what it
owned, like its texture. Opening a file brings its panel's tab to the front.

There are two hosts: the Viewer panel's, for images and containers, and the 3D view panel's, for scenes. An image and
a scene can be open at once, so an image shown in the viewer can be put on a material in the scene. The properties
panel shows whichever of the two panels shows, or the one opened or clicked last when both do.

## Viewers

| Viewer | Shows | Notes |
|---|---|---|
| `TextureViewer` | images and DDS textures | channels, mip level, exposure, 3x3 tiling, the pixel under the mouse, Measure |
| `ContainerViewer` | `.ika` containers | header, metadata, sections with checksums, problems; a picked section's bytes in the properties panel; a mesh or material section shown in the 3D view |
| `Swatch` | pixels made on the CPU, like a graph node's output | a texture viewer without its toolbar controls; new pixels replace the old ones and keep the view |
| `SceneView` | models, materials, looks, shapes, context scenes, the particle stage | its own preview view; see below |

## The 3D view

`SceneView` draws its scene into a preview view of its own (see Ikala-Graphics `docs/design/Preview Views.md`), so the
world and the renderer's settings are left alone. Its toolbar picks the scene, the view mode, supersampling, the
lighting preset and A/B; its properties hold the scene's details, lighting, overlays, selection, materials, level of
detail and export.

What it opens:

- **Models** read by assimp, as before.
- **`.material.yml` and material containers** on a sphere, through the material editor's file loading.
- **Mesh containers** standing on a floor.
- **Block looks** (`looks/block/*.kvt`), in the first context scene with a place for the block.
- **Scenes from the list**: the shapes and shader ball to try materials on, the particle stage, and the context
  scenes. A context scene with `model: true`, like Placed model (a 3 m tile of grass), stands the model opened last
  on its blocks (`BlockScenes.withModel`), centered across the origin and resting on y = 0.

The view modes are the renderer's filter views (lit, base color, normals, roughness, metallic, far flat color,
material, depth) and two map modes, Height and Mask, which put a texture graph's height or mask in place of its base
color on the shape or model its maps are on and show it unlit.

## The graph panel

The Texture Graph panel holds Ikala-Graphics' graph editor on texture graphs (see Texture Graphs.md), opening, saving and
baking `*.texgraph.yml`. The properties panel shows the selected node's parameters, or the graph's size, seed and
bake target and parameters when nothing is selected, and node errors come from evaluating the graph. Bake writes
the maps and opens the baked texture in the Viewer.

Each node shows a swatch of what it makes, with what it cost, and a pin's tooltip gives the range of what flows
through it. D over a node, or its menu, shows it in the Viewer as a swatch that follows every edit; an Output shows
one of its maps there, and can put its first face's color, normal and ORM maps on the 3D view's shape, opening a
cube if no scene is shown. Showing a node doesn't bring the Viewer to the front, so the graph stays in sight; drag
the Graph tab beside the Viewer to see both. The panel's pan, zoom and shown node are kept per graph file in
`gui.ini`, and whether nodes show swatches for every graph.

## Decisions

- **The container viewer replaced the asset inspector window.** Browsing was already the workbench's job, so
  `.ika` files open from its file list like any other asset, and the sample containers are written from the Files
  panel.
- **Captures are drawn on the CPU, not read back from the screen.** A texture capture shades the image's stored
  pixels the way the view does (channel, exposure, sRGB decoding and encoding, normal rebuild, tiling) and writes an
  8 bit PNG at the image's own size. It doesn't depend on the window's size or zoom, so check scripts get the same
  file every run. Textures whose pixels can't be read back, some DDS formats, can't be captured. The 3D view's capture
  is the preview's own image, once it has drawn 16 frames.
- **Measure is the alpha-weighted average linear color, with its luminance.** sRGB images are decoded first, so the
  number compares with measured albedos (most real materials lie between 0.04 and 0.9). It replaces the albedo
  targets and hover checks the plan dropped: a number to read when wanted, not a judgment.
- **Swatches are linear half floats,** so values above 1 and below the 8 bit step survive, and the view encodes them
  to sRGB to show.
- **The 3D view is drawn every frame it shows,** as the world was: materials, textures and lights change in many
  places, and the editor draws nothing else.
- **Lighting presets are files** (`data/lighting/*.lighting.yml`): a sun, a sky (physical, ambient or none), point
  lights placed from the middle of what is shown, and a fixed EV100, so two assets compare under the same light and a
  new preset needs no code. The pre-exposure follows the preset's light. Point lights need a range: one left to follow
  its intensity barely reaches past a meter at a lamp's candela.
- **The plain sky follows the ambient light.** The renderer draws a sky with neither a map nor the physical sky at a
  fixed color, which blew out to white at a cave's exposure; the 3D view sets its preview's plain sky to the ambient
  light's luminance, so no sky light means a black sky. The world's plain sky is unchanged.
- **A/B pins a live B.** Pinning makes a second preview holding the scene as it was: instances of the same models
  in its view (no second copy of the meshes), each mesh drawn with a copy of the material it had (`ScenePlacement`'s
  `mirrorIn`), lit by the same preset with A's sun, sky and exposure copied. B follows A's camera, size and view mode,
  so the camera can move while comparing; while both show, each redraws every other frame, since the renderer draws
  one preview a frame. Textures are shared, so a texture changed in place (a texture graph's live maps) shows in both.
  Opening another scene drops B.
- **Game content is read as files.** Factory-Core is a soft dependency: when it is loaded, `BlockContent` reads looks
  with Ikala-Content's KVT parser and finds IDs with its content-folder rules, from the installed content folders and the folder of
  every look file opened (the editor doesn't load the game's content plugins itself). A look's model, texture, normal
  map and render material go into an ordinary imported scene, so the scene's own texture loading does the rest. Blocks
  that can't be found are gray cubes, named in the status. No hook in the game is needed, and the look hub (E8) edits
  the same files.
- **Context scenes are files too** (`data/context/*.context.yml`): cells on the 1 m grid, filled or one by one, each a
  block by ID or `subject`, the block looked at. They are listed only while game content can be read.
- **Small textures are pixel art.** Imported scenes' textures of 128 pixels or less are sampled sharp, as blocks are in
  the game.
- **The workbench has no tool bar of shortcuts.** The path and file buttons are in the Files panel, scenes are picked in
  the 3D view, and the top bar holds only Back, Reset layout and the status.
