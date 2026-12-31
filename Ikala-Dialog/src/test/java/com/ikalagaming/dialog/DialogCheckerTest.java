package com.ikalagaming.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

/** Tests finding probable mistakes in dialogs, and mistakes in their words. */
class DialogCheckerTest {

    private static final String GOOD =
            """
            cast: { smith: smith, wife: { who: wife, optional: true } }
            start: [{ go: hello }]
            lines:
              hello: { replies: [ask_wife, leave] }
              answer: { by: wife, go: more }
              more: { by: wife, replies: [leave] }
            replies:
              ask_wife: { with: [wife], go: answer }
              leave: {}
            """;

    private final TestDialogs dialogs = new TestDialogs();

    /** Someone asked to be there can be counted on until the end. */
    @Test
    void goodDialogsHaveNoWarnings() {
        dialogs.with("town:it", GOOD).check();
        assertEquals(List.of(), dialogs.errors);
        assertEquals(List.of(), dialogs.warnings);
    }

    /**
     * What is probably a mistake is noted once.
     *
     * @param field Where it is.
     * @param text What the file says.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "start | { cast: { x: x }, start: [{ if: late, go: a }], lines: { a: {} } }",
                "start[0] | { cast: { x: x }, start: [{ go: a }, { go: b }], lines: { a: {}, b: {} } }",
                "lines.b | { cast: { x: x }, start: [{ go: a }], lines: { a: {}, b: {} } }",
                "lines.a.go | { cast: { x: x }, start: [{ go: a }],"
                        + " lines: { a: { go: [{ if: late, go: b }] }, b: {} } }",
                "lines.a.replies | { cast: { x: x }, start: [{ go: a }],"
                        + " lines: { a: { replies: [r] } }, replies: { r: { once: true } } }",
                "lines.a.replies | { cast: { x: x }, start: [{ go: a }],"
                        + " lines: { a: { replies: [r] } }, replies: { r: { if: late } } }",
                "lines.a.replies | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { needs: [{ test: strong, say: weak }] } } }",
                "lines.a.replies | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] }, b: {} },"
                        + " replies: { r: { check: c, difficulty: 3, then: { good: b, bad: [] } } } }",
                "replies.r.then | { cast: { x: x }, start: [{ go: a }],"
                        + " lines: { a: { replies: [r, s] }, b: {} }, replies: { s: {},"
                        + " r: { check: c, difficulty: 3, then: { good: b, bad: b } } } }",
                "replies.r | { cast: { x: x }, start: [{ go: a }], lines: { a: {} }, replies: { r: {} } }",
                "lines.a | { cast: { x: x, y: { who: y, optional: true } }, start: [{ go: a }],"
                        + " lines: { a: { by: y } } }",
            })
    void oddThingsAreNoted(String field, String text) {
        dialogs.with("town:it", text).check();
        assertEquals(List.of(), dialogs.errors);
        assertEquals(1, dialogs.warnings.size(), dialogs.warnings::toString);
        final String warning = dialogs.warnings.getFirst();
        assertTrue(warning.startsWith("town:it " + field + ": "), warning);
    }

    /** Whoever is only there on one of two ways can't be counted on. */
    @Test
    void everyWayToALineCounts() {
        dialogs.with("town:it", GOOD.replace("leave: {}", "leave: { go: more }")).check();
        assertEquals(1, dialogs.warnings.size(), dialogs.warnings::toString);
        assertTrue(dialogs.warnings.getFirst().startsWith("town:it lines.more: "));
    }

    /** The game can start with a line that nothing else leads to. */
    @Test
    void theGameCanStartAnywhere() {
        final SortedMap<String, Dialog<String, String>> all =
                dialogs.with(
                                "town:it",
                                "{ cast: { x: x }, start: [{ go: a }], lines: { a: {}, b: {} } }")
                        .join();
        new DialogChecker<>(all, dialogs.told).check(Set.of("town:it/b"));
        assertEquals(List.of(), dialogs.warnings);
        new DialogChecker<>(all, dialogs.told).check(Set.of("town:other/b"));
        assertEquals(1, dialogs.warnings.size(), dialogs.warnings::toString);
    }

    /** What is in a menu is offered like the rest, but there may be nothing else to pick. */
    @Test
    void menusLeadOn() {
        final String menu =
                GOOD.replace("[ask_wife, leave]", "[asks]")
                        .replace("replies:\n", "replies:\n  asks: { menu: [ask_wife, leave] }\n");
        dialogs.with("town:it", menu).check();
        assertEquals(List.of(), dialogs.errors);
        assertEquals(List.of(), dialogs.warnings);
        dialogs.with("town:it", menu.replace("[ask_wife, leave]", "[ask_wife]")).check();
        assertEquals(1, dialogs.warnings.size(), dialogs.warnings::toString);
        assertTrue(dialogs.warnings.getFirst().startsWith("town:it lines.hello.replies: "));
    }

    /** A line with words from a pool needs none of its own. */
    @Test
    void poolsHaveWords() {
        final SortedMap<String, Dialog<String, String>> all =
                dialogs.with("town:it", GOOD.replace("by: wife,", "by: wife, pool: hm,")).join();
        new DialogChecker<>(all, dialogs.told)
                .checkWords(
                        "town:it",
                        dialogs.words(
                                "town:it",
                                "{ hello: Hi., ask_wife: { pick: Ask }, leave: { pick: Leave } }"),
                        name -> null,
                        true,
                        "again"::equals,
                        dialogs.told);
        assertEquals(List.of(), dialogs.errors);
        assertEquals(List.of(), dialogs.warnings);
    }

    /**
     * Mistakes in a pool are noted once.
     *
     * @param field Where it is, or empty if nothing is wrong.
     * @param text What the file says about the pool.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            emptyValue = "",
            value = {
                "'' | { note: Hi, lines: [Hi., { when: again, text: You. }] }",
                "pool | { lines: [Hi.] }",
                "pool | { note: Hi, lines: [{ when: again, text: You. }] }",
                "pool.lines[1] | { note: Hi, lines: [Hi., { when: late, text: You. }] }",
                "pool.lines[0] | { note: Hi, lines: [{ script: [{ x: Hi. }] }] }",
            })
    void poolsAreChecked(String field, String text) {
        DialogChecker.checkPool(
                "town:it",
                "pool",
                dialogs.pool(text),
                true,
                Set.of("speaker"),
                "again"::equals,
                dialogs.told);
        dialogs.errors.addAll(dialogs.warnings);
        assertEquals(field.isEmpty() ? 0 : 1, dialogs.errors.size(), dialogs.errors::toString);
        assertTrue(
                field.isEmpty() || dialogs.errors.getFirst().startsWith("town:it " + field + ": "),
                dialogs.errors::toString);
    }

    /** What a parent doesn't use may be for those that have it as theirs, or for other dialogs. */
    @Test
    void entriesForOthersAreFine() {
        dialogs.with(
                        "town:anyone",
                        """
                        cast: { other: person }
                        start: [{ go: hello }]
                        lines: { hello: { replies: [leave] }, shrug: {} }
                        replies: { leave: {}, ask: { go: shrug } }
                        """)
                .with("town:it", "{ parent: anyone, cast: { x: x } }")
                .with("town:a", "{ cast: { x: x }, start: [{ go: b/more }], lines: {} }")
                .with(
                        "town:b",
                        "{ cast: { x: x }, start: [{ go: a }], lines: { a: {}, more: {} } }")
                .check();
        assertEquals(List.of(), dialogs.errors);
        assertEquals(List.of(), dialogs.warnings);
    }

    private void checkWords(String text, boolean isComplete) {
        final SortedMap<String, Dialog<String, String>> all = dialogs.with("town:it", GOOD).join();
        final Map<String, Words> words = dialogs.words("town:it", text);
        final Map<String, Words> inherited = dialogs.words("town:anyone", "leave: { pick: Leave }");
        new DialogChecker<>(all, dialogs.told)
                .checkWords(
                        "town:it",
                        words,
                        inherited::get,
                        isComplete,
                        "again"::equals,
                        dialogs.told);
    }

    private static final String WORDS =
            """
            hello: Hello.
            answer: { lines: [Yes., { when: again, text: What. }] }
            more: Hm.
            ask_wife: { pick: Ask his wife, lines: [{ script: [{ actor: Hey. }, { wife: Hey. }] }] }
            """;

    /** Words can come from the parent, and those there with a reply can speak in it. */
    @Test
    void goodWordsHaveNoWarnings() {
        checkWords(WORDS, true);
        assertEquals(List.of(), dialogs.errors);
        assertEquals(List.of(), dialogs.warnings);
    }

    /** A translation may lack words, but the language it is made from may not. */
    @Test
    void missingWordsAreNoted() {
        checkWords("hello: Hello.", false);
        assertEquals(List.of(), dialogs.warnings);
        checkWords("hello: Hello.", true);
        assertEquals(3, dialogs.warnings.size(), dialogs.warnings::toString);
    }

    /**
     * Mistakes in words are noted once, where they are.
     *
     * @param isError Whether it is an error.
     * @param field Where it is.
     * @param from What to replace in the good words.
     * @param to What to replace it with.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "false | moer | more: Hm. | '{}\\nmoer: Hm.'",
                "false | hello.pick | hello: Hello. | 'hello: { pick: Hello, lines: [Hello.] }'",
                "false | hello.lines[0] | hello: Hello. | 'hello: { lines: [{ script: [{ wife: Hey. }] }] }'",
                "true | hello.lines[0] | hello: Hello. | 'hello: { lines: [{ script: [{ son: Hey. }] }] }'",
                "true | hello.lines[1] | hello: Hello. | 'hello: { lines: [Hello., { when: again }] }'",
                "true | answer.lines | 'Yes., ' | ''",
                "true | answer.lines[1] | again | late",
                "true | answer.lines[1].script | 'text: What.' | 'script: [{ wife: What., smith: What. }]'",
            })
    void mistakesInWordsAreNoted(boolean isError, String field, String from, String to) {
        checkWords(WORDS.replace(from, to.replace("{}", from).replace("\\n", "\n")), true);
        final List<String> found = isError ? dialogs.errors : dialogs.warnings;
        assertEquals(1, found.size(), found::toString);
        assertTrue(found.getFirst().startsWith("town:it " + field + ": "), found.getFirst());
        assertEquals(1, dialogs.errors.size() + dialogs.warnings.size());
    }
}
