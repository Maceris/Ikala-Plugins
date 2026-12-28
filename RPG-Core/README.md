# RPG-Core

What both ends of the RPG share: packs, maps, the state of a playthrough with its saves, and the messages between a server
and its players. It has no graphics.

The formats, and why they are as they are, are described in the [RPG repository](https://github.com/Maceris/RPG)'s
`docs/design` (`Packs.md`, `Maps.md`, `Rules.md` and `Language.md`), next to the packs themselves.

## Loading and playing

```java
PackLibrary library = PackLibrary.find(List.of(shippedPacks, ownPacks));
// The campaign and any expansions; what they need comes along
LoadedPacks packs = LoadedPacks.load(PackSet.resolve(library, List.of("tavern")));

GameState state = new GameState(packs);
long lantern = state.find(new ThingId("tavern:taproom", "lantern")).orElseThrow();
state.set(lantern, new State("fire", "burnt_out"));

SaveFile.save(state, file);
SaveFile.Loaded loaded = SaveFile.load(file, library);   // with notes about what an update took away
```

Anything wrong with a pack is a `Problem`: the file, the field, and a `ProblemKind` whose message is in
`strings.properties`. `PackException` carries all of them, so a pack's author sees every mistake at once.

## Understanding what is typed

```java
PackLanguage english = PackLanguage.read(packs, PackLanguage.SOURCE, problems).orElseThrow();
KnownWorld world = new KnownWorld(packs, character, party, seen);     // seen: what the server told the player
if (english.understand("light the scraps", world, mentioned) instanceof Answer.Understood<ThingId> clear) {
    world.steps(clear);                                               // takes the tinderbox first
}
```

## Packages

| Package | Holds |
| --- | --- |
| `pack` | Manifests, versions, which packs load and in what order, reading YAML, problems |
| `content` | Tags, materials, states, blueprints and what maps are built of |
| `map` | Maps as files describe them, shapes, and where walls stand |
| `rules` | Numbers of things, formulas, checks, actions, and which rule answers what happens |
| `state` | What is where now, and saves |
| `language` | The words of packs, and what players mean by them. `Text-Command` does the understanding |
| `message` | What a server and its players tell each other, and turning records into bytes |
| `check` | What can be wrong with packs that load |
| `tool` | The `packs` command: listing, checking, drawing maps from above, and explaining how a text is understood |

## Adding a check

Add a `ProblemKind`, its message, and a broken pack in `BrokenPacksTest`. That test fails for any kind it doesn't cover.
