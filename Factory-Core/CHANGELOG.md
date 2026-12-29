# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Fixed
- Damaged accounts, player files and pinned host keys are never written over
- Chunks that couldn't be saved, as on a full disk, are tried again
- One broken entry in a region file no longer takes the region's other chunks with it
- Replayed frames see water and slick blocks as they were
- Items resting on the edge of a block fall when it goes
- Adding more than a full stack to an inventory keeps what is over one stack
- Recipe ingredients that need data don't fail on items without any, and accept more data inside nodes
- `and` in the recipe builder adds to the list set last, also after `withInputs` and `withOutputs`
