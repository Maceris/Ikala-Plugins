package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.modelgraph.ModelGraphFile;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureLibraries;

import lombok.NonNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/**
 * What the Files panel can make in a folder: a folder, or a model or texture graph to start from.
 * It has no UI, so it can be tested; the panel asks for the name.
 */
public final class NewFiles {
    /**
     * Something that can be made.
     *
     * @param title What the menu calls it.
     * @param suffix What its name ends with, added if the name doesn't, or empty for a folder.
     * @param text Makes its text, or null for a folder.
     */
    public record Kind(
            @NonNull String title, @NonNull String suffix, @Nullable Supplier<String> text) {
        /**
         * Whether it is a folder.
         *
         * @return True for a folder.
         */
        public boolean folder() {
            return text == null;
        }

        /**
         * The file's name for a typed name, with its suffix.
         *
         * @param typed The name typed.
         * @return The name.
         */
        public String fileName(@NonNull String typed) {
            final String name = typed.trim();
            return name.endsWith(suffix) ? name : name + suffix;
        }
    }

    /** A folder. */
    public static final Kind FOLDER = new Kind("Folder", "", null);

    /** A model graph of one box. */
    public static final Kind MODEL_GRAPH =
            new Kind(
                    "Model graph",
                    ModelGraphFile.SUFFIX,
                    () ->
                            ModelGraphFile.write(
                                    ModelGraphTool.starter(new ModelLibrary()), Map.of()));

    /** An empty texture graph. */
    public static final Kind TEXTURE_GRAPH =
            new Kind(
                    "Texture graph",
                    TextureGraph.SUFFIX,
                    () -> new TextureGraph(TextureLibraries.standard()).write());

    /** Everything that can be made, in the menu's order. */
    public static final List<Kind> KINDS = List.of(FOLDER, MODEL_GRAPH, TEXTURE_GRAPH);

    /** Not made. */
    private NewFiles() {}

    /**
     * Why a name can't be used in a folder.
     *
     * @param folder The folder.
     * @param kind What is being made.
     * @param typed The name typed.
     * @return The reason, or null if it can be made.
     */
    public static @Nullable String problem(
            @NonNull Path folder, @NonNull Kind kind, @NonNull String typed) {
        final String name = typed.trim();
        if (name.isEmpty() || name.equals(kind.suffix())) {
            return "Type a name";
        }
        if (name.contains("/") || name.contains("\\") || name.startsWith(".")) {
            return "A name, not a path";
        }
        final Path target;
        try {
            target = folder.resolve(kind.fileName(name));
        } catch (InvalidPathException e) {
            return "Not a valid name";
        }
        if (Files.exists(target)) {
            return target.getFileName() + " is already there";
        }
        return null;
    }

    /**
     * Make a folder or file.
     *
     * @param folder The folder to make it in.
     * @param kind What to make.
     * @param typed The name typed.
     * @return What was made.
     * @throws IOException If the name can't be used or it can't be written.
     */
    public static Path make(@NonNull Path folder, @NonNull Kind kind, @NonNull String typed)
            throws IOException {
        final String problem = problem(folder, kind, typed);
        if (problem != null) {
            throw new IOException(problem);
        }
        final Path target = folder.resolve(kind.fileName(typed)).toAbsolutePath().normalize();
        final Supplier<String> text = kind.text();
        if (text == null) {
            return Files.createDirectory(target);
        }
        // createFile refuses a file made since the check, so nothing is written over
        Files.createFile(target);
        Files.writeString(target, text.get(), StandardCharsets.UTF_8);
        return target;
    }
}
