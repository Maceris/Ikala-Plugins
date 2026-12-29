# RPG-Client

A player's side of the RPG: what they know, what they type, and what they read. It decides nothing, and never uses RPG-Server.

How typing and answering work, and why, is described in the [RPG repository](https://github.com/Maceris/RPG)'s
`docs/design` (`Language.md` and `Time and control.md`).

## Playing by text

```java
TextPlayer player = new TextPlayer(packs, List.of(english), new Surface() {
    public void send(ToServer message) { ... }   // to the server
    public void print(String text) { ... }       // for the player to read
    public void save() { ... }                   // then player.saved(true)
    public void quit() { ... }
});

player.hear(message);       // whatever comes from the server
player.type("take a mug");  // whatever the player types
player.isIdle();            // whether all of that is done
```

`TextPlayer` keeps what the player was told, the character that is typed for, what "it" means, and the question that is
open. The server and the player can use it from different threads.

## Playing on another computer's game

```java
RemoteGame remote = RemoteGame.connect(address, signIn, password, PacketEndpoint.Settings.DEFAULT, 0);
LoadedPacks packs = LoadedPacks.load(PackPrint.find(remote.getPacks(), library));   // names what is missing
TextPlayer player = new TextPlayer(packs, languages, surface);                      // which sends with remote.send
remote.getEnded().thenAccept(why -> ...);                                           // a Parting, to put into words
remote.enter(null, player::hear);
```

What is typed before `player.isReady()` is ignored, so wait for that.

## Rules for changes

- **All it knows comes in messages.** Whatever is missing has to be told by the server, never looked up in the game.
- **No text in Java.** What the player reads comes from the packs' `lang` folders, through `Narration`.
- **`Surface` can be called from inside `hear` and `type`,** so it must not wait for the other thread.
