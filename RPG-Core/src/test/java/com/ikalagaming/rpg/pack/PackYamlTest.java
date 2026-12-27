package com.ikalagaming.rpg.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Tests what the words in pack files are read as. */
class PackYamlTest {

    @TempDir private Path folder;

    private Optional<Map<String, Object>> read(String text, Problems problems) throws IOException {
        final Path file = folder.resolve("file.yml");
        Files.writeString(file, text);
        return PackYaml.read(PackFile.of("pack", folder, file), problems);
    }

    /** Plain words stay words, unlike in standard YAML. */
    @Test
    void onlyTrueAndFalseAreBooleans() throws IOException {
        final Problems problems = new Problems();
        final Map<String, Object> root =
                read(
                                """
                                on: table
                                words: [yes, no, off, True, 1:30, 2026-12-26, 010, 1e3, 1_000]
                                flags: [true, false]
                                numbers: [1, -2, 2.35, 0]
                                nothing: [~, null, ]
                                empty:
                                7: seven
                                """,
                                problems)
                        .orElseThrow();
        assertEquals(List.of(), problems.all());
        assertEquals("table", root.get("on"));
        assertEquals(
                List.of("yes", "no", "off", "True", "1:30", "2026-12-26", "010", "1e3", "1_000"),
                root.get("words"));
        assertEquals(List.of(true, false), root.get("flags"));
        assertEquals(List.of(1, -2, 2.35, 0), root.get("numbers"));
        assertEquals(Arrays.asList(null, null), root.get("nothing"));
        assertTrue(root.containsKey("empty"));
        assertEquals("seven", root.get("7"));
    }

    /** An empty file, or one with only comments, holds nothing, which is fine. */
    @Test
    void emptyFilesHoldNothing() throws IOException {
        final Problems problems = new Problems();
        assertEquals(Optional.of(Map.of()), read("", problems));
        assertEquals(Optional.of(Map.of()), read("# Nothing yet\n", problems));
        assertEquals(List.of(), problems.all());
    }

    /** A list that holds itself is refused rather than followed forever. */
    @Test
    void endlessListsAreRefused() throws IOException {
        final Problems problems = new Problems();
        assertEquals(Optional.empty(), read("list: &again [*again]", problems));
        assertEquals(ProblemKind.FILE_BAD_YAML, problems.all().getFirst().kind());
    }

    /** Nothing in a file can make a Java object. */
    @Test
    void filesCannotMakeObjects() throws IOException {
        final Problems problems = new Problems();
        assertEquals(Optional.empty(), read("a: !!java.io.File [x]", problems));
        assertEquals(ProblemKind.FILE_BAD_YAML, problems.all().getFirst().kind());
    }
}
