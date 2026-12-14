package com.ikalagaming.converter.modelgraph;

import com.ikalagaming.converter.modelgraph.export.PartExport;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;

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
 * buildParts &lt;graph&gt;...
 * </pre>
 *
 * <p>Exits with 0 when every part built, 1 if any failed, and 2 for bad arguments.
 */
public final class BuildParts {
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
        if (args.isEmpty()) {
            err.println("Usage: buildParts <graph.modelgraph.yml>...");
            return 2;
        }
        final ModelLibrary library = new ModelLibrary();
        boolean failed = false;
        for (String arg : args) {
            final Path graph = Path.of(arg).toAbsolutePath().normalize();
            try {
                final Path made = build(library, graph);
                out.println("Built " + made);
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
     */
    public static Path build(@NonNull ModelLibrary library, @NonNull Path graph)
            throws IOException {
        final ModelGraphFile.Read read =
                ModelGraphFile.read(library, Files.readString(graph, StandardCharsets.UTF_8));
        final ModelEvaluator evaluator = new ModelEvaluator(library);
        evaluator.setFolder(graph.getParent());
        final ModelEvaluator.PartModel part = evaluator.part(read.graph());
        final String name = name(graph);
        final Path file = graph.resolveSibling(name + GLB);
        Files.write(file, PartExport.glb(part, name));
        return file;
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
