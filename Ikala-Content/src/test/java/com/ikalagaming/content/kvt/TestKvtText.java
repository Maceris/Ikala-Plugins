package com.ikalagaming.content.kvt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Text that is awkward to write and to find again in a file. */
class TestKvtText {
    @Test
    void stringsAreEscapedAndReadBack() {
        final String tricky = "Big \"Rock\" at C:\\art\nnext line\ttab";
        final String written = new ValueNode<>(NodeType.STRING, tricky).toString();
        assertEquals("\"Big \\\"Rock\\\" at C:\\\\art\\nnext line\\ttab\"", written);
        final Node read =
                TreeStringSerialization.fromString("{name:" + written + "}").orElseThrow();
        assertEquals(tricky, read.<String>get("name"));
        // Strings in lists too
        final String list = new ArrayNode<>(NodeType.STRING_ARRAY, List.of(tricky)).toString();
        final Node readList =
                TreeStringSerialization.fromString("{names:" + list + "}").orElseThrow();
        assertEquals(List.of(tricky), readList.<List<String>>get("names"));
    }

    @Test
    void editsLandRightAfterWideCharacters() {
        // An emoji is one code point to the lexer and two chars to Java
        final String text = "{note:\"\uD83D\uDE00 here\", size:2, tag:\"a\"}";
        final KvtText parsed = KvtText.parse(text).orElseThrow();
        assertEquals("2", parsed.valueText("size").orElseThrow());
        parsed.replace("size", "3");
        parsed.replace("tag", "\"b\"");
        assertEquals("{note:\"\uD83D\uDE00 here\", size:3, tag:\"b\"}", parsed.result());
    }

    /**
     * Change a text's keys.
     *
     * @param text The text.
     * @param removed The keys taken out.
     * @param added The keys added, each holding 9.
     * @return The new text.
     */
    private static String changed(String text, List<String> removed, List<String> added) {
        final KvtText parsed = KvtText.parse(text).orElseThrow();
        removed.forEach(parsed::remove);
        added.forEach(key -> parsed.add("", key, "9"));
        final String result = parsed.result();
        assertTrue(TreeStringSerialization.fromString(result).isPresent(), result);
        return result;
    }

    @Test
    void severalKeysOfAnObjectChangeTogether() {
        assertEquals("{x:9, y:9}", changed("{}", List.of(), List.of("x", "y")));
        assertEquals("{a:1, x:9, y:9}", changed("{a:1}", List.of(), List.of("x", "y")));
        assertEquals("{x:9}", changed("{a:1}", List.of("a"), List.of("x")));
        assertEquals("{x:9}", changed("{a:1, b:2}", List.of("b", "a"), List.of("x")));
        final String three = "{a:1, b:2, c:3}";
        assertEquals("{c:3}", changed(three, List.of("a", "b"), List.of()));
        assertEquals("{a:1}", changed(three, List.of("b", "c"), List.of()));
        assertEquals("{b:2}", changed(three, List.of("a", "c"), List.of()));
        assertEquals("{a:1, x:9}", changed(three, List.of("b", "c"), List.of("x")));
        assertEquals("{}", changed(three, List.of("a", "b", "c"), List.of()));
    }

    @Test
    void numbersKeepTheirStyle() {
        assertEquals("0.25F", KvtSchemas.numberText(0.25, "0.5F"));
        assertEquals("3", KvtSchemas.numberText(3.0, "2"));
        assertEquals("2.5", KvtSchemas.numberText(2.5, "2"));
        assertEquals("-5.0", KvtSchemas.numberText(-5.0, "-4.0"));
        // Longs, shorts and bytes keep their type
        assertEquals("6L", KvtSchemas.numberText(6.0, "5L"));
        assertEquals("7s", KvtSchemas.numberText(7.0, "5s"));
        assertEquals("-2B", KvtSchemas.numberText(-2.0, "1B"));
    }
}
