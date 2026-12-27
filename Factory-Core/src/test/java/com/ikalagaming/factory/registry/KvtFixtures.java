package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeStringSerialization;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The small content files in {@code src/test/resources/kvt}: one valid and one invalid file for
 * each kind of content that has a schema, by kind folder, with world generation's kinds under
 * {@code worldgen}.
 */
public final class KvtFixtures {
    /** The resource folder the fixtures are in. */
    public static final String ROOT = "/kvt";

    /** The folder world generation's kinds are in, under {@link #ROOT}. */
    public static final String WORLDGEN = "worldgen";

    /** The file in each kind folder that reads without problems. */
    public static final String VALID = "valid.kvt";

    /** The file in each kind folder that has at least one error. */
    public static final String INVALID = "invalid.kvt";

    /**
     * The fixture folder, read from the test class path.
     *
     * @return The folder.
     */
    public static Path root() {
        final URL url = KvtFixtures.class.getResource(ROOT);
        assertNotNull(url, ROOT + " is missing from the test resources");
        try {
            return Path.of(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Read one fixture's tree.
     *
     * @param folder The kind folder, like {@code blocks} or {@code worldgen/noise}.
     * @param file {@link #VALID} or {@link #INVALID}.
     * @return The file's root node.
     * @throws IOException If the file can't be read.
     */
    public static Node read(String folder, String file) throws IOException {
        final Path path = root().resolve(folder).resolve(file);
        assertTrue(Files.isRegularFile(path), () -> "No fixture " + folder + "/" + file);
        return TreeStringSerialization.fromString(Files.readString(path))
                .orElseThrow(() -> new AssertionError(folder + "/" + file + " doesn't parse"));
    }

    private KvtFixtures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
