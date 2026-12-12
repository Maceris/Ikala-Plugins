package com.ikalagaming.converter.modelgraph;

import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.GraphFile;

import lombok.NonNull;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A model graph saved by the node editor, {@code *.modelgraph.yml}: the graph itself, as {@link
 * GraphFile} writes it, and what the editor previews each slot with. The build reads these beside
 * text recipes; a graph made from a recipe builds the same meshes.
 */
public final class ModelGraphFile {
    /** The suffix of model graph files. */
    public static final String SUFFIX = ".modelgraph.yml";

    /** The key holding the format version, which starts the file. */
    public static final String FORMAT_KEY = "model graph";

    /** The format version written. */
    public static final int FORMAT = 1;

    /** The key of the preview picks: each slot's texture graph or material, by slot name. */
    public static final String PREVIEW = "preview";

    /** Not made. */
    private ModelGraphFile() {}

    /**
     * What a model graph file holds.
     *
     * @param graph The graph.
     * @param preview Each slot's preview file, relative to the graph file, by slot name.
     * @param problems Problems met reading it, each of which was left out.
     */
    public record Read(
            @NonNull Graph graph,
            @NonNull Map<String, String> preview,
            @NonNull List<String> problems) {}

    /**
     * The name a model graph file's meshes take unless its output names them: the file's name
     * without its suffix.
     *
     * @param fileName The file's name.
     * @return The name.
     */
    public static String stem(@NonNull String fileName) {
        if (fileName.endsWith(SUFFIX)) {
            return fileName.substring(0, fileName.length() - SUFFIX.length());
        }
        if (fileName.endsWith(RecipeCompiler.SUFFIX)) {
            return fileName.substring(0, fileName.length() - RecipeCompiler.SUFFIX.length());
        }
        return fileName;
    }

    /**
     * Write a model graph file's text.
     *
     * @param graph The graph.
     * @param preview Each slot's preview file, by slot name, or empty.
     * @return The YAML.
     */
    public static String write(@NonNull Graph graph, @NonNull Map<String, String> preview) {
        final StringBuilder out = new StringBuilder();
        out.append(FORMAT_KEY).append(": ").append(FORMAT).append('\n');
        if (!preview.isEmpty()) {
            out.append(PREVIEW).append(":\n");
            preview.forEach(
                    (slot, file) ->
                            out.append("  ")
                                    .append(quote(slot))
                                    .append(": ")
                                    .append(quote(file))
                                    .append('\n'));
        }
        out.append(GraphFile.write(graph));
        return out.toString();
    }

    /**
     * Read a model graph file's text into a new graph of the library's types.
     *
     * @param library The node types.
     * @param text The YAML.
     * @return The graph, its preview picks, and any problems.
     * @throws IllegalArgumentException If the text isn't YAML or isn't a model graph.
     */
    public static Read read(@NonNull ModelLibrary library, @NonNull String text) {
        final Object document;
        try {
            document = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
        } catch (YAMLException e) {
            throw new IllegalArgumentException("Not readable YAML: " + e.getMessage(), e);
        }
        if (!(document instanceof Map<?, ?> root) || !root.containsKey(FORMAT_KEY)) {
            throw new IllegalArgumentException("Not a model graph: it has no '" + FORMAT_KEY + "'");
        }
        final List<String> problems = new ArrayList<>();
        if (root.get(FORMAT_KEY) instanceof Number version && version.intValue() > FORMAT) {
            problems.add(
                    "Written by a newer editor, format " + version + "; some parts may be lost");
        }
        final Map<String, String> preview = new LinkedHashMap<>();
        if (root.get(PREVIEW) instanceof Map<?, ?> picks) {
            picks.forEach((slot, file) -> preview.put(String.valueOf(slot), String.valueOf(file)));
        } else if (root.containsKey(PREVIEW)) {
            problems.add("preview is a map of slot names to files");
        }
        final Graph graph = library.newGraph();
        problems.addAll(GraphFile.read(text, graph, (type, from, params) -> {}));
        return new Read(graph, preview, problems);
    }

    /**
     * A model graph as the build compiles it: the graph, its meshes' default name, and each node's
     * part, for messages. A graph has no lines, so problems name the part alone.
     *
     * @param library The node types.
     * @param text The file's YAML.
     * @param fileName The file's name.
     * @return The compiled graph.
     * @throws IllegalArgumentException If the text isn't a model graph or has nodes of unknown
     *     types.
     */
    public static RecipeCompiler.Compiled compile(
            @NonNull ModelLibrary library, @NonNull String text, @NonNull String fileName) {
        final Read read = read(library, text);
        if (!read.problems().isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", read.problems()));
        }
        final Map<String, String> nodeParts = new HashMap<>();
        for (Graph.Node node : read.graph().nodes()) {
            final String name = node.getParams().get(ModelLibrary.NAME);
            if (name != null && !name.isBlank()) {
                nodeParts.put(node.getId(), name.strip());
            }
        }
        return new RecipeCompiler.Compiled(
                read.graph(), stem(fileName), Map.of(), nodeParts, read.preview());
    }

    /**
     * Quote text for YAML.
     *
     * @param text The text.
     * @return It in single quotes.
     */
    private static String quote(String text) {
        return "'" + text.replace("'", "''") + "'";
    }
}
