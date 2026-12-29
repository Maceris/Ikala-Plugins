# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Model graphs can draw lines along the edges of a model and around it, with a Lines node or `lines` in a recipe

### Fixed
- Discarding a model graph's or a look's edits to open another no longer drops unsaved shared texture parameters
- A texture graph's maps are no longer put on the next scene opened when its own model can't be loaded
- `buildParts`, and baking the graphs that read a shared parameter file, refuse graphs with parts that can't be read
- An asset collections file that can't all be read is kept as `.broken` instead of being saved over
- Baking warns of maps that still ship though their graph no longer makes them
- Duplicating a material, and undoing edits to one, keep its triplanar and fiber settings
- Lists of two numbers show both in the Details panel
- `uv: meters` works on voxels
- Model graphs are built again when their reference file changes
- Texture parameters can be named `on`, `off`, `yes` or `no`
- Opening a scene no longer fails when the last one was closed while showing a height map or mask

