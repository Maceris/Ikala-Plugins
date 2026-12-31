# Ikala-Content

Reads games' content: folders of definitions, tags, materials, registries, and key value trees (KVT). It knows no
game's own kinds of content; each game adds those on top.

## Content folders

Content comes from folders, each with a namespace. A file's ID is the namespace and its path within its kind's folder:
`data/blocks/stone.kvt` in a plugin named `Game` is `game:stone`. Files under `overrides/<namespace>/` replace another
folder's. Folders are read in order, and a later file with the same ID wins.

```java
// The data folders of the enabled plugins that build on the game's plugin, dependencies first
List<Path> folders = ContentFolders.installed("My-Game");
SortedMap<String, Path> blocks = ContentFolders.files(folders, "blocks", ".kvt").files();

// Folders that aren't plugins' say their own namespace
var sources = List.of(new ContentFolders.Source("base", path));
Optional<Path> map = ContentFolders.findIn(sources, "maps", "base:cellar", ".yml");
```

A plugin's namespace is its name in lower case. The format of files is up to the caller.

## Tags and materials

`ContentLoader` loads both, tags first. Their names are shared by every plugin, never namespaced, so mods agree on what
`solid` means.

- **Tags** are nested under their parents in one `tags.yml` per content folder. Any plugin may declare one, and
  declaring one that exists changes nothing.
- **Materials** are one file each, `materials/<name>.kvt`, every key optional:

```
{
  parent:"organic",
  tags:[T;"solid", "flammable"],
  properties:{ignite_point:300.0, hardness:2.0},
  products:{burnt:"game:ash", broken:"game:wood_scraps"}
}
```

A material has its parent's tags, properties and products too, and its own replace its parent's of the same name.
Properties are numbers, and products are what it turns into. What the names mean is up to the game's rules.

`ContentLoader` also has what loading a game's own kinds needs: `read` for a file and for its values through a `Schema`
(Ikala-Core's `util.schema`), `checked` for values read from another format, and `parentsFirst` for definitions that
name parents. Games whose files aren't KVT parse them their own way, then use `TagFile.declarations` and
`ContentLoader.addMaterials`.

## YAML

`YamlText` changes files that people write. It is given what the file should say, and writes only the entries that differ, so
comments, the order and the layout of everything else stay:

```java
YamlText file = YamlText.of(text, 2);            // New entries get lines of their own down to this depth
Map<String, Object> value = file.value();        // A copy, to change
file = file.with(value).rename(List.of("lines", "hello"), "greeting");
Files.writeString(path, file.text());
```

`PlainResolver` reads `yes`, `no`, `on` and `off` as the texts they are.

## KVT

The `kvt` package reads and writes key value trees, as text for files people write and as bytes for saves and networks.
`KvtSchemas` reads a tree through a `Schema`. Its `write` keeps only the values that differ from their defaults, and its
`edit` changes a file in place, so hand-laid-out files keep their layout.

`KvtFiles` is for files a game saves, one binary tree each. It writes them whole or not at all. Its `read` tells a damaged
file from a missing one, so that something that could be rescued isn't taken for new and written over.

The parser is generated with antlr from the g4 files in `docs`. After changing them, regenerate it with

```bash
java -jar antlr-4.13.2-complete.jar -Dlanguage=Java KVTLexer.g4 KVTParser.g4
```

## Using it

Plugins only see classes of plugins they declare, so anything using this lists `Ikala-Content` in its `plugin.yml`, even if
a plugin it depends on already does.
