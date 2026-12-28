package com.ikalagaming.characters.editor;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.JsonText;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.util.SafeFiles;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Finds and changes parts' definition files, for the editor's tabs that save what was lined up by
 * hand.
 *
 * @author Ches Burks
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DefinitionFiles {
    /**
     * Find the file that defines a part, in its namespace's content folder.
     *
     * @param definitions The loaded definitions, which know the content folders.
     * @param id The part's ID.
     * @return The file, or null if none on disk does.
     * @throws IOException If the folder can't be searched.
     */
    static Path find(CharacterRegistry definitions, Id id) throws IOException {
        Path root = definitions.asset(id.namespace(), "");
        if (root == null || !Files.isDirectory(root)) {
            return null;
        }
        String quoted = "\"" + id + "\"";
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (text.contains(quoted)
                        && definitionIn(JsonText.parse(text, e -> {}), id) != null) {
                    return file;
                }
            }
        }
        return null;
    }

    /**
     * Find a part's definition among a file's.
     *
     * @param json The file's JSON, one definition or an array of them.
     * @param id The part's ID.
     * @return The definition, or null if it isn't there.
     */
    static JsonObject definitionIn(JsonElement json, Id id) {
        List<JsonElement> found = new ArrayList<>();
        if (json instanceof JsonArray array) {
            array.forEach(found::add);
        } else if (json != null) {
            found.add(json);
        }
        for (JsonElement element : found) {
            if (element instanceof JsonObject object
                    && object.has("id")
                    && id.toString().equals(object.get("id").getAsString())) {
                return object;
            }
        }
        return null;
    }

    /**
     * Change a part's definition in its file. Comment lines at the top of the file stay; a file
     * with comments further down is left alone, since writing it again would drop them.
     *
     * @param file The file.
     * @param id The part's ID.
     * @param change Changes the definition's JSON.
     * @throws IOException If the file can't be read or written.
     * @throws IllegalArgumentException If the file has comments past its top or lacks the part.
     */
    static void write(Path file, Id id, Consumer<JsonObject> change) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        StringBuilder header = new StringBuilder();
        String[] lines = text.split("\\R", -1);
        int body = 0;
        while (body < lines.length && lines[body].trim().startsWith("//")) {
            header.append(lines[body]).append('\n');
            ++body;
        }
        String rest = String.join("\n", List.of(lines).subList(body, lines.length));
        if (rest.contains("//") || rest.contains("/*")) {
            throw new IllegalArgumentException(
                    file.getFileName() + " has comments inside; change it by hand");
        }
        JsonElement json = JsonText.parse(rest, e -> {});
        JsonObject definition = definitionIn(json, id);
        if (definition == null) {
            throw new IllegalArgumentException(file.getFileName() + " doesn't define " + id);
        }
        change.accept(definition);
        SafeFiles.write(
                file, header + new GsonBuilder().setPrettyPrinting().create().toJson(json) + "\n");
    }

    /**
     * Round to some decimal places.
     *
     * @param value The value.
     * @param places How many places.
     * @return The rounded value.
     */
    static float round(float value, int places) {
        double factor = Math.pow(10, places);
        return (float) (Math.round(value * factor) / factor);
    }
}
