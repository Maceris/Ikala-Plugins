package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Tests for browsing folders in the workbench, and telling file kinds apart. */
class FileBrowserTest {

    /** The folder browsed. */
    @TempDir Path folder;

    /**
     * A file's kind comes from its ending, whatever its case.
     *
     * @param file The file's path, under the folder browsed.
     * @param kind Its kind.
     */
    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource({
        "a/Brick.PNG, IMAGE",
        "sky.hdr, IMAGE",
        "stone.IKA, CONTAINER",
        "stone.Material.yml, MATERIAL",
        "chair.ModelGraph.yml, MODEL_GRAPH",
        "berry_bush.model.yml, MODEL_RECIPE",
        "furniture.parts.yml, UNKNOWN",
        "settings.yml, UNKNOWN",
        "notes.txt, UNKNOWN",
        "README, UNKNOWN"
    })
    void testKinds(String file, AssetKind kind) {
        assertEquals(kind, AssetKind.of(folder.resolve(file)), file);
    }

    @Test
    void testListsFoldersThenOpenableFiles() throws IOException {
        Files.createDirectory(folder.resolve("zeta"));
        Files.createFile(folder.resolve("b.png"));
        Files.createFile(folder.resolve("A.tga"));
        Files.createFile(folder.resolve("notes.txt"));

        FileBrowser browser = new FileBrowser(folder);
        List<String> names = browser.getEntries().stream().map(FileBrowser.Entry::name).toList();
        assertEquals(List.of("zeta", "A.tga", "b.png"), names);

        browser.setShowAllFiles(true);
        names = browser.getEntries().stream().map(FileBrowser.Entry::name).toList();
        assertEquals(List.of("zeta", "A.tga", "b.png", "notes.txt"), names);
    }

    @Test
    void testUpAndMissingFolder() {
        FileBrowser browser = new FileBrowser(folder);
        browser.navigate(folder.resolve("missing"));
        assertNotNull(browser.getError());
        assertEquals(folder.toAbsolutePath().normalize(), browser.getDirectory());

        browser.up();
        assertNull(browser.getError());
        assertEquals(folder.toAbsolutePath().normalize().getParent(), browser.getDirectory());
    }
}
