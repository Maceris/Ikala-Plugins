package com.ikalagaming.converter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The plugin's tests stay on their own: no test source reaches out of the module to another
 * repository's content, or up the folder tree, so content changes elsewhere can't break this
 * plugin's build. Fixtures belong in {@code src/test/resources}; see {@link ContentFixture}.
 */
class TestIsolationTest {
    /** The system property the build sets to the test sources folder. */
    public static final String SOURCE_PROPERTY = "ikala.testSource";

    /**
     * Names of other repositories and their content folders, which no test may mention. Built from
     * parts so this file doesn't name them itself.
     */
    private static final List<String> FORBIDDEN_NAMES =
            List.of("Loto" + "mation", "Ikala-Asset-" + "Editor", "test_" + "content");

    /**
     * Paths up out of the working folder: a path made from a string starting with {@code ..}, or
     * any string starting two folders up. One {@code ../} inside a test's own temporary files is
     * fine, like a graph naming a file beside its folder.
     */
    private static final Pattern UPWARD =
            Pattern.compile(
                    "(Path\\.of|Paths\\.get|new File)\\(\\s*\"\\.\\.|\"\\.\\.[/\\\\]\\.\\.[/\\\\]");

    /**
     * The test sources: where the build says, or the module's own folder when run from it.
     *
     * @return The folder.
     */
    private static Path sources() {
        final String set = System.getProperty(SOURCE_PROPERTY);
        return set != null ? Path.of(set) : Path.of("src", "test", "java");
    }

    @Test
    void noTestReachesOutsideTheModule() throws IOException {
        final Path folder = sources();
        assertTrue(Files.isDirectory(folder), "The test sources are at " + folder);
        final Path self =
                folder.resolve(getClass().getName().replace('.', '/') + ".java")
                        .toAbsolutePath()
                        .normalize();
        final List<Path> files;
        try (Stream<Path> walk = Files.walk(folder)) {
            files =
                    walk.filter(f -> f.toString().endsWith(".java"))
                            .filter(f -> !f.toAbsolutePath().normalize().equals(self))
                            .sorted()
                            .toList();
        }
        assertTrue(files.size() > 10, "Found the test sources: " + files.size());
        final List<String> found = new ArrayList<>();
        for (Path file : files) {
            final List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); ++i) {
                final String line = lines.get(i);
                final String where = folder.relativize(file) + ":" + (i + 1) + ": ";
                for (String name : FORBIDDEN_NAMES) {
                    if (line.contains(name)) {
                        found.add(where + "names " + name);
                    }
                }
                if (UPWARD.matcher(line).find()) {
                    found.add(where + "goes up out of the module: " + line.strip());
                }
            }
        }
        assertEquals(List.of(), found, "Use fixtures in src/test/resources instead");
    }
}
