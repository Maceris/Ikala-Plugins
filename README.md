# Ikala-Plugins

Plugins for the Ikala Framework.

## Plugin Descriptions

Each plugin will likely have it's own README, but below are high level descriptions of what each is.

* `Asset-Converter` - Converts game assets (textures, 3D models, etc.) into binary formats.
* `EntityComponentSystem` - Provides a framework for the Entity Component System pattern.
* `Example-Plugin` - An example plugin, set up and ready to build. This can be used as a framework to start building your own plugins.
* `Factory-Client` - The client-side part of a factory game.
* `Factory-Core` - The core of a factory game.
* `Factory-Server` - The server-side part of a factory game.
* `Dialog-Editor` - A window for writing the conversations of a game and playing them.
* `Ikala-Audio` - Plays and mixes streams of audio.
* `Ikala-Characters` - Character and animal design: body plans with swappable parts, sliders, palettes and FX, plus their animation.
* `Ikala-Content` - Reads games' content folders, tags, materials and key value trees (KVT).
* `Ikala-Dialog` - Reads and checks conversations that are kept as files, and writes them down as scripts.
* `Ikala-Graphics` - Proivides utilities for graphics, using LWJGL.
* `Ikala-Music` - Composes music as it plays, from genres kept as data.
* `Ikala-Networking` - Carries a game's messages between players and servers, and proves who each one is.
* `Ikala-Permissions` - Provides role-based permissions to provide fine-grained control over what can and can't be done in a game.
* `RPG-Client` - A player's side of a text-driven role-playing game: showing the world, understanding what they type, and telling them what happens.
* `RPG-Console` - Plays that game in a plain console.
* `RPG-Core` - Packs, maps, state and saves of a text-driven role-playing game.
* `RPG-Debug` - Windows for looking into how that game works, such as how a typed sentence is understood.
* `RPG-Game` - Plays that game in a window.
* `RPG-Server` - Runs that game: players, time, turns, and what each player is told.
* `Random` - Provides random generation utilities.
* `TestPlugins` - An assortment of plugins for unit testing the Plugin Management system.
* `Text-Command` - Understands what players type, in any language, and turns it into orders.

## Creating your own

You can get started by making a copy of the Example-Plugin, which describes how to set up a new plugin in the `README.md` file.

From there you can add libraries, add/remove/change classes and tests, etc. Check out the Ikala-Core wiki for more details about what is available and how the framework works.
