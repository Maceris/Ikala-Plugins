package com.ikalagaming.converter.modelgraph;

import com.ikalagaming.converter.modelgraph.export.PartExport;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.PartNodes;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Builds character parts from model graphs: each graph with a part output ({@code
 * *.modelgraph.yml}) makes {@code <name>.glb} beside it, which a partgen brief names as its source
 * to fit it like any hand-made part. Files the graph names, like its mannequin reference, are
 * relative to the graph.
 *
 * <pre>
 * buildParts [--brief file] &lt;graph&gt;...
 * </pre>
 *
 * <p>With {@code --brief}, the part's partgen brief is written to the file too, from its part
 * output's settings (see {@link PartNodes#brief}): a body part whose source is the graph, named for
 * it. Only one graph is built then.
 *
 * <p>Exits with 0 when every part built, 1 if any failed, and 2 for bad arguments.
 */
public final class BuildParts {
    /** The option writing the part's partgen brief. */
    public static final String BRIEF = "--brief";

    /** What a built part's file ends in. */
    public static final String GLB = ".glb";

    /** Not made. */
    private BuildParts() {}

    /**
     * Build the parts.
     *
     * @param args The graphs.
     */
    public static void main(String[] args) {
        System.exit(run(List.of(args), System.out, System.err));
    }

    /**
     * Build the parts.
     *
     * @param args The graphs.
     * @param out Where progress goes.
     * @param err Where problems go.
     * @return The exit code.
     */
    public static int run(
            @NonNull List<String> args, @NonNull PrintStream out, @NonNull PrintStream err) {
        Path briefFile = null;
        final List<String> graphs = new java.util.ArrayList<>(args);
        final int at = graphs.indexOf(BRIEF);
        if (at >= 0) {
            if (at + 1 >= graphs.size()) {
                err.println(BRIEF + " needs a file");
                return 2;
            }
            briefFile = Path.of(graphs.get(at + 1));
            graphs.remove(at + 1);
            graphs.remove(at);
            if (graphs.size() != 1) {
                err.println(BRIEF + " writes one part's brief, so it takes one graph");
                return 2;
            }
        }
        if (graphs.isEmpty()) {
            err.println("Usage: buildParts [--brief file] <graph.modelgraph.yml>...");
            return 2;
        }
        final ModelLibrary library = new ModelLibrary();
        boolean failed = false;
        for (String arg : graphs) {
            final Path graph = Path.of(arg).toAbsolutePath().normalize();
            try {
                final Path made = build(library, graph);
                out.println("Built " + made);
                if (briefFile != null) {
                    SafeFiles.write(briefFile, brief(library, graph));
                    out.println("Wrote the brief " + briefFile);
                }
            } catch (IOException | IllegalArgumentException e) {
                err.println(graph + ": " + e.getMessage());
                failed = true;
            } catch (ModelEvaluator.NodeFailure e) {
                err.println(graph + ": node " + e.getNode() + ": " + e.getMessage());
                failed = true;
            }
        }
        return failed ? 1 : 0;
    }

    /**
     * Build one part.
     *
     * @param library The node types.
     * @param graph The graph's file.
     * @return The part's file.
     * @throws IOException If the graph can't be read or the part written.
     * @throws IllegalArgumentException If part of the graph can't be read, like a node of an
     *     unknown type.
     */
    public static Path build(@NonNull ModelLibrary library, @NonNull Path graph)
            throws IOException {
        final Graph read = read(library, graph);
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        evaluator.setFolder(graph.getParent());
        final ModelEvaluator.PartModel part = evaluator.part(read);
        final String name = name(graph);
        final Path file = graph.resolveSibling(name + GLB);
        final byte[] glb = PartExport.glb(part, name);
        SafeFiles.write(file, out -> out.write(glb));
        return file;
    }

    /**
     * A graph's partgen brief, from its part output's settings.
     *
     * @param library The node types.
     * @param graph The graph's file.
     * @return The brief, as JSON.
     * @throws IOException If the graph can't be read.
     */
    public static String brief(@NonNull ModelLibrary library, @NonNull Path graph)
            throws IOException {
        final Graph read = read(library, graph);
        for (Graph.Node node : read.nodes()) {
            if (PartNodes.PART.equals(node.getType())) {
                return PartNodes.brief(node.getParams(), name(graph), graph);
            }
        }
        throw new IllegalArgumentException("the graph has no part output");
    }

    /**
     * Read a graph, all of it: a part made without what couldn't be read would be wrong.
     *
     * @param library The node types.
     * @param graph The graph's file.
     * @return The graph.
     * @throws IOException If the file can't be read.
     * @throws IllegalArgumentException If the file isn't a graph, or part of it can't be read.
     */
    private static Graph read(ModelLibrary library, Path graph) throws IOException {
        final ModelGraphFile.Read read =
                ModelGraphFile.read(library, Files.readString(graph, StandardCharsets.UTF_8));
        if (!read.problems().isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", read.problems()));
        }
        return read.graph();
    }

    /**
     * A graph's name: its file name without the graph suffix.
     *
     * @param graph The graph's file.
     * @return The name.
     */
    public static String name(@NonNull Path graph) {
        final String file = graph.getFileName().toString();
        return file.endsWith(ModelGraphFile.SUFFIX)
                ? file.substring(0, file.length() - ModelGraphFile.SUFFIX.length())
                : file;
    }
}
