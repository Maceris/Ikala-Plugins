package com.ikalagaming.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests reading dialogs and putting them together with their parents. */
class DialogReaderTest {

    private static final String ANYONE =
            """
            cast: { other: person }
            start: [{ go: hello }]
            lines: { hello: { replies: [leave] }, shrug: {} }
            replies: { leave: {}, ask: { go: shrug } }
            """;

    private static final String SMITH =
            """
            parent: anyone
            cast: { smith: smith, wife: { who: wife, optional: true } }
            start: [{ if: at night, go: closed }, { go: hello }]
            lines:
              hello: { replies: [buy, ask, leave] }
              closed: { by: wife, go: [{ if: urgent, go: hello }, { go: bye }] }
              bye: { todo: Say it nicer }
              sold: { do: [{ give: nail }, { give: receipt }], go: anyone/shrug }
            replies:
              buy:
                if: has money
                with: [wife]
                once: true
                needs: [{ test: strong, say: too_weak }]
                do: { give: coin }
                go: sold
            """;

    private final TestDialogs dialogs = new TestDialogs();

    /** Everything in a file is there afterwards. */
    @Test
    void filesAreRead() {
        final Dialog<String, String> smith =
                dialogs.with("town:anyone", ANYONE)
                        .with("town:smith", SMITH)
                        .join()
                        .get("town:smith");
        assertEquals(List.of(), dialogs.errors);
        assertEquals("smith", smith.partner());
        assertEquals(new Dialog.Member("town:wife", true, false), smith.cast().get("wife"));
        assertEquals("at night", smith.start().getFirst().test());
        assertNull(smith.start().getLast().test());
        assertEquals("wife", smith.speaker(smith.lines().get("closed")));
        assertEquals("smith", smith.speaker(smith.lines().get("bye")));
        assertEquals(List.of("give nail", "give receipt"), smith.lines().get("sold").effects());
        assertEquals("Say it nicer", smith.lines().get("bye").todo());
        final Dialog.Reply<String, String> buy = smith.replies().get("buy");
        assertEquals(List.of("wife"), buy.with());
        assertTrue(buy.isOnce());
        assertEquals(List.of(new Dialog.Need<>("strong", "town:too_weak")), buy.needs());
        assertEquals(List.of("give coin"), buy.effects());
        assertEquals("sold", buy.next().getFirst().go());
        assertFalse(buy.isAlways());
    }

    /** A dialog has what its parent has, unless it has something of that name itself. */
    @Test
    void parentsBringTheirEntries() {
        final Map<String, Dialog<String, String>> all =
                dialogs.with("town:anyone", ANYONE).with("town:smith", SMITH).join();
        final Dialog<String, String> smith = all.get("town:smith");
        assertEquals(Set.of("buy", "leave", "ask"), smith.replies().keySet());
        assertEquals(List.of("buy", "ask", "leave"), smith.lines().get("hello").replies());
        assertEquals("town:smith", smith.lines().get("hello").from());
        assertEquals("town:anyone", smith.lines().get("shrug").from());
        assertEquals("town:smith", smith.cast().get("other").who());
        assertEquals("town:person", all.get("town:anyone").cast().get("other").who());
        assertEquals("town:anyone/shrug", smith.lines().get("sold").next().getFirst().go());
    }

    @Test
    void repliesCanCostSomething() {
        final Map<String, Dialog.Reply<String, String>> replies =
                dialogs.with(
                                "town:smith",
                                "{ cast: { smith: smith }, start: [{ go: a }], lines: { a: { replies: [buy, haggle] } },"
                                        + " replies: { buy: { price: 5 }, haggle: { price: smith.greed * 2 } } }")
                        .join()
                        .get("town:smith")
                        .replies();
        assertEquals(List.of(), dialogs.errors);
        assertEquals("5", replies.get("buy").price());
        assertEquals("smith.greed * 2", replies.get("haggle").price());
        assertFalse(replies.get("buy").isAlways());
    }

    /** Whom a conversation is with has every role that is for them in what it builds on. */
    @Test
    void partnersHaveTheRolesOfTheirParents() {
        final Dialog<String, String> smith =
                dialogs.with("town:anyone", ANYONE)
                        .with("town:worker", "{ parent: anyone, cast: { worker: worker } }")
                        .with(
                                "town:smith",
                                "{ parent: worker, cast: { smith: smith, wife: wife } }")
                        .join()
                        .get("town:smith");
        final Dialog.Member partner = new Dialog.Member("town:smith", false, true);
        assertEquals(
                Map.of(
                        "smith",
                        partner,
                        "worker",
                        partner,
                        "other",
                        partner,
                        "wife",
                        new Dialog.Member("town:wife", false, false)),
                smith.cast());
    }

    /** Without a start of its own, a dialog starts like its parent. */
    @Test
    void startsAreInherited() {
        final Dialog<String, String> baker =
                dialogs.with("town:anyone", ANYONE)
                        .with("town:baker", "{ parent: anyone, cast: { baker: baker } }")
                        .join()
                        .get("town:baker");
        assertEquals("hello", baker.start().getFirst().go());
        assertEquals("baker", baker.speaker(baker.lines().get("hello")));
        assertEquals(List.of(), dialogs.errors);
    }

    /**
     * Each mistake is noted once, where it is.
     *
     * @param field Where it is.
     * @param text What the file says.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "cast | { start: [{ go: a }], lines: { a: {} } }",
                "lines.a.do[0] | { cast: { x: x }, start: [{ go: a }], lines: { a: { do: [{ give: everything }, { give: coin }] } } }",
                "lines.a.do[0] | { cast: { x: x }, start: [{ go: a }], lines: { a: { do: [{ give: slap }, { give: coin }] } } }",
                "lines.a.go | { cast: { x: x }, start: [{ go: a }], lines: { a: { do: { give: slap }, go: b }, b: {} } }",
                "lines.a.replies | { cast: { x: x }, start: [{ go: a }], lines: { a: { do: { give: slap }, replies: [r] } }, replies: { r: {} } }",
                "cast.actor | { cast: { x: x, actor: y }, start: [{ go: a }], lines: { a: {} } }",
                "cast.x | { cast: { x: { who: x, optional: true } }, start: [{ go: a }], lines: { a: {} } }",
                "start | { cast: { x: x }, lines: { a: {} } }",
                "start | { cast: { x: x }, start: [{ go: b }], lines: { a: {} } }",
                "start | { cast: { x: x }, start: [{ go: other/a }], lines: { a: {} } }",
                "lines.A | { cast: { x: x }, start: [{ go: a }], lines: { a: {}, A: {} } }",
                "lines.a.by | { cast: { x: x }, start: [{ go: a }], lines: { a: { by: y } } }",
                "lines.a.replies | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [b] } } }",
                "lines.a.go | { cast: { x: x }, start: [{ go: a }], lines: { a: { go: b } } }",
                "lines.a.go | { cast: { x: x }, start: [{ go: a }], lines: { a: { go: a } } }",
                "lines.a.go | { cast: { x: x }, start: [{ go: a }],"
                        + " lines: { a: { go: b, replies: [r] }, b: {} }, replies: { r: {} } }",
                "replies.a | { cast: { x: x }, start: [{ go: a }], lines: { a: {} }, replies: { a: {} } }",
                "replies.r.with | { cast: { x: x }, start: [{ go: a }],"
                        + " lines: { a: { replies: [r] } }, replies: { r: { with: [y] } } }",
                "replies.r.go | { cast: { x: x }, start: [{ go: a }],"
                        + " lines: { a: { replies: [r] } }, replies: { r: { go: b } } }",
                "replies.r.go | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { menu: [s], go: a }, s: {} } }",
                "replies.r.do | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { use: news, do: { give: coin }, go: a } } }",
                "replies.r.menu | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { menu: [s] } } }",
                "replies.r.menu | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { menu: [s] }, s: { use: news } } }",
                "lines.a.facts | { cast: { x: x }, start: [{ go: a }], lines: { a: { facts: ['by:x'] } } }",
                "replies.r.difficulty | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { difficulty: 3 } } }",
                "replies.r.then | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { then: { good: a } } } }",
                "replies.r.difficulty | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { check: c, then: { good: a, bad: a } } } }",
                "replies.r.go | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { check: c, difficulty: 3, go: a, then: { good: a, bad: a } } } }",
                "replies.r.then | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { check: c, difficulty: 3, then: { good: a } } } }",
                "replies.r.then.fair | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { check: c, difficulty: 3, then: { good: a, bad: a, fair: a } } } }",
                "replies.r.then.bad | { cast: { x: x }, start: [{ go: a }], lines: { a: { replies: [r] } },"
                        + " replies: { r: { check: c, difficulty: 3, then: { good: a, bad: b } } } }",
                "parent | { parent: nobody, cast: { x: x }, start: [{ go: a }], lines: { a: {} } }",
                "parent | { parent: it, cast: { x: x }, start: [{ go: a }], lines: { a: {} } }",
            })
    void mistakesAreNoted(String field, String text) {
        dialogs.with("town:it", text).join();
        assertEquals(1, dialogs.errors.size(), dialogs.errors::toString);
        final String error = dialogs.errors.getFirst();
        assertTrue(error.startsWith("town:it " + field + ": "), error);
        assertFalse(error.contains("{}"), error);
    }

    /** Parents that lead back to where they started are noted, and nothing goes on forever. */
    @Test
    void parentsCannotGoInCircles() {
        final String text = "cast: { x: x }\nstart: [{ go: a }]\nlines: { a: {} }\nparent: ";
        assertEquals(
                2, dialogs.with("town:a", text + "b").with("town:b", text + "a").join().size());
        assertEquals(1, dialogs.errors.size(), dialogs.errors::toString);
    }

    /** A way without its condition isn't one that always fits. */
    @Test
    void waysWithBadConditionsAreLeftOut() {
        final Dialog<String, String> it =
                dialogs.with(
                                "town:it",
                                "{ cast: { x: x }, start: [{ if: nonsense, go: a }, { go: b }],"
                                        + " lines: { a: {}, b: {} } }")
                        .join()
                        .get("town:it");
        assertEquals(List.of(new Dialog.Branch<String>(null, "b")), it.start());
        assertEquals(1, dialogs.errors.size());
    }

    /** An entry can take the place of a parent's even if it is of the other kind. */
    @Test
    void repliesCanTakeThePlaceOfLines() {
        final Dialog<String, String> it =
                dialogs.with("town:anyone", ANYONE)
                        .with(
                                "town:it",
                                """
                                parent: anyone
                                cast: { x: x }
                                lines: { hello: { replies: [shrug] }, ask: {} }
                                replies: { shrug: { go: ask } }
                                """)
                        .join()
                        .get("town:it");
        assertEquals(List.of(), dialogs.errors);
        assertFalse(it.lines().containsKey("shrug"));
        assertFalse(it.replies().containsKey("ask"));
    }
}
