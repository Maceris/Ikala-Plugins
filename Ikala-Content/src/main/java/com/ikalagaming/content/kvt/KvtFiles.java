package com.ikalagaming.content.kvt;

import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Reads and writes files that hold one binary key value tree. */
@Slf4j
public final class KvtFiles {

    /** A file is there, but what it holds isn't a tree. */
    public static final class DamagedException extends IOException {
        private static final long serialVersionUID = 1L;

        /**
         * A damaged file.
         *
         * @param file The file.
         * @param cause What went wrong, or null.
         */
        DamagedException(@NonNull Path file, Throwable cause) {
            super(file + " is damaged", cause);
        }
    }

    /**
     * Read a file, telling a missing one from a damaged one. For files that are written back later:
     * a damaged one still holds something to rescue, so it mustn't pass for one that was never
     * made.
     *
     * @param file The file.
     * @return The tree, or empty if there is no such file.
     * @throws DamagedException If the file is there but doesn't hold a tree.
     * @throws IOException If the file is there but can't be read.
     */
    public static Optional<Node> read(@NonNull Path file) throws IOException {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try (InputStream stream = new BufferedInputStream(Files.newInputStream(file))) {
            final Optional<Node> node = TreeBinarySerialization.read(stream);
            if (node.isEmpty()) {
                throw new DamagedException(file, null);
            }
            return node;
        } catch (RuntimeException e) {
            throw new DamagedException(file, e);
        }
    }

    /**
     * Read a file where a missing one and a damaged one mean the same. A damaged one is logged.
     *
     * @param file The file.
     * @return The tree, or empty if the file is missing, damaged or can't be read.
     */
    public static Optional<Node> tryRead(@NonNull Path file) {
        try {
            return read(file);
        } catch (IOException e) {
            log.warn("Could not read {}", file, e);
            return Optional.empty();
        }
    }

    /**
     * Write a file whole or not at all, see {@link SafeFiles}, so a crash or a power cut never
     * leaves half of one. Its folder is made if needed.
     *
     * @param node The tree.
     * @param file The file.
     * @throws IOException If it can't be written; the file is then as it was.
     */
    public static void write(@NonNull Node node, @NonNull Path file) throws IOException {
        SafeFiles.write(
                file,
                stream -> {
                    if (!TreeBinarySerialization.write(node, stream)) {
                        throw new IOException("Could not encode " + file);
                    }
                });
    }

    private KvtFiles() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
