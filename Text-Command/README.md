# Text-Command

Understands what players type, in any language, and turns it into orders. It also puts names and numbers into what a game says
back, with the right articles, endings and pronouns. It knows no game and no language: a game gives it
the words, the actions, and what the player's character knows of.

## Using it

```java
// The grammar has gone through LanguageReader.GRAMMAR, and names through reader.nameSchema()
LanguageReader reader = new LanguageReader(grammar, (field, message) -> log.warn("{}: {}", field, message));
reader.verbs(new Action("open", List.of(new Action.Role("patient", Language.OBJECT, true))), "open", verbs);
reader.noun("chest", "chest", name);
reader.adjective("burning", List.of("burning", "lit"));
Parser parser = new Parser(reader.build());

switch (parser.understand("open the chest", world, mentioned)) {
    case Answer.Understood<Thing> clear -> ...     // orders, and what "it" means next time
    case Answer.Unclear<Thing> unclear -> ...      // which one? with what?
    case Answer.Unknown<Thing> unknown -> ...      // a word nobody taught it
    case Answer.Senseless<Thing> senseless -> ...  // known words that make no sentence
}
```

When something is unclear, the game asks. `parser.reply(typed, unclear, world)` understands the answer if it is a name that
fits, and `understand` takes the replies so far along with the first text. Everything else is understood as something new.
`parser.suggest(words, world)` finds a known word close to an unknown one.

`World` is what the character knows: which things there are, what they are called, where they are, and what speaks against
doing something with them. It never changes; `after` gives another one, as it would be after an order.

Saying something goes the other way:

```java
Wording wording = reader.wording();
Line line = new Line(List.of(), "{Who} {takes} {the_thing}.");
wording.say(line, Map.of("who", Value.proper("Mira"), "thing", new Value.Named(name, 1, Set.of())), "thing");
```

`choose` picks one of several lines by what is true and which were used, and `check` finds holes that nothing goes into.

## How it works

1. `Writing` evens the text out: letters that look the same, upper and lower case, and what the language counts as the same.
2. `SentenceMatcher` tries every word at every place against the language's sentences. Only what makes a whole sentence
   counts, so languages without spaces need nothing extra.
3. `Chooser` works out what the names mean, prefers what makes sense, and asks if it matters which one is meant.
4. The cheapest reading wins. `Parser.explain` shows all of them, with where each part was typed, what decided what a name
   means, what else it could have been, and what each of that costs. It goes the same way as `understand`, and a game can say
   what speaks against something in words (`World.objections`).

**There must be no Java that only one language uses.** If a sentence seems to need it, the grammar's format lacks something.

## The grammar

`src/test/resources/languages` has five languages: English, Chinese, Japanese, Korean and German, each with a few dozen words
and notes on what is special about it. `sentences.yml` there has the same things said in all of them.

| Key | Is |
| --- | --- |
| `spaces` | Whether words have to end at one: `required`, `optional`, or `ignored` |
| `same` | Characters that count as others, one by one or as ranges |
| `skip`, `then`, `ends`, `between` | Words that change nothing, and those between things to do, at the end, and between names |
| `sentences` | How sentences are built. `{others}` is any part but the object, `{all}` any part, `{end}` the second half of a verb |
| `parts` | How each part of a sentence is marked, with the name at the `...`. It can need a form |
| `names`, `places` | How names are built, and names that say where something is |
| `article`, `all`, `number`, `it`, `me`, `anything`, `everything` | Words with a meaning of their own |
| `may_omit` | Parts that mean "it" when left out |
| `name_fields`, `name_forms`, `several` | What names say about themselves, how their forms are made, and which mean several |
| `wording` | How things are said, see below |
| `verb_forms`, `joins` | Forms of verbs, and those that more can follow directly |

Forms are labels like `m.acc`. The words of a name have to share one, and that is all agreement is.

### Wording

A line has holes. `{the_thing}` is the value `thing` said in the way `the`. `{it}`, a way alone, is what the line is mainly
about. Any other word, like `{takes}`, takes the form that goes with a value: the one right before it, or else the one the last
such word went with. `{takes:who}` says which. A capital letter makes the text start with one.

| Key | Is |
| --- | --- |
| `usual` | The way for a value without one |
| `ways` | For each way, what to say. The first that fits the name counts, by its traits (`for`) or letters (`starts`, `ends`). `as` changes what words after it go with |
| `agree` | For names with a trait, how other words change: whole `words`, or `endings` |
| `amounts` | Which numbers have which trait |
| `lists` | What goes between several names |
| `decimal`, `sentences` | What is written in numbers, and between sentences |
| `unknown` | What to call something nobody knows |
| `capitals` | What texts start with in place of a letter, such as `{ i: İ }` in Turkish, where a hole is written with a capital |

Traits come from the name's fields and forms, and from the game: `proper`, `you`, `self`, `amount`, and `counted` if there are
several. `said.yml` in the tests has the same things said in all five languages.
