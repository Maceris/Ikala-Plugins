# Dialog-Editor

A window for writing conversations of [Ikala-Dialog](../Ikala-Dialog/README.md) and playing them. It knows no game: a
game says what there is to ask, to do and to talk to, and the window offers that.

## The window

- **On the left** are the conversations, and a button for a new one.
- **In the middle** is the script. Replies are below the line that offers them, and what they lead to is below them. Each
  line is written out once, and is a link everywhere else.
- **On the right** is everything about what is selected: ways to say it, conditions, effects, where it leads and what
  leads there.
- **Below** are the conversation as it plays, and what is wrong with the files.

Clicking a text in the script changes it. Enter goes on with what is said next, and Tab with a reply. Names are made from
the words, and can be changed on the right, which changes them everywhere they are used.

There is no button to save: each change is written at once, and Undo takes it back in all its files. A change that would
break the files isn't made, and the window says why. When another program changes a file, the window shows that. If
somebody was just typing into the same text, it asks which of the two to keep.

## Playing

What the conversation asks about is shown as settings beside it, such as the state of a quest or what somebody has.
Changing one shows at once which replies come and go. What can't be picked is gray, with the reason. Something that is
tried can go either way, and those that nobody played yet are listed. After a change to the files, it goes on from the same
place.

Playing changes the settings and nothing else. Scripts and fights are only named, and one goes on when they are over.

## For games

```java
DialogWindow window = new DialogWindow(game, "town:smith");   // an EditorGame<T, E>
```

`EditorGame.load` reads the game's files, as often as something changes. What it gives is a `Project`:

| It says | With |
| --- | --- |
| Which dialogs there are, in which files, and what is wrong with them | `dialogs`, `logic`, `words`, `problems` |
| Which other files matter, so that changes to them are noticed | `others` |
| What there is to choose from, such as people or checks | `choices` |
| How to make more of it without leaving the window | `maker` |
| What can be asked, and what a condition or effect is in words | `questions`, `describe`, `describeEffect` |
| What can happen, with the fields for it | `effects` |
| How to play | `rehearse` |

A `Rehearsal` answers the conditions while it plays, from its settings, and changes them by the effects. Going through a
dialog is `DialogRunner`'s work, as in the game.

## Rules for changes

- **`edit` and `play` know no window,** so tests can use them.
- **Only the entry that changes is written.** Everything goes through `YamlText` of Ikala-Content, which keeps comments, order and
  layout.
- **All changes go through `Editor.change`,** which reads the files again before it keeps a change, and can undo it.
- **The window changes nothing while it draws.** What a click does waits until the frame is over (`Desk.later`).
