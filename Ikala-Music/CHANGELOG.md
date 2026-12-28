# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Music composed as it plays, from genres kept as data, with built-in synthesis

### Fixed
- Changes made while paused show at once
- Changing genre again during a crossfade no longer cuts off the music still fading out
- Genres with bars too short for many rhythms no longer hang the music when it looks for a new theme
- Harmony tables with chords outside 1 to 7 are refused when read, instead of failing while playing
