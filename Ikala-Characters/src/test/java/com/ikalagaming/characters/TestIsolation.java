package com.ikalagaming.characters;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The plugin's tests read nothing outside the module: no relative path climbs out of it, and no
 * test names the asset editor, Lotomation or the editor's test content, whose files a plugin's
 * tests must not depend on. Tests use {@link TestContent} and {@link ArtFixtures} instead.
 *
 * @author Ches Burks
 */
class TestIsolation {
    /** The test sources, relative to the module's folder, where tests run. */
    public static final Path TEST_SOURCES = Path.of("src/test");

    /**
     * What may not appear in a test source: a string that starts by climbing out of a folder, and
     * the names of folders outside the module.
     */
    public static final List<String> FORBIDDEN =
            List.of("\"../", "../..", "Lotomation", "Ikala-Asset-Editor", "test_content");

    /** The kinds of file checked, by extension. */
    public static final List<String> CHECKED = List.of(".java", ".json", ".yml", ".xml");

    /**
     * No test source but this one has any of the forbidden text.
     *
     * @throws IOException If the sources can't be read.
     */
    @Test
    void testNoPathsOutOfTheModule() throws IOException {
        Assertions.assertTrue(
                Files.isDirectory(TEST_SOURCES), TEST_SOURCES.toAbsolutePath()::toString);
        Path self =
                TEST_SOURCES.resolve(
                        "java/" + TestIsolation.class.getName().replace('.', '/') + ".java");
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(TEST_SOURCES)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (!Files.isRegularFile(file)
                        || file.equals(self)
                        || CHECKED.stream().noneMatch(name::endsWith)) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); ++i) {
                    for (String text : FORBIDDEN) {
                        if (lines.get(i).contains(text)) {
                            found.add(file + ":" + (i + 1) + " has " + text);
                        }
                    }
                }
            }
        }
        Assertions.assertEquals(List.of(), found);
    }
}
