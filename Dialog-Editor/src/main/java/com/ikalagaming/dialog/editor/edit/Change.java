package com.ikalagaming.dialog.editor.edit;

import lombok.NonNull;

import java.nio.file.Path;
import java.util.List;

/**
 * Something that was changed, in all files it is about.
 *
 * @param what What it was, such as "Rename hello".
 * @param files The files.
 */
public record Change(@NonNull String what, @NonNull List<Text> files) {

    /** Makes the list unchangeable. */
    public Change {
        files = List.copyOf(files);
    }

    /**
     * A file that was changed.
     *
     * @param path The file.
     * @param before What it said before, or null if there was no such file.
     * @param after What it says after that, or null if it is gone.
     */
    public record Text(@NonNull Path path, String before, String after) {}

    /**
     * What takes this back.
     *
     * @return The opposite.
     */
    public Change undone() {
        return new Change(
                what,
                files.stream()
                        .map(one -> new Text(one.path(), one.after(), one.before()))
                        .toList());
    }
}
