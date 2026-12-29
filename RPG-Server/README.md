# RPG-Server

Runs a playthrough of the RPG: players and their characters, orders, walking, turns, pausing, and what each player is told.
It has no graphics, and a single player's game uses it too.

How it behaves, and why, is described in the [RPG repository](https://github.com/Maceris/RPG)'s `docs/design`
(`Time and control.md` and `Rules.md`).

## Running a game

```java
Game game = Game.start(packs, "ann");                // or Game.load(file, library)
ThingId mira = game.enter("test_world:mira", "ann");
game.join("ann", bytes -> connection.send(bytes));   // each a ToClient

// From any thread
game.receive("ann", RecordTrees.toBytes(ToServer.class, new ToServer.Pause(true)));

// From one thread, Game.STEPS_PER_SECOND times a second
game.tick();
```

`GameLoop` does the last part on a thread of its own. Anything else to be done with the game, such as saving, then goes through
its `submit`.

`receive` trusts that a request comes from the player it names, so whoever opens the connection has to make sure of that.
`GameHost` does for players on other computers:

```java
try (GameLoop loop = new GameLoop(game);
        GameHost host = new GameHost(game, loop, identity, password, new InetSocketAddress(RpgNetwork.DEFAULT_PORT),
                PacketEndpoint.Settings.DEFAULT, 0)) {   // closed before the loop
    loop.start();
    ...
}
```

## Packages

| Package | Holds |
| --- | --- |
| `server` | The game, the party, orders, encounters, carrying out rules, what characters know, and telling players |
| `server.space` | Where creatures can walk, shortest paths, and what can be seen |

## Rules for changes

- **All that goes to a player goes through `Teller`,** out of what their characters know.
- **State belongs in components** (`Parts`), as records, so that snapshots and saves have it. `SavedGame` writes them.
- **Go through characters and things sorted by ID.** Their numbers are different after loading.
- **All dice come from `Rolls`,** which is saved, so that loading and doing the same again goes the same way.
- **No clock, no unseeded random numbers, and `StrictMath` instead of `Math`** for anything that isn't exact.
