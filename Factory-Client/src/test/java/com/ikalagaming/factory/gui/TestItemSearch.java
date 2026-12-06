package com.ikalagaming.factory.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for the inventory screen's search. */
class TestItemSearch {

    /** Planks. */
    static final ItemInfo PLANKS =
            new ItemInfo(
                    "test:oak_planks",
                    "Oak Planks",
                    "test",
                    "oak",
                    Set.of("wood", "flammable"),
                    "test:oak_planks\nFrom test\nMaterial: oak\nTags: flammable, wood");

    /** Stairs. */
    static final ItemInfo STAIRS =
            new ItemInfo(
                    "test:oak_stairs",
                    "Oak Stairs",
                    "test",
                    "oak",
                    Set.of("wood", "stairs"),
                    "test:oak_stairs\nFrom test\nMaterial: oak");

    /** Stone, from another mod. */
    static final ItemInfo STONE =
            new ItemInfo(
                    "other:stone",
                    "Stone",
                    "other",
                    "",
                    Set.of("other:solid"),
                    "other:stone\nFrom other");

    /** The three, as a catalog. */
    static final ItemCatalog CATALOG = new ItemCatalog(List.of(PLANKS, STAIRS, STONE));

    /** How many of each the player holds. */
    static final Map<String, Long> COUNTS =
            Map.of(PLANKS.key(), 2_000_000L, STAIRS.key(), 12L, STONE.key(), 0L);

    /**
     * Which items a search shows.
     *
     * @param text The search.
     * @return The keys, in catalog order.
     */
    private static List<String> shown(String text) {
        return ItemSearch.parse(text)
                .filter(
                        List.of(PLANKS.key(), STAIRS.key(), STONE.key()),
                        CATALOG,
                        key -> COUNTS.getOrDefault(key, 0L));
    }

    /** An empty search shows everything. */
    @Test
    void testEmpty() {
        assertEquals(List.of(PLANKS.key(), STAIRS.key(), STONE.key()), shown("  "));
    }

    /** Every kind of term. */
    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "oak; test:oak_planks,test:oak_stairs",
                "OAK STAIRS; test:oak_stairs",
                "@oth; other:stone",
                "#wood; test:oak_planks,test:oak_stairs",
                "#solid; other:stone",
                "#other:solid; other:stone",
                "oak -stairs; test:oak_planks",
                "planks|stone; test:oak_planks,other:stone",
                "\"oak planks\"; test:oak_planks",
                "oak_pl; test:oak_planks",
                "other:stone; other:stone",
                "$flammable; test:oak_planks",
                "/^oak (p|s)/; test:oak_planks,test:oak_stairs",
                "/stone$/; other:stone",
                "/(unclosed/; ''",
                "material:oak; test:oak_planks,test:oak_stairs",
                "mod:oth; other:stone",
                "tag:stairs; test:oak_stairs",
                "count>1m; test:oak_planks",
                "count<=12; test:oak_stairs,other:stone",
                "count:0; other:stone",
                "count>; ''",
                "-#wood; other:stone",
                "missing; ''",
            })
    void testTerms(String text, String expected) {
        final List<String> wanted = expected.isEmpty() ? List.of() : List.of(expected.split(","));
        assertEquals(wanted, shown(text));
    }

    /** A lone dash is a word, not an exclusion of nothing. */
    @Test
    void testLoneDash() {
        assertFalse(ItemSearch.parse("-").matches(PLANKS, 1));
        assertTrue(ItemSearch.parse("-").matches(ItemInfo.bare("test:a-b"), 1));
    }

    /** Completions for tags, mods and materials, keeping what comes before. */
    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "#w; #wood; #wood ",
                "oak #f; #flammable; oak #flammable ",
                "-#st; #stairs; -#stairs ",
                "#wood|#st; #stairs; #wood|#stairs ",
                "@o; @other; @other ",
                "material:o; material:oak; material:oak ",
                "tag:other:; tag:other:solid; tag:other:solid ",
            })
    void testCompletions(String text, String label, String completed) {
        final List<ItemSearch.Completion> found = ItemSearch.completions(text, CATALOG, 8);
        // The completed word ends with a space, ready for the next; CSV trims it from the expected
        // text
        assertEquals(new ItemSearch.Completion(label, completed + " "), found.getFirst());
    }

    /** No completions for plain words, finished words, or after a space. */
    @Test
    void testNoCompletions() {
        assertEquals(List.of(), ItemSearch.completions("oak", CATALOG, 8));
        assertEquals(List.of(), ItemSearch.completions("#wood", CATALOG, 8));
        assertEquals(List.of(), ItemSearch.completions("#w ", CATALOG, 8));
        assertEquals(1, ItemSearch.completions("#", CATALOG, 1).size());
    }

    /** Names to show come from the last part of the path. */
    @ParameterizedTest
    @CsvSource({"test:oak_planks,Oak Planks", "test:blocks/iron__ore,Iron Ore", "plain,Plain"})
    void testDisplayName(String item, String expected) {
        assertEquals(expected, ItemSearch.displayName(item));
    }
}
