# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Packs: rulesets, campaigns and expansions as folders of YAML, with what they need and overrides
- Maps of rooms, ground and things, joined by links
- The state of a playthrough, and saves that keep what differs from the maps
- A tool that checks packs and draws maps
- How time and moving work, from a ruleset's `turns.yml`
- Messages between a server and its players, as bytes
- Saves and states can hold more than what is on the maps
- Rules as data: numbers of things from their material and size, formulas with dice, checks, actions, and what comes of them
- Actions that need something to be true or in hand, and that move things: taking, dropping, giving, and containers
- Rules for each round something is in a state, for walking into things, and effects on what is on, in or around a thing
- Actions that take several rounds, that take some of a round's walking, and that one does to oneself
- States that slow creatures down or leave them helpless
- Pools such as hit points, which go down and are saved
- What players type, understood with the words of every pack, `packs explain` to see how, and what speaks against a meaning in words
- Which part of a sentence the things in an action are (`said`)
