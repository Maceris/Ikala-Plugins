package com.ikalagaming.factory.world;

import com.ikalagaming.content.TagFile;
import com.ikalagaming.factory.registry.DefinitionLoader;
import com.ikalagaming.factory.registry.Registries;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Loads definitions written as text, as if from a plugin named {@code Test}. */
final class BlockFiles {

    /**
     * Load some blocks.
     *
     * @param base A temporary folder.
     * @param blocks What each block's file holds, by its name without its extension.
     * @return The definitions.
     * @throws IOException If the files can't be written.
     */
    static Registries load(Path base, Map<String, String> blocks) throws IOException {
        final Map<String, String> files = new HashMap<>();
        blocks.forEach(
                (name, text) -> files.put(DefinitionLoader.BLOCKS_FOLDER + "/" + name, text));
        return load(base, "solid:\n", files);
    }

    /**
     * Load definitions of any kind.
     *
     * @param base A temporary folder.
     * @param tags What the tag file holds.
     * @param files What each file holds, by its kind's folder and name without its extension.
     * @return The definitions.
     * @throws IOException If the files can't be written.
     */
    static Registries load(Path base, String tags, Map<String, String> files) throws IOException {
        final Path folder = Files.createDirectories(base.resolve("Test/data"));
        Files.writeString(folder.resolve(TagFile.FILE_NAME), tags);
        for (Map.Entry<String, String> each : files.entrySet()) {
            final Path file = folder.resolve(each.getKey() + ".kvt");
            Files.createDirectories(file.getParent());
            Files.writeString(file, each.getValue());
        }
        final Registries registries = new Registries();
        DefinitionLoader.loadAll(List.of(folder), registries);
        return registries;
    }

    private BlockFiles() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
