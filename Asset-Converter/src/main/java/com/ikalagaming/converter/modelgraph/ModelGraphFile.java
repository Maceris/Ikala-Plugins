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
 *
 * <p>Format 1 ended in a model output that took parts and meshed them itself. Such a file is read
 * as format 2 has it: the parts go into a Merge on grid node, and its mesh into the block output.
 */
public final class ModelGraphFile {
    /** The suffix of model graph files. */
    public static final String SUFFIX = ".modelgraph.yml";

    /** The key holding the format version, which starts the file. */
    public static final String FORMAT_KEY = "model graph";

    /** The format version written. */
    public static final int FORMAT = 2;

    /** The format whose model output took parts and meshed them itself. */
    private static final int MESHING_OUTPUT_FORMAT = 1;

    /** How far right of where the old output was its block output is put. */
    private static final int OUTPUT_SHIFT = 224;

    /** The key of the preview picks: each slot's texture graph or material, by slot name. */
    public static final String PREVIEW = "preview";

    /** The graph's nodes, as {@link GraphFile} writes them. */
    private static final String NODES = "nodes";

    /** The graph's links. */
    private static final String LINKS = "links";

    /** A node's type. */
    private static final String TYPE = "type";

    /** A node's type version. */
    private static final String VERSION = "version";

    /** Where a node is. */
    private static final String AT = "at";

    /** The ID given a Merge on grid node put before an old output. */
    private static final String MERGE_ID = "merge";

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
        String graphText = text;
        if (!(root.get(FORMAT_KEY) instanceof Number version)
                || version.intValue() <= MESHING_OUTPUT_FORMAT) {
            graphText = mergeBeforeOutput(root);
        }
        final Graph graph = library.newGraph();
        problems.addAll(GraphFile.read(graphText, graph, (type, from, params) -> {}));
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
    /**
     * Bring a format 1 file up to format 2: each model output becomes a block output, and a Merge
     * on grid node is put where it was, taking the parts that went into it.
     *
     * @param root The file as read.
     * @return The file's text as format 2 has it.
     */
    private static String mergeBeforeOutput(@NonNull Map<?, ?> root) {
        final Map<Object, Object> upgraded = new LinkedHashMap<>(root);
        if (!(root.get(NODES) instanceof Map<?, ?> nodes)) {
            return new Yaml().dump(upgraded);
        }
        final Map<Object, Object> newNodes = new LinkedHashMap<>();
        final Map<String, String> merges = new HashMap<>();
        for (Map.Entry<?, ?> entry : nodes.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> node)
                    || !ModelLibrary.LEGACY_OUTPUT.equals(String.valueOf(node.get(TYPE)))) {
                newNodes.put(entry.getKey(), entry.getValue());
                continue;
            }
            final String id = String.valueOf(entry.getKey());
            String merge = MERGE_ID;
            for (int n = 1; nodes.containsKey(merge) || merges.containsValue(merge); ++n) {
                merge = MERGE_ID + n;
            }
            merges.put(id, merge);
            final Map<Object, Object> output = new LinkedHashMap<>(node);
            output.put(TYPE, ModelLibrary.OUTPUT);
            final Map<Object, Object> merged = new LinkedHashMap<>();
            merged.put(TYPE, ModelLibrary.MERGE);
            merged.put(VERSION, 1);
            if (node.get(AT) instanceof List<?> at && at.size() == 2) {
                merged.put(AT, at);
                if (at.get(0) instanceof Number x) {
                    output.put(AT, List.of(x.intValue() + OUTPUT_SHIFT, at.get(1)));
                }
            }
            newNodes.put(merge, merged);
            newNodes.put(id, output);
        }
        upgraded.put(NODES, newNodes);
        final List<Object> links = new ArrayList<>();
        if (root.get(LINKS) instanceof List<?> old) {
            for (Object link : old) {
                String text = String.valueOf(link);
                for (Map.Entry<String, String> merge : merges.entrySet()) {
                    final String into = merge.getKey() + "." + ModelLibrary.PARTS;
                    if (text.strip().endsWith(" " + into)) {
                        text =
                                text.substring(0, text.lastIndexOf(into))
                                        + merge.getValue()
                                        + "."
                                        + ModelLibrary.PARTS;
                    }
                }
                links.add(text);
            }
        }
        merges.forEach(
                (output, merge) ->
                        links.add(
                                merge
                                        + "."
                                        + ModelLibrary.MESH
                                        + " > "
                                        + output
                                        + "."
                                        + ModelLibrary.MESH));
        upgraded.put(LINKS, links);
        return new Yaml().dump(upgraded);
    }

    private static String quote(String text) {
        return "'" + text.replace("'", "''") + "'";
    }
}
