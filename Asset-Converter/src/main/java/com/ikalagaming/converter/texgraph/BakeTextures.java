package com.ikalagaming.converter.texgraph;

import com.ikalagaming.converter.texture.BuildTextures;

import lombok.NonNull;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import javax.annotation.Nullable;

/**
 * Bakes texture graphs and instances from the command line, without the editor: one file, every
 * graph and instance under a folder, or both, as {@code bin/bakeTextures} runs it. An instance
 * bakes its graph with its values, to its graph's content folder.
 *
 * <pre>
 * bakeTextures [--data &lt;content folder&gt;] &lt;graph or folder&gt;...
 * </pre>
 *
 * Each graph bakes to the content folder its file names, unless {@code --data} gives another. Maps
 * whose pixels wouldn't change are left alone. Exits with 1 if any graph couldn't bake.
 */
public final class BakeTextures {
    /** The option naming the content folder to bake into. */
    private static final String DATA = "--data";

    /** Not made. */
    private BakeTextures() {}

    /**
     * Bake the graphs given.
     *
     * @param args The options and graphs.
     */
    public static void main(String[] args) {
        System.exit(run(List.of(args), System.out, System.err));
    }

    /**
     * Bake the graphs given, reporting to streams.
     *
     * @param args The options and graphs.
     * @param out Gets what was baked.
     * @param err Gets problems.
     * @return The exit code: 0 when every graph baked, 1 otherwise, 2 for bad arguments.
     */
    static int run(@NonNull List<String> args, @NonNull PrintStream out, @NonNull PrintStream err) {
        Path data = null;
        final List<Path> targets = new ArrayList<>();
        for (int i = 0; i < args.size(); ++i) {
            if (DATA.equals(args.get(i)) && i + 1 < args.size()) {
                data = Path.of(args.get(++i));
            } else if (args.get(i).startsWith("-")) {
                return usage(err);
            } else {
                targets.add(Path.of(args.get(i)));
            }
        }
        if (targets.isEmpty()) {
            return usage(err);
        }
        final List<Path> graphs = new ArrayList<>();
        for (Path target : targets) {
            if (Files.isDirectory(target)) {
                try (Stream<Path> files = Files.walk(target)) {
                    // Subgraphs are placed in graphs, not baked on their own
                    files.filter(
                                    f ->
                                            f.toString().endsWith(TextureGraph.SUFFIX)
                                                            && !SubgraphNodes.isSubgraph(f)
                                                    || f.toString()
                                                            .endsWith(TextureInstance.SUFFIX))
                            .sorted()
                            .forEach(graphs::add);
                } catch (IOException e) {
                    err.println("Can't list " + target + ": " + e.getMessage());
                    return 1;
                }
            } else if (Files.isRegularFile(target)) {
                graphs.add(target);
            } else {
                err.println("There is no graph or folder at " + target);
                return 1;
            }
        }
        int failed = 0;
        int written = 0;
        int unchanged = 0;
        for (Path file : graphs) {
            final Path absolute = file.toAbsolutePath().normalize();
            final Baker.Result result =
                    absolute.toString().endsWith(TextureInstance.SUFFIX)
                            ? TextureInstance.bake(absolute, data)
                            : bakeGraph(absolute, data);
            if (!result.ok()) {
                err.println(file + ": " + String.join("; ", result.problems()));
                ++failed;
                continue;
            }
            for (Path map : result.written()) {
                out.println("Wrote " + map);
            }
            warnLeftOver(file, result, out);
            written += result.written().size();
            unchanged += result.unchanged().size();
        }
        out.println(
                "Baked "
                        + (graphs.size() - failed)
                        + " of "
                        + graphs.size()
                        + " graphs: "
                        + written
                        + " maps written, "
                        + unchanged
                        + " unchanged");
        return failed == 0 ? 0 : 1;
    }

    /** Bake a graph file, into the content folder it names or the one given. */
    private static Baker.Result bakeGraph(Path file, @Nullable Path data) {
        final List<String> problems = new ArrayList<>();
        try {
            final TextureGraph graph = TextureGraph.readWhole(file, problems);
            if (graph != null) {
                return Baker.bake(graph, new Evaluator(graph.getLibrary()), file.getParent(), data);
            }
        } catch (RuntimeException e) {
            problems.add(e.getMessage());
        }
        return new Baker.Result(List.of(), List.of(), problems);
    }

    /**
     * Warn of maps that ship with a texture though its graph doesn't make them.
     *
     * @param file The graph or instance.
     * @param result What its bake did.
     * @param out Where.
     */
    private static void warnLeftOver(Path file, Baker.Result result, PrintStream out) {
        for (String leftOver : BuildTextures.leftOver(result)) {
            out.println(BuildTextures.WARNING + file + ": " + leftOver);
        }
    }

    /**
     * Print how to use it.
     *
     * @param err Where.
     * @return The exit code for bad arguments.
     */
    private static int usage(PrintStream err) {
        err.println("Usage: bakeTextures [--data <content folder>] <graph or folder>...");
        err.println(
                "Bakes *" + TextureGraph.SUFFIX + " texture graphs to the maps the game reads.");
        return 2;
    }
}
