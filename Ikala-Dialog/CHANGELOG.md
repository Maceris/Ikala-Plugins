# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Replies that cost something (`price`), and other things that can be in the way of one
- Effects that have to come last, or end the conversation
- Replies where something is tried, with a way on for each way it can go (`check`)
- Going through a dialog: what is said next, what can be answered, and why not (`DialogRunner`)
- Reading dialogs and their words from files, with conditions and effects that a game brings
- Parents, whose lines and replies other dialogs can use
- Finding mistakes in how dialogs go, and in their words
- Writing a dialog down as a script
