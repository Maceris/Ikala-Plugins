# RPG-Core

What both ends of the RPG share: packs, maps, the state of a playthrough with its saves, and the messages between a server
and its players. It has no graphics.

The formats, and why they are as they are, are described in the [RPG repository](https://github.com/Maceris/RPG)'s
`docs/design` (`Packs.md`, `Maps.md`, `Rules.md`, `Conversation.md` and `Language.md`), next to the packs themselves.

## Loading and playing

```java
PackLibrary library = PackLibrary.find(List.of(shippedPacks, ownPacks));
// The campaign and any expansions; what they need comes along
LoadedPacks packs = LoadedPacks.load(PackSet.resolve(library, List.of("test_world")));

GameState state = new GameState(packs);
long lantern = state.find(new ThingId("test_world:hub", "lantern")).orElseThrow();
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

## Telling players

```java
Narration narration = new Narration(packs, List.of(english));         // one for each player, since it remembers
Known known = Known.of(seen, party);
narration.tell(told, known);                                          // what the server says happened
narration.look(thing, known, List.of());                              // "The goose is wet. ..."
narration.text(thing, "flavor_text", known, List.of());               // one kind of text, ready to print
ItemCard card = narration.card(thing, known, List.of());              // all of it, for a UI to arrange
packs.rules().facts(blueprint);                                       // the numbers alone, to compare and search
```

## Packages

| Package | Holds |
| --- | --- |
| `pack` | Manifests, versions, which packs load and in what order, reading YAML, problems |
| `content` | Tags, materials, states, blueprints and what maps are built of |
| `map` | Maps as files describe them, shapes, and where walls stand |
| `rules` | Numbers of things, formulas, checks, actions, which rule answers what happens, and what there is to tell about things |
| `talk` | Conversations, quests, and what can be remembered. `Ikala-Dialog` reads the conversations |
| `state` | What is where now, and saves |
| `language` | The words of packs, what players mean by them, and what they are told. `Text-Command` does the understanding and the grammar |
| `message` | What a server and its players tell each other, and turning records into bytes |
| `network` | Playing over a network: messages for joining, the codec, passwords, names and addresses, and comparing packs |
| `check` | What can be wrong with packs that load |
| `tool` | The `packs` command: listing, checking, drawing maps from above, showing cards and conversations, and explaining how a text is understood |

## Adding a check

Add a `ProblemKind`, its message, and a broken pack in `BrokenPacksTest`. That test fails for any kind it doesn't cover.
