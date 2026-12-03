package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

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

    /**
     * Load the test content.
     *
     * @throws URISyntaxException If the content can't be found.
     */
    @BeforeAll
    static void load() throws URISyntaxException {
        Path content = Path.of(TestPlayerDesigns.class.getResource("/content/ikala").toURI());
        CharacterLoader.Result result =
                CharacterLoader.load(List.of(new ContentSource("ikala", content, "test")));
        Assertions.assertTrue(
                result.problems().isEmpty(),
                result.problems().stream().map(Problem::toString).collect(Collectors.joining()));
        registry = result.registry();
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
        Assertions.assertThrows(
                IllegalArgumentException.class, () -> PlayerDesigns.read("{", registry));
        Assertions.assertThrows(
                IllegalArgumentException.class, () -> PlayerDesigns.read("[]", registry));
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> PlayerDesigns.read(" ".repeat(PlayerDesigns.MAX_CHARS + 1), registry));
        // A part that isn't loaded
        String missing = text.replaceFirst("\"ikala:part/[a-z0-9_/]+\"", "\"ikala:part/gone\"");
        Assertions.assertNotEquals(text, missing);
        Assertions.assertThrows(
                IllegalArgumentException.class, () -> PlayerDesigns.read(missing, registry));
    }
}
