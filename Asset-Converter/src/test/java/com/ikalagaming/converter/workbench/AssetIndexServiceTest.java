package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.EditorTypes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Tests the workbench's asset index keeping up with files made while it runs. */
class AssetIndexServiceTest {
    /** How long a watched change may take to show, in milliseconds. */
    private static final long WAIT_MILLIS = 10_000;

    /**
     * A file made after starting from a cache that was still right is seen: the folders are watched
     * even when the first scan finds nothing new.
     */
    @Test
    void testFileMadeAfterAStartFromTheCache(@TempDir Path temp) throws Exception {
        final Path root = Files.createDirectories(temp.resolve("art/models/block"));
        Files.writeString(root.resolve("chair.modelgraph.yml"), "model graph: 1");
        final Path cache = temp.resolve("asset-index.yml");
        final Path art = temp.resolve("art").toAbsolutePath().normalize();

        // A first run writes the cache
        try (AssetIndexService first = new AssetIndexService(EditorTypes.all(), cache)) {
            first.start(List.of(art));
            first.scan().get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
        }

        try (AssetIndexService service = new AssetIndexService(EditorTypes.all(), cache)) {
            service.start(List.of(art));
            service.scan().get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            final Path made = root.resolve("ladder.modelgraph.yml").toAbsolutePath().normalize();
            assertNull(service.getSnapshot().entry(made));
            Files.writeString(made, "model graph: 1");
            final long end = System.currentTimeMillis() + WAIT_MILLIS;
            AssetIndex.Entry entry = null;
            while (entry == null && System.currentTimeMillis() < end) {
                Thread.sleep(50);
                entry = service.getSnapshot().entry(made);
            }
            assertNotNull(entry, "the new file wasn't indexed");
        }
    }

    /** Folders made empty change nothing indexed, but files made in them later must be seen. */
    @Test
    void filesInNewEmptyFoldersAreFound(@TempDir Path temp) throws Exception {
        final Path art = Files.createDirectories(temp.resolve("art")).toAbsolutePath().normalize();
        final Path cache = temp.resolve("asset-index.yml");
        try (AssetIndexService service = new AssetIndexService(EditorTypes.all(), cache)) {
            service.start(List.of(art));
            service.scan().get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            final Path folder = Files.createDirectories(art.resolve("models/new"));
            service.scan().get(WAIT_MILLIS, TimeUnit.MILLISECONDS);

            // Two levels down, which the root's own watch says nothing of
            final Path made = folder.resolve("ladder.modelgraph.yml");
            Files.writeString(made, "model graph: 1");
            final long end = System.currentTimeMillis() + WAIT_MILLIS;
            while (service.getSnapshot().entry(made) == null && System.currentTimeMillis() < end) {
                Thread.sleep(50);
            }
            assertNotNull(service.getSnapshot().entry(made), "the new file wasn't indexed");
        }
    }
}
