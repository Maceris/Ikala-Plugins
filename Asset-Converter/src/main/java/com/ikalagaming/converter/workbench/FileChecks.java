package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.content.GameContent;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.AssetValues;
import com.ikalagaming.converter.index.EditorTypes;
import com.ikalagaming.converter.inspector.ContainerFile;
import com.ikalagaming.converter.texgraph.Baker;
import com.ikalagaming.converter.texgraph.Evaluator;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureInstance;
import com.ikalagaming.converter.texgraph.TextureLibraries;
import com.ikalagaming.converter.texture.TextureConvert;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.AssetValidator;
import com.ikalagaming.graphics.asset.TextureSection;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import javax.imageio.ImageIO;

/**
 * The checks the validation log runs on one file: its values read through its schema, a texture
 * graph or instance read, evaluated and compared with the texture that ships, and a {@code .ika}
 * container's sections. The index's own problems, references to nothing and unreadable files, come
 * from its snapshot. No UI, so it can be tested; any thread.
 */
public final class FileChecks {
    /** What checked a value: its schema. */
    public static final String VALUES = "values";

    /** What checked a texture graph or instance. */
    public static final String GRAPH = "graph";

    /** What checked a container. */
    public static final String CONTAINER = "container";

    /** What found a reference to nothing. */
    public static final String REFERENCE = "reference";

    /** What found a file the index couldn't read. */
    public static final String UNREADABLE = "unreadable";

    /** The words an evaluator's error has when it only passes on an error upstream. */
    private static final String UPSTREAM = "has an error";

    /** Not made. */
    private FileChecks() {}

    /**
     * Something wrong with a file.
     *
     * @param file The file, absolute.
     * @param error Whether it is an error, rather than a warning.
     * @param check What found it, one of this class's names.
     * @param field The field at fault as a path ({@code a.b[2].c}), or null.
     * @param message What is wrong.
     */
    public record Finding(
            @NonNull Path file,
            boolean error,
            @NonNull String check,
            @Nullable String field,
            @NonNull String message) {}

    /**
     * Whether a file's checks read other files, so they run again when any file changes rather than
     * only when it does.
     *
     * @param entry The file's entry.
     * @return True for texture graphs and instances.
     */
    public static boolean readsOthers(AssetIndex.@NonNull Entry entry) {
        return EditorTypes.TEXTURE_GRAPH.equals(entry.type())
                || EditorTypes.TEXTURE_INSTANCE.equals(entry.type());
    }

    /**
     * The index's own problems, as findings.
     *
     * @param snapshot The index.
     * @return References to nothing, and files that couldn't be read.
     */
    public static List<Finding> ofIndex(AssetIndex.@NonNull Snapshot snapshot) {
        final List<Finding> found = new ArrayList<>();
        for (AssetIndex.Problem problem : snapshot.problems()) {
            if (UNREADABLE.equals(problem.label())) {
                found.add(new Finding(problem.file(), true, UNREADABLE, null, problem.name()));
            } else {
                found.add(
                        new Finding(
                                problem.file(),
                                true,
                                REFERENCE,
                                problem.label(),
                                problem.label() + " " + problem.name() + " resolves to nothing"));
            }
        }
        return found;
    }

    /**
     * Run every check that fits a file.
     *
     * @param entry The file's entry.
     * @param snapshot The index.
     * @return What is wrong with it.
     */
    public static List<Finding> check(
            AssetIndex.@NonNull Entry entry, AssetIndex.@NonNull Snapshot snapshot) {
        return check(entry, snapshot, GameContent.available());
    }

    /**
     * Run every check that fits a file.
     *
     * @param entry The file's entry.
     * @param snapshot The index.
     * @param game Whether game content's values are read, which needs Factory-Core.
     * @return What is wrong with it.
     */
    static List<Finding> check(AssetIndex.Entry entry, AssetIndex.Snapshot snapshot, boolean game) {
        final List<Finding> found = new ArrayList<>();
        if (entry.error() != null) {
            // The index already says it can't be read
            return found;
        }
        final Path file = entry.file();
        try {
            final AssetValues values = DetailsPanel.valuesOf(entry, snapshot, game).orElse(null);
            if (values != null) {
                values(file, values.read(file).problems(), found);
            }
        } catch (IOException | RuntimeException e) {
            found.add(new Finding(file, true, VALUES, null, "Can't read its values: " + why(e)));
        }
        if (EditorTypes.TEXTURE_GRAPH.equals(entry.type())) {
            graph(file, found);
        } else if (EditorTypes.TEXTURE_INSTANCE.equals(entry.type())) {
            instance(file, found);
        }
        if (file.getFileName().toString().endsWith(".ika")) {
            container(entry, found);
        }
        return found;
    }

    /**
     * A schema's problems, as findings.
     *
     * @param file The file.
     * @param problems The problems.
     * @param found Gets the findings.
     */
    public static void values(
            @NonNull Path file, @NonNull List<Schema.Problem> problems, List<Finding> found) {
        for (Schema.Problem problem : problems) {
            found.add(
                    new Finding(
                            file,
                            problem.error(),
                            VALUES,
                            problem.field().isEmpty() ? null : problem.field(),
                            problem.message()));
        }
    }

    /**
     * Check a texture graph: it reads, its shared parameters read, its nodes evaluate, and the
     * texture it ships is what it builds.
     *
     * @param file The graph file.
     * @param found Gets what is wrong.
     */
    private static void graph(Path file, List<Finding> found) {
        final TextureGraph graph = new TextureGraph(TextureLibraries.standard());
        final List<String> problems = new ArrayList<>();
        try {
            problems.addAll(graph.read(Files.readString(file), file.getParent()));
        } catch (IOException | RuntimeException e) {
            found.add(new Finding(file, true, GRAPH, null, "Can't read the graph: " + why(e)));
            return;
        }
        graph.resolveParameters(file.getParent(), problems);
        problems.forEach(problem -> found.add(new Finding(file, true, GRAPH, null, problem)));
        if (problems.isEmpty()) {
            built(file, graph, file.getParent(), found);
        }
    }

    /**
     * Check a texture instance: its parents read, without loops, their graph reads, its values fit
     * the graph, and the texture it ships, if it names its own, is what it builds.
     *
     * @param file The instance file.
     * @param found Gets what is wrong.
     */
    private static void instance(Path file, List<Finding> found) {
        final TextureInstance.Chain chain = TextureInstance.chain(file);
        final List<String> problems = new ArrayList<>(chain.problems());
        final TextureGraph graph =
                problems.isEmpty() ? TextureInstance.readGraph(chain, problems) : null;
        TextureGraph applied = null;
        if (graph != null && problems.isEmpty()) {
            applied = TextureInstance.resolve(chain, graph, chain.instances().size(), problems);
            applied.resolveParameters(chain.graph().getParent(), problems);
        }
        problems.forEach(problem -> found.add(new Finding(file, true, GRAPH, null, problem)));
        if (applied != null && problems.isEmpty() && chain.last().instance().getTexture() != null) {
            built(file, applied, chain.graph().getParent(), found);
        }
    }

    /**
     * Evaluate a graph, noting the nodes that fail, and compare what it builds with the texture its
     * content folder ships, if it names one.
     *
     * @param file The file checked.
     * @param graph The graph, with the file's values.
     * @param graphFolder Where the graph's relative names start.
     * @param found Gets what is wrong.
     */
    private static void built(
            Path file, TextureGraph graph, Path graphFolder, List<Finding> found) {
        if (graph.getData() == null || graph.getTexture() == null) {
            // Nothing ships from it, so there is nothing to compare
            return;
        }
        final Path data = graphFolder.resolve(graph.getData()).normalize();
        final Evaluator evaluator = new Evaluator(graph.getLibrary());
        final List<String> problems = new ArrayList<>();
        final Baker.Maps maps;
        try {
            maps = Baker.maps(graph, evaluator, graphFolder, data, problems);
        } catch (RuntimeException e) {
            found.add(new Finding(file, true, GRAPH, null, "Can't build the maps: " + why(e)));
            return;
        }
        evaluator.getErrors().entrySet().stream()
                .filter(error -> !error.getValue().contains(UPSTREAM))
                .forEach(
                        error ->
                                found.add(
                                        new Finding(
                                                file,
                                                true,
                                                GRAPH,
                                                null,
                                                "Node "
                                                        + error.getKey()
                                                        + ": "
                                                        + error.getValue())));
        problems.forEach(problem -> found.add(new Finding(file, true, GRAPH, null, problem)));
        if (maps == null || !problems.isEmpty() || !evaluator.getErrors().isEmpty()) {
            return;
        }
        final Path shipped = data.resolve("textures").resolve(graph.getTexture() + ".ika");
        if (!Files.isRegularFile(shipped)) {
            found.add(
                    new Finding(
                            file,
                            false,
                            GRAPH,
                            null,
                            "Its texture "
                                    + graph.getTexture()
                                    + " doesn't ship yet; bake it and run bin/buildTextures"));
            return;
        }
        try {
            if (!TextureConvert.same(
                    stored(maps, graph.getTexture()),
                    TextureSection.read(AssetFile.open(shipped)))) {
                found.add(
                        new Finding(
                                file,
                                false,
                                GRAPH,
                                null,
                                "The texture that ships, "
                                        + graph.getTexture()
                                        + ", isn't what it builds; bake it and run"
                                        + " bin/buildTextures"));
            }
        } catch (IOException | RuntimeException e) {
            found.add(
                    new Finding(
                            file,
                            true,
                            GRAPH,
                            null,
                            "Can't compare with " + shipped.getFileName() + ": " + why(e)));
        }
    }

    /**
     * The texture maps make, as their PNGs would read back, so it compares like a bake.
     *
     * @param maps The maps.
     * @param name The texture's name.
     * @return The texture.
     * @throws IOException If a map can't be written or read as a PNG.
     */
    static TextureSection.Stored stored(Baker.Maps maps, String name) throws IOException {
        final Map<TextureSection.Kind, BufferedImage> images =
                new EnumMap<>(TextureSection.Kind.class);
        put(images, TextureSection.Kind.COLOR, maps.color());
        put(images, TextureSection.Kind.NORMAL, maps.normal());
        put(images, TextureSection.Kind.ORM, maps.orm());
        put(images, TextureSection.Kind.EMISSIVE, maps.emissive());
        put(images, TextureSection.Kind.MASK, maps.mask());
        return TextureConvert.of(images, name);
    }

    /**
     * Put a map's image, as a PNG would read back, if there is one.
     *
     * @param images The maps.
     * @param kind Which map.
     * @param image Its image, or null.
     * @throws IOException If it can't be written or read as a PNG.
     */
    private static void put(
            Map<TextureSection.Kind, BufferedImage> images,
            TextureSection.Kind kind,
            @Nullable BufferedImage image)
            throws IOException {
        if (image == null) {
            return;
        }
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", bytes)) {
            throw new IOException("No PNG writer");
        }
        images.put(kind, ImageIO.read(new ByteArrayInputStream(bytes.toByteArray())));
    }

    /**
     * Check a container's sections.
     *
     * @param entry Its entry.
     * @param found Gets what is wrong.
     */
    private static void container(AssetIndex.Entry entry, List<Finding> found) {
        if (entry.size() > ContainerFile.MAX_FILE_SIZE) {
            // Read whole to check, so the largest are left out
            return;
        }
        try {
            for (AssetValidator.Problem problem :
                    ContainerFile.read(entry.file()).inspection().problems()) {
                found.add(
                        new Finding(
                                entry.file(),
                                problem.severity() == AssetValidator.Severity.ERROR,
                                CONTAINER,
                                null,
                                problem.message()));
            }
        } catch (IOException | UncheckedIOException e) {
            found.add(new Finding(entry.file(), true, CONTAINER, null, "Can't read: " + why(e)));
        }
    }

    /**
     * Why something failed.
     *
     * @param e What was thrown.
     * @return Its message, or its kind if it has none.
     */
    private static String why(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
