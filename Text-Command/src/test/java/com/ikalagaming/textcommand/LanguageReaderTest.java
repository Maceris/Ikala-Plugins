package com.ikalagaming.textcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests what languages are read from. */
class LanguageReaderTest {

    /**
     * Every mistake is told where it is.
     *
     * @param field The field it is in.
     * @param from What to replace in the English of the tests.
     * @param to What with.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    parts.tool               | with …                      | with
                    names[0]                 | {adjective}* {noun}         | {adjective}* {nuon}
                    sentences[3]             | {receiver} {object}"        | {receiver {object}"
                    sentences[3]             | {verb} {receiver} {object}  | {receiver} {object}
                    sentences[0]             | {verb} {object} {end}       | {verb:to_do} {object}
                    joins                    | several: [many]             | joins: [and]
                    same                     | several: [many]             | same: { a-z: A-C }
                    same                     | several: [many]             | same: { ss: s }
                    several                  | several: [many]             | several: many
                    several                  | several: [many]             | several: [mayn]
                    may_omit                 | several: [many]             | may_omit: [objcet]
                    parts.receiver           | only_in: receiver           | only_in: reciever
                    parts.receiver           | only_in: receiver           | form: mayn
                    anything.one             | anything: [one]             | anything: { one: [on] }
                    name_forms.many          | field: plural               | field: plurla
                    name_fields.uncountable  | only: one                   | only: oen
                    places.in                 | {name} in {place}"]         | {name} in {place:oen}"]
                    spaces                   | spaces: required            | spaces: maybe
                    fill[0]                  | fill: [fill]                | fill: ["{object}"]
                    fill[0]                  | fill: [fill]                | fill: ["…"]
                    fill[0].said             | fill: [fill]                | fill: [{ say: a, said: { x: in } }]
                    fill[0]                  | fill: [fill]                | fill: [{ say: a, said: { patient: x } }]
                    fill[0].forms            | fill: [fill]                | fill: [{ say: a, forms: { x: a } }]
                    fill[0].parts.object     | fill: [fill]                | fill: [{ say: a, parts: { object: in } }]
                    table                    | one: {}                     | "{gender}.one": {}
                    """)
    void mistakesAreTold(String field, String from, String to) {
        final Map<String, String> problems = new HashMap<>();
        final String text = Languages.file("en.yml");
        assertTrue(text.contains(from), from);
        Languages.read(text.replace(from, to), problems);
        assertTrue(
                problems.keySet().stream().anyMatch(key -> key.endsWith(field)),
                problems::toString);
        assertFalse(problems.values().stream().anyMatch(String::isBlank), problems::toString);
    }

    private static List<String> nouns(Language language, String word) {
        final List<String> out = new ArrayList<>();
        language.nouns.find(
                language.writing.even(word),
                0,
                (end, noun) -> out.add(noun.key() + " " + noun.canCount()));
        return out;
    }

    /** Regular forms are made from endings, and others are written out for each word. */
    @Test
    void formsComeFromEndings() {
        final Language english = Languages.good("en");
        assertEquals(List.of("tinderbox true"), nouns(english, "tinderboxes"));
        assertEquals(List.of("mug true"), nouns(english, "glasses"));
        assertEquals(List.of("chest true"), nouns(english, "chests"));
        assertEquals(List.of("scraps false"), nouns(english, "wood scraps"));
        assertEquals(List.of(), nouns(english, "wood scrapses"));
        final Language german = Languages.good("de");
        assertEquals(List.of("water_barrel true"), nouns(german, "Wasserfaessern"));
        assertEquals(List.of("scraps false"), nouns(german, "Holzresten"));
    }

    /** Fields of names can have digits, in forms and in how names are said. */
    @Test
    void fieldsCanHaveDigits() {
        final Map<String, String> problems = new HashMap<>();
        final String text =
                Languages.file("de.yml")
                        .replace("gender", "class2")
                        .replace("say: \"das {name}\"", "say: \"das {name} {class2}\"");
        final LanguageReader reader = Languages.reader(text, problems);
        assertEquals(Map.of(), problems);
        final Value barrel = new Value.Named(Map.of("name", "Fass", "class2", "n"), 1, Set.of());
        assertEquals("das Fass n", reader.wording().say(barrel));
    }

    /** Words with marks on their letters end where they end, not at a mark. */
    @Test
    void marksArePartOfWords() {
        final Writing hindi = new Writing(Writing.Spaces.REQUIRED);
        final Evened typed = hindi.even("\u0915\u0940\u0915 \u0915\u0940");
        assertFalse(typed.canEnd(2), "It goes on after a vowel sign");
        assertTrue(typed.canEnd(3));
        assertTrue(typed.canEnd(typed.length()));
        final Evened persian = hindi.even("\u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645");
        assertFalse(persian.canEnd(3), "A joiner is not between words");
    }

    /** Writing that a language counts as the same comes out the same. */
    @Test
    void writingIsEvenedOut() {
        final Writing german = Languages.good("de").writing;
        assertEquals("zuende strasse an", german.word("  ZÜNDE\u00a0\tStraße an "));
        assertEquals("zuende", german.word("zu\u0308nde"));
        final Writing japanese = Languages.good("ja").writing;
        assertEquals("まぐがある", japanese.word("マグ ｶﾞある"));
        final Evened typed = german.even("Die  Tür, bitte");
        assertEquals("die tuer, bitte", typed.text());
        assertEquals("Tür", typed.typed(4, 8));
        // A character is never cut in half
        assertFalse(typed.canEnd(6));
    }
}
