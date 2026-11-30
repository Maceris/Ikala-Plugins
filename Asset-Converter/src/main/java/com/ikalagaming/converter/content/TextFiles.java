package com.ikalagaming.converter.content;

import lombok.NonNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Writes text files whole or not at all: the text goes to a file beside the target, which then
 * replaces it, so a failure part way (a full disk, a locked file) leaves the old file as it was.
 */
public final class TextFiles {
    /** The ending of the file written before it replaces the target. */
    static final String TEMPORARY = ".tmp";

    /**
     * Write a text file as UTF-8, replacing it at once.
     *
     * @param file The file.
     * @param text Its new text.
     * @throws IOException If it couldn't be written; the file is then as it was.
     */
    public static void write(@NonNull Path file, @NonNull String text) throws IOException {
        final Path temporary = file.resolveSibling(file.getFileName() + TEMPORARY);
        try {
            Files.writeString(temporary, text, StandardCharsets.UTF_8);
            try {
                Files.move(
                        temporary,
                        file,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Private constructor so that this class is not instantiated. */
    private TextFiles() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
