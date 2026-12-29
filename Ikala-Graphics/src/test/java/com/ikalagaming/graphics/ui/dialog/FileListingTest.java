package com.ikalagaming.graphics.ui.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.spi.FileSystemProvider;
import java.util.Iterator;
import java.util.List;

/** Tests for {@link FileListing}. */
class FileListingTest {
    /** A folder to list. */
    @TempDir Path folder;

    /**
     * Fill the folder with two subfolders and a few files.
     *
     * @throws IOException If they can't be made.
     */
    private void fill() throws IOException {
        Files.createDirectories(folder.resolve("zeta"));
        Files.createDirectories(folder.resolve("Alpha"));
        Files.writeString(folder.resolve("b.GLB"), "");
        Files.writeString(folder.resolve("a.json"), "");
        Files.writeString(folder.resolve("c.glb"), "");
    }

    /**
     * The names listed.
     *
     * @param listing The listing.
     * @return The names.
     */
    private static List<String> names(FileListing listing) {
        return listing.getEntries().stream().map(FileListing.Entry::name).toList();
    }

    /**
     * Folders come first, then files, each by name ignoring case, filtered by extension.
     *
     * @throws IOException If the files can't be made.
     */
    @Test
    void testListsFoldersThenMatchingFiles() throws IOException {
        fill();
        FileListing all = new FileListing(folder, false, List.of());
        assertEquals(List.of("Alpha", "zeta", "a.json", "b.GLB", "c.glb"), names(all));

        FileListing models = new FileListing(folder, false, List.of(".glb"));
        assertEquals(List.of("Alpha", "zeta", "b.GLB", "c.glb"), names(models));

        FileListing folders = new FileListing(folder, true, List.of());
        assertEquals(List.of("Alpha", "zeta"), names(folders));
    }

    /**
     * Going into a folder and back up, and a folder that doesn't exist.
     *
     * @throws IOException If the files can't be made.
     */
    @Test
    void testNavigate() throws IOException {
        fill();
        FileListing listing = new FileListing(folder, false, List.of());
        assertTrue(listing.navigate(folder.resolve("zeta")));
        assertEquals(folder.resolve("zeta").toAbsolutePath().normalize(), listing.getDirectory());
        assertTrue(listing.getEntries().isEmpty());

        listing.up();
        assertEquals(folder.toAbsolutePath().normalize(), listing.getDirectory());

        assertFalse(listing.navigate(folder.resolve("missing")));
        assertNotNull(listing.getError());
        // The folder shown stays
        assertEquals(folder.toAbsolutePath().normalize(), listing.getDirectory());
    }

    /** A start folder that doesn't exist falls back to the working folder, noting why. */
    @Test
    void testMissingStart() {
        FileListing listing = new FileListing(folder.resolve("missing"), true, List.of());
        assertEquals(Path.of("").toAbsolutePath().normalize(), listing.getDirectory());
        assertNotNull(listing.getError());
    }

    /** Typed names resolve against the folder shown, and empty text is nothing. */
    @Test
    void testResolve() {
        FileListing listing = new FileListing(folder, false, List.of());
        assertEquals(
                folder.toAbsolutePath().normalize().resolve("x.json"),
                listing.resolve("  x.json "));
        assertNull(listing.resolve("   "));
        Path absolute = folder.resolve("zeta").toAbsolutePath();
        assertEquals(absolute, listing.resolve(absolute.toString()));
    }

    /**
     * Saved names get the first extension unless they end in one of them, and nothing is added when
     * any extension will do.
     *
     * @param extensions The extensions, split by spaces, or empty for any.
     * @param typed The name typed.
     * @param saved The name saved.
     */
    @ParameterizedTest(name = "[{0}] {1} is saved as {2}")
    @CsvSource({
        "json yml, design, design.json",
        "json yml, design.YML, design.YML",
        "json yml, a.b, a.b.json",
        "'', design, design",
    })
    void testWithExtension(String extensions, String typed, String saved) {
        final List<String> list = extensions.isEmpty() ? List.of() : List.of(extensions.split(" "));
        FileListing listing = new FileListing(folder, false, list);
        assertEquals(saved, listing.withExtension(typed));
    }

    /**
     * A folder that goes away while it is being listed, like a drive that is pulled out, can't be
     * shown: the folder shown stays, and the error says why.
     *
     * @throws IOException Never, as the folder is a mock.
     */
    @Test
    void testFolderGoneWhileListedKeepsTheOneShown() throws IOException {
        fill();
        final FileListing listing = new FileListing(folder, false, List.of());

        final FileSystemProvider provider = mock(FileSystemProvider.class);
        final FileSystem files = mock(FileSystem.class);
        when(files.provider()).thenReturn(provider);
        final Path gone = mock(Path.class);
        when(gone.getFileSystem()).thenReturn(files);
        when(gone.toAbsolutePath()).thenReturn(gone);
        when(gone.normalize()).thenReturn(gone);
        final BasicFileAttributes folderAttributes = mock(BasicFileAttributes.class);
        when(folderAttributes.isDirectory()).thenReturn(true);
        when(provider.readAttributes(
                        eq(gone), eq(BasicFileAttributes.class), any(LinkOption[].class)))
                .thenReturn(folderAttributes);
        when(provider.readAttributesIfExists(
                        eq(gone), eq(BasicFileAttributes.class), any(LinkOption[].class)))
                .thenReturn(folderAttributes);
        @SuppressWarnings("unchecked")
        final Iterator<Path> children = mock(Iterator.class);
        when(children.hasNext())
                .thenThrow(new DirectoryIteratorException(new IOException("The drive is gone")));
        @SuppressWarnings("unchecked")
        final DirectoryStream<Path> stream = mock(DirectoryStream.class);
        when(stream.iterator()).thenReturn(children);
        when(provider.newDirectoryStream(eq(gone), any())).thenReturn(stream);

        assertFalse(listing.navigate(gone));

        assertEquals(folder.toAbsolutePath().normalize(), listing.getDirectory());
        assertEquals(List.of("Alpha", "zeta", "a.json", "b.GLB", "c.glb"), names(listing));
        assertTrue(listing.getError().contains("The drive is gone"), listing.getError());
    }
}
