package com.ikalagaming.factory.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.NodeType;
import com.ikalagaming.factory.world.ChunkPos;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Tests for chunk stores. */
class TestChunkStore {

    @TempDir Path folder;

    private static Node node(String value) {
        final Node node = new Node();
        node.add("value", NodeType.STRING, value);
        return node;
    }

    private static String value(Optional<Node> node) {
        return node.orElseThrow().get("value");
    }

    @Test
    void testWritesSurviveClosing() throws IOException {
        final ChunkPos a = new ChunkPos(-1, 2, 300);
        final ChunkPos b = new ChunkPos(40, -50, 0);
        try (ChunkStore store = new ChunkStore(folder.resolve("regions"))) {
            store.write(a, node("a"));
            store.write(b, node("b"));
        }
        assertTrue(Files.exists(folder.resolve("regions").resolve(RegionFile.name(-1, 0, 18))));
        try (ChunkStore store = new ChunkStore(folder.resolve("regions"))) {
            assertEquals("a", value(store.read(a)));
            assertEquals("b", value(store.read(b)));
            assertEquals(Optional.empty(), store.read(new ChunkPos(0, 0, 0)));
        }
    }

    @Test
    void testNewestWriteWins() throws IOException, InterruptedException {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        try (ChunkStore store = new ChunkStore(folder)) {
            for (int i = 0; i < 50; ++i) {
                store.write(pos, node("v" + i));
                assertEquals("v" + i, value(store.read(pos)), "Reads see pending writes");
            }
            store.flush();
            assertEquals(0, store.pendingCount());
        }
        try (ChunkStore store = new ChunkStore(folder)) {
            assertEquals("v49", value(store.read(pos)));
        }
    }

    @Test
    void testRemove() throws IOException {
        final ChunkPos pos = new ChunkPos(3, 3, 3);
        try (ChunkStore store = new ChunkStore(folder)) {
            store.write(pos, node("x"));
            store.remove(pos);
            assertEquals(Optional.empty(), store.read(pos));
        }
        try (ChunkStore store = new ChunkStore(folder)) {
            assertEquals(Optional.empty(), store.read(pos));
            store.remove(new ChunkPos(1000, 0, 0));
        }
        assertFalse(Files.exists(folder.resolve(RegionFile.name(62, 0, 0))));
    }

    @Test
    void testManyRegions() throws IOException {
        final int count = ChunkStore.OPEN_REGIONS * 2;
        try (ChunkStore store = new ChunkStore(folder)) {
            for (int i = 0; i < count; ++i) {
                store.write(new ChunkPos(i * RegionFile.WIDTH, 0, 0), node("r" + i));
            }
        }
        try (ChunkStore store = new ChunkStore(folder)) {
            for (int i = 0; i < count; ++i) {
                assertEquals("r" + i, value(store.read(new ChunkPos(i * RegionFile.WIDTH, 0, 0))));
            }
        }
    }
}
