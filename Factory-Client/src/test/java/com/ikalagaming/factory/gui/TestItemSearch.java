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
    private static final String PLANKS = "test:oak_planks";

    /** Stairs. */
    private static final String STAIRS = "test:oak_stairs";

    /** Stone, from another mod. */
    private static final String STONE = "other:stone";

    /** Tags for the items. */
    private static final Map<String, Set<String>> TAGS =
            Map.of(PLANKS, Set.of("Wood"), STAIRS, Set.of("wood", "stairs"), STONE, Set.of());

    /**
     * Which items a search shows.
     *
     * @param text The search.
     * @return The items, sorted.
     */
    private static List<String> shown(String text) {
        return ItemSearch.parse(text).filter(List.of(STONE, STAIRS, PLANKS), TAGS::get);
    }

    /** An empty search shows everything, sorted by shown name. */
    @Test
    void testEmpty() {
        assertEquals(List.of(PLANKS, STAIRS, STONE), shown("  "));
    }

    /** Words, mods, tags, exclusions, alternatives and quotes. */
    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "oak; test:oak_planks,test:oak_stairs",
                "OAK STAIRS; test:oak_stairs",
                "@oth; other:stone",
                "#wood; test:oak_planks,test:oak_stairs",
                "oak -stairs; test:oak_planks",
                "planks|stone; test:oak_planks,other:stone",
                "\"oak planks\"; test:oak_planks",
                "oak_pl; test:oak_planks",
                "missing; ''",
            })
    void testTerms(String text, String expected) {
        final List<String> wanted = expected.isEmpty() ? List.of() : List.of(expected.split(","));
        assertEquals(wanted, shown(text));
    }

    /** A lone dash is a word, not an exclusion of nothing. */
    @Test
    void testLoneDash() {
        assertFalse(ItemSearch.parse("-").matches(PLANKS, Set.of()));
        assertTrue(ItemSearch.parse("-").matches("test:a-b", Set.of()));
    }

    /** Names to show come from the last part of the path. */
    @ParameterizedTest
    @CsvSource({"test:oak_planks,Oak Planks", "test:blocks/iron__ore,Iron Ore", "plain,Plain"})
    void testDisplayName(String item, String expected) {
        assertEquals(expected, ItemSearch.displayName(item));
    }
}
