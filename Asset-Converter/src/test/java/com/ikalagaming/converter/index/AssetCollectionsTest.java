package com.ikalagaming.converter.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.util.SafeFiles;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Collections are never lost to a file that can't all be read. */
class AssetCollectionsTest {
    private static final String PICKED = "Picked";

    @TempDir Path folder;

    private Path file;

    @BeforeEach
    void setUp() {
        file = folder.resolve("collections.yml");
    }

    private Path kept(String ending) {
        return folder.resolve(file.getFileName() + SafeFiles.BROKEN + ending);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "collections: [{name: Hand-picked, files: [stone.png",
                "just some text",
                "collections: {name: Hand-picked}",
                "collections: [files: [stone.png]]",
                "collections: [{name: Hand-picked, files: stone.png}]",
                "collections: [{name: Hand-picked, files: [\"stone\\0.png\"]}]",
                "collections: [{name: Twice, files: [a.png]}, {name: Twice, files: [b.png]}]"
            })
    void whatCannotBeReadIsKeptAside(String text) throws IOException {
        Files.writeString(file, text);
        final AssetCollections collections = new AssetCollections(file);
        assertEquals(text, Files.readString(file), "Only reading changes nothing");

        assertTrue(collections.add(PICKED, folder.resolve("a.png")));
        assertEquals(text, Files.readString(kept("")));
        assertTrue(collections.add(PICKED, folder.resolve("b.png")));
        assertFalse(Files.exists(kept("2")), "Kept once, not with every change");
        assertEquals(2, new AssetCollections(file).get(PICKED).files().size());

        // Another one goes beside it, not over it
        final String later = text + " ";
        Files.writeString(file, later);
        new AssetCollections(file).add(PICKED, folder.resolve("a.png"));
        assertEquals(text, Files.readString(kept("")));
        assertEquals(later, Files.readString(kept("2")));
    }

    @Test
    void goodCollectionsAreReadBesideBadOnes() throws IOException {
        Files.writeString(
                file,
                """
                collections:
                  - {name: Bad, search: {text: a, folder: "a\\0b"}}
                  - {name: Good, files: [stone.png, "bad\\0.png"]}
                """);
        final AssetCollections collections = new AssetCollections(file);
        assertEquals(
                List.of("Good"),
                collections.all().stream().map(AssetCollections.Collection::name).toList());
        assertEquals(1, collections.get("Good").files().size());
    }

    @Test
    void aGoodOrEmptyFileIsNotKept() throws IOException {
        Files.writeString(file, "");
        new AssetCollections(file).add(PICKED, folder.resolve("a.png"));
        new AssetCollections(file).add(PICKED, folder.resolve("b.png"));
        assertFalse(Files.exists(kept("")));
        assertEquals(2, new AssetCollections(file).get(PICKED).files().size());
    }
}
