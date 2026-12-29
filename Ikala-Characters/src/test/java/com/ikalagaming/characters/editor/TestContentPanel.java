package com.ikalagaming.characters.editor;

import com.ikalagaming.characters.TestContent;
import com.ikalagaming.characters.registry.ContentSource;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.List;

/**
 * Tests for the checks the Content tab makes before adding a folder.
 *
 * @author Ches Burks
 */
class TestContentPanel {
    /** Namespaces come from the folder's name, made lowercase with odd characters replaced. */
    @Test
    void testSuggestNamespace() {
        Assertions.assertEquals(
                "characters_gen", ContentPanel.suggestNamespace(Path.of("art/characters_gen")));
        Assertions.assertEquals(
                "my_hats-2", ContentPanel.suggestNamespace(Path.of("art/ My Hats-2!")));
        Assertions.assertEquals("", ContentPanel.suggestNamespace(Path.of("art/!!!")));
    }

    /**
     * A folder needs a valid namespace that isn't loaded, and can't be loaded twice; "test" is
     * loaded from art/characters.
     *
     * @param folder The folder to add.
     * @param namespace The namespace to add it under.
     * @param allowed Whether it can be added.
     */
    @ParameterizedTest
    @CsvSource({
        "art/characters_gen, gen, true",
        "art/characters_gen, Gen, false",
        "art/characters_gen, '', false",
        "art/characters_gen, test, false",
        "art/./characters, other, false"
    })
    void testAddProblem(String folder, String namespace, boolean allowed) {
        List<ContentSource> loaded = List.of(new ContentSource("test", Path.of("art/characters")));
        String problem = ContentPanel.addProblem(loaded, Path.of(folder), namespace);
        Assertions.assertEquals(
                allowed, problem == null, folder + " as " + namespace + ": " + problem);
    }

    /**
     * A folder's namespace is the one its definitions use, whatever the folder is called.
     *
     * @param temp An empty folder.
     */
    @Test
    void testNamespaceUsed(@TempDir Path temp) {
        Assertions.assertEquals(
                "ikala", ContentPanel.namespaceUsed(TestContent.ikalaSource().root()));
        Assertions.assertNull(ContentPanel.namespaceUsed(temp));
    }
}
