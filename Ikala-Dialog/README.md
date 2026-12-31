# Ikala-Dialog

Conversations kept as files that people can read: who says what, what can be answered, when, and what comes of it. The words
are in files of their own, one for each language. This knows no game. A game brings what can be asked and what can happen.

It reads the files, puts dialogs together with their parents, finds mistakes, writes a dialog down as a script, and works out how
a conversation goes on. The game keeps where it is, says the lines and carries out what comes of them.

## Using it

```java
class Game implements DialogGame<Formula, Effect> { ... }        // reads conditions and effects

Schema schema = DialogReader.schema(effectSchema);
Schema.Values values = schema.read(yaml);                        // has the kinds of values checked
Dialog<Formula, Effect> own = new DialogReader<>(id, new Game(), this::fullId, told).read(Nested.fields(values.given()));

SortedMap<String, Dialog<Formula, Effect>> dialogs = DialogReader.join(all, told);   // with what parents bring
new DialogChecker<>(dialogs, told).check();                                          // what is probably a mistake
new DialogText<>(dialogs.get(id), words::get, Effect::describe).write();             // as a script
```

Running one takes a `Stage`, which says whether a condition is true, whether someone is there, and what was picked before:

```java
DialogRunner<Formula, Effect> runner = new DialogRunner<>(dialogs);
Place place = runner.start(id, stage);                  // null if nothing fits
List<Offer> offers = runner.offers(place, stage);       // what can be answered, and why something can't be
Reply<Formula, Effect> reply = runner.pick(place, "ask", stage);   // null if it can't be picked
place = reply == null ? place : runner.after(place, reply, stage); // null at the end
place = runner.next(place, stage);                      // for a line that goes on by itself
```

Something can be in the way of a reply besides its `needs`, such as a price that is too high or a gift nobody can carry. The
game says so with `Stage.obstacle`. It also says which effects end the conversation or have to come last (`DialogGame.after`).

What is in a menu is offered with the menu's name. A reply with `use` is such a menu too, and the game says what is in it
(`Stage.found`). Of what was picked then, `DialogRunner.found` is what the game calls it, and `named` the reply.

`DialogRunner.whyNot` says why a reply isn't offered at all. Players are never told, but whoever writes the dialog wants to know.

`Pools` holds the words that many lines share, and everyone's own versions of them. The game says which file is whose.

`Told` hears what is wrong, with the dialog, the field, and a message that says how to fix it.

## A dialog

```yaml
parent: anyone                            # brings its lines and replies
cast:                                     # `actor` is whoever starts it. The first is whom it is with
  smith: town:smith
  wife: { who: town:smiths_wife, optional: true }
start:                                    # the first that fits
  - { if: "is(smith, mood!angry)", go: angry }
  - { go: hello }
lines:                                    # what others say
  hello: { replies: [ask_nails, ask_wife, leave] }
  nails: { do: { give: town:nail }, go: hello }
  angry: {}
  wife_knows: { by: wife, go: hello }
replies:                                  # what the player can say
  ask_nails: { needs: [{ test: "actor.money > 1", say: too_poor }], go: nails }
  ask_wife: { with: [wife], once: true, go: wife_knows }
```

| Field | On | Is |
| --- | --- | --- |
| `by` | lines | Who says it. Without it, the first of the cast |
| `replies` | lines | What can be answered, in order |
| `go` | both | The line that comes next, a list like `start`, or a line of another dialog (`town:wife/hello`). Without `go` and `replies` it ends |
| `pool` | both | A shared [pool](#pools-and-voices) that has the words, instead of its own |
| `facts` | lines | What its words can ask for that nobody would know otherwise |
| `do` | both | What happens, one thing or a list |
| `if`, `with`, `once` | replies | When it is offered: if something is true, if someone is there, or until it was picked |
| `needs` | replies | What it takes to pick it, and the message for those who can't |
| `price` | replies | What it costs to pick it, a number or a condition the game can work out |
| `check` | replies | What is tried by picking it, as the game calls it |
| `difficulty` | replies | How hard that is, a number or a condition the game can work out |
| `helps`, `hurts` | replies | What makes it easier or harder, and the message about it |
| `then` | replies | Where each way it can go leads, instead of `go` |
| `retry` | replies | Whether it can be tried again until it works |
| `menu` | replies | Replies that are offered in a menu of their own, which this one names |
| `use` | replies | The same for something the game finds by itself, such as news. Then it goes on with `go` |
| `todo` | everything | What is still to be done |

Whatever a dialog has itself takes the place of what its parent has by that name. The first of the parent's cast stands for
the first of the dialog's own.

## Its words

```yaml
hello:
  note: For translators.
  lines: ["Hello.", { when: again, text: "You again." }]
nails: "Here you are."                    # the only way to say it
ask_wife:
  pick: Ask about his wife                # what the menu says
  also: [ask the wife]                    # what else can be typed
  lines:                                  # said aloud, once picked
    - script: [{ actor: "Is she well?" }, { wife: "She can hear you." }]
```

## Pools and voices

```yaml
greeting:
  note: Someone is spoken to.
  lines:
    - "Hello."
    - when: [night]                       # what a whole group needs is written once
      lines: ["It is late.", { when: again, text: "You again, at this hour?" }]
```

A pool is written like the words of a line. Someone's voice can have their own version of any pool. It is looked for in theirs, then in
those of the kinds of people they are, and then among the shared ones, and the first there is counts. With `add: true`, its lines join
those that would have been used without it.

A line's own words count more than its pool, so a dialog can still give one it has from its parent words of its own.

## What is checked

- **Errors:** names of lines, replies, roles and dialogs that don't exist, parents in a circle, lines that go on by
  themselves forever, no start, a line or pool without a way to say it that always fits,
  menus in menus.
- **Warnings:** lines nothing leads to, replies nobody offers, a line that may leave nothing to pick, a start or `go` that
  may fit nowhere, someone who may not be there to speak, and missing or unused words.
