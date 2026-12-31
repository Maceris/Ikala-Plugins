# RPG-Debug

Windows for whoever makes the RPG or packs for it. The game doesn't need this plugin, and it does nothing unless it is asked
for with a Java option.

## Sentences

Shows how something typed is understood while it is typed:

- what each word is for, in the color of its role, and which word isn't known or where a sentence stops making sense
- every way to read it, with what makes it unlikely. Clicking one shows how it comes about
- for each name, everything it could have been, why it is this one, and why the others aren't

Whatever the mouse is over is marked on a plain drawing of the map, through walls and lids. Arrows go from whoever speaks to
what they do something to (green) and with (blue). What would have done as well is yellow, and what was ruled out is red.

"Do it" goes on as if it had been done, to try out "it" and what is in hand. That only changes what the speaker knows, the
way the parser expects it, and carries out no rules.

If nothing comes of a sentence, it also shows what the player is told.

## Things

Shows what there is to tell about a thing on the map: what looking at it says, which changes with each look, and its card, next to
that of any kind of thing. "As if it were" puts it in another state, to see what the texts make of that.

## Conversations

The window of [Dialog-Editor](../Dialog-Editor/README.md) on the packs of this game (`dialogs`). It writes into their files. The
people, quests, items, memories, checks and scripts to choose from are those of the packs, and new quests, memories and messages can
be made in it. Playing uses the packs' rules for the chances of checks, prices and attitudes, without a server or a map.

`bin/dialogs [conversation]` starts it.

## Starting

In the RPG's repository, `bin/sentences [map] [text] [thing] [kind of thing]` starts it. The options are:

| Java option | Is |
| --- | --- |
| `rpg.debug.sentences` | The map to show, such as `test_world:fire`. Without it, nothing happens |
| `rpg.debug.text` | What is typed to start with |
| `rpg.debug.thing` | A thing on the map to show in the other window, such as `torch` |
| `rpg.debug.compare` | A kind of thing to show next to it, such as `base:oil_lantern` |
| `rpg.debug.dialogs` | The conversation to write, such as `test_world:nell`, or a pack to begin with any of its conversations |
| `rpg.debug.pictures` | A folder to save pictures to, going through the window like someone with a mouse. Conversations are changed in a copy of the packs there. The game stops afterwards |

With `-Dikala.headless=1920x1080`, pictures need no window.

The right mouse button turns the view, the middle one moves it, and the wheel zooms.

## Rules for changes

- **`Sentences` knows no window and no graphics,** so tests can use it.
- **The window only says what to mark** (`highlights`), and `MapScene` marks it, so that something else can draw the map.
- **What Dialog-Editor offers comes from the loaded packs** (`Things`), and each kind of effect is written and read back in one
  place (`Effects`). A new effect or question of `RPG-Core` needs an entry there.
- **Reasons come from the parser and what is known** (`Explanation`, `KnownWorld.objections`). Nothing here works them out again.
