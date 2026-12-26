package com.ikalagaming.factory.world.gen.debug;

import com.ikalagaming.factory.registry.DefinitionLoader;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.gen.BiomeSelector;
import com.ikalagaming.factory.world.gen.Locator;
import com.ikalagaming.factory.world.gen.Settlements;
import com.ikalagaming.factory.world.gen.Stage;
import com.ikalagaming.factory.world.gen.data.Diagnostic;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;

import lombok.NonNull;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.imageio.ImageIO;

/**
 * The world generation command line tools: {@code check}, {@code render}, {@code hash}, {@code
 * trace}, {@code biome}, {@code bounds}, {@code structures}, {@code roads} and {@code locate}. Runs
 * from the Gradle {@code worldgen} task, and from the {@code worldgen} console command while the
 * game or editor is running. Both run the same code the game generates with.
 */
public final class WorldgenTool {

    /** What the commands print when used wrongly. */
    private static final String USAGE =
            """
            Usage: worldgen <command> [options]
              Every command that takes --world also takes --settlements none|sparse|normal|dense.
              check <dataFolder>...
                  Check data for errors. Exits non-zero if there are any. Blocks are checked
                  against the blocks the data folders define, when they define any.
              render --data <folder> [--data ...] --world <id> --target <target> --out <file.png>
                  [--seed N] [--plane xz|xy|zy] [--origin x,y,z] [--size w,h] [--scale blocks]
                  [--colormap diverging|sequential|categorical] [--channel name] [--range r]
                  [--stage stage] [--palette file]
                  Write an image of a slice. The target is a noise, density or parameter ID,
                  id#path for a node in a file, "biome" for the biome map, "blocks" for blocks
                  or "surface" for the ground seen from above, looking down from the origin's y.
              hash --data <folder> --world <id> --chunks x,y,z;x,y,z [--seed N] [--stage stage]
                  Print each chunk's content hash.
              trace --data <folder> --world <id> --target <target> --at x,y,z [--seed N]
                  Print every node's value at a point.
              biome --data <folder> --world <id> --at x,y,z [--seed N]
                  Print the parameters at a point and how well each biome fits.
              bounds --data <folder> --world <id> --target <target> --box x0,y0,z0,x1,y1,z1
                  Print every node's range over a box, to see why a region is or isn't skipped.
              structures --data <folder> --world <id> --area x0,z0,x1,z1 [--seed N]
                  Print what each structure set's cells over an area hold: the structure and
                  where it stands, or why there is none.
              roads --data <folder> --world <id> --area x0,z0,x1,z1 [--seed N] [--every blocks]
                  Print every road with an end in an area: its ends, length and steepest
                  grade and points along it, or why it isn't built, and the time each took.
              locate --data <folder> --world <id> (--biome <id|#tag> | --structure <id|#tag>)
                  [--at x,y,z] [--radius blocks] [--seed N]
                  Find the nearest biome or structure, as /locate does, and time the search.
              batch <file>
                  Run each line of a file as a command, in one run so the start-up cost is paid
                  once. Blank lines and lines starting with # are skipped; quote arguments with
                  spaces in double quotes. Stops at the first command that fails.""";

    /** The radix of palette colors. */
    private static final int HEX = 16;

    /** The default seed for tools. */
    private static final long DEFAULT_SEED = 0;

    /** How many numbers an image size has. */
    private static final int IMAGE_AXES = 2;

    /** How many numbers an area is: two corners' x and z. */
    private static final int AREA_NUMBERS = 4;

    /** The default image size, in pixels. */
    private static final int DEFAULT_SIZE = 256;

    /** The option naming the density function or category to look at. */
    public static final String OPTION_TARGET = "target";

    /** The default point, the origin. */
    public static final String DEFAULT_POINT = "0,0,0";

    /**
     * Run from the command line.
     *
     * @param args The arguments.
     */
    public static void main(String[] args) {
        System.exit(run(Arrays.asList(args), System.out));
    }

    /**
     * Run a command.
     *
     * @param args The command and its options.
     * @param out Where to print.
     * @return The exit code: 0 for success.
     */
    public static int run(@NonNull List<String> args, @NonNull PrintStream out) {
        return run(args, out, List.of());
    }

    /**
     * Run a command, with a data folder to use when none is given, like the plugin's own.
     *
     * @param args The command and its options.
     * @param out Where to print.
     * @param defaultFolders The content folders used when the command names none; empty for none.
     * @return The exit code: 0 for success.
     */
    public static int run(
            @NonNull List<String> args,
            @NonNull PrintStream out,
            @NonNull List<Path> defaultFolders) {
        if (args.isEmpty()) {
            out.println(USAGE);
            return 1;
        }
        if ("batch".equals(args.getFirst())) {
            return batch(args, out, defaultFolders);
        }
        final Options options;
        try {
            options = new Options(args.subList(1, args.size()), defaultFolders);
        } catch (IllegalArgumentException e) {
            out.println(e.getMessage());
            out.println(USAGE);
            return 1;
        }
        try {
            return switch (args.getFirst()) {
                case "check" -> check(options, out);
                case "render" -> render(options, out);
                case "hash" -> hash(options, out);
                case "trace" -> trace(options, out);
                case "biome" -> biome(options, out);
                case "bounds" -> bounds(options, out);
                case "structures" -> structures(options, out);
                case "roads" -> roads(options, out);
                case "locate" -> locate(options, out);
                default -> {
                    out.println(USAGE);
                    yield 1;
                }
            };
        } catch (IllegalArgumentException | IOException e) {
            out.println(e.getMessage());
            return 1;
        }
    }

    /** Parsed command line options: positional arguments and repeatable {@code --name value}s. */
    private static final class Options {
        /** Arguments not attached to an option. */
        private final List<String> positional = new ArrayList<>();

        /** Each option's values. */
        private final Map<String, List<String>> named = new HashMap<>();

        /** The data folder used when none is given, or null. */
        private final List<Path> defaultFolders;

        /**
         * Parse options.
         *
         * @param args The arguments after the command.
         * @param defaultFolders The content folders used when none is given; empty for none.
         */
        Options(@NonNull List<String> args, @NonNull List<Path> defaultFolders) {
            this.defaultFolders = List.copyOf(defaultFolders);
            for (int i = 0; i < args.size(); ++i) {
                final String arg = args.get(i);
                if (arg.startsWith("--")) {
                    if (i + 1 >= args.size()) {
                        throw new IllegalArgumentException("Missing a value for " + arg);
                    }
                    named.computeIfAbsent(arg.substring(2), k -> new ArrayList<>())
                            .add(args.get(++i));
                } else {
                    positional.add(arg);
                }
            }
        }

        /**
         * An option's value.
         *
         * @param name The option.
         * @param fallback The value if it isn't given, or null if it is required.
         * @return The value.
         */
        String get(@NonNull String name, String fallback) {
            final List<String> values = named.get(name);
            if (values == null || values.isEmpty()) {
                if (fallback == null) {
                    throw new IllegalArgumentException("--" + name + " is required");
                }
                return fallback;
            }
            return values.getLast();
        }

        /**
         * Every value of a repeatable option.
         *
         * @param name The option.
         * @return The values.
         */
        List<String> all(@NonNull String name) {
            return named.getOrDefault(name, List.of());
        }

        /**
         * Numbers separated by commas.
         *
         * @param name The option.
         * @param count How many.
         * @param fallback The value if it isn't given.
         * @return The numbers.
         */
        double[] numbers(@NonNull String name, int count, @NonNull String fallback) {
            final String[] parts = get(name, fallback).split(",");
            if (parts.length != count) {
                throw new IllegalArgumentException(
                        "--" + name + " needs " + count + " comma separated numbers");
            }
            double[] result = new double[count];
            for (int i = 0; i < count; ++i) {
                result[i] = Double.parseDouble(parts[i].trim());
            }
            return result;
        }

        /**
         * The data folders.
         *
         * @return The {@code --data} folders, or the positional arguments.
         */
        List<Path> dataFolders() {
            final List<String> folders = all("data").isEmpty() ? positional : all("data");
            if (folders.isEmpty() && !defaultFolders.isEmpty()) {
                return defaultFolders;
            }
            if (folders.isEmpty()) {
                throw new IllegalArgumentException("Give at least one data folder");
            }
            return folders.stream().map(Path::of).toList();
        }

        /**
         * The world seed.
         *
         * @return The {@code --seed}, or the default.
         */
        long seed() {
            return Long.parseLong(get("seed", Long.toString(DEFAULT_SEED)));
        }

        /**
         * How settled the world is.
         *
         * @return The {@code --settlements}, or normal.
         */
        Settlements settlements() {
            final String name = get("settlements", Settlements.NORMAL.getId());
            final Settlements level = Settlements.named(name, Settlements.NORMAL);
            if (!level.getId().equals(name)) {
                throw new IllegalArgumentException(
                        "--settlements is none, sparse, normal or dense, not " + name);
            }
            return level;
        }

        /**
         * The blocks the data folders define.
         *
         * @return The block IDs, or null if no folder defines blocks, to only check their format.
         */
        Set<String> blocks() {
            final Set<String> ids = DefinitionLoader.blockIds(dataFolders());
            return ids.isEmpty() ? null : ids;
        }

        /**
         * The stage to generate to.
         *
         * @return The {@code --stage}, or every built stage.
         */
        Stage stage() {
            return Stage.valueOf(get("stage", Stage.FEATURES.name()).toUpperCase(Locale.ROOT));
        }
    }

    /**
     * Check data for errors.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 if there are no errors.
     */
    private static int check(@NonNull Options options, @NonNull PrintStream out) {
        WorldgenCompiler compiler =
                new WorldgenCompiler(
                        WorldgenData.load(options.dataFolders()), options.seed(), options.blocks());
        compiler.compileAll();
        for (Diagnostic diagnostic : compiler.getDiagnostics()) {
            out.println(diagnostic);
        }
        final long errors =
                compiler.getDiagnostics().stream()
                        .filter(d -> d.severity() == Diagnostic.Severity.ERROR)
                        .count();
        final long warnings = compiler.getDiagnostics().size() - errors;
        out.println(errors + " errors, " + warnings + " warnings");
        return errors == 0 ? 0 : 1;
    }

    /**
     * Load a world type, printing problems.
     *
     * @param options The options.
     * @param out Where to print.
     * @return The debug context.
     */
    private static WorldgenDebug load(@NonNull Options options, @NonNull PrintStream out) {
        final WorldgenDebug.LoadResult result =
                WorldgenDebug.load(
                        options.get("world", null),
                        WorldgenData.load(options.dataFolders()),
                        options.seed(),
                        options.blocks(),
                        options.settlements());
        result.diagnostics().forEach(out::println);
        return result.debug()
                .orElseThrow(() -> new IllegalArgumentException("The world type has errors"));
    }

    /**
     * Write an image of a slice.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 on success.
     * @throws IOException If the image can't be written.
     */
    private static int render(@NonNull Options options, @NonNull PrintStream out)
            throws IOException {
        final WorldgenDebug debug = load(options, out);
        final String target = options.get(OPTION_TARGET, null);
        final WorldgenDebug.Plane plane =
                WorldgenDebug.Plane.valueOf(options.get("plane", "xz").toUpperCase(Locale.ROOT));
        final double[] origin = options.numbers("origin", DensityNode.AXIS_COUNT, DEFAULT_POINT);
        final double[] size =
                options.numbers("size", IMAGE_AXES, DEFAULT_SIZE + "," + DEFAULT_SIZE);
        final int width = (int) size[0];
        final int height = (int) size[1];
        final double scale = Double.parseDouble(options.get("scale", "1"));
        final SliceImages.Request request =
                new SliceImages.Request(
                        target,
                        options.get("channel", "").isEmpty() ? null : options.get("channel", ""),
                        plane,
                        origin,
                        width,
                        height,
                        scale,
                        options.stage());
        final SliceImages.Image drawn =
                SliceImages.render(
                        debug,
                        request,
                        SliceImages.Colormap.of(options.get("colormap", "diverging")),
                        Double.parseDouble(options.get("range", "0")),
                        palette(options.get("palette", "")));
        if (drawn.range() != null) {
            out.println("Values from " + drawn.range().min() + " to " + drawn.range().max());
        }
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, width, height, drawn.rgb(), 0, width);
        final Map<String, Integer> legend = drawn.legend();
        final Path file = Path.of(options.get("out", null));
        ImageIO.write(image, "png", file.toFile());
        legend.forEach((id, color) -> out.printf("%06x %s%n", color, id));
        out.println("Wrote " + file.toAbsolutePath());
        return 0;
    }

    /**
     * Run each line of a file as a command.
     *
     * @param args The command, then the file.
     * @param out Where to print.
     * @param defaultFolders The content folders used when a command names none.
     * @return The exit code: 0 when every command succeeds, else the first failure's.
     */
    private static int batch(
            @NonNull List<String> args,
            @NonNull PrintStream out,
            @NonNull List<Path> defaultFolders) {
        if (args.size() != 2) {
            out.println(USAGE);
            return 1;
        }
        final List<String> lines;
        try {
            lines = Files.readAllLines(Path.of(args.get(1)));
        } catch (IOException e) {
            out.println(e.getMessage());
            return 1;
        }
        for (String line : lines) {
            final String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.charAt(0) == '#') {
                continue;
            }
            final List<String> words;
            try {
                words = words(trimmed);
            } catch (IllegalArgumentException e) {
                out.println(e.getMessage());
                return 1;
            }
            if ("batch".equals(words.getFirst())) {
                out.println("A batch can't run another batch: " + line);
                return 1;
            }
            out.println("> " + trimmed);
            final int code = run(words, out, defaultFolders);
            if (code != 0) {
                return code;
            }
        }
        return 0;
    }

    /**
     * Split a line into words at spaces, keeping text in double quotes together.
     *
     * @param line The line.
     * @return The words, without their quotes.
     */
    static List<String> words(@NonNull String line) {
        final List<String> words = new ArrayList<>();
        final StringBuilder word = new StringBuilder();
        boolean quoted = false;
        boolean started = false;
        for (int i = 0; i < line.length(); ++i) {
            final char c = line.charAt(i);
            if (c == '"') {
                quoted = !quoted;
                started = true;
            } else if (Character.isWhitespace(c) && !quoted) {
                if (started) {
                    words.add(word.toString());
                    word.setLength(0);
                    started = false;
                }
            } else {
                word.append(c);
                started = true;
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("A quote isn't closed: " + line);
        }
        if (started) {
            words.add(word.toString());
        }
        return words;
    }

    /**
     * Read colors for IDs: lines of a hex color and an ID, as {@code render} prints its legend.
     * Blank lines and lines starting with {@code #} are skipped.
     *
     * @param file The file, or empty for none.
     * @return The colors by ID.
     * @throws IOException If the file can't be read.
     */
    private static Map<String, Integer> palette(@NonNull String file) throws IOException {
        final Map<String, Integer> colors = new HashMap<>();
        if (file.isEmpty()) {
            return colors;
        }
        for (String line : Files.readAllLines(Path.of(file))) {
            final String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.charAt(0) == '#') {
                continue;
            }
            final String[] parts = trimmed.split("\\s+", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException(
                        "A palette line is a hex color and an ID: " + line);
            }
            colors.put(parts[1], Integer.parseInt(parts[0], HEX));
        }
        return colors;
    }

    /**
     * Print chunk hashes.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 on success.
     * @throws IOException If a file can't be read.
     */
    private static int hash(@NonNull Options options, @NonNull PrintStream out) throws IOException {
        final WorldgenDebug debug = load(options, out);
        final Stage stage = options.stage();
        for (String spec : options.get("chunks", null).split(";")) {
            final String[] parts = spec.trim().split(",");
            if (parts.length != DensityNode.AXIS_COUNT) {
                throw new IllegalArgumentException("Chunks are x,y,z: " + spec);
            }
            final ChunkPos pos =
                    new ChunkPos(
                            Integer.parseInt(parts[0].trim()),
                            Integer.parseInt(parts[1].trim()),
                            Integer.parseInt(parts[2].trim()));
            final Chunk chunk = debug.generate(pos, stage);
            out.printf("%d %d %d %016x%n", pos.x(), pos.y(), pos.z(), chunk.contentHash());
        }
        return 0;
    }

    /**
     * Print what structure cells hold.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 on success.
     * @throws IOException If a file can't be read.
     */
    private static int structures(@NonNull Options options, @NonNull PrintStream out)
            throws IOException {
        final WorldgenDebug debug = load(options, out);
        final double[] area = options.numbers("area", AREA_NUMBERS, "0,0,512,512");
        final List<String> lines =
                debug.getGenerator()
                        .describeStructures(
                                (long) area[0], (long) area[1], (long) area[2], (long) area[3]);
        if (lines.isEmpty()) {
            out.println("No structure sets in this world type");
        }
        lines.forEach(out::println);
        return 0;
    }

    /**
     * Print the roads with an end in an area.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0.
     * @throws IOException If a file can't be read.
     */
    private static int roads(@NonNull Options options, @NonNull PrintStream out)
            throws IOException {
        final WorldgenDebug debug = load(options, out);
        final double[] area = options.numbers("area", AREA_NUMBERS, "0,0,512,512");
        final List<String> lines =
                debug.getGenerator()
                        .describeRoads(
                                (long) area[0],
                                (long) area[1],
                                (long) area[2],
                                (long) area[3],
                                Integer.parseInt(options.get("every", "256")));
        if (lines.isEmpty()) {
            out.println("No roads with an end in this area");
        }
        lines.forEach(out::println);
        return 0;
    }

    /**
     * Find the nearest biome or structure and time the search.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 if something was found, 1 if not.
     * @throws IOException If a file can't be read.
     */
    private static int locate(@NonNull Options options, @NonNull PrintStream out)
            throws IOException {
        final WorldgenDebug debug = load(options, out);
        final double[] at = options.numbers("at", DensityNode.AXIS_COUNT, DEFAULT_POINT);
        final Locator locator = new Locator(debug.getGenerator());
        final String biome = options.get("biome", "");
        final boolean isBiome = !biome.isEmpty();
        final String query = isBiome ? biome : options.get("structure", null);
        final Set<String> ids = isBiome ? locator.biomeIds(query) : locator.structureIds(query);
        if (ids.isEmpty()) {
            out.println("Nothing in this world type matches " + query);
            return 1;
        }
        final int radius =
                Integer.parseInt(
                        options.get(
                                "radius",
                                String.valueOf(
                                        isBiome
                                                ? Locator.DEFAULT_BIOME_RADIUS
                                                : Locator.DEFAULT_STRUCTURE_RADIUS)));
        final long start = System.nanoTime();
        final Locator.Result result =
                isBiome
                        ? locator.biome(ids, (long) at[0], (long) at[1], (long) at[2], radius)
                        : locator.structure(
                                ids, (long) at[0], (long) at[2], radius, Locator.DEFAULT_MAX_FITS);
        final double millis = (System.nanoTime() - start) / 1e6;
        out.printf(
                "Looked at %d %s in %.1f ms%s%n",
                result.looked(),
                isBiome ? "places" : "cells",
                millis,
                result.cutShort() ? ", then stopped at the limit" : "");
        if (result.found().isEmpty()) {
            out.println("Found none of " + ids + " within " + radius + " blocks");
            return 1;
        }
        final Locator.Found found = result.found().get();
        out.printf(
                "%s at %d %d %d, %.0f blocks away%n",
                found.id(), found.x(), found.y(), found.z(), found.distance());
        return 0;
    }

    /**
     * Print a trace.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 on success.
     * @throws IOException If a file can't be read.
     */
    private static int trace(@NonNull Options options, @NonNull PrintStream out)
            throws IOException {
        final WorldgenDebug debug = load(options, out);
        final double[] at = options.numbers("at", DensityNode.AXIS_COUNT, DEFAULT_POINT);
        printTrace(debug.trace(options.get(OPTION_TARGET, null), at[0], at[1], at[2]), "", out);
        return 0;
    }

    /**
     * Print a trace tree, indented.
     *
     * @param trace The tree.
     * @param indent The indent for this level.
     * @param out Where to print.
     */
    private static void printTrace(
            @NonNull WorldgenDebug.Trace trace, @NonNull String indent, @NonNull PrintStream out) {
        out.printf(
                "%s%s = %s   [%s, %s]   %s%n",
                indent,
                trace.type(),
                Double.isNaN(trace.value()) ? "(sampled on a lattice)" : trace.value(),
                trace.bounds().min(),
                trace.bounds().max(),
                trace.origin() == null ? "" : trace.origin());
        for (WorldgenDebug.Trace child : trace.children()) {
            printTrace(child, indent + "  ", out);
        }
    }

    /**
     * Print why a point has its biome.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 on success.
     * @throws IOException If a file can't be read.
     */
    private static int biome(@NonNull Options options, @NonNull PrintStream out)
            throws IOException {
        final WorldgenDebug debug = load(options, out);
        final double[] at = options.numbers("at", DensityNode.AXIS_COUNT, DEFAULT_POINT);
        final WorldgenDebug.BiomeReport report = debug.biomeAt(at[0], at[1], at[2]);
        report.parameters().forEach((id, value) -> out.printf("%s = %.4f%n", id, value));
        out.println("Chosen: " + report.chosen());
        for (BiomeSelector.Candidate candidate : report.ranked()) {
            out.printf(
                    "  %-40s %s distance %.4f width %.4f weight %s%n",
                    candidate.biome().id(),
                    candidate.contains() ? "fits   " : "outside",
                    candidate.distance(),
                    candidate.width(),
                    candidate.biome().weight());
        }
        return 0;
    }

    /**
     * Print every node's range over a box.
     *
     * @param options The options.
     * @param out Where to print.
     * @return 0 on success.
     * @throws IOException If a file can't be read.
     */
    private static int bounds(@NonNull Options options, @NonNull PrintStream out)
            throws IOException {
        final WorldgenDebug debug = load(options, out);
        final double[] corners =
                options.numbers("box", 2 * DensityNode.AXIS_COUNT, "0,0,0,16,16,16");
        final Box box =
                new Box(corners[0], corners[1], corners[2], corners[3], corners[4], corners[5]);
        printBounds(debug.bounds(options.get(OPTION_TARGET, null), box), "", out);
        return 0;
    }

    /**
     * Print a bounds tree, indented.
     *
     * @param bounds The tree.
     * @param indent The indent for this level.
     * @param out Where to print.
     */
    private static void printBounds(
            @NonNull WorldgenDebug.Bounds bounds,
            @NonNull String indent,
            @NonNull PrintStream out) {
        final String verdict =
                bounds.bounds().min() > 0
                        ? "certainly solid"
                        : bounds.bounds().max() <= 0 ? "certainly air" : "mixed";
        out.printf(
                "%s%s [%s, %s] %s   %s%n",
                indent,
                bounds.type(),
                bounds.bounds().min(),
                bounds.bounds().max(),
                verdict,
                bounds.origin() == null ? "" : bounds.origin());
        for (WorldgenDebug.Bounds child : bounds.children()) {
            printBounds(child, indent + "  ", out);
        }
    }

    private WorldgenTool() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
