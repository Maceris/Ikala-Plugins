# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Meshes
- Textures
- Shaders
- Loading meshes from OBJ files
- Camera
- `Srgb`, the sRGB transfer function for colors and bytes
- `OrbitCamera`, a camera that turns, pans and zooms around a point
- `StagedScene`, which lights a scene plainly to show one thing and puts it back after
- `postIfOpen` on `GraphicsContext` and `UI`, which runs something on the render thread unless the plugin unloads first
- A second key for each action (`BindingSlot`), and `Controls.heldBinding` for which of them is held
- `moveDefaultKey` on `GraphicsContext`, for a game that needs the key of another plugin's action
- `SlotHandle`, what the effect, emitter, medium, water and light handles have in common

### Changed
- Localization
- `EmitterRegistry.collect` reuses its `Spawn`s: read them before the next call
- `PathStroke` makes a `Shape` to keep and draw, in place of drawing right away
- Startup options that turn something on or off ignore spaces around their value
- Options and key bindings are written in one step, so a crash can't leave half a file

### Removed
- `MeshException`, `LodMesh.fromMeshData` and `CubeRotations.turnFaces`, which nothing used

### Fixed
- Moving a GUI component to another parent, or removing it, left it in the old parent's list or pointing at it
- Quitting just after a volume atlas grew gave its descriptors back to a pool that was gone
- Clearcoat was too dark
- Distant volumes and their shadows lost voxels along rays parallel to an axis
- Splatted glass and particles read the water's depth at the wrong pixels
- Fog volumes without noise could come out invalid
- Meshes uploaded while their buffers grew could be overwritten
- Ultra left out skinned meshes when nothing else was in its scene
- Water's wave buffers moved to slower memory as they grew
- A level of detail cell that fails to build no longer loses the others, and is tried again
- Baking a section's meshes again is retried if it fails
- Surface layers that didn't change no longer count as changed
- Unloaded plugins' surfaces, instances, live worlds and debug overlay sections are let go of
- Unloaded plugins can no longer add media, water or particles
- A text field submits the same text again after being cleared
- UI automation runs that fail or are canceled let go of the keys they held, and a step that throws fails its run
- The benchmark's "Keep world" tooltip was on the wrong checkbox

## [0.0.2] - 2021-08-02
### Added
- GraphicsManager class for graphics library methods
- Changelog

### Changed
- Moved a lot of code out of the event listener and into library methods

### Removed
- CreateWindow event
- GraphicsState, now tracked in GraphicsManager

## [0.0.1] - 2020-07-10
### Added
- System for creating, deleting GLFW windows
