# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]
### Added
- Connections within a process and over UDP, for any game's messages, which used to be in Factory-Core
- Players' and servers' keys and signatures, with a name for each game that keeps them apart
- Both ends of signing in, with proofs that are only good for one connection
### Fixed
- Closing a client's connection, or sending over it, after it has ended does nothing instead of failing now and then
- A server whose port is taken says so with an `IllegalStateException`
