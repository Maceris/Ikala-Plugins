package com.ikalagaming.factory.lab;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.ikalagaming.factory.world.gen.debug.WorldgenDebug;
import com.ikalagaming.util.SafeFiles;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/** Tests for keeping the lab's bookmarks. */
class TestBookmarks {
    private static final Bookmarks.Bookmark PLACE =
            new Bookmarks.Bookmark(
                    "Cave", "t:world", WorldgenDebug.Plane.values()[0], new double[] {1, 2, 3}, 4);

    @TempDir Path folder;

    @Test
    void testSavedBookmarksComeBack() {
        final Path file = folder.resolve("bookmarks.kvt");
        new Bookmarks(file).add(PLACE);

        final Bookmarks.Bookmark read = new Bookmarks(file).list().getFirst();
        assertEquals(PLACE.name(), read.name());
        assertEquals(PLACE.plane(), read.plane());
        assertArrayEquals(PLACE.center(), read.center());
        assertEquals(PLACE.scale(), read.scale());
    }

    @Test
    void testUnreadableFileIsKept() throws Exception {
        final Path file = folder.resolve("bookmarks.kvt");
        final Path kept = folder.resolve("bookmarks.kvt" + SafeFiles.BROKEN);
        final String broken = "{bookmarks:[N;{name:\"Half";
        Files.writeString(file, broken);

        final Bookmarks bookmarks = new Bookmarks(file);
        assertEquals(0, bookmarks.list().size());
        assertFalse(Files.exists(kept), "Nothing moves until there is something to save");
        bookmarks.add(PLACE);

        assertEquals(broken, Files.readString(kept));
        assertEquals(1, new Bookmarks(file).list().size());
    }
}
