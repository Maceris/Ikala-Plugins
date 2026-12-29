package com.ikalagaming.characters;

import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;

import org.junit.jupiter.api.Assertions;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The test content the plugin's tests share: the hand-written definitions in {@value #FIXTURES},
 * copied into a test's folder with the art {@link ArtFixtures} writes for them, loaded over the
 * built-in definitions. Nothing outside the module is read.
 *
 * @author Ches Burks
 */
public final class TestContent {
    /** The test content's namespace. */
    public static final String NAMESPACE = "test";

    /** The test resources folder of the definitions that go with the generated art. */
    public static final String FIXTURES = "/fixtures/characters";

    /** The test resources folder of the small hand-written biped, with its parts and items. */
    private static final String IKALA = "/content/ikala";

    /** Static methods only. */
    private TestContent() {}

    /**
     * A folder of the test resources.
     *
     * @param name Its name on the class path, like {@value #IKALA}.
     * @return The folder.
     * @throws IllegalStateException If it isn't there.
     */
    public static Path resource(String name) {
        URL url = TestContent.class.getResource(name);
        if (url == null) {
            throw new IllegalStateException("No test resource " + name);
        }
        try {
            return Path.of(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Bad test resource URL " + url, e);
        }
    }

    /**
     * The small biped as a source of definitions, in place of the built-in ones it shares its
     * namespace with.
     *
     * @return The source.
     */
    public static ContentSource ikalaSource() {
        return new ContentSource("ikala", resource(IKALA), NAMESPACE);
    }

    /**
     * Load the small biped on its own, checking that it loads with no problems.
     *
     * @return The registry.
     */
    public static CharacterRegistry ikala() {
        return clean(CharacterLoader.load(List.of(ikalaSource())));
    }

    /**
     * The built-in definitions on their own.
     *
     * @return The registry.
     * @throws IOException If they can't be read.
     */
    public static CharacterRegistry builtIn() throws IOException {
        return BuiltInContent.loadWith(List.of()).registry();
    }

    /**
     * Write the test content into a folder: the fixture definitions and the art they name.
     *
     * @param folder The folder, usually a test's temporary one.
     * @return The folder.
     * @throws IOException If something can't be written.
     */
    public static Path write(Path folder) throws IOException {
        Path from = resource(FIXTURES);
        try (Stream<Path> files = Files.walk(from)) {
            files.forEach(
                    file -> {
                        Path to = folder.resolve(from.relativize(file).toString());
                        try {
                            if (Files.isDirectory(file)) {
                                Files.createDirectories(to);
                            } else {
                                Files.copy(file, to);
                            }
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    });
        }
        ArtFixtures.writeAll(folder, builtIn());
        return folder;
    }

    /**
     * The test content as a source of definitions.
     *
     * @param folder The folder it was written to.
     * @return The source.
     */
    public static ContentSource source(Path folder) {
        return new ContentSource(NAMESPACE, folder, NAMESPACE);
    }

    /**
     * Load the built-in definitions and others, checking that they load with no problems at all:
     * the test content is ours, so even a warning is a mistake in it.
     *
     * @param sources The other definitions.
     * @return The registry.
     * @throws IOException If the built-in definitions can't be read.
     */
    public static CharacterRegistry loadClean(List<ContentSource> sources) throws IOException {
        return clean(BuiltInContent.loadWith(sources));
    }

    /**
     * Check that definitions loaded with no problems.
     *
     * @param result What loading them gave.
     * @return The registry.
     */
    private static CharacterRegistry clean(CharacterLoader.Result result) {
        String problems =
                result.problems().stream().map(Problem::toString).collect(Collectors.joining("\n"));
        Assertions.assertEquals("", problems);
        return result.registry();
    }

    /**
     * Write the test content into a folder and load it over the built-in definitions, checking it
     * loads with no problems.
     *
     * @param folder The folder.
     * @return The registry.
     * @throws IOException If something can't be written or read.
     */
    public static CharacterRegistry load(Path folder) throws IOException {
        write(folder);
        return loadClean(List.of(source(folder)));
    }
}
