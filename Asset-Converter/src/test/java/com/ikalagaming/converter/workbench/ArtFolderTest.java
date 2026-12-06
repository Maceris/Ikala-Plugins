package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Tests finding a project's art folder from its content folder, for the default asset roots. */
class ArtFolderTest {
    /** The art folder at the project's top is found from a plugin's data folder. */
    @Test
    void testFoundAboveTheContent(@TempDir Path project) throws IOException {
        final Path data = Files.createDirectories(project.resolve("plugins/Game/data"));
        assertNull(AssetIndexService.artBeside(data), "no art folder yet");
        final Path art = Files.createDirectories(project.resolve(AssetIndexService.ART));
        assertEquals(art.toAbsolutePath().normalize(), AssetIndexService.artBeside(data));
    }

    /** The nearest art folder wins. */
    @Test
    void testNearestWins(@TempDir Path project) throws IOException {
        final Path data = Files.createDirectories(project.resolve("plugins/Game/data"));
        Files.createDirectories(project.resolve(AssetIndexService.ART));
        final Path near = Files.createDirectories(project.resolve("plugins/Game/art"));
        assertEquals(near.toAbsolutePath().normalize(), AssetIndexService.artBeside(data));
    }
}
