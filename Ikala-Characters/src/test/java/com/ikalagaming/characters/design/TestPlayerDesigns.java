package com.ikalagaming.characters.design;

import com.ikalagaming.characters.TestContent;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.registry.CharacterRegistry;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link PlayerDesigns}.
 *
 * @author Ches Burks
 */
class TestPlayerDesigns {
    /** The test knight's ID. */
    private static final Id KNIGHT = Id.parse("ikala:design/knight");

    /** The test content's definitions. */
    private static CharacterRegistry registry;

    /** Load the test content. */
    @BeforeAll
    static void load() {
        registry = TestContent.ikala();
    }

    /** A design written and read back is the same design, under the player design ID. */
    @Test
    void testRoundTrip() {
        Design knight = registry.get(Design.class, KNIGHT);
        Assertions.assertNotNull(knight);
        String text = PlayerDesigns.write(knight);
        Assertions.assertTrue(text.length() < PlayerDesigns.MAX_CHARS);
        Design read = PlayerDesigns.read(text, registry);
        Assertions.assertEquals(PlayerDesigns.ID, read.id());
        Assertions.assertEquals(knight.plan(), read.plan());
        Assertions.assertEquals(knight.variant(), read.variant());
        Assertions.assertEquals(knight.parts(), read.parts());
        Assertions.assertEquals(knight.layers(), read.layers());
        Assertions.assertEquals(knight.sliders(), read.sliders());
        Assertions.assertEquals(knight.colors(), read.colors());
        Assertions.assertEquals(text, PlayerDesigns.write(read));
    }

    /** Text that isn't a design a player can wear is refused, never half read. */
    @Test
    void testRefused() {
        Design knight = registry.get(Design.class, KNIGHT);
        String text = PlayerDesigns.write(knight);
        assertRefused("{", "isn't JSON");
        assertRefused("[]", "A broken design");
        assertRefused(" ".repeat(PlayerDesigns.MAX_CHARS + 1), "over " + PlayerDesigns.MAX_CHARS);
        // A part that isn't loaded
        String missing = text.replaceFirst("\"ikala:part/[a-z0-9_/]+\"", "\"ikala:part/gone\"");
        Assertions.assertNotEquals(text, missing);
        assertRefused(missing, "ikala:part/gone");
    }

    /**
     * Check that text isn't read as a design.
     *
     * @param text The text.
     * @param reason Part of why.
     */
    private static void assertRefused(String text, String reason) {
        String message =
                Assertions.assertThrows(
                                IllegalArgumentException.class,
                                () -> PlayerDesigns.read(text, registry))
                        .getMessage();
        Assertions.assertTrue(message.contains(reason), message);
    }
}
