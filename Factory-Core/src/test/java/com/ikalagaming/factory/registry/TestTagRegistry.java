package com.ikalagaming.factory.registry;

import com.ikalagaming.factory.world.Tag;

import org.junit.jupiter.api.*;

import java.util.Optional;

/**
 * Tests for the world.
 *
 * @author Ches Burks
 */
class TestTagRegistry {
    private TagRegistry tagRegistry;

    @BeforeEach
    void setUp() {
        tagRegistry = new TagRegistry();
    }

    /** Test adding new tags. */
    @Test
    void testAddingTags() {
        Assertions.assertTrue(tagRegistry.addTag("testing_tag_001"));
        Assertions.assertTrue(tagRegistry.addTag("testing_tag_001_variant", "testing_tag_001"));
        Assertions.assertFalse(tagRegistry.addTag("testing_tag_001"));

        Assertions.assertFalse(tagRegistry.addTag("testing_tag_002", "does_not_exist"));
        Assertions.assertFalse(tagRegistry.addTag("same", "same"));

        Assertions.assertThrows(NullPointerException.class, () -> tagRegistry.addTag(null));
        Assertions.assertThrows(NullPointerException.class, () -> tagRegistry.addTag(null, null));
    }

    /** Test that we can retrieve tags. */
    @Test
    void testFetchTag() {
        final String parentName = "liquid";
        Assertions.assertTrue(tagRegistry.addTag(parentName));
        Assertions.assertTrue(tagRegistry.containsKey(parentName));

        Optional<com.ikalagaming.factory.world.Tag> maybeLiquid = tagRegistry.findTag(parentName);
        Assertions.assertTrue(maybeLiquid.isPresent());
        Assertions.assertEquals(parentName, maybeLiquid.get().name());

        final String childName = "sludge";
        Assertions.assertTrue(tagRegistry.addTag(childName, parentName));
        Assertions.assertTrue(tagRegistry.containsKey(parentName));
        Assertions.assertTrue(tagRegistry.containsKey(childName));

        Optional<Tag> maybeSludge = tagRegistry.findTag(childName);
        Assertions.assertTrue(maybeSludge.isPresent());
        Assertions.assertEquals(childName, maybeSludge.get().name());
        Assertions.assertEquals(maybeLiquid.get(), maybeSludge.get().parent());
    }
}
