# Text-Command

Understands what players type, in any language, and turns it into orders. It knows no game and no language: a game gives it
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

`World` is what the character knows: which things there are, what they are called, where they are, and what speaks against
doing something with them. It never changes; `after` gives another one, as it would be after an order.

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
| `verb_forms`, `joins` | Forms of verbs, and those that more can follow directly |

Forms are labels like `m.acc`. The words of a name have to share one, and that is all agreement is.
