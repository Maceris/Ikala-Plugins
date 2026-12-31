# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- `YamlText` changes single entries of YAML files that people write, and keeps the rest as it is
- `PlainResolver` for reading YAML where only `true` and `false` are booleans
- Content folders, tags, materials, registries and key value trees (KVT), which were in Factory-Core
- Content folders that aren't plugins', which say their own namespace
- Materials have properties and products, which they inherit from their parents
- Materials can be registered from values read from any file format
- `KvtFiles` reads and writes files that hold one binary KVT tree, and tells missing files from damaged ones

### Changed
- KVT text with a value its type can't hold is refused, rather than read without what follows it

### Fixed
- Binary KVT that claims to be bigger than it is, or whose keys have periods in them, is refused without using up memory
  or the stack
- Adding or removing several keys of an object in KVT text at once
