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
                    several                  | several: [many]             | several: many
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
