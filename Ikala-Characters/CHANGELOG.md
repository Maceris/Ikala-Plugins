# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Plugin skeleton, copied from Example-Plugin
- Character editor tool: a clean stage, orbit camera, part and slider panels, and a clip bar

### Fixed
- A content folder that isn't a valid path is skipped with a warning, instead of stopping the load and every later bake
- Clips with a repeated key time in the middle of a track keep the keys after it
- In the editor, an effect of the design's on a covered socket no longer hides an equipped item's effect or fails
- A ComfyUI server that partgen started is stopped if it doesn't answer in time, instead of holding the GPU
- A cape worn with a tail hangs behind it, instead of whipping around
