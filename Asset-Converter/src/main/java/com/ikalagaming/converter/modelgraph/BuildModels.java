package com.ikalagaming.converter.modelgraph;

import com.ikalagaming.converter.AssetConvert;
import com.ikalagaming.converter.modelgraph.export.ModelExport;
import com.ikalagaming.converter.modelgraph.grid.Bounds;
import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.mesh.ModelMesher;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.AssetMetadata;
import com.ikalagaming.graphics.asset.Section;
import com.ikalagaming.graphics.asset.SectionTag;
import com.ikalagaming.graphics.asset.SlotSection;

import lombok.NonNull;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Builds block meshes from model recipes, as {@code bin/buildModels} and the editor's {@code
 * buildModels} task run it: every recipe ({@code *.model.yml}) or model graph saved by the node
 * editor ({@code *.modelgraph.yml}) under a folder of recipes makes one {@code .ika} per variant in
 * the shipped folder, at the same relative place. A file whose mesh and slots wouldn't change is
 * left alone, even if the converter's version did, so building again changes only what an edit
 * changed.
 *
 * <pre>
 * buildModels [--check] [--budget triangles] [--preview folder [--preview-size pixels]]
 *     &lt;recipes&gt; &lt;shipped&gt; [recipe names]
 * </pre>
 *
 * <p>With {@code --preview}, each mesh built is also drawn to {@code <name>.png} in that folder, at
 * the recipe's relative place, with each slot's {@code preview} pick; see {@link ModelPreview}.
 *
 * <p>Recipes may include files of shared parts ({@code *.parts.yml}) named relative to themselves.
 * A mesh with more triangles than its recipe's budget, or else {@code --budget}, builds with a
 * warning naming the parts that cost the most.
 *
 * <p>With names, only those recipes build, by file name without {@code .model.yml}. With {@code
 * --check}, nothing is written, and files that are missing or out of date are listed. Problems are
 * reported as {@code file:line: part name: what is wrong}. Exits with 0 when everything built (or,
 * checking, is up to date), 1 otherwise, and 2 for bad arguments.
 */
public final class BuildModels {
    /** The option that checks rather than writes. */
    public static final String CHECK = "--check";

    /** The option setting the triangle budget for recipes that set none. */
    public static final String BUDGET = "--budget";

    /** The option naming a folder to draw each mesh's picture in. */
    public static final String PREVIEW = "--preview";

    /** The option setting the pictures' size. */
    public static final String PREVIEW_SIZE = "--preview-size";

    /** The triangle budget for recipes that set none and runs that give none. */
    public static final int DEFAULT_BUDGET = 2000;

    /** How many of the costliest parts a budget warning names. */
    private static final int COSTLIEST = 3;

    /** The start of a warning line in a model's report. */
    public static final String WARNING = "  warning: ";

    /** The suffix of shipped meshes. */
    public static final String MESH_SUFFIX = ".ika";

    /** Not made. */
    private BuildModels() {}

    /**
     * What happened to one mesh.
     *
     * @param target The file.
     * @param written Whether it was written, or with {@code --check}, whether it is out of date.
     */
    private record Outcome(@NonNull Path target, boolean written) {}

    /**
     * Build the models.
     *
     * @param args The folders, options and names.
     */
    public static void main(String[] args) {
        System.exit(run(List.of(args), System.out, System.err));
    }

    /**
     * Build the models, reporting to streams.
     *
     * @param args The folders, options and names.
     * @param out Gets what was done.
     * @param err Gets problems.
     * @return 0 when everything built, 1 otherwise, 2 for bad arguments.
     */
    public static int run(
            @NonNull List<String> args, @NonNull PrintStream out, @NonNull PrintStream err) {
        boolean check = false;
        int budget = DEFAULT_BUDGET;
        Path previews = null;
        int previewSize = ModelPreview.DEFAULT_SIZE;
        final List<String> rest = new ArrayList<>();
        for (int i = 0; i < args.size(); ++i) {
            final String arg = args.get(i);
            if (CHECK.equals(arg)) {
                check = true;
            } else if (PREVIEW.equals(arg) && i + 1 < args.size()) {
                previews = Path.of(args.get(++i)).toAbsolutePath().normalize();
            } else if (PREVIEW_SIZE.equals(arg) && i + 1 < args.size()) {
                try {
                    previewSize = Integer.parseInt(args.get(++i));
                } catch (NumberFormatException e) {
                    return usage(err);
                }
                if (previewSize < 1) {
                    return usage(err);
                }
            } else if (BUDGET.equals(arg) && i + 1 < args.size()) {
                try {
                    budget = Integer.parseInt(args.get(++i));
                } catch (NumberFormatException e) {
                    return usage(err);
                }
            } else if (arg.startsWith("-")) {
                return usage(err);
            } else {
                rest.add(arg);
            }
        }
        if (rest.size() < 2 || !Files.isDirectory(Path.of(rest.get(0)))) {
            return usage(err);
        }
        final Path recipes = Path.of(rest.get(0)).toAbsolutePath().normalize();
        final Path shipped = Path.of(rest.get(1)).toAbsolutePath().normalize();
        final List<String> names = rest.subList(2, rest.size());
        final List<Path> files;
        try (Stream<Path> walk = Files.walk(recipes)) {
            files =
                    walk.filter(BuildModels::isSource)
                            .filter(Files::isRegularFile)
                            .sorted()
                            .toList();
        } catch (IOException e) {
            err.println("Can't list " + recipes + ": " + e.getMessage());
            return 1;
        }
        final ModelLibrary library = new ModelLibrary();
        final String version = AssetConvert.version();
        final Map<Path, Path> madeBy = new HashMap<>();
        int failed = 0;
        int written = 0;
        int unchanged = 0;
        for (Path file : files) {
            final String fileName = file.getFileName().toString();
            final String stem = ModelGraphFile.stem(fileName);
            if (!names.isEmpty() && !names.contains(stem)) {
                continue;
            }
            final Path relative = recipes.relativize(file);
            final Path folder =
                    relative.getParent() == null
                            ? shipped
                            : shipped.resolve(relative.getParent().toString());
            final Path previewFolder =
                    previews == null || relative.getParent() == null
                            ? previews
                            : previews.resolve(relative.getParent().toString());
            final List<Outcome> outcomes;
            try {
                outcomes =
                        build(
                                file,
                                relative,
                                folder,
                                new Settings(
                                        library,
                                        version,
                                        check,
                                        budget,
                                        previewFolder,
                                        previewSize),
                                madeBy,
                                out);
            } catch (Failure e) {
                err.println(e.getMessage());
                ++failed;
                continue;
            } catch (IOException e) {
                err.println(relative + ": " + e.getMessage());
                ++failed;
                continue;
            }
            for (Outcome outcome : outcomes) {
                if (outcome.written()) {
                    ++written;
                    if (check) {
                        err.println("Out of date: " + shipped.relativize(outcome.target()));
                    }
                } else {
                    ++unchanged;
                }
            }
        }
        if (check) {
            out.println(
                    written + " out of date, " + unchanged + " up to date, " + failed + " failed");
            return failed > 0 || written > 0 ? 1 : 0;
        }
        out.println(written + " written, " + unchanged + " unchanged, " + failed + " failed");
        return failed > 0 ? 1 : 0;
    }

    /** A recipe that couldn't be built, with a message ready to show. */
    private static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;

        /**
         * Make the failure.
         *
         * @param message What is wrong, with the file and line.
         */
        Failure(@NonNull String message) {
            super(message);
        }
    }

    /**
     * Whether a file is one the build reads: a text recipe or a model graph.
     *
     * @param file The file.
     * @return True for a recipe or a graph.
     */
    static boolean isSource(@NonNull Path file) {
        final String name = file.getFileName().toString();
        return name.endsWith(RecipeCompiler.SUFFIX) || name.endsWith(ModelGraphFile.SUFFIX);
    }

    /**
     * How a run builds.
     *
     * @param library The node types.
     * @param version The converter's version.
     * @param check Whether to only check.
     * @param budget The triangle budget for recipes that set none.
     * @param previews The folder to draw meshes in, or null for none.
     * @param previewSize The pictures' size, in pixels.
     */
    private record Settings(
            @NonNull ModelLibrary library,
            @NonNull String version,
            boolean check,
            int budget,
            Path previews,
            int previewSize) {}

    /**
     * Build one recipe's meshes.
     *
     * @param file The recipe.
     * @param relative The recipe relative to the recipes folder, for messages.
     * @param folder The folder its meshes go in.
     * @param settings How the run builds.
     * @param madeBy Which recipe made each mesh so far, to catch two making one.
     * @param out Gets the report.
     * @return What happened to each mesh.
     * @throws Failure If the recipe has a problem.
     * @throws IOException If a file can't be read or written.
     */
    private static List<Outcome> build(
            @NonNull Path file,
            @NonNull Path relative,
            @NonNull Path folder,
            @NonNull Settings settings,
            @NonNull Map<Path, Path> madeBy,
            @NonNull PrintStream out)
            throws Failure, IOException {
        final String where = relative.toString().replace('\\', '/');
        final String text = Files.readString(file, StandardCharsets.UTF_8);
        final RecipeCompiler.Compiled compiled;
        try {
            compiled =
                    file.getFileName().toString().endsWith(ModelGraphFile.SUFFIX)
                            ? ModelGraphFile.compile(
                                    settings.library(), text, file.getFileName().toString())
                            : RecipeCompiler.compile(
                                    settings.library(),
                                    text,
                                    file.getFileName().toString(),
                                    name -> {
                                        try {
                                            return Files.readString(
                                                    file.resolveSibling(name),
                                                    StandardCharsets.UTF_8);
                                        } catch (IOException e) {
                                            throw new UncheckedIOException(e);
                                        }
                                    });
        } catch (RecipeCompiler.RecipeException e) {
            throw new Failure(where + ":" + e.line() + ": " + e.getMessage());
        } catch (IllegalArgumentException e) {
            // A model graph that can't be read, which has no lines to name
            throw new Failure(where + ":1: " + e.getMessage());
        }
        final List<ModelEvaluator.Model> models;
        try {
            models =
                    new ModelEvaluator(settings.library())
                            .evaluate(compiled.graph(), compiled.defaultName());
        } catch (ModelEvaluator.NodeFailure e) {
            throw new Failure(locate(where, compiled, compiled.nodeParts().get(e.getNode()), e));
        } catch (GridException e) {
            throw new Failure(locate(where, compiled, null, e));
        }
        final List<Outcome> outcomes = new ArrayList<>();
        final List<String> previewProblems = new ArrayList<>();
        final Map<String, java.awt.image.BufferedImage> pictures =
                settings.previews() == null
                        ? Map.of()
                        : ModelPreview.pictures(
                                file.getParent(), compiled.preview(), previewProblems);
        for (String problem : previewProblems) {
            out.println(where + ": preview " + problem);
        }
        for (ModelEvaluator.Model model : models) {
            final BuiltMesh mesh;
            try {
                mesh = ModelMesher.build(model.parts(), model.slots());
            } catch (GridException e) {
                throw new Failure(locate(where, compiled, null, e));
            }
            final Path target = folder.resolve(model.name() + MESH_SUFFIX);
            final Path other = madeBy.putIfAbsent(target, file);
            if (other != null) {
                throw new Failure(
                        where + ":1: " + model.name() + MESH_SUFFIX + " is also made by " + other);
            }
            final ByteBuffer bytes = ModelExport.encode(mesh, where, settings.version());
            final boolean changed = !same(target, bytes);
            if (changed && !settings.check()) {
                Files.createDirectories(target.getParent());
                try (FileChannel channel =
                        FileChannel.open(
                                target,
                                StandardOpenOption.CREATE,
                                StandardOpenOption.TRUNCATE_EXISTING,
                                StandardOpenOption.WRITE)) {
                    while (bytes.hasRemaining()) {
                        channel.write(bytes);
                    }
                }
            }
            if (!settings.check()) {
                report(
                        out,
                        where,
                        model,
                        mesh,
                        changed,
                        model.budget() > 0 ? model.budget() : settings.budget());
            }
            if (settings.previews() != null && !settings.check()) {
                final Path picture = settings.previews().resolve(model.name() + ".png");
                Files.createDirectories(picture.getParent());
                javax.imageio.ImageIO.write(
                        ModelPreview.draw(
                                mesh,
                                model.parts().getFootprint(),
                                pictures,
                                settings.previewSize()),
                        "png",
                        picture.toFile());
                out.println("  preview " + picture);
            }
            outcomes.add(new Outcome(target, changed));
        }
        return outcomes;
    }

    /**
     * Put the file, line and part on an evaluation problem.
     *
     * @param where The recipe, for the message.
     * @param compiled The compiled recipe.
     * @param part The part whose node failed, or null to find it from the message.
     * @param e The problem.
     * @return The message.
     */
    private static String locate(
            @NonNull String where,
            @NonNull RecipeCompiler.Compiled compiled,
            String part,
            @NonNull RuntimeException e) {
        String message = e.getMessage() == null ? e.toString() : e.getMessage();
        String name = part;
        if (message.startsWith(RecipeCompiler.PART_PREFIX)) {
            final int colon = message.indexOf(": ");
            if (colon > 0) {
                // Copies are named after their part with a suffix, like leg.x or rung.3
                String found = message.substring(RecipeCompiler.PART_PREFIX.length(), colon);
                while (!compiled.partLines().containsKey(found) && found.contains(".")) {
                    found = found.substring(0, found.lastIndexOf('.'));
                }
                if (compiled.partLines().containsKey(found)) {
                    name = found;
                }
            }
        } else if (name != null) {
            message = RecipeCompiler.PART_PREFIX + name + ": " + message;
        }
        final Integer line = name == null ? null : compiled.partLines().get(name);
        return where + ":" + (line == null ? 1 : line) + ": " + message;
    }

    /**
     * Whether a file already holds this mesh: the same sections, besides its metadata, and the same
     * recipe named as its source. The converter's version may differ.
     *
     * @param target The file.
     * @param bytes The new container.
     * @return True if writing would change nothing that matters.
     */
    private static boolean same(@NonNull Path target, @NonNull ByteBuffer bytes) {
        if (!Files.isRegularFile(target)) {
            return false;
        }
        try {
            final AssetFile old = AssetFile.open(target);
            final AssetFile made = AssetFile.read(bytes.duplicate());
            if (!String.valueOf(old.metadata().get(AssetMetadata.SOURCE))
                    .equals(made.metadata().get(AssetMetadata.SOURCE))) {
                return false;
            }
            final List<Section> oldSections = content(old);
            final List<Section> newSections = content(made);
            if (oldSections.size() != newSections.size()) {
                return false;
            }
            for (int i = 0; i < oldSections.size(); ++i) {
                final Section a = oldSections.get(i);
                final Section b = newSections.get(i);
                if (a.tag() != b.tag()
                        || a.version() != b.version()
                        || a.flags() != b.flags()
                        || !a.data().duplicate().rewind().equals(b.data().duplicate().rewind())) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException e) {
            // Unreadable or another kind of file: written over
            return false;
        }
    }

    /**
     * A container's sections besides its metadata.
     *
     * @param file The container.
     * @return The sections, in order.
     */
    private static List<Section> content(@NonNull AssetFile file) {
        return file.sections().stream().filter(s -> s.tag() != SectionTag.META).toList();
    }

    /**
     * Report a mesh: its size, slots, warnings and the collision boxes its hiding parts suggest.
     *
     * @param out The report.
     * @param where The recipe.
     * @param model The model.
     * @param mesh Its mesh.
     * @param changed Whether its file was written.
     * @param budget The triangles it may have before a warning.
     */
    private static void report(
            @NonNull PrintStream out,
            @NonNull String where,
            @NonNull ModelEvaluator.Model model,
            @NonNull BuiltMesh mesh,
            boolean changed,
            int budget) {
        final StringBuilder slots = new StringBuilder();
        for (SlotSection.Slot slot : mesh.slots()) {
            if (!slots.isEmpty()) {
                slots.append(", ");
            }
            slots.append(slot.name()).append(' ').append(slot.triangleCount());
        }
        out.println(
                (changed ? "Wrote " : "Unchanged ")
                        + model.name()
                        + MESH_SUFFIX
                        + " from "
                        + where
                        + ": "
                        + mesh.mesh().getVertexCount()
                        + " vertices, "
                        + mesh.triangles()
                        + " triangles; slots "
                        + slots
                        + "; cells "
                        + model.parts().getFootprint()
                        + "; grid 1/"
                        + Grid.UNITS_PER_METER / mesh.finestStep()
                        + " m");
        if (mesh.offGrid() > 0) {
            out.println(
                    WARNING
                            + mesh.offGrid()
                            + " vertices are off the 1/"
                            + Grid.UNITS_PER_METER / mesh.finestStep()
                            + " m grid");
        }
        if (mesh.triangles() > budget) {
            out.println(
                    WARNING
                            + mesh.triangles()
                            + " triangles is over the budget of "
                            + budget
                            + "; the most are in "
                            + String.join(", ", mesh.costliest(COSTLIEST)));
        }
        for (String warning : mesh.warnings()) {
            out.println(WARNING + warning);
        }
        for (String box : collision(model)) {
            out.println("  collision " + box);
        }
    }

    /**
     * The collision box each cell's hiding parts suggest: the box around their shapes within it.
     *
     * @param model The model.
     * @return One line per cell that has any, like {@code [0, 0, 0]: [0, 0, 0] to [16, 16, 16]}.
     */
    private static List<String> collision(@NonNull ModelEvaluator.Model model) {
        final List<String> lines = new ArrayList<>();
        final Footprint footprint = model.parts().getFootprint();
        for (int y = 0; y < footprint.y(); ++y) {
            for (int z = 0; z < footprint.z(); ++z) {
                for (int x = 0; x < footprint.x(); ++x) {
                    final Vec cellLow = new Vec(x, y, z).times(Grid.UNITS_PER_CELL);
                    final Vec cellHigh = cellLow.plus(new Vec(1, 1, 1).times(Grid.UNITS_PER_CELL));
                    Bounds union = null;
                    for (Part part : model.parts().parts()) {
                        if (!part.hides()) {
                            continue;
                        }
                        final Bounds bounds = part.shape().bounds();
                        final Vec low = bounds.low().max(cellLow);
                        final Vec high = bounds.high().min(cellHigh);
                        if (low.x() >= high.x() || low.y() >= high.y() || low.z() >= high.z()) {
                            continue;
                        }
                        final Bounds inCell = new Bounds(low, high);
                        union = union == null ? inCell : union.union(inCell);
                    }
                    if (union != null) {
                        lines.add(
                                "["
                                        + x
                                        + ", "
                                        + y
                                        + ", "
                                        + z
                                        + "]: "
                                        + Grid.format(union.low())
                                        + " to "
                                        + Grid.format(union.high()));
                    }
                }
            }
        }
        return lines;
    }

    /**
     * Print how to run this.
     *
     * @param err Where to print.
     * @return 2.
     */
    private static int usage(@NonNull PrintStream err) {
        err.println(
                "Usage: buildModels [--check] [--budget triangles] [--preview folder"
                        + " [--preview-size pixels]] <recipes folder> <shipped folder> [recipe"
                        + " names]");
        return 2;
    }
}
