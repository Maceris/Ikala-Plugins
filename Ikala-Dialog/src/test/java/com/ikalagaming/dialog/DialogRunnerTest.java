package com.ikalagaming.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Tests going through dialogs. */
class DialogRunnerTest {

    private static final String SMITH =
            """
            cast: { smith: smith, wife: { who: wife, optional: true } }
            start: [{ if: at night, go: closed }, { if: at day, go: hello }]
            lines:
              hello: { replies: [buy, gossip, ask, leave] }
              closed: { go: [{ if: urgent, go: hello }] }
              sold: { go: other/end }
            replies:
              buy:
                if: has money
                needs: [{ test: strong, say: too_weak }, { test: rich, say: too_poor }]
                go: sold
              gossip: { with: [wife], go: sold }
              ask: { once: true, go: hello }
              leave: {}
            """;

    private static final String OTHER =
            "{ cast: { smith: smith }, start: [{ go: end }], lines: { end: {} } }";

    private static final DialogRunner.Place HELLO = new DialogRunner.Place("town:smith", "hello");

    /** Whatever is in here is so. */
    private final Set<String> facts = new HashSet<>();

    private final DialogRunner.Stage<String> stage =
            new DialogRunner.Stage<>() {
                @Override
                public boolean isTrue(String test) {
                    return facts.contains(test);
                }

                @Override
                public boolean isThere(String role) {
                    return facts.contains(role);
                }

                @Override
                public boolean wasPicked(String reply) {
                    return facts.contains("picked " + reply);
                }

                @Override
                public boolean isSettled(String reply) {
                    return facts.contains("settled " + reply);
                }

                @Override
                public List<String> found(String use) {
                    return facts.contains("news") ? List.of(use + "_1", use + "_2") : List.of();
                }

                @Override
                public String obstacle(DialogRunner.Place place, String reply) {
                    return facts.contains("no way to " + reply) ? "town:cannot" : null;
                }
            };

    private final DialogRunner<String, String> runner =
            new DialogRunner<>(
                    new TestDialogs().with("town:smith", SMITH).with("town:other", OTHER).join());

    /** The first way that fits is the one taken, and there may be none. */
    @Test
    void theFirstThatFitsIsTaken() {
        assertNull(runner.start("town:smith", stage));
        facts.add("at day");
        assertEquals(HELLO, runner.start("town:smith", stage));
        facts.add("at night");
        final DialogRunner.Place closed = runner.start("town:smith", stage);
        assertEquals("closed", closed.line());
        assertNull(runner.next(closed, stage));
        facts.add("urgent");
        assertEquals(HELLO, runner.next(closed, stage));
    }

    /** Players are only told about replies that fit, and the first reason why one is locked. */
    @Test
    void repliesAreOfferedLockedOrLeftOut() {
        assertEquals(List.of("ask", "leave"), offered());
        facts.addAll(List.of("has money", "wife", "picked ask"));
        assertEquals(List.of("buy", "gossip", "leave"), offered());
        assertEquals("town:too_weak", runner.offers(HELLO, stage).getFirst().locked());
        facts.add("strong");
        assertEquals("town:too_poor", runner.offers(HELLO, stage).getFirst().locked());
        facts.add("rich");
        assertNull(runner.offers(HELLO, stage).getFirst().locked());
    }

    /** Whoever writes a dialog can see what keeps a reply back. */
    @Test
    void tellsWhyNot() {
        assertEquals(DialogRunner.Why.TEST, runner.whyNot(HELLO, "buy", stage));
        assertEquals(DialogRunner.Why.ALONE, runner.whyNot(HELLO, "gossip", stage));
        assertNull(runner.whyNot(HELLO, "ask", stage));
        facts.addAll(List.of("has money", "wife", "picked ask"));
        assertNull(runner.whyNot(HELLO, "buy", stage), "It is only locked");
        assertNull(runner.whyNot(HELLO, "gossip", stage));
        assertEquals(DialogRunner.Why.PICKED, runner.whyNot(HELLO, "ask", stage));
    }

    /** What the game has against a reply counts once it has all it needs. */
    @Test
    void gamesCanBeInTheWay() {
        facts.addAll(List.of("has money", "strong", "no way to buy", "no way to leave"));
        assertEquals("town:too_poor", runner.offers(HELLO, stage).getFirst().locked());
        assertEquals("town:cannot", runner.offers(HELLO, stage).getLast().locked());
        facts.add("rich");
        assertEquals("town:cannot", runner.offers(HELLO, stage).getFirst().locked());
        assertNull(runner.pick(HELLO, "buy", stage));
        facts.remove("no way to buy");
        assertNotNull(runner.pick(HELLO, "buy", stage));
    }

    /** What is in a menu is offered with its name, and a menu with nothing in it isn't there. */
    @Test
    void menusAreOfferedByWhatIsInThem() {
        final DialogRunner<String, String> menus =
                new DialogRunner<>(
                        new TestDialogs()
                                .with(
                                        "town:smith",
                                        """
                                        cast: { smith: smith }
                                        start: [{ go: hello }]
                                        lines: { hello: { replies: [goods, ask, leave] }, sold: {} }
                                        replies:
                                          goods:
                                            menu: [nail, hammer]
                                            needs: [{ test: is open, say: closed }]
                                          nail: { go: sold }
                                          hammer: { if: rich, go: sold }
                                          ask: { use: rumor, go: hello }
                                          leave: {}
                                        """)
                                .join());
        final DialogRunner.Offer leave = new DialogRunner.Offer("leave", null, null);
        assertEquals(
                List.of(new DialogRunner.Offer("nail", "goods", "town:closed"), leave),
                menus.offers(HELLO, stage));
        assertNull(menus.pick(HELLO, "nail", stage));
        facts.addAll(List.of("is open", "rich", "news"));
        assertEquals(
                List.of(
                        new DialogRunner.Offer("nail", "goods", null),
                        new DialogRunner.Offer("hammer", "goods", null),
                        new DialogRunner.Offer("ask/rumor_1", "ask", null),
                        new DialogRunner.Offer("ask/rumor_2", "ask", null),
                        leave),
                menus.offers(HELLO, stage));
        assertNotNull(menus.pick(HELLO, "nail", stage));
        assertNull(menus.pick(HELLO, "goods", stage));
        assertNull(menus.pick(HELLO, "ask", stage));
        assertNull(menus.pick(HELLO, "ask/rumor_3", stage));
        assertEquals(HELLO, menus.after(HELLO, menus.pick(HELLO, "ask/rumor_2", stage), stage));
        assertEquals("rumor_2", DialogRunner.found("ask/rumor_2"));
        assertEquals("ask", DialogRunner.named("ask/rumor_2"));
        assertNull(DialogRunner.found("leave"));
        assertEquals("leave", DialogRunner.named("leave"));
    }

    private List<String> offered() {
        return runner.offers(HELLO, stage).stream().map(DialogRunner.Offer::reply).toList();
    }

    /** What is picked is looked at again, whatever was offered. */
    @Test
    void onlyWhatIsPossibleCanBePicked() {
        assertNull(runner.pick(HELLO, "nonsense", stage));
        assertNull(runner.pick(HELLO, "buy", stage));
        facts.addAll(List.of("has money", "strong"));
        assertNull(runner.pick(HELLO, "buy", stage));
        facts.add("rich");
        assertNotNull(runner.pick(HELLO, "buy", stage));
        assertNull(runner.pick(new DialogRunner.Place("town:smith", "sold"), "leave", stage));
    }

    /** A reply leads on, into another dialog if it says so, or ends the conversation. */
    @Test
    void repliesLeadOn() {
        final DialogRunner.Place sold =
                runner.after(HELLO, runner.pick(HELLO, "ask", stage), stage);
        assertEquals(HELLO, sold);
        assertNull(runner.after(HELLO, runner.pick(HELLO, "leave", stage), stage));
        final DialogRunner.Place end =
                runner.next(new DialogRunner.Place("town:smith", "sold"), stage);
        assertEquals(new DialogRunner.Place("town:other", "end"), end);
        assertNull(runner.next(end, stage));
    }

    /** What is tried leads somewhere else depending on how it goes, and then it is over. */
    @Test
    void trialsHaveAWayOnForEachResult() {
        final DialogRunner<String, String> trying =
                new DialogRunner<>(
                        new TestDialogs()
                                .with(
                                        "town:smith",
                                        """
                                        cast: { smith: smith }
                                        start: [{ go: hello }]
                                        lines: { hello: { replies: [beg, plead] }, gives: {}, sneers: {} }
                                        replies:
                                          beg:
                                            check: talking
                                            difficulty: 12
                                            then: { bad: [{ if: rude, go: sneers }], good: gives }
                                          plead:
                                            check: talking
                                            difficulty: 12
                                            retry: true
                                            then: { good: gives, bad: sneers }
                                        """)
                                .join());
        final Dialog.Trial<String> trial = trying.pick(HELLO, "beg", stage).trial();
        assertEquals(List.of("good", "bad"), List.copyOf(trial.then().keySet()));
        assertEquals("gives", trying.after(HELLO, trial, "good", stage).line());
        assertNull(trying.after(HELLO, trial, "bad", stage));
        facts.add("rude");
        assertEquals("sneers", trying.after(HELLO, trial, "bad", stage).line());
        assertTrue(trial.isSettledBy("bad"));

        final Dialog.Trial<String> again = trying.pick(HELLO, "plead", stage).trial();
        assertTrue(again.isSettledBy("good"));
        assertFalse(again.isSettledBy("bad"));
        facts.add("settled plead");
        assertNull(trying.pick(HELLO, "plead", stage));
    }

    /** Saves can be about lines that are gone. */
    @Test
    void placesCanBeGone() {
        assertTrue(runner.has(HELLO));
        assertFalse(runner.has(new DialogRunner.Place("town:smith", "gone")));
        assertFalse(runner.has(new DialogRunner.Place("town:gone", "hello")));
    }
}
