package com.ikalagaming.factory;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The plugin tests on its own: no test reads a sibling repository, the game's or the editor's
 * content, or anything outside this module. This scans the test sources for paths that climb out of
 * the module and for the names of what lies outside it.
 */
class TestIsolation {
    /**
     * The system property naming the module's test source folder, which the build sets, so the test
     * doesn't depend on the folder it runs in.
     */
    public static final String TEST_SOURCE_PROPERTY = "ikala.testSource";

    /** What a test that reads outside the module would contain. */
    private static final Pattern FORBIDDEN =
            Pattern.compile(
                    "\"\\.\\./|\\.\\./\\.\\.|Path\\.of\\(\"\\.\\.\""
                            + "|Lotomation|Ikala-Asset-Editor|test_content");

    /**
     * Lines that match on purpose, as file name and the exact text: tests that check a path
     * climbing out of a folder is refused.
     */
    private static final Set<String> ALLOWED =
            Set.of(
                    "TestAuth.java: assertThrows(IllegalArgumentException.class, () ->"
                            + " PlayerFiles.fileFor(folder, \"../x\"));");

    @Test
    void testSourcesStayInTheModule() throws IOException {
        final String property = System.getProperty(TEST_SOURCE_PROPERTY);
        assertNotNull(property, TEST_SOURCE_PROPERTY + " isn't set; the build sets it");
        final Path root = Path.of(property);
        assertTrue(Files.isDirectory(root), () -> root + " is missing");
        final List<String> found = new ArrayList<>();
        int files = 0;
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                final String name = path.getFileName().toString();
                if (name.equals(TestIsolation.class.getSimpleName() + ".java")) {
                    continue;
                }
                ++files;
                final List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); ++i) {
                    final String line = lines.get(i).strip();
                    if (FORBIDDEN.matcher(line).find() && !ALLOWED.contains(name + ": " + line)) {
                        found.add(root.relativize(path) + ":" + (i + 1) + ": " + line);
                    }
                }
            }
        }
        assertTrue(files > 0, "no test source found");
        assertTrue(found.isEmpty(), () -> String.join("\n", found));
    }
}
