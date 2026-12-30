package com.ikalagaming.rpg.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

/** Tests which saves there are, what they may be called and which are kept. */
class SaveFolderTest {

    private static final String MINE = "0123abcd-1111-2222-3333-444455556666";
    private static final String OTHER = "4567abcd-1111-2222-3333-444455556666";

    @TempDir private Path folder;
    private SaveFolder saves;

    @BeforeEach
    void setUp() {
        saves = new SaveFolder(folder.resolve("saves"));
    }

    /** Make a save that is some seconds old. */
    private static Path write(Path file, int age) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minusSeconds(age)));
        return file;
    }

    /** What a save of a second in the past is called. */
    private Path made(String kind, int second, String playthrough) {
        return saves.folder()
                .resolve(kind)
                .resolve(
                        "2026-01-02_03-04-%02d-000_%s.save"
                                .formatted(second, playthrough.substring(0, 8)));
    }

    @Test
    void theNewestComesFirst() throws IOException {
        assertEquals(List.of(), saves.list());
        write(saves.file("By the pond"), 30);
        write(saves.next(SaveFolder.Kind.QUICK, MINE), 10);
        write(saves.next(SaveFolder.Kind.AUTO, MINE), 20);
        write(saves.folder().resolve("notes.txt"), 0);
        final List<SaveFolder.Save> all = saves.list();
        assertEquals(
                List.of(SaveFolder.Kind.QUICK, SaveFolder.Kind.AUTO, SaveFolder.Kind.NAMED),
                all.stream().map(SaveFolder.Save::kind).toList());
        assertEquals("By the pond", all.getLast().name());
        for (SaveFolder.Save save : all) {
            assertEquals(save, saves.find(save.name()).orElseThrow());
        }
    }

    @Test
    void nothingOutsideIsFound() throws IOException {
        write(folder.resolve("secret.save"), 0);
        assertTrue(saves.find("../secret").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> saves.file("../secret"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"one", "Before the bridge", "2nd try!", "\u00c9t\u00e9", "\u6c60"})
    void goodNames(String name) {
        assertTrue(SaveFolder.isName(name));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", " a", "a ", "a.", ".a", "a/b", "a\\b", "a:b", "nul", "COM1.x", "a\n"})
    void badNames(String name) {
        assertFalse(SaveFolder.isName(name));
        assertFalse(SaveFolder.isName("x".repeat(SaveFolder.LONGEST_NAME + 1)));
    }

    @Test
    void takenNamesGetANumber() throws IOException {
        assertEquals("one", saves.unused("one"));
        write(saves.file("one"), 0);
        write(saves.file("one-2"), 0);
        assertEquals("one-3", saves.unused("one"));
    }

    /** Only the oldest of the same kind and playthrough go, and never what the player named. */
    @Test
    void oldSavesGo() throws IOException {
        for (int i = 0; i < SaveFolder.KEPT + 2; ++i) {
            write(made("quick", i, MINE), 100 - i);
        }
        final Path other = write(made("quick", 0, OTHER), 500);
        final Path auto = write(made("auto", 0, MINE), 500);
        final Path named = write(saves.file("old"), 500);
        // Someone put it there by hand
        final Path strange = write(saves.folder().resolve("quick/mine_0123abcd.save"), 500);
        saves.prune(SaveFolder.Kind.QUICK, MINE);
        assertFalse(Files.exists(made("quick", 0, MINE)));
        assertFalse(Files.exists(made("quick", 1, MINE)));
        for (int i = 2; i < SaveFolder.KEPT + 2; ++i) {
            assertTrue(Files.exists(made("quick", i, MINE)));
        }
        for (Path kept : List.of(other, auto, named, strange)) {
            assertTrue(Files.exists(kept), kept::toString);
        }
        assertThrows(
                IllegalArgumentException.class, () -> saves.prune(SaveFolder.Kind.NAMED, MINE));
    }

    @Test
    void theNewestOfAPlaythroughIsFound() throws IOException {
        write(made("quick", 1, MINE), 50);
        final Path newest = write(made("quick", 2, MINE), 40);
        write(made("quick", 3, OTHER), 10);
        assertEquals(newest, saves.newest(SaveFolder.Kind.QUICK, MINE).orElseThrow().file());
        assertTrue(saves.newest(SaveFolder.Kind.AUTO, MINE).isEmpty());
    }
}
