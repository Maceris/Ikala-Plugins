package com.ikalagaming.content.yaml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

/** Tests for changing single entries of files that people write. */
class TestYamlText {

    private static final String FILE =
            """
            # Who guards the door
            parent: base:anyone
            cast:
              bram: test:bram     # He never sleeps

            lines:
              hello: { replies: [ask, leave] }
              # What he says when he is angry
              angry:              # Not often
                do:
                  - { set_state: mood!angry, to: bram }
                  - { fight: [bram] }     # Last of all
                todo: 'It''s too early'
              calm: {}

            replies:
              ask:
                if: "not remembers(party, may_enter)"
                needs:
                  - test: actor.strength > 3
                    say: strength
                  - test: carries(actor, rope)
                    say: rope
                go: hello
              leave:
            """;

    /** Changes some of what a file says. */
    private static YamlText change(String file, Consumer<Map<String, Object>> what) {
        final YamlText before = YamlText.of(file, 2);
        final Map<String, Object> now = copy(before.value());
        what.accept(now);
        final YamlText after = before.with(now);
        assertTrue(YamlText.same(now, after.value()), after::text);
        return after;
    }

    @SuppressWarnings("unchecked")
    private static <T> T copy(Object value) {
        if (value instanceof Map<?, ?> map) {
            final Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((key, one) -> out.put(String.valueOf(key), copy(one)));
            return (T) out;
        }
        if (value instanceof List<?> list) {
            final List<Object> out = new ArrayList<>();
            list.forEach(one -> out.add(copy(one)));
            return (T) out;
        }
        return (T) value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> in(Map<String, Object> from, String... path) {
        Map<String, Object> out = from;
        for (String key : path) {
            out = (Map<String, Object>) out.get(key);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Map<String, Object> from, String key) {
        return (List<Object>) from.get(key);
    }

    /** Nothing is written again that stays the same. */
    @Test
    void nothingChangesByItself() {
        final YamlText file = YamlText.of(FILE, 2);
        assertSame(file, file.with(copy(file.value())));
    }

    /** A text is changed in its place, with the quotes it had. */
    @Test
    void textsAreChangedInPlace() {
        assertEquals(
                FILE.replace("not remembers(party, may_enter)", "true"),
                change(FILE, all -> in(all, "replies", "ask").put("if", "true")).text());
        assertEquals(
                FILE.replace("test:bram ", "test:guard "),
                change(FILE, all -> in(all, "cast").put("bram", "test:guard")).text());
        assertEquals(
                FILE.replace("say: rope", "say: ladder"),
                change(
                                FILE,
                                all -> {
                                    final Object second =
                                            list(in(all, "replies", "ask"), "needs").get(1);
                                    ((Map<String, Object>) second).put("say", "ladder");
                                })
                        .text());
    }

    /** New entries go where they are wanted, and look like the others there. */
    @Test
    void entriesAreAdded() {
        assertEquals(
                FILE.replace("[ask, leave]", "[ask, pay, leave]"),
                change(FILE, all -> list(in(all, "lines", "hello"), "replies").add(1, "pay"))
                        .text());
        assertEquals(
                FILE.replace("calm: {}\n", "calm: {}\n  asleep: { go: hello }\n"),
                change(FILE, all -> in(all, "lines").put("asleep", Map.of("go", "hello"))).text());
        assertEquals(
                FILE.replace("leave:\n", "leave:\n  pay: { price: 200, go: hello }\n"),
                change(
                                FILE,
                                all -> {
                                    final Map<String, Object> pay = new LinkedHashMap<>();
                                    pay.put("price", 200);
                                    pay.put("go", "hello");
                                    in(all, "replies").put("pay", pay);
                                })
                        .text());
        assertEquals(
                FILE.replace("leave:\n", "leave: { once: true }\n"),
                change(FILE, all -> in(all, "replies").put("leave", Map.of("once", true))).text());
        assertEquals(
                FILE.replace("calm: {}", "calm: { go: hello }"),
                change(FILE, all -> in(all, "lines").put("calm", Map.of("go", "hello"))).text());
        assertEquals(
                FILE.replace("# Last of all\n", "# Last of all\n      - { give: rope }\n"),
                change(
                                FILE,
                                all ->
                                        list(in(all, "lines", "angry"), "do")
                                                .add(Map.of("give", "rope")))
                        .text());
    }

    /** What goes takes its line along, and nothing else. */
    @Test
    void entriesAreRemoved() {
        assertEquals(
                FILE.replace("      - { fight: [bram] }     # Last of all\n", ""),
                change(FILE, all -> list(in(all, "lines", "angry"), "do").remove(1)).text());
        assertEquals(
                FILE.replace("[ask, leave]", "[ask]"),
                change(FILE, all -> list(in(all, "lines", "hello"), "replies").remove("leave"))
                        .text());
        assertEquals(
                FILE.replace("{ set_state: mood!angry, to: bram }", "{ to: bram }"),
                change(
                                FILE,
                                all -> {
                                    final Object first =
                                            list(in(all, "lines", "angry"), "do").getFirst();
                                    ((Map<String, Object>) first).remove("set_state");
                                })
                        .text());
        assertEquals(
                FILE.replace("- test: actor.strength > 3\n        say", "- say"),
                change(
                                FILE,
                                all -> {
                                    final Object first =
                                            list(in(all, "replies", "ask"), "needs").getFirst();
                                    ((Map<String, Object>) first).remove("test");
                                })
                        .text());
        assertEquals(
                FILE.substring(0, FILE.indexOf("  angry:"))
                        + FILE.substring(FILE.indexOf("  calm:")),
                change(FILE, all -> in(all, "lines").remove("angry")).text());
    }

    /** A comment beside something stays there when all of it changes. */
    @Test
    void commentsStay() {
        final String text =
                change(FILE, all -> in(all, "lines").put("angry", Map.of("go", "calm"))).text();
        assertTrue(text.contains("  angry: { go: calm }              # Not often\n"), text);
        final String more =
                change("a: { b: 1 } # Few\nc: 2\n", all -> all.put("a", "x".repeat(5))).text();
        assertEquals("a: xxxxx  # Few\nc: 2\n", more);
    }

    /** What gets too long for a line goes below each other. */
    @Test
    void longEntriesAreSpread() {
        final String said = "This is a long way to say something that isn't much at all, you see.";
        assertEquals(
                "a: 1\nb:  # Mine\n  lines:\n    - \"" + said + "\"\n    - \"" + said + "\"\n",
                change(
                                "a: 1\nb: { lines: [Hm.] } # Mine\n",
                                all -> in(all).put("b", Map.of("lines", List.of(said, said))))
                        .text());
    }

    /** Entries can be called something else and stay where they are. */
    @Test
    void entriesAreRenamed() {
        assertEquals(
                FILE.replace("  angry:              #", "  furious:              #"),
                YamlText.of(FILE, 2).rename(List.of("lines", "angry"), "furious").text());
        assertThrows(
                IllegalArgumentException.class,
                () -> YamlText.of(FILE, 2).rename(List.of("lines", "angry"), "calm"));
    }

    /** A file can start with nothing. */
    @Test
    void emptyFilesAreFilled() {
        assertEquals(
                "lines:\n  hello: { go: end }\n",
                change("", all -> all.put("lines", Map.of("hello", Map.of("go", "end")))).text());
        assertEquals("# Mine\na: 1\n", change("# Mine\n", all -> all.put("a", 1)).text());
        assertEquals("{}\n", change("a: 1\n", Map::clear).text());
    }

    /** Lines keep ending the way they do. */
    @Test
    void lineEndsStay() {
        assertEquals(
                "a: 1\r\nb: 2\r\nc:\r\n  d: 1\r\n",
                change(
                                "a: 1\r\nc:\r\n  d: 1\r\n",
                                all -> {
                                    final Object c = all.remove("c");
                                    all.put("b", 2);
                                    all.put("c", c);
                                })
                        .text());
    }

    /** Whatever is written is read as the same text. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "no", "12", "a: b", "- x", "", " x ", "He said \"no\" \\ twice", "two\nlines",
                        "x #y",
                "{a}", "[b]", "1.5", "true", "~", "Größe", "ends:", "\ud83d\ude00 hm", "it's",
                "a, b", "@x", "null", "\tx"
            })
    void anyTextIsWritten(String said) {
        final Map<String, Object> all = new LinkedHashMap<>();
        all.put("x", said);
        all.put("y", List.of(said, Map.of(said, said)));
        assertTrue(YamlText.same(all, YamlText.of("", 1).with(all).value()));
        assertTrue(YamlText.same(all, YamlText.of("x: 'a'\ny: 'b' # c\n", 1).with(all).value()));
    }

    /** Files with something odd in them aren't read. */
    @ParameterizedTest
    @ValueSource(strings = {"a: 1\na: 2", "- a", "a: [", "a: &x { b: 1 }\nc: *x"})
    void oddFilesAreRefused(String text) {
        assertThrows(IllegalArgumentException.class, () -> YamlText.of(text, 1));
    }

    /** However a file changes, it says what it should, and what stayed still has its comments. */
    @Test
    void anyChangeWorks() {
        final Random random = new Random(5);
        for (int i = 0; i < 3000; ++i) {
            YamlText file = YamlText.of(i % 2 == 0 ? FILE : FILE.replace("\n", "\r\n"), i % 3);
            for (int j = 0; j < 4; ++j) {
                final Map<String, Object> wanted = mixed(copy(file.value()), random, 0);
                file = file.with(wanted);
                assertTrue(YamlText.same(wanted, file.value()), file.text());
            }
            assertTrue(file.text().startsWith("# Who guards the door"), file.text());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T mixed(Object value, Random random, int depth) {
        if (value instanceof Map<?, ?> map) {
            final Map<String, Object> out = new LinkedHashMap<>();
            map.forEach(
                    (key, one) -> {
                        if (random.nextInt(12) == 0) {
                            out.put("n" + random.nextInt(1000), some(random));
                        }
                        if (random.nextInt(12) != 0) {
                            out.put((String) key, mixed(one, random, depth + 1));
                        }
                    });
            return (T) out;
        }
        if (value instanceof List<?> list) {
            final List<Object> out = new ArrayList<>();
            for (Object one : list) {
                if (random.nextInt(8) == 0) {
                    out.add(some(random));
                }
                if (random.nextInt(8) != 0) {
                    out.add(mixed(one, random, depth + 1));
                }
            }
            return (T) out;
        }
        return (T) (random.nextInt(10) == 0 ? some(random) : value);
    }

    private static Object some(Random random) {
        return switch (random.nextInt(7)) {
            case 0 -> "word";
            case 1 -> "A whole sentence: with, everything.";
            case 2 -> random.nextInt(100);
            case 3 -> new ArrayList<>(List.of("a", "b.", Map.of("c", 1)));
            case 4 -> new LinkedHashMap<>(Map.of("k", "v", "l", List.of("m")));
            case 5 -> new LinkedHashMap<>();
            default -> new ArrayList<>(List.of("long ".repeat(30).strip(), "x"));
        };
    }
}
