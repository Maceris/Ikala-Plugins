package com.ikalagaming.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Tests for finding content in plugins' data folders. */
class TestContentFolders {

    /**
     * A folder's namespace is its plugin folder's name in lower case, if that is valid.
     *
     * @param plugin The plugin folder's name.
     * @param namespace The namespace expected, or empty for none.
     */
    @ParameterizedTest(name = "{0} -> \"{1}\"")
    @CsvSource({"Game, game", "Ores-2, ores-2", "2Fast, ''", "Dotted.Name, ''"})
    void testNamespace(String plugin, String namespace) {
        assertEquals(
                Optional.of(namespace).filter(name -> !name.isEmpty()),
                ContentFolders.namespace(Path.of("plugins", plugin, "data")));
    }

    /** Only plugins that build on the base are content, each after what it depends on. */
    @Test
    void testOrder() {
        final Map<String, List<String>> dependencies =
                Map.of(
                        "Base", List.of(),
                        "Graphics", List.of(),
                        "Client", List.of("Base", "Graphics"),
                        "Game", List.of("Base"),
                        "Addon", List.of("Zebra"),
                        "Zebra", List.of("Game"));
        assertEquals(
                List.of("Game", "Zebra", "Addon", "Client"),
                ContentFolders.order(dependencies, "Base"));
    }

    /**
     * Files get IDs from their paths, nested folders included, and the last folder with an ID wins,
     * whether its own or as an override.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testFilesAndFind(@TempDir Path base) throws IOException {
        final Path game = base.resolve("Game/data");
        final Path pack = base.resolve("Pack/data");
        final Path own = game.resolve("textures/block/stone.png");
        final Path replaced = pack.resolve("overrides/game/textures/block/stone.png");
        final Path wrong = game.resolve("textures/block/notes.txt");
        for (Path file : List.of(own, replaced, wrong)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "x");
        }
        final ContentFolders.Listing listing =
                ContentFolders.files(List.of(game, pack), "textures", ".png");
        assertEquals(Map.of("game:block/stone", replaced), listing.files());
        assertEquals(1, listing.skipped().size());
        assertEquals(
                Optional.of(replaced),
                ContentFolders.find(List.of(game, pack), "textures", "game:block/stone", ".png"));
        assertEquals(
                Optional.of(own),
                ContentFolders.find(List.of(game), "textures", "game:block/stone", ".png"));
        assertTrue(
                ContentFolders.find(List.of(game), "textures", "game:../secret", ".png").isEmpty());
    }

    /**
     * Folders that aren't plugins' are read under the namespace they are given, and override others
     * the same way.
     *
     * @param base A temporary folder.
     * @throws IOException If the files can't be written.
     */
    @Test
    void testSourcesNameTheirNamespace(@TempDir Path base) throws IOException {
        final Path rules = base.resolve("packs/base_rules");
        final Path road = base.resolve("packs/dusty_road");
        final Path own = rules.resolve("maps/cellar.yml");
        final Path replaced = road.resolve("overrides/base_rules/maps/cellar.yml");
        final Path saloon = road.resolve("maps/saloon.yml");
        for (Path file : List.of(own, replaced, saloon)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "x");
        }
        final List<ContentFolders.Source> sources =
                List.of(
                        new ContentFolders.Source("base_rules", rules),
                        new ContentFolders.Source("dusty_road", road));
        assertEquals(
                Map.of("base_rules:cellar", replaced, "dusty_road:saloon", saloon),
                ContentFolders.filesOf(sources, "maps", ".yml").files());
        assertEquals(
                Optional.of(replaced),
                ContentFolders.findIn(sources, "maps", "base_rules:cellar", ".yml"));
        assertEquals(
                Optional.of(own),
                ContentFolders.findIn(sources.subList(0, 1), "maps", "base_rules:cellar", ".yml"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ContentFolders.Source("Dusty Road", road));
    }
}
