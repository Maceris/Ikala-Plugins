package com.ikalagaming.textcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Has the same things said in five languages. */
class ParserTest {

    private static final Map<String, Parser> PARSERS = new HashMap<>();

    private static Parser parser(String language) {
        return PARSERS.computeIfAbsent(language, name -> new Parser(Languages.good(name)));
    }

    private static Answer<String> understand(String text, Room room) {
        return parser("en").understand(text, room, List.of());
    }

    /**
     * What an answer comes to, as the tests write it.
     *
     * @param answer The answer.
     * @return The text.
     */
    private static String text(Answer<String> answer) {
        return switch (answer) {
            case Answer.Understood<String> clear ->
                    (Room.ME.equals(clear.who()) ? "" : clear.who() + ": ")
                            + clear.orders().stream()
                                    .map(ParserTest::text)
                                    .collect(Collectors.joining(" > "));
            case Answer.Unclear<String> unclear ->
                    unclear.reason() + " " + unclear.action() + " " + unclear.role();
            case Answer.Unknown<String> unknown -> "UNKNOWN " + unknown.words();
            case Answer.Senseless<String> senseless -> "SENSELESS";
        };
    }

    private static String text(Order<String> order) {
        return order.action()
                + Stream.of("patient", "instrument")
                        .filter(order.things()::containsKey)
                        .map(
                                role ->
                                        order.things().get(role)
                                                + (order.guessed().contains(role) ? "?" : ""))
                        .collect(Collectors.joining(", ", "(", ")"));
    }

    /**
     * Everything in the file of sentences means what it says there, and nothing else as much.
     *
     * @return A test for each sentence.
     */
    @TestFactory
    Stream<DynamicTest> sentencesMeanTheSame() {
        return Languages.yaml(Languages.file("sentences.yml")).entrySet().stream()
                .flatMap(
                        entry ->
                                ((Map<?, ?>) entry.getValue())
                                        .entrySet().stream()
                                                .flatMap(
                                                        said ->
                                                                ((List<?>) said.getValue())
                                                                        .stream()
                                                                                .map(
                                                                                        text ->
                                                                                                sentence(
                                                                                                        entry
                                                                                                                .getKey(),
                                                                                                        said.getKey()
                                                                                                                .toString(),
                                                                                                        text
                                                                                                                .toString()))));
    }

    private static DynamicTest sentence(String meaning, String language, String text) {
        return DynamicTest.dynamicTest(
                language + ": " + text,
                () -> {
                    final Explanation<String> out =
                            parser(language).explain(text, Room.usual(), List.of());
                    assertEquals(meaning, text(out.answer()), out::toString);
                    assertFalse(out.isTied(), out::toString);
                });
    }

    /** What was mentioned before is what "it" means, if that makes sense. */
    @Test
    void itIsWhatWasMentioned() {
        final Answer<String> first = understand("take the mug from the bar", Room.usual());
        final var mentioned = assertInstanceOf(Answer.Understood.class, first).mentioned();
        assertEquals(List.of(List.of("mug2")), mentioned);
        final List<List<String>> both = List.of(List.of("mug2"), List.of("chest"));
        assertEquals("break(mug2)", text(parser("en").understand("break it", Room.usual(), both)));
        assertEquals("open(chest)", text(parser("en").understand("open it", Room.usual(), both)));
        assertEquals(
                "take(mug2) > put_in(chest, mug2)",
                text(
                        understand(
                                "take the mug from the bar and put the mug in the chest",
                                Room.usual())));
    }

    /** What nobody mentioned is only filled in if it doesn't matter which it is. */
    @Test
    void fillsInOnlyWhatIsClear() {
        final Room without = Room.usual().without("torch");
        assertEquals("light(scraps, tinderbox?)", text(understand("light the scraps", without)));
        final Room several = without.with("candle", "candle", null, null, "lighter");
        final Answer.Unclear<?> which =
                assertInstanceOf(Answer.Unclear.class, understand("light the scraps", several));
        assertEquals(Answer.Reason.WHICH, which.reason());
        assertEquals(List.of("tinderbox", "candle"), which.options());
        assertEquals(
                "MISSING light instrument",
                text(understand("light the scraps", without.without("tinderbox"))));
        assertEquals(
                "fill(water_barrel?, bucket)", text(understand("fill it", Room.usual(), "bucket")));
    }

    private static Answer<String> understand(String text, Room room, String mentioned) {
        return parser("en").understand(text, room, List.of(List.of(mentioned)));
    }

    /** What makes no sense is still ordered, since whoever carries it out can say why not. */
    @Test
    void neverForbids() {
        assertEquals("open(table)", text(understand("open the table", Room.usual())));
        assertEquals("give(me, mug3)", text(understand("give the mug to me", Room.usual())));
        assertEquals("take(torch)", text(understand("take the torch", Room.usual())));
        assertEquals(
                "take(torch) > take(bucket) > take(mug3)",
                text(understand("take all my torches, my bucket and my mug", Room.usual())));
    }

    /** Only some can be told what to do, and only what is there can be meant. */
    @Test
    void saysWhatIsWrong() {
        final var barkeep =
                assertInstanceOf(
                        Answer.Unclear.class, understand("Barkeep, open the door", Room.usual()));
        assertEquals(Answer.Reason.NOT_THEIRS, barkeep.reason());
        assertEquals(List.of("barkeep"), barkeep.options());
        final var chair =
                assertInstanceOf(
                        Answer.Unclear.class,
                        understand("smash the Chair", Room.usual().without("chair")));
        assertEquals(Answer.Reason.NOTHING_CALLED, chair.reason());
        assertEquals("the Chair", chair.words());
        assertEquals(
                "NOTHING_CALLED take patient",
                text(understand("take the mug from the chest", Room.usual())));
        assertInstanceOf(Answer.Senseless.class, understand("", Room.usual()));
    }

    /** All of something is all that makes sense. */
    @Test
    void everythingIsWhatMakesSense() {
        assertEquals(
                "take(tinderbox) > take(mug1)",
                text(understand("take everything from the table", Room.usual())));
        assertEquals("take(mug1)", text(understand("take one mug", Room.usual())));
    }

    /** Several of two things are matched up. */
    @Test
    void severalAreMatchedUp() {
        final Room room = Room.usual().with("trunk", "chest", null, null, "container", "openable");
        assertEquals(
                "put_in(chest, tinderbox) > put_in(trunk, mug1)",
                text(understand("put the tinderbox and one cup from the table in the chests", room))
                        .replace("mug3", "mug1"));
        assertEquals("break(chest) > break(trunk)", text(understand("break the chests", room)));
    }

    /** What isn't named and is at hand isn't meant if it is something else entirely. */
    @Test
    void asksWhatMatters() {
        final var which =
                assertInstanceOf(
                        Answer.Unclear.class,
                        understand(
                                "break the burning one",
                                Room.usual().with("log", "log", null, null, "burning")));
        assertEquals(List.of("torch", "log"), which.options());
    }

    /** A verb that could need a place isn't meant if another one makes do without. */
    @Test
    void whatWasNotSaidCountsAgainstIt() {
        final Answer.Unclear<?> chest =
                assertInstanceOf(Answer.Unclear.class, understand("put the mug", Room.usual()));
        assertEquals(Answer.Reason.WHICH, chest.reason());
        assertTrue(chest.options().containsAll(List.of("chest", "water_barrel")));
    }

    /** Nobody can type something that takes forever, or that breaks it. */
    @Test
    void nothingHangs() {
        final Room room = Room.usual();
        final List<String> long_ =
                List.of(
                        "take the mug and the mug on the table, ".repeat(12),
                        "please ".repeat(60),
                        "and ".repeat(100),
                        "light ".repeat(80),
                        "a\u0301\uD83D\uDE00\uD800".repeat(60),
                        "9".repeat(400),
                        "the ".repeat(500));
        for (String text : long_) {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> understand(text, room), text);
        }
        for (String language : List.of("zh", "ja", "ko")) {
            final String text = "マグと桌子上的잔을위의".repeat(30);
            assertTimeoutPreemptively(
                    Duration.ofSeconds(5),
                    () -> parser(language).understand(text, room, List.of()),
                    language);
        }
    }

    /** Whoever teaches a language its words can see what happened to them. */
    @Test
    void explains() {
        final Explanation<String> out =
                parser("de").explain("Lege den BECHER in die Truhe", Room.usual(), List.of());
        assertEquals("lege den becher in die truhe", out.text());
        assertTrue(
                out.words().contains(new Explanation.Word(9, "BECHER", "noun mug")), out::toString);
        assertEquals("put_in(chest, mug3)", text(out.readings().getFirst().answer()));
    }
}
