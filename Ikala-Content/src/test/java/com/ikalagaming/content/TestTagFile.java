package com.ikalagaming.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plugins' tag files, and how their tags merge into one shared vocabulary. */
class TestTagFile {
    /**
     * Write a plugin's tag file.
     *
     * @param base The folder plugins are in.
     * @param plugin The plugin's name.
     * @param text The file's text.
     * @return The plugin's content folder.
     * @throws IOException If the file can't be written.
     */
    private static Path plugin(Path base, String plugin, String text) throws IOException {
        final Path folder = base.resolve(plugin).resolve("data");
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(TagFile.FILE_NAME), text);
        return folder;
    }

    /**
     * The parent's name of a tag.
     *
     * @param registry The tags.
     * @param name The tag.
     * @return Its parent's name, or null if it has none.
     */
    private static String parentOf(TagRegistry registry, String name) {
        final Tag parent = registry.findTag(name).orElseThrow().parent();
        return parent == null ? null : parent.name();
    }

    @Test
    void nestedTagsAreReadParentsFirst(@TempDir Path base) throws IOException {
        final Path folder =
                plugin(base, "Base", "cold: # Cold\n  frozen: # Ice\n    glacial:\nhot:\n");
        assertEquals(
                List.of(
                        new TagFile.Declaration("cold", null),
                        new TagFile.Declaration("frozen", "cold"),
                        new TagFile.Declaration("glacial", "frozen"),
                        new TagFile.Declaration("hot", null)),
                TagFile.read(folder));
    }

    @Test
    void aMissingOrEmptyFileDeclaresNothing(@TempDir Path base) throws IOException {
        assertEquals(List.of(), TagFile.read(base.resolve("Nothing/data")));
        assertEquals(List.of(), TagFile.read(plugin(base, "Empty", "# No tags yet\n")));
    }

    @Test
    void badNamesAndValuesAreSkippedWithWhatIsUnderThem(@TempDir Path base) throws IOException {
        final Path folder =
                plugin(
                        base,
                        "Bad",
                        "\"test:namespaced\":\n  child:\nCaps:\nlisted: [a, b]\nfine:\n");
        assertEquals(List.of(new TagFile.Declaration("fine", null)), TagFile.read(folder));
    }

    @Test
    void pluginsShareTagsAndAddUnderEachOthers(@TempDir Path base) throws IOException {
        final Path first = plugin(base, "Base", "cold:\n  frozen:\nflammable:\n");
        // Restating tags changes nothing; nesting under one from another plugin adds to it
        final Path second = plugin(base, "Mod", "frozen:\nflammable:\ncold:\n  cryogenic:\n");
        final TagRegistry registry = new TagRegistry();
        ContentLoader.loadTags(List.of(first, second), registry);
        assertEquals("cold", parentOf(registry, "frozen"));
        assertNull(parentOf(registry, "flammable"));
        assertEquals("cold", parentOf(registry, "cryogenic"));
        assertTrue(Tag.containsTag("cold", List.of(registry.findTag("cryogenic").orElseThrow())));
    }

    @Test
    void aTagKeepsTheParentItWasFirstDeclaredUnder(@TempDir Path base) throws IOException {
        final Path first = plugin(base, "Base", "cold:\n  frozen:\nmetal:\n");
        final Path second = plugin(base, "Mod", "solid:\n  frozen:\n  metal:\n");
        final TagRegistry registry = new TagRegistry();
        ContentLoader.loadTags(List.of(first, second), registry);
        assertEquals("cold", parentOf(registry, "frozen"));
        // A tag first declared at the top stays there too
        assertNull(parentOf(registry, "metal"));
        assertTrue(registry.containsKey("solid"));
    }

    @Test
    void declaringReportsOnlyNewTags() {
        final TagRegistry registry = new TagRegistry();
        assertTrue(registry.declareTag("frozen", "cold"));
        // Its parent was declared with it
        assertTrue(registry.containsKey("cold"));
        assertFalse(registry.declareTag("cold", null));
        assertFalse(registry.declareTag("frozen", "solid"));
        assertEquals("cold", parentOf(registry, "frozen"));
    }

    @Test
    void parsedFilesReportWhatTheySkip() {
        final Map<String, Object> root = new LinkedHashMap<>();
        root.put("Caps", null);
        root.put("listed", List.of("a"));
        root.put("cold", Map.of("frozen", Map.of()));
        final List<String> problems = new ArrayList<>();
        assertEquals(
                List.of(
                        new TagFile.Declaration("cold", null),
                        new TagFile.Declaration("frozen", "cold")),
                TagFile.declarations(root, problems::add));
        assertEquals(2, problems.size());
        assertTrue(problems.getFirst().contains("Caps"));
        assertTrue(problems.getLast().contains("listed"));
    }
}
