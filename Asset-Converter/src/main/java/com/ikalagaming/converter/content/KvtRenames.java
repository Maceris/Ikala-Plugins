package com.ikalagaming.converter.content;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.factory.kvt.KvtText;

import lombok.NonNull;

import java.util.Optional;

/**
 * Rewriting the IDs a content file names, in place, for renames. Uses Factory-Core's classes, so
 * only touch it when {@link GameContent#available()}.
 */
public final class KvtRenames {
    /** Not made. */
    private KvtRenames() {}

    /**
     * Where a reference's value is in a file's text, as {@link KvtText} paths go.
     *
     * @param root The file's root.
     * @param entry The file's entry.
     * @param label The reference's label, its schema path.
     * @return The text path, or empty if the file has no schema.
     */
    public static Optional<String> textPath(
            AssetIndex.@NonNull Root root, AssetIndex.@NonNull Entry entry, @NonNull String label) {
        return GameValues.of(root, entry.file()).map(values -> values.textPath(label));
    }

    /**
     * Rewrite one ID in a file's text.
     *
     * @param text The text, which may hold earlier rewrites.
     * @param path Where the ID is, as a text path.
     * @param rewrite Makes the new written ID from the old one.
     * @return The new text, or empty if no text value is there.
     */
    public static Optional<String> rewrite(
            @NonNull String text,
            @NonNull String path,
            java.util.function.@NonNull UnaryOperator<String> rewrite) {
        final KvtText parsed = KvtText.parse(text).orElse(null);
        if (parsed == null) {
            return Optional.empty();
        }
        final String written = parsed.valueText(path).orElse(null);
        if (written == null || written.length() < 2 || written.charAt(0) != '"') {
            return Optional.empty();
        }
        final String id = written.substring(1, written.length() - 1);
        parsed.replace(path, '"' + rewrite.apply(id) + '"');
        return Optional.of(parsed.result());
    }
}
