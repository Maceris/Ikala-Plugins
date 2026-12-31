package com.ikalagaming.dialog.editor.edit;

import lombok.NonNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

/** Reads and writes files that others may change at the same time. */
public final class TextFiles {

    /** What is at the end of the name of a file until all of it is written. */
    private static final String UNFINISHED = ".unfinished";

    /**
     * Read a file.
     *
     * @param path The file.
     * @return What it says, or null if there is no such file.
     * @throws IOException If it can't be read.
     */
    public static String read(@NonNull Path path) throws IOException {
        return Files.isRegularFile(path) ? Files.readString(path, StandardCharsets.UTF_8) : null;
    }

    /**
     * Write all files of a change, unless one of them says something else by now.
     *
     * @param change The change.
     * @return The file that says something else, in which case nothing is written, or null if all
     *     went well.
     * @throws IOException If one can't be written. Those before it are.
     */
    public static Path write(@NonNull Change change) throws IOException {
        for (Change.Text file : change.files()) {
            if (!Objects.equals(read(file.path()), file.before())) {
                return file.path();
            }
        }
        for (Change.Text file : change.files()) {
            if (file.after() == null) {
                Files.deleteIfExists(file.path());
                continue;
            }
            Files.createDirectories(file.path().toAbsolutePath().getParent());
            final Path unfinished =
                    file.path().resolveSibling(file.path().getFileName() + UNFINISHED);
            Files.writeString(unfinished, file.after(), StandardCharsets.UTF_8);
            try {
                Files.move(
                        unfinished,
                        file.path(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(unfinished, file.path(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return null;
    }

    private TextFiles() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
