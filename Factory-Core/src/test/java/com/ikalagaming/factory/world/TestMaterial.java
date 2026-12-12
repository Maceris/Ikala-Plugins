package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Tests for materials.
 *
 * @author Ches Burks
 */
class TestMaterial {

    private Tag parentTag;
    private Tag childTag;

    @BeforeEach
    void setUp() {
        parentTag = new Tag("parent");
        childTag = new Tag("child", parentTag);
    }

    @Test
    void testChangingTheGivenListLaterDoesNotChangeTheMaterial() {
        List<Tag> list = new ArrayList<>();
        list.add(childTag);

        var material = new Material("Sample", list);
        list.add(new Tag("unrelated"));

        assertEquals(List.of(childTag), material.tags());
    }

    @Test
    void testUnmodifiableListInputWorks() {
        var material = new Material("Sample", List.of(childTag));

        assertEquals(List.of(childTag), material.tags());
        material.tags().add(parentTag);
        assertEquals(List.of(childTag, parentTag), material.tags(), "The material's own tags");
    }

    @Test
    void testDeduplication() {
        var material = new Material("Mat", List.of(parentTag, childTag), null);

        assertEquals(2, material.tags().size());
        material.deduplicateTags();
        assertEquals(List.of(childTag), material.tags());
    }

    @Test
    void testEquals() {
        var material1 = new Material("Mat1", List.of(parentTag, childTag));
        var material2 = new Material("Mat2", List.of(parentTag, childTag));
        var material3 = new Material("Mat1", List.of(parentTag));
        var material4 = new Material("Mat2", List.of(), material1);

        assertEquals(material1, new Material("Mat1", List.of(parentTag, childTag)));
        assertEquals(material1, material3);
        assertEquals(material3, material1);
        assertEquals(material2, material4);
        assertEquals(material4, material2);
        assertNotEquals(material1, material2);
        assertNotEquals(material2, material1);
        assertNotEquals(material1, material4);
        assertNotEquals(material4, material1);
        assertNotEquals(material3, material4);
        assertNotEquals(material4, material3);
    }

    /** Check that materials compare by name only. */
    @Test
    void testComparison() {
        Material parent1 = new Material("parent1");
        Material parent2 = new Material("parent2");

        Material first = new Material("same_name", parent1);
        Material second = new Material("same_name", parent2);
        Material third = new Material("same_name");
        Material fourth = new Material("same_name", List.of(new Tag("test")));
        Material fifth = new Material("same_name", new ArrayList<>(), parent2);

        assertAll(
                () -> assertNotEquals(parent1, parent2),
                () -> assertEquals(first, second),
                () -> assertEquals(second, first),
                () -> assertEquals(first, third),
                () -> assertEquals(first, fourth),
                () -> assertEquals(first, fifth));
    }

    /** Check for the runtime errors from material constructors. */
    @Test
    void testMaterialConstructorExceptions() {
        Material parent = new Material("parent");
        final String nullName = null;
        final List<Tag> nullList = null;
        final List<Tag> normalList = new ArrayList<>();

        assertThrows(NullPointerException.class, () -> new Material(nullName, normalList, parent));
        assertThrows(NullPointerException.class, () -> new Material("Sample", nullList, parent));
        assertThrows(NullPointerException.class, () -> new Material("Sample", nullList));
        assertThrows(NullPointerException.class, () -> new Material(nullName));
    }

    /** Test the creation of materials. */
    @Test
    void testMaterialCreation() {
        Material parent = new Material("parent");
        assertAll(
                () -> assertEquals(List.of(), new Material("Sample1").tags()),
                () -> assertEquals(List.of(), new Material("Sample2", new ArrayList<>()).tags()),
                () -> assertSame(parent, new Material("Sample3", parent).parent()),
                () -> assertNull(new Material("Sample5", new ArrayList<>(), null).parent()),
                () -> assertSame(parent, new Material("Sample6", List.of(), parent).parent()));
    }
}
