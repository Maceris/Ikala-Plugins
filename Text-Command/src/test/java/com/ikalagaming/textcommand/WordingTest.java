package com.ikalagaming.textcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;
import java.util.Set;
import java.util.stream.Stream;

/** Has five languages say the same things. */
class WordingTest {

    private static final Map<String, Wording> WORDINGS = new HashMap<>();

    private static Wording wording(String language) {
        return WORDINGS.computeIfAbsent(
                language,
                name -> {
                    final Map<String, String> problems = new HashMap<>();
                    final Wording out =
                            Languages.reader(Languages.file(name + ".yml"), problems).wording();
                    assertEquals(Map.of(), problems);
                    return out;
                });
    }

    @SuppressWarnings("unchecked")
    private static Value name(String language, String key, int count, Set<String> traits) {
        final Map<String, Object> nouns =
                (Map<String, Object>)
                        Languages.yaml(Languages.file(language + ".yml")).get("nouns");
        final Set<String> all = new HashSet<>(traits);
        if ("mira".equals(key)) {
            all.add(Value.PROPER);
        }
        return new Value.Named((Map<String, Object>) nouns.get(key), count, all);
    }

    private static Value value(String language, Object given) {
        return switch (given) {
            case List<?> several ->
                    new Value.Several(several.stream().map(one -> value(language, one)).toList());
            case Map<?, ?> more ->
                    name(
                            language,
                            more.get("is").toString(),
                            more.get("count") instanceof Integer count ? count : 1,
                            more.get("traits") instanceof List<?> traits
                                    ? Set.of(traits.getFirst().toString())
                                    : Set.of());
            case Number number -> new Value.Number(new BigDecimal(number.toString()));
            default ->
                    given.toString().matches("[\\d.]+")
                            ? new Value.Number(new BigDecimal(given.toString()))
                            : name(language, given.toString(), 1, Set.of());
        };
    }

    /**
     * Everything in the file comes out as it says there, and the check finds nothing wrong with it.
     *
     * @return A test for each language and thing to say.
     */
    @TestFactory
    Stream<DynamicTest> everyLanguageSaysIt() {
        final List<DynamicTest> out = new ArrayList<>();
        Languages.yaml(Languages.file("said.yml"))
                .forEach(
                        (what, entry) ->
                                ((Map<?, ?>) entry)
                                        .forEach(
                                                (key, said) -> {
                                                    if (!"values".equals(key)) {
                                                        out.add(
                                                                said(
                                                                        what,
                                                                        key.toString(),
                                                                        (Map<?, ?>) entry,
                                                                        (List<?>) said));
                                                    }
                                                }));
        return out.stream();
    }

    private static DynamicTest said(String what, String language, Map<?, ?> entry, List<?> said) {
        return DynamicTest.dynamicTest(
                language + ": " + what,
                () -> {
                    final Map<String, Value> values = new HashMap<>();
                    ((Map<?, ?>) entry.get("values"))
                            .forEach(
                                    (name, value) ->
                                            values.put(name.toString(), value(language, value)));
                    final Line line = new Line(List.of(), said.getFirst().toString());
                    final Wording wording = wording(language);
                    assertEquals(said.getLast(), wording.say(line, values, null));
                    assertEquals(List.of(), wording.check(line, values.keySet(), null));
                });
    }

    private static String say(String text, Map<String, Value> values) {
        return wording("en").say(new Line(List.of(), text), values, "thing");
    }

    /** A way by itself is about the main value, and what nobody gave is something unknown. */
    @Test
    void holesFindTheirValues() {
        final Map<String, Value> values = Map.of("thing", name("en", "scraps", 1, Set.of()));
        assertEquals("They are on fire.", say("{It} {is} on fire.", values));
        assertEquals("Something burns the wood scraps.", say("{The_who} burns {thing}.", values));
        assertEquals("Not while they burn", say("Not while {it} {burns}", values));
        assertEquals("Are they?", say("{Is} {it}?", values));
        assertEquals("Ann", say("{the_player}", Map.of("player", Value.proper("Ann"))));
        assertEquals("1d4", say("{the_dice}", Map.of("dice", new Value.Text("1d4"))));
        assertEquals("", say("{thing}", Map.of("thing", new Value.Several(List.of()))));
        assertEquals(
                "a mug and an iron",
                say(
                        "{a_thing}",
                        Map.of(
                                "thing",
                                new Value.Several(
                                        List.of(
                                                name("en", "mug", 1, Set.of()),
                                                new Value.Named(
                                                        Map.of("name", "iron"), 1, Set.of()))))));
        assertEquals("One. Two.", wording("en").join(List.of("One.", "Two.")));
        assertEquals("一。二。", wording("zh").join(List.of("一。", "二。")));
    }

    /**
     * Holes that mean nothing are found.
     *
     * @param text The line.
     * @param told What is said about it.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    {The_thign} {falls}    | {The_thign}
                    {teh_thing} {falls}    | {teh_thing}
                    {The_thing} {fall}     | {fall}
                    {The_thing} {falls:it} | {falls}
                    {The_thing {falls}     | brace
                    {The_thing} falls}     | brace
                    """)
    void mistakesAreFound(String text, String told) {
        final List<String> found =
                wording("en").check(new Line(List.of(), text), Set.of("thing"), null);
        assertEquals(1, found.size(), found::toString);
        assertTrue(found.getFirst().contains(told), found::toString);
    }

    /** What a line needs of a value has to be something the language can say about names. */
    @Test
    void needsAreChecked() {
        final Line line = new Line(List.of("thing:mayn", "thing:many", "wears:hat"), "Yes.");
        assertEquals(1, wording("en").check(line, Set.of("thing"), null).size());
    }

    /**
     * Mistakes in how a language says things are told where they are.
     *
     * @param field The field.
     * @param from What to replace in the English of the tests.
     * @param to What with.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
                    wording.usual          | usual: the                 | usual: teh
                    wording.ways.the       | "the {name}"               | "the {nmae}"
                    wording.ways.the       | "the {name}"               | "the {name"
                    wording.ways.a         | { for: [many], say: "some  | { for: [mayn], say: "some
                    wording.ways.the       | "the {name}"               | "the {name:mayn}"
                    wording.agree.mayn     | many: { words:             | mayn: { words:
                    wording.lists.others   | last: " and "              | others: x
                    """)
    void mistakesInLanguagesAreTold(String field, String from, String to) {
        final Map<String, String> problems = new HashMap<>();
        final String text = Languages.file("en.yml");
        assertTrue(text.contains(from), from);
        Languages.reader(text.replace(from, to), problems);
        assertTrue(problems.containsKey(field), problems::toString);
        assertFalse(problems.get(field).contains("{}"), problems::toString);
    }

    /** A capital is what a word starts with, and a language can have others. */
    @Test
    void capitalsAreTheLanguagesOwn() {
        final Map<String, Value> values = Map.of("thing", new Value.Text("ince"));
        final Line line = line("{Thing}.");
        assertEquals("Ince.", wording("en").say(line, values, null));
        final Map<String, String> problems = new HashMap<>();
        final Wording turkish =
                Languages.reader(
                                Languages.file("en.yml")
                                        .replace(
                                                "unknown: something",
                                                "capitals: { i: \u0130, ij: IJ }"),
                                problems)
                        .wording();
        assertEquals(Map.of(), problems);
        assertEquals("\u0130nce.", turkish.say(line, values, null));
        assertEquals("IJs.", turkish.say(line, Map.of("thing", new Value.Text("ijs")), null));
        // Georgian has capitals, but doesn't start words with them
        final Value georgian = new Value.Text("\u10d0\u10d1");
        assertEquals("\u10d0\u10d1.", wording("en").say(line, Map.of("thing", georgian), null));
    }

    private static Line line(String text, String... when) {
        return new Line(List.of(when), text);
    }

    private static String choose(
            List<Line> lines, Set<String> facts, SequencedSet<Line> used, long roll) {
        return wording("en")
                .choose(
                        lines,
                        facts,
                        Map.of("thing", name("en", "scraps", 1, Set.of())),
                        need -> need.startsWith("new:") ? 3 : 2,
                        used,
                        roll)
                .map(Line::text)
                .orElse(null);
    }

    /** The closest line goes first, then the others, and none twice before all were used. */
    @Test
    void linesAreChosen() {
        final List<Line> lines =
                List.of(line("a"), line("b"), line("wet", "wet"), line("newly wet", "new:wet"));
        final SequencedSet<Line> used = new LinkedHashSet<>();
        final List<String> said = new ArrayList<>();
        for (int i = 0; i < 4; ++i) {
            said.add(choose(lines, Set.of("wet", "new:wet"), used, -1));
        }
        assertEquals(List.of("newly wet", "wet", "b", "a"), said);
        assertEquals("b", choose(lines, Set.of(), used, 0), "a was the last of those that fit");
        assertEquals(null, choose(List.of(line("a", "x")), Set.of(), used, 0));
    }

    /** A line for several things is the only right one for several, however often. */
    @Test
    void linesForAKindOfNameAlwaysGoFirst() {
        final List<Line> lines = List.of(line("one"), line("many", "thing:many"));
        final SequencedSet<Line> used = new LinkedHashSet<>();
        for (int i = 0; i < 3; ++i) {
            assertEquals("many", choose(lines, Set.of(), used, i));
        }
    }
}
