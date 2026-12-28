package com.ikalagaming.converter.texture;

import com.ikalagaming.converter.texgraph.Albedo;
import com.ikalagaming.converter.texgraph.Baker;
import com.ikalagaming.converter.texgraph.Evaluator;
import com.ikalagaming.converter.texgraph.SubgraphNodes;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureInstance;
import com.ikalagaming.converter.texgraph.TextureLibraries;

import lombok.NonNull;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Builds a game's textures from their sources, as {@code bin/buildTextures} runs it: every texture
 * graph and instance under a folder of sources bakes its PNG maps (beside itself, by its maps
 * setting; an instance by its graph's), then every texture's PNG maps there, baked or painted,
 * become one {@code .ika} in the shipped folder with the same layout. Files whose pixels wouldn't
 * change are left alone, so running it again changes only what an edit changed.
 *
 * <pre>
 * buildTextures &lt;sources&gt; &lt;shipped&gt; [--uses &lt;shared parameter file&gt;] [--report]
 * </pre>
 *
 * A graph that sets an {@code albedo} gets a warning when its base color's average, in linear
 * light, is off it; {@code --report} also prints every baked base color's average. A map an earlier
 * bake wrote but the graph no longer makes gets a warning too, since it still ships; it is never
 * deleted, as someone may have painted over it.
 *
 * <p>With {@code --uses}, only graphs reading that shared parameter file bake, but every texture is
 * still converted. The baked maps are listed in a {@code .gitignore} beside them, as build output,
 * so painted PNGs in the same folder stay tracked. Exits with 1 if anything failed.
 */
public final class BuildTextures {
    /** The option limiting the bake to graphs reading a shared parameter file. */
    private static final String USES = "--uses";

    /** The option printing each baked base color's average. */
    private static final String REPORT = "--report";

    /** The start of the line for each map baked; its path follows it. */
    public static final String BAKED = "Baked ";

    /** The start of a warning line. */
    public static final String WARNING = "Warning: ";

    /** Not made. */
    private BuildTextures() {}

    /**
     * Build the textures.
     *
     * @param args The folders and options.
     */
    public static void main(String[] args) {
        System.exit(run(List.of(args), System.out, System.err));
    }

    /**
     * Build the textures, reporting to streams.
     *
     * @param args The folders and options.
     * @param out Gets what was done.
     * @param err Gets problems.
     * @return 0 when everything built, 1 otherwise, 2 for bad arguments.
     */
    static int run(@NonNull List<String> args, @NonNull PrintStream out, @NonNull PrintStream err) {
        Path uses = null;
        boolean report = false;
        final List<Path> folders = new ArrayList<>();
        for (int i = 0; i < args.size(); ++i) {
            if (USES.equals(args.get(i)) && i + 1 < args.size()) {
                uses = Path.of(args.get(++i)).toAbsolutePath().normalize();
            } else if (REPORT.equals(args.get(i))) {
                report = true;
            } else if (args.get(i).startsWith("-")) {
                return usage(err);
            } else {
                folders.add(Path.of(args.get(i)));
            }
        }
        if (folders.size() != 2 || !Files.isDirectory(folders.get(0))) {
            return usage(err);
        }
        final Path sources = folders.get(0).toAbsolutePath().normalize();
        final Path shipped = folders.get(1).toAbsolutePath().normalize();
        final List<Path> bakedMaps = new ArrayList<>();
        int failed = 0;
        int baked = 0;
        int written = 0;
        int unchanged = 0;
        final List<Path> graphs;
        final List<Path> instances;
        try (Stream<Path> files = Files.walk(sources)) {
            final List<Path> all = files.sorted().toList();
            // Subgraphs are placed in graphs, not baked on their own
            graphs =
                    all.stream()
                            .filter(f -> f.toString().endsWith(TextureGraph.SUFFIX))
                            .filter(f -> !SubgraphNodes.isSubgraph(f))
                            .toList();
            instances =
                    all.stream()
                            .filter(f -> f.toString().endsWith(TextureInstance.SUFFIX))
                            .toList();
        } catch (IOException e) {
            err.println("Can't list " + sources + ": " + e.getMessage());
            return 1;
        }
        final java.util.Set<Path> bakedGraphs = new java.util.HashSet<>();
        for (Path file : graphs) {
            // A library each, as subgraphs are named by paths relative to each graph
            final TextureGraph graph = new TextureGraph(TextureLibraries.standard());
            try {
                final List<String> problems = graph.read(Files.readString(file), file.getParent());
                if (!problems.isEmpty()) {
                    err.println(file + ": " + String.join("; ", problems));
                    ++failed;
                    continue;
                }
            } catch (IOException | RuntimeException e) {
                err.println(file + ": " + e.getMessage());
                ++failed;
                continue;
            }
            if (uses != null && !reads(graph, file.getParent(), uses)) {
                continue;
            }
            final Baker.Result result =
                    Baker.bake(graph, new Evaluator(graph.getLibrary()), file.getParent(), null);
            if (!result.ok()) {
                err.println(file + ": " + String.join("; ", result.problems()));
                ++failed;
                continue;
            }
            ++baked;
            bakedGraphs.add(file.toAbsolutePath().normalize());
            written += result.written().size();
            unchanged += result.unchanged().size();
            for (Path map : result.written()) {
                out.println(BAKED + sources.relativize(map));
            }
            bakedMaps.addAll(result.written());
            bakedMaps.addAll(result.unchanged());
            warnLeftOver(file, result, sources, out);
            albedo(
                    file,
                    result,
                    graph.getAlbedo(),
                    graph.getAlbedoTolerance(),
                    report,
                    sources,
                    out);
        }
        for (Path file : instances) {
            // With --uses, those whose graph baked
            if (uses != null) {
                final TextureInstance.Chain chain = TextureInstance.chain(file);
                if (chain.graph() == null || !bakedGraphs.contains(chain.graph())) {
                    continue;
                }
            }
            final Baker.Result result = TextureInstance.bake(file);
            if (!result.ok()) {
                err.println(file + ": " + String.join("; ", result.problems()));
                ++failed;
                continue;
            }
            ++baked;
            written += result.written().size();
            unchanged += result.unchanged().size();
            for (Path map : result.written()) {
                out.println(BAKED + sources.relativize(map));
            }
            bakedMaps.addAll(result.written());
            bakedMaps.addAll(result.unchanged());
            warnLeftOver(file, result, sources, out);
            albedo(file, result, null, null, report, sources, out);
        }
        try {
            ignoreBaked(bakedMaps);
        } catch (IOException e) {
            err.println("Can't list the baked maps to ignore: " + e.getMessage());
            ++failed;
        }
        int converted = 0;
        int kept = 0;
        try {
            for (TextureConvert.Converted texture :
                    TextureConvert.convertAll(
                            sources, shipped, com.ikalagaming.converter.AssetConvert.version())) {
                if (texture.written()) {
                    ++converted;
                    out.println("Wrote " + shipped.relativize(texture.target()));
                } else {
                    ++kept;
                }
            }
        } catch (IOException e) {
            err.println(e.getMessage());
            ++failed;
        }
        out.println(
                BAKED
                        + baked
                        + " graphs ("
                        + written
                        + " maps written, "
                        + unchanged
                        + " unchanged); "
                        + converted
                        + " textures written, "
                        + kept
                        + " unchanged"
                        + (failed == 0 ? "" : "; " + failed + " failed"));
        return failed == 0 ? 0 : 1;
    }

    /**
     * Report a baked base color's average, and warn when it is off the graph's albedo.
     *
     * @param file The graph or instance.
     * @param result What its bake wrote or left.
     * @param target The albedo its average should match, or null.
     * @param tolerance How far off it may be, or null for the usual.
     * @param report Whether to print the average even without a target.
     * @param sources The sources folder, for shorter names.
     * @param out Where to print.
     */
    @SuppressWarnings("java:S107") // A report line needs all of these
    private static void albedo(
            @NonNull Path file,
            @NonNull Baker.Result result,
            float[] target,
            Float tolerance,
            boolean report,
            @NonNull Path sources,
            @NonNull PrintStream out) {
        if (target == null && !report) {
            return;
        }
        final Path color = colorMap(result);
        final String name = sources.relativize(file.toAbsolutePath().normalize()).toString();
        if (color == null) {
            if (target != null) {
                out.println(WARNING + name + " sets an albedo but bakes no base color");
            }
            return;
        }
        final Albedo.Average average;
        try {
            average = Albedo.of(color);
        } catch (IOException e) {
            out.println("Warning: can't measure " + color + ": " + e.getMessage());
            return;
        }
        if (average == null) {
            out.println((report ? "Albedo " : WARNING) + name + ": no opaque pixels");
            return;
        }
        final String problem = target == null ? null : Albedo.check(average, target, tolerance);
        if (problem != null) {
            out.println(WARNING + name + ": " + problem);
        } else if (report) {
            out.println("Albedo " + name + ": " + average + (target == null ? "" : ", on target"));
        }
    }

    /**
     * The base color map among a bake's files: the one with no map suffix.
     *
     * @param result The bake.
     * @return The map, or null if it baked none.
     */
    private static Path colorMap(@NonNull Baker.Result result) {
        final List<Path> all = new ArrayList<>(result.written());
        all.addAll(result.unchanged());
        for (Path map : all) {
            final String fileName = map.getFileName().toString();
            // Maps are <name>.png and <name>.<kind>.png
            if (fileName.endsWith(".png")
                    && fileName.indexOf('.') == fileName.length() - ".png".length()) {
                return map;
            }
        }
        return null;
    }

    /** The file listing the maps baked to its folder. */
    private static final String IGNORE = ".gitignore";

    /** What heads a {@code .gitignore} this keeps, so a hand-written one is never touched. */
    static final String IGNORE_HEADER =
            "# Maps baked from texture graphs by bin/buildTextures, which keeps this list;"
                    + " painted PNGs aren't listed";

    /**
     * List baked maps in a {@code .gitignore} in each folder they were baked to, as build output,
     * so painted PNGs beside them stay tracked. Names already listed stay, as a partial build
     * ({@code --uses}) bakes only some graphs. A {@code .gitignore} this didn't write is left
     * alone.
     *
     * @param maps The maps baked, or left as they were, this run.
     * @throws IOException If a list can't be read or written.
     */
    public static void ignoreBaked(@NonNull List<Path> maps) throws IOException {
        final java.util.Map<Path, java.util.SortedSet<String>> byFolder = new java.util.TreeMap<>();
        for (Path map : maps) {
            final Path absolute = map.toAbsolutePath().normalize();
            byFolder.computeIfAbsent(absolute.getParent(), f -> new java.util.TreeSet<>())
                    .add(absolute.getFileName().toString());
        }
        for (java.util.Map.Entry<Path, java.util.SortedSet<String>> folder : byFolder.entrySet()) {
            final Path ignore = folder.getKey().resolve(IGNORE);
            final java.util.SortedSet<String> names = folder.getValue();
            String old = "";
            if (Files.isRegularFile(ignore)) {
                old = Files.readString(ignore).replace("\r\n", "\n");
                if (!old.startsWith(IGNORE_HEADER)) {
                    continue;
                }
                names.addAll(listed(old));
            }
            final String text = IGNORE_HEADER + "\n" + String.join("\n", names) + "\n";
            if (!text.equals(old)) {
                Files.writeString(ignore, text);
            }
        }
    }

    /**
     * The maps a {@code .gitignore} lists.
     *
     * @param text Its text.
     * @return Their file names.
     */
    private static List<String> listed(String text) {
        return text.lines()
                .filter(line -> !line.isBlank() && !line.startsWith("#"))
                .map(String::trim)
                .toList();
    }

    /**
     * What to tell people about the maps that ship with a texture though its graph doesn't make
     * them. The list {@link #ignoreBaked} keeps says which of them were baked once; those it leaves
     * out are painted, which is fine. In a folder without a list there is no telling, so all of
     * them are named. Ask before {@link #ignoreBaked} makes the list for this bake.
     *
     * @param result The bake.
     * @return A warning for each map, or none.
     */
    public static List<String> leftOver(@NonNull Baker.Result result) {
        final List<String> warnings = new ArrayList<>();
        for (Path map : result.unmade()) {
            final String name = map.getFileName().toString();
            final Path ignore = map.resolveSibling(IGNORE);
            String text = "";
            try {
                text = Files.isRegularFile(ignore) ? Files.readString(ignore) : "";
            } catch (IOException e) {
                // As good as no list
            }
            if (!text.startsWith(IGNORE_HEADER)) {
                warnings.add(
                        name
                                + " ships but the graph doesn't make it; delete it unless it is"
                                + " painted");
            } else if (listed(text).contains(name)) {
                warnings.add(
                        name
                                + " was baked before and still ships, but the graph no longer makes"
                                + " it; delete it, or if it is painted now, take it out of "
                                + IGNORE);
            }
        }
        return warnings;
    }

    /**
     * Warn of maps that ship with a texture though its graph doesn't make them.
     *
     * @param file The graph or instance.
     * @param result What its bake did.
     * @param sources The sources folder, for shorter names.
     * @param out Where to print.
     */
    private static void warnLeftOver(
            Path file, Baker.Result result, Path sources, PrintStream out) {
        for (String leftOver : leftOver(result)) {
            out.println(WARNING + sources.relativize(file) + ": " + leftOver);
        }
    }

    /**
     * Whether a graph reads a shared parameter file.
     *
     * @param graph The graph.
     * @param folder Its file's folder.
     * @param shared The shared file, absolute.
     * @return True if one of its shared files is that file.
     */
    static boolean reads(TextureGraph graph, Path folder, Path shared) {
        for (String name : graph.getShared()) {
            if (folder.resolve(name).toAbsolutePath().normalize().equals(shared)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Print how to use it.
     *
     * @param err Where.
     * @return The exit code for bad arguments.
     */
    private static int usage(PrintStream err) {
        err.println(
                "Usage: buildTextures <sources> <shipped> [--uses <shared parameter file>]"
                        + " [--report]");
        err.println(
                "Bakes every *"
                        + TextureGraph.SUFFIX
                        + " under <sources>, then turns every texture's PNG maps there into a"
                        + " .ika under <shipped>. --report prints each base color's average in"
                        + " linear light; graphs with an albedo warn when they are off it.");
        return 2;
    }
}
