package com.ikalagaming.characters.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Vec3;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Tests for how the character editor sees a part saved since the character shown was built: as it
 * is defined now, with its accessory moved from where its meshes were built.
 */
class TestSavedParts {
    /** The accessory. */
    private static final Id VISOR = Id.parse("mod:part/visor");

    /** Where the test content is written. */
    @TempDir Path folder;

    /**
     * Load the test content, whose plan the accessory is for, and the written content.
     *
     * @return The definitions.
     * @throws URISyntaxException If the test content can't be found.
     */
    private CharacterRegistry load() throws URISyntaxException {
        final Path plans = Path.of(TestSavedParts.class.getResource("/content/ikala").toURI());
        return CharacterLoader.load(
                        List.of(
                                new ContentSource("ikala", plans, "test"),
                                new ContentSource("mod", folder, "mod")))
                .registry();
    }

    /**
     * Write an accessory's definition, without a placement.
     *
     * @throws IOException If it can't be written.
     */
    private void writeContent() throws IOException {
        Files.createDirectories(folder.resolve("part"));
        Files.writeString(
                folder.resolve("part/visor.json"),
                """
                [
                  {"id": "mod:part/visor", "plan": "ikala:biped", "kind": "accessory",
                   "fits": ["face"]}
                ]
                """);
    }

    /**
     * The accessory worn, for the Align tab.
     *
     * @param part Its definition now.
     * @param built Its definition when its meshes were built.
     * @return The accessory.
     */
    private static AccessoryAligner.Worn worn(Part part, Part built) {
        return new AccessoryAligner.Worn("face", part, built, List.of(0));
    }

    /** A saved placement is seen, and moves the meshes built before it only where it differs. */
    @Test
    void testSavedPlacement() throws IOException, URISyntaxException {
        writeContent();
        final Part built = load().get(Part.class, VISOR);
        final Part.Placement moved = new Part.Placement(new Vec3(0.01f, 0, 0), null, 1);
        assertNotEquals(moved, built.placementFor("male"));
        AccessoryAligner.writePlacement(
                folder.resolve("part/visor.json"), VISOR, Part.ANY_VARIANT, moved);
        final CharacterRegistry now = load();
        final Part saved = ShownSync.asDefined(now, built);
        assertSame(now.get(Part.class, VISOR), saved);
        assertEquals(moved, saved.placementFor("male"));

        assertEquals(moved, worn(saved, built).movedTo("male"));
        assertNull(worn(saved, saved).movedTo("male"), "built with it already");
    }

    /** A part that is no longer defined stays as it was. */
    @Test
    void testPartGone() throws IOException, URISyntaxException {
        writeContent();
        final Part built = load().get(Part.class, VISOR);
        assertSame(built, ShownSync.asDefined(CharacterRegistry.EMPTY, built));
    }
}
