package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.characters.registry.ContentSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Tests for finding the character folders in content folders. */
class TestPlayerCharacters {

    /**
     * Content folders with a characters folder give one in their namespace, in order, and the
     * others are left out.
     */
    @Test
    void testCharacterFolders(@TempDir Path plugins) throws Exception {
        final Path base = plugins.resolve("Lotomation").resolve("data");
        final Path mod = plugins.resolve("Goblin-Mod").resolve("data");
        final Path empty = plugins.resolve("Blocks").resolve("data");
        Files.createDirectories(base.resolve(PlayerCharacters.CHARACTERS_FOLDER));
        Files.createDirectories(mod.resolve(PlayerCharacters.CHARACTERS_FOLDER));
        Files.createDirectories(empty);

        final List<ContentSource> folders =
                PlayerCharacters.characterFolders(List.of(base, empty, mod));

        assertEquals(2, folders.size());
        assertEquals("lotomation", folders.get(0).namespace());
        assertEquals(base.resolve(PlayerCharacters.CHARACTERS_FOLDER), folders.get(0).root());
        assertEquals("goblin-mod", folders.get(1).namespace());
    }
}
