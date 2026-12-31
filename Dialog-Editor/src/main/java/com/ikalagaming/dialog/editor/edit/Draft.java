package com.ikalagaming.dialog.editor.edit;

import com.ikalagaming.content.yaml.YamlText;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Files while they are changed, before any of that is written. */
public final class Draft {

    /** The files, as far as anyone looked at them. */
    private final Map<Path, Sheet> sheets = new LinkedHashMap<>();

    /** One file. */
    private static final class Sheet {
        /** What it says now, or null if there is no such file. */
        private final String before;

        /** What it was read as, with what was renamed since. */
        private YamlText text;

        /** What it is to say. */
        private Map<String, Object> now;

        private Sheet(String before, int spread) {
            this.before = before;
            text = YamlText.of(before == null ? "" : before, spread);
            now = copied(text.value());
        }
    }

    /**
     * What a file says, to be changed.
     *
     * @param path The file, which there doesn't have to be yet.
     * @param spread How deep in it everything has a line of its own.
     * @return The entries. Changing them changes the file, also deeper in.
     * @throws IllegalArgumentException If the file is broken.
     */
    public Map<String, Object> open(@NonNull Path path, int spread) {
        return sheet(path, spread).now;
    }

    private Sheet sheet(Path path, int spread) {
        return sheets.computeIfAbsent(
                path,
                key -> {
                    try {
                        return new Sheet(TextFiles.read(path), spread);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
    }

    /**
     * Call an entry of a file something else and keep it in its place. If there is no such entry,
     * nothing happens.
     *
     * @param path The file.
     * @param spread How deep in it everything has a line of its own.
     * @param keys The keys that lead to the entry, ending with its own.
     * @param name What to call it.
     * @throws IllegalArgumentException If there is something of that name.
     */
    public void rename(
            @NonNull Path path, int spread, @NonNull List<String> keys, @NonNull String name) {
        final Sheet sheet = sheet(path, spread);
        Object at = sheet.now;
        for (String key : keys) {
            if (!(at instanceof Map<?, ?> map) || !map.containsKey(key)) {
                return;
            }
            at = map.get(key);
        }
        sheet.text = sheet.text.with(sheet.now).rename(keys, name);
        sheet.now = copied(sheet.text.value());
    }

    /**
     * What it takes to write all of it.
     *
     * @param what What was done, in words.
     * @return The change. If nothing is different, it has no files.
     * @throws IllegalArgumentException If a file is written in some way that can't be changed.
     */
    public Change finish(@NonNull String what) {
        final List<Change.Text> out = new ArrayList<>();
        sheets.forEach(
                (path, sheet) -> {
                    final String after = sheet.text.with(sheet.now).text();
                    if (!Objects.equals(after, sheet.before == null ? "" : sheet.before)) {
                        out.add(new Change.Text(path, sheet.before, after));
                    }
                });
        return new Change(what, out);
    }

    /**
     * A copy of what a file says that can be changed.
     *
     * @param value What it says.
     * @param <V> What that is.
     * @return The copy.
     */
    @SuppressWarnings("unchecked")
    static <V> V copied(V value) {
        if (value instanceof Map<?, ?> map) {
            final Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((key, one) -> out.put(String.valueOf(key), copied(one)));
            return (V) out;
        }
        if (value instanceof List<?> list) {
            final List<Object> out = new ArrayList<>();
            list.forEach(one -> out.add(copied(one)));
            return (V) out;
        }
        return value;
    }
}
