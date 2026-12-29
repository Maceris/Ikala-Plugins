package com.ikalagaming.content.kvt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** Tests for files that hold a tree. */
class TestKvtFiles {

    @TempDir private Path folder;
    private Path file;

    /** Name a file in a folder that doesn't exist yet. */
    @BeforeEach
    void setUp() {
        file = folder.resolve("saves/one.kvt");
    }

    /**
     * A tree to write.
     *
     * @param name What to put in it.
     * @return The tree.
     */
    private static Node tree(String name) {
        final Node node = new Node();
        node.add("name", name);
        node.add("count", 3);
        return node;
    }

    /** A tree comes back as it was written, and replaces what was there, leaving only the file. */
    @Test
    void testWriteAndRead() throws IOException {
        KvtFiles.write(tree("first"), file);
        assertEquals(Optional.of(tree("first")), KvtFiles.read(file));
        KvtFiles.write(tree("second"), file);
        assertEquals(Optional.of(tree("second")), KvtFiles.read(file));
        assertEquals(Optional.of(tree("second")), KvtFiles.tryRead(file));
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertEquals(List.of(file), files.toList());
        }
    }

    /** A missing file is empty either way. */
    @Test
    void testMissing() throws IOException {
        assertTrue(KvtFiles.read(file).isEmpty());
        assertTrue(KvtFiles.tryRead(file).isEmpty());
    }

    /** A damaged file isn't taken for a missing one, and is left as it is. */
    @Test
    void testDamaged() throws IOException {
        KvtFiles.write(tree("whole"), file);
        final byte[] whole = Files.readAllBytes(file);
        for (int length = 0; length < whole.length; ++length) {
            final byte[] cut = Arrays.copyOf(whole, length);
            Files.write(file, cut);
            assertThrows(
                    KvtFiles.DamagedException.class, () -> KvtFiles.read(file), "cut to " + length);
            assertTrue(KvtFiles.tryRead(file).isEmpty(), "cut to " + length);
            assertArrayEquals(cut, Files.readAllBytes(file));
        }
    }
}
