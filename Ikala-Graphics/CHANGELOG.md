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

### Changed
- Localization

### Fixed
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
