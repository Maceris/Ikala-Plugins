package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.graphics.ui.graph.model.Graph;

import lombok.NonNull;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Compiles a text recipe ({@code <name>.model.yml}) into a model graph, the same graph the node
 * editor edits, so the two can't build differently. Each part becomes a shape node; its copies
 * become repeat, mirror and turn nodes after it, in that order; its {@code if} becomes a condition
 * node; groups join their children; and every part joins, in order, into a Merge on grid node,
 * whose mesh the block output takes. Problems are reported with the line they are on.
 */
public final class RecipeCompiler {
    /** The suffix of text recipes. */
    public static final String SUFFIX = ".model.yml";

    /** The key holding the format version. */
    public static final String FORMAT_KEY = "block model";

    /** The format version this reads. */
    public static final int FORMAT = 1;

    /** The parts key. */
    public static final String PARTS = "parts";

    /** A group's key. */
    public static final String GROUP = "group";

    /** A part's condition. */
    public static final String IF = "if";

    /** A part's mirror copies. */
    public static final String MIRROR = "mirror";

    /** A part's repeated copies. */
    public static final String REPEAT = "repeat";

    /** A part's turn. */
    public static final String TURN = "turn";

    /** A part's slots by face. */
    public static final String FACE_SLOTS = "slots";

    /** A part's copies on a grid. */
    public static final String ARRAY = "array";

    /** A part made from an included file's part of that name. */
    public static final String USE = "use";

    /** The base parts a variant value leaves out. */
    public static final String REMOVE = "remove";

    /**
     * What the build's previews draw each slot with: a texture graph or PNG, relative to the
     * recipe, by slot name. The same key as a model graph file's.
     */
    public static final String PREVIEW = "preview";

    /** The files of shared parts a recipe reads. */
    public static final String INCLUDE = "include";

    /** The suffix of files of shared parts. */
    public static final String PARTS_SUFFIX = ".parts.yml";

    /** The key holding a file of shared parts' format version. */
    public static final String PARTS_FORMAT_KEY = "model parts";

    /** The key of the lines drawn on the model. */
    public static final String LINES = "lines";

    /** The keys a recipe may have. */
    private static final Set<String> TOP_KEYS =
            Set.of(
                    FORMAT_KEY,
                    INCLUDE,
                    ModelLibrary.SLOTS,
                    ModelLibrary.CELLS,
                    ModelLibrary.PARAMETERS,
                    ModelLibrary.VARIANTS,
                    ModelLibrary.MESH_NAME,
                    ModelLibrary.BUDGET,
                    FieldNode.FIELDS,
                    PREVIEW,
                    LINES,
                    PARTS);

    /** The keys of a recipe's lines. */
    private static final Set<String> LINE_KEYS =
            Set.of(
                    ModelLibrary.SLOT,
                    ModelLibrary.LINE_WIDTH,
                    ModelLibrary.LINE_ANGLE,
                    ModelLibrary.LINE_WITHOUT,
                    ModelLibrary.LINE_OUTLINE);

    /** The keys a file of shared parts may have. */
    private static final Set<String> PARTS_FILE_KEYS =
            Set.of(PARTS_FORMAT_KEY, ModelLibrary.PARAMETERS, PARTS);

    /** The keys a variant given as a map may set. */
    private static final Set<String> VARIANT_KEYS = Set.of(ModelLibrary.PARAMETERS, PARTS, REMOVE);

    /** Shape keys, by the node type they make. */
    private static final Map<String, String> SHAPES =
            Map.ofEntries(
                    Map.entry("box", ModelLibrary.BOX),
                    Map.entry("plane", ModelLibrary.PLANE),
                    Map.entry("diagonal", ModelLibrary.DIAGONAL),
                    Map.entry("cross", ModelLibrary.CROSS),
                    Map.entry("voxels", ModelLibrary.VOXELS),
                    Map.entry("spots", ModelLibrary.SPOTS),
                    Map.entry("lathe", ShapeNodes.LATHE),
                    Map.entry("frame", ShapeNodes.FRAME),
                    Map.entry("panel", ShapeNodes.PANEL),
                    Map.entry("steps", ShapeNodes.STEPS),
                    Map.entry("cluster", ShapeNodes.CLUSTER),
                    Map.entry("field", FieldNode.FIELD));

    /** Keys whose parts combine into one voxel part, by the operation. */
    private static final Map<String, String> COMBINES =
            Map.of("union", "union", "subtract", "subtract", "intersect", "intersect");

    /** The keys each shape's settings may have. */
    private static final Map<String, Set<String>> SHAPE_KEYS =
            Map.ofEntries(
                    Map.entry(ModelLibrary.BOX, Set.of(ModelLibrary.FROM, ModelLibrary.TO)),
                    Map.entry(
                            ModelLibrary.PLANE,
                            Set.of(
                                    ModelLibrary.AXIS,
                                    ModelLibrary.AT,
                                    ModelLibrary.FROM,
                                    ModelLibrary.TO,
                                    ModelLibrary.FACING)),
                    Map.entry(
                            ModelLibrary.DIAGONAL,
                            Set.of(
                                    ModelLibrary.START,
                                    ModelLibrary.END,
                                    ModelLibrary.FROM,
                                    ModelLibrary.TO,
                                    ModelLibrary.FACING)),
                    Map.entry(
                            ModelLibrary.CROSS,
                            Set.of(ModelLibrary.FROM, ModelLibrary.TO, ModelLibrary.INSET)),
                    Map.entry(
                            ModelLibrary.VOXELS,
                            Set.of(ModelLibrary.RESOLUTION, ModelLibrary.BOXES)),
                    Map.entry(
                            ModelLibrary.SPOTS,
                            Set.of(
                                    ModelLibrary.SIZE,
                                    ModelLibrary.SPOT_LIST,
                                    ModelLibrary.COUNT,
                                    ModelLibrary.SEED)),
                    Map.entry(
                            ShapeNodes.CLUSTER,
                            Set.of(
                                    ShapeNodes.IN,
                                    ModelLibrary.COUNT,
                                    ModelLibrary.SIZE,
                                    ModelLibrary.SEED,
                                    ModelLibrary.RESOLUTION)),
                    Map.entry(
                            ShapeNodes.LATHE,
                            Set.of(
                                    ShapeNodes.CENTER,
                                    ShapeNodes.LAYERS,
                                    ShapeNodes.WALL,
                                    ModelLibrary.RESOLUTION,
                                    ShapeNodes.SIDES,
                                    ModelLibrary.AXIS)),
                    Map.entry(
                            ShapeNodes.FRAME,
                            Set.of(
                                    ModelLibrary.FROM,
                                    ModelLibrary.TO,
                                    ShapeNodes.WIDTH,
                                    ModelLibrary.AXIS)),
                    Map.entry(
                            ShapeNodes.PANEL,
                            Set.of(
                                    ShapeNodes.FACE,
                                    ModelLibrary.FROM,
                                    ModelLibrary.TO,
                                    ShapeNodes.DEPTH)),
                    Map.entry(
                            ShapeNodes.STEPS,
                            Set.of(
                                    ModelLibrary.FROM,
                                    ModelLibrary.TO,
                                    ModelLibrary.COUNT,
                                    ShapeNodes.TOWARD,
                                    ShapeNodes.UP)),
                    Map.entry(
                            FieldNode.FIELD,
                            Set.of(
                                    FieldNode.IN,
                                    FieldNode.VALUE,
                                    FieldNode.THRESHOLD,
                                    FieldNode.KEEP,
                                    FieldNode.PAINT,
                                    ModelLibrary.SEED,
                                    ModelLibrary.RESOLUTION)));

    /** Settings a group passes to its children, unless a child sets its own. */
    private static final List<String> INHERITED =
            List.of(ModelLibrary.SLOT, ModelLibrary.HIDES, ModelLibrary.UV, ModelLibrary.FACES);

    /** The start of a problem about a named part; the part's name follows it. */
    public static final String PART_PREFIX = "part ";

    /** The start of a problem about a named variant; the variant's name follows it. */
    public static final String VARIANT_PREFIX = "variant ";

    /** What a part's map is called in problems. */
    public static final String WHAT_PART = "a part";

    /** What a shared part's map is called in problems. */
    public static final String WHAT_SHARED_PART = "a shared part";

    /** Joins the last two names in a list, and the tests of an if. */
    public static final String AND = " and ";

    /** Space between nodes laid out across. */
    private static final float COLUMN = 224;

    /** Space between nodes laid out down. */
    private static final float ROW = 128;

    /** A problem with a recipe, on a line. */
    public static final class RecipeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        /** The line, from 1. */
        private final int line;

        /**
         * Make the exception.
         *
         * @param line The line, from 1.
         * @param message What is wrong.
         */
        public RecipeException(int line, @NonNull String message) {
            super(message);
            this.line = line;
        }

        /**
         * The line the problem is on.
         *
         * @return The line, from 1.
         */
        public int line() {
            return line;
        }
    }

    /**
     * A compiled recipe.
     *
     * @param graph The graph.
     * @param defaultName The mesh's name when the recipe names none: its file name.
     * @param partLines The line each part starts on, by part name.
     * @param nodeParts The part each node was made for, by node ID.
     * @param preview What previews draw each slot with, relative to the file, by slot name.
     */
    public record Compiled(
            @NonNull Graph graph,
            @NonNull String defaultName,
            @NonNull Map<String, Integer> partLines,
            @NonNull Map<String, String> nodeParts,
            @NonNull Map<String, String> preview) {
        /**
         * A compiled recipe with no preview picks.
         *
         * @param graph The graph.
         * @param defaultName The mesh's name when the recipe names none.
         * @param partLines The line each part starts on, by part name.
         * @param nodeParts The part each node was made for, by node ID.
         */
        public Compiled(
                @NonNull Graph graph,
                @NonNull String defaultName,
                @NonNull Map<String, Integer> partLines,
                @NonNull Map<String, String> nodeParts) {
            this(graph, defaultName, partLines, nodeParts, Map.of());
        }
    }

    /** The graph being made. */
    private final Graph graph;

    /** The line each part starts on. */
    private final Map<String, Integer> partLines = new LinkedHashMap<>();

    /** The part each node was made for. */
    private final Map<String, String> nodeParts = new HashMap<>();

    /** The next row nodes are laid out on. */
    private int row;

    /** Reads an included file's text by the name the recipe gives it, or null if none may be. */
    private final Function<String, String> includes;

    /** The shared parts of included files, by name. */
    private final Map<String, Shared> shared = new LinkedHashMap<>();

    /** The scope part names are unique in: empty for the base parts, or a variant value's. */
    private String scope = "";

    /** The line of every part, nested ones too, by scope and name. */
    private final Map<String, Map<String, Integer>> scopedNames = new LinkedHashMap<>();

    /** The line of each top-level part, by scope and name. */
    private final Map<String, Map<String, Integer>> topNames = new LinkedHashMap<>();

    /** The base part names a variant value leaves out, with their lines, by scope. */
    private final Map<String, Map<String, Integer>> removals = new LinkedHashMap<>();

    /** Each scope's test, like {@code form != post}, true when another value is chosen. */
    private final Map<String, String> otherTests = new HashMap<>();

    /** What previews draw each slot with, by slot name. */
    private final Map<String, String> preview = new LinkedHashMap<>();

    /** The name of the part {@link #part} made last. */
    private String lastName;

    /** The recipe's named fields, as a field node's text; empty if it has none. */
    private String fieldText = "";

    /**
     * A shared part from an included file.
     *
     * @param file The file's name, as the recipe gave it.
     * @param part The part.
     */
    private record Shared(@NonNull String file, @NonNull MappingNode part) {}

    /**
     * Start compiling.
     *
     * @param library The node types.
     * @param includes Reads included files, or null if none may be.
     */
    private RecipeCompiler(@NonNull ModelLibrary library, Function<String, String> includes) {
        this.includes = includes;
        graph = library.newGraph();
    }

    /**
     * Compile a recipe.
     *
     * @param library The node types.
     * @param text The recipe's YAML.
     * @param fileName The recipe's file name, for its default mesh name.
     * @return The graph and where each part came from.
     * @throws RecipeException If the recipe has a problem.
     */
    public static Compiled compile(
            @NonNull ModelLibrary library, @NonNull String text, @NonNull String fileName) {
        return compile(library, text, fileName, null);
    }

    /**
     * Compile a recipe that may include files of shared parts.
     *
     * @param library The node types.
     * @param text The recipe's YAML.
     * @param fileName The recipe's file name, for its default mesh name.
     * @param includes Reads an included file by the name the recipe gives it, relative to the
     *     recipe; it throws {@link UncheckedIOException} if it can't. Null if nothing may be
     *     included.
     * @return The graph and where each part came from.
     * @throws RecipeException If the recipe has a problem.
     */
    public static Compiled compile(
            @NonNull ModelLibrary library,
            @NonNull String text,
            @NonNull String fileName,
            Function<String, String> includes) {
        final String defaultName =
                fileName.endsWith(SUFFIX)
                        ? fileName.substring(0, fileName.length() - SUFFIX.length())
                        : fileName;
        final Node root = compose(text);
        if (!(root instanceof MappingNode top)) {
            throw new RecipeException(1, "a recipe is a map with block model: 1 and parts");
        }
        final RecipeCompiler compiler = new RecipeCompiler(library, includes);
        compiler.top(top);
        return new Compiled(
                compiler.graph,
                defaultName,
                compiler.partLines,
                compiler.nodeParts,
                compiler.preview);
    }

    /**
     * Read YAML into nodes that know their lines.
     *
     * @param text The YAML.
     * @return The root node, or null for an empty document.
     */
    private static Node compose(@NonNull String text) {
        try {
            return new Yaml(new SafeConstructor(new LoaderOptions()))
                    .compose(new StringReader(text));
        } catch (YAMLException e) {
            throw new RecipeException(1, "the YAML can't be read: " + e.getMessage());
        }
    }

    /**
     * The line a YAML node starts on.
     *
     * @param node The node.
     * @return The line, from 1.
     */
    private static int line(@NonNull Node node) {
        return node.getStartMark().getLine() + 1;
    }

    /**
     * A map's entries by key, checked against the keys it may have.
     *
     * @param map The map.
     * @param allowed The keys it may have, or null for any.
     * @param what What the map is, for errors.
     * @return The values by key, in order.
     */
    private static Map<String, Node> entries(
            @NonNull MappingNode map, Set<String> allowed, @NonNull String what) {
        final Map<String, Node> entries = new LinkedHashMap<>();
        for (NodeTuple tuple : map.getValue()) {
            final String key = scalar(tuple.getKeyNode(), "a key");
            if (allowed != null && !allowed.contains(key)) {
                throw new RecipeException(
                        line(tuple.getKeyNode()),
                        what + " can't have " + key + "; it has " + sorted(allowed));
            }
            if (entries.put(key, tuple.getValueNode()) != null) {
                throw new RecipeException(line(tuple.getKeyNode()), key + " is set twice");
            }
        }
        return entries;
    }

    /**
     * A set's entries, sorted, for messages.
     *
     * @param set The set.
     * @return Its entries, sorted and comma separated.
     */
    private static String sorted(@NonNull Set<String> set) {
        return String.join(", ", set.stream().sorted().toList());
    }

    /**
     * A scalar's text.
     *
     * @param node The node.
     * @param what What it is, for errors.
     * @return The text.
     */
    private static String scalar(@NonNull Node node, @NonNull String what) {
        if (node instanceof ScalarNode scalar) {
            return scalar.getValue();
        }
        throw new RecipeException(line(node), what + " must be a single value");
    }

    /**
     * A list of values as comma-separated text, or a single value as it is.
     *
     * @param node The node.
     * @param what What it is, for errors.
     * @return The text.
     */
    private static String list(@NonNull Node node, @NonNull String what) {
        if (node instanceof SequenceNode sequence) {
            final List<String> values = new ArrayList<>();
            for (Node value : sequence.getValue()) {
                values.add(scalar(value, what));
            }
            return String.join(", ", values);
        }
        return scalar(node, what);
    }

    /**
     * A map's node, or an error.
     *
     * @param node The node.
     * @param what What it is, for errors.
     * @return The map.
     */
    private static MappingNode map(@NonNull Node node, @NonNull String what) {
        if (node instanceof MappingNode map) {
            return map;
        }
        throw new RecipeException(line(node), what + " must be a map");
    }

    /**
     * Compile the recipe's top level.
     *
     * @param top The recipe.
     */
    private void top(@NonNull MappingNode top) {
        final Map<String, Node> entries = entries(top, TOP_KEYS, "a recipe");
        final Node format = entries.get(FORMAT_KEY);
        if (format == null) {
            throw new RecipeException(
                    line(top), "a recipe starts with " + FORMAT_KEY + ": " + FORMAT);
        }
        if (!String.valueOf(FORMAT).equals(scalar(format, FORMAT_KEY))) {
            throw new RecipeException(
                    line(format),
                    "this reads "
                            + FORMAT_KEY
                            + ": "
                            + FORMAT
                            + ", not "
                            + scalar(format, FORMAT_KEY));
        }
        if (entries.containsKey(INCLUDE)) {
            include(entries.get(INCLUDE));
        }
        if (entries.containsKey(PREVIEW)) {
            for (Map.Entry<String, Node> pick :
                    entries(map(entries.get(PREVIEW), PREVIEW), null, PREVIEW).entrySet()) {
                preview.put(pick.getKey(), scalar(pick.getValue(), pick.getKey()));
            }
        }
        if (entries.containsKey(FieldNode.FIELDS)) {
            fieldText = fields(entries.get(FieldNode.FIELDS));
        }
        final Graph.Node merge = graph.add(ModelLibrary.MERGE, COLUMN * 3, 0);
        final Node pen = entries.get(LINES);
        final Graph.Node output = graph.add(ModelLibrary.OUTPUT, COLUMN * (pen == null ? 4 : 5), 0);
        if (pen == null) {
            link(merge.getId(), ModelLibrary.MESH, output.getId(), ModelLibrary.MESH);
        } else {
            final Graph.Node drawn = graph.add(ModelLibrary.LINES, COLUMN * 4, 0);
            for (Map.Entry<String, Node> setting :
                    entries(map(pen, LINES), LINE_KEYS, LINES).entrySet()) {
                set(drawn, setting.getKey(), setting.getValue(), setting.getKey());
            }
            link(merge.getId(), ModelLibrary.MESH, drawn.getId(), ModelLibrary.MESH);
            link(drawn.getId(), ModelLibrary.MESH, output.getId(), ModelLibrary.MESH);
        }
        if (entries.containsKey(ModelLibrary.BUDGET)) {
            graph.setParam(
                    output.getId(),
                    ModelLibrary.BUDGET,
                    scalar(entries.get(ModelLibrary.BUDGET), ModelLibrary.BUDGET));
        }
        set(output, ModelLibrary.SLOTS, entries.get(ModelLibrary.SLOTS), ModelLibrary.SLOTS);
        set(output, ModelLibrary.CELLS, entries.get(ModelLibrary.CELLS), ModelLibrary.CELLS);
        if (entries.containsKey(ModelLibrary.MESH_NAME)) {
            graph.setParam(
                    output.getId(),
                    ModelLibrary.MESH_NAME,
                    scalar(entries.get(ModelLibrary.MESH_NAME), ModelLibrary.MESH_NAME));
        }
        // Parameters in order: included files' first, unless the recipe sets them too
        final Map<String, String> parameters = new LinkedHashMap<>(includedParameters);
        if (entries.containsKey(ModelLibrary.PARAMETERS)) {
            for (Map.Entry<String, Node> parameter :
                    entries(
                                    map(
                                            entries.get(ModelLibrary.PARAMETERS),
                                            ModelLibrary.PARAMETERS),
                                    null,
                                    "")
                            .entrySet()) {
                parameters.remove(parameter.getKey());
                parameters.put(
                        parameter.getKey(), scalar(parameter.getValue(), parameter.getKey()));
            }
        }
        // Map variants: each value's parameters and extra parts, chosen by tests on its name
        final List<String> extraParts = new ArrayList<>();
        if (entries.containsKey(ModelLibrary.VARIANTS)) {
            final StringBuilder lines = new StringBuilder();
            for (Map.Entry<String, Node> variant :
                    entries(
                                    map(entries.get(ModelLibrary.VARIANTS), ModelLibrary.VARIANTS),
                                    null,
                                    "")
                            .entrySet()) {
                final String key = variant.getKey();
                final String values =
                        switch (variant.getValue()) {
                            case SequenceNode sequence -> list(sequence, key);
                            case MappingNode choices ->
                                    mapVariant(key, choices, parameters, extraParts);
                            default ->
                                    throw new RecipeException(
                                            line(variant.getValue()),
                                            VARIANT_PREFIX
                                                    + key
                                                    + " must be a list of values or a map of"
                                                    + " named values");
                        };
                lines.append(key).append(": ").append(values).append('\n');
            }
            graph.setParam(output.getId(), ModelLibrary.VARIANTS, lines.toString());
        }
        if (!parameters.isEmpty()) {
            final StringBuilder lines = new StringBuilder();
            parameters.forEach(
                    (name, formula) ->
                            lines.append(name).append(": ").append(formula).append('\n'));
            graph.setParam(output.getId(), ModelLibrary.PARAMETERS, lines.toString());
        }
        final Node parts = entries.get(PARTS);
        if (!(parts instanceof SequenceNode list) || list.getValue().isEmpty()) {
            throw new RecipeException(
                    parts == null ? line(top) : line(parts), "a recipe needs a list of parts");
        }
        final List<String> all = new ArrayList<>(baseParts(list.getValue()));
        all.addAll(extraParts);
        link(joinAll(all), ModelLibrary.PARTS, merge.getId(), ModelLibrary.PARTS);
        checkVariantNames();
    }

    /**
     * Compile the base parts, leaving each out of the variant values that remove or replace it.
     *
     * @param parts The recipe's parts.
     * @return The node giving each part, in order.
     */
    private List<String> baseParts(@NonNull List<Node> parts) {
        // Each base part name, the tests that pass when a value that drops it isn't chosen
        final Map<String, List<String>> dropped = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Integer>> value : topNames.entrySet()) {
            for (String name : value.getValue().keySet()) {
                dropped.computeIfAbsent(name, k -> new ArrayList<>())
                        .add(otherTests.get(value.getKey()));
            }
        }
        for (Map.Entry<String, Map<String, Integer>> value : removals.entrySet()) {
            for (String name : value.getValue().keySet()) {
                dropped.computeIfAbsent(name, k -> new ArrayList<>())
                        .add(otherTests.get(value.getKey()));
            }
        }
        final List<String> made = new ArrayList<>();
        for (Node part : parts) {
            String id = part(map(part, WHAT_PART), Map.of(), null);
            topNames.computeIfAbsent(scope, k -> new LinkedHashMap<>()).put(lastName, line(part));
            final List<String> tests = dropped.get(lastName);
            if (tests != null) {
                id =
                        wrap(
                                id,
                                ModelLibrary.CONDITION,
                                lastName,
                                Map.of(ModelLibrary.TEST, String.join(AND, tests)));
            }
            made.add(id);
        }
        return made;
    }

    /**
     * Check that variant values replace and remove only top-level base parts, and that their other
     * parts have names of their own.
     */
    private void checkVariantNames() {
        final Map<String, Integer> base = scopedNames.getOrDefault("", Map.of());
        final Map<String, Integer> baseTops = topNames.getOrDefault("", Map.of());
        for (Map.Entry<String, Map<String, Integer>> value : scopedNames.entrySet()) {
            if (value.getKey().isEmpty()) {
                continue;
            }
            final Map<String, Integer> tops = topNames.getOrDefault(value.getKey(), Map.of());
            for (Map.Entry<String, Integer> name : value.getValue().entrySet()) {
                final boolean replaces =
                        tops.containsKey(name.getKey()) && baseTops.containsKey(name.getKey());
                if (base.containsKey(name.getKey()) && !replaces) {
                    throw new RecipeException(
                            name.getValue(),
                            PART_PREFIX
                                    + name.getKey()
                                    + " of "
                                    + value.getKey()
                                    + " has the same name as a base part; only a top-level part"
                                    + " can replace a top-level base part");
                }
            }
        }
        for (Map.Entry<String, Map<String, Integer>> value : removals.entrySet()) {
            for (Map.Entry<String, Integer> name : value.getValue().entrySet()) {
                if (!baseTops.containsKey(name.getKey())) {
                    throw new RecipeException(
                            name.getValue(),
                            value.getKey()
                                    + " removes "
                                    + name.getKey()
                                    + ", which isn't a top-level base part");
                }
            }
        }
    }

    /** Included files' parameters, in order. */
    private final Map<String, String> includedParameters = new LinkedHashMap<>();

    /**
     * Read the files of shared parts a recipe includes.
     *
     * @param value One file name, or a list of them.
     */
    private void include(@NonNull Node value) {
        final List<Node> files =
                value instanceof SequenceNode sequence ? sequence.getValue() : List.of(value);
        for (Node file : files) {
            final String name = scalar(file, INCLUDE);
            if (includes == null) {
                throw new RecipeException(line(file), "this recipe can't include files");
            }
            if (!name.endsWith(PARTS_SUFFIX)) {
                throw new RecipeException(
                        line(file), "an included file of shared parts ends with " + PARTS_SUFFIX);
            }
            final String text;
            try {
                text = includes.apply(name);
            } catch (UncheckedIOException e) {
                throw new RecipeException(line(file), "can't read " + name);
            }
            try {
                sharedFile(name, text);
            } catch (RecipeException e) {
                throw new RecipeException(
                        line(file), name + " line " + e.line() + ": " + e.getMessage());
            }
        }
    }

    /**
     * Read one file of shared parts.
     *
     * @param name Its name, as the recipe gave it.
     * @param text Its YAML.
     */
    private void sharedFile(@NonNull String name, @NonNull String text) {
        if (!(compose(text) instanceof MappingNode top)) {
            throw new RecipeException(
                    1, "a file of shared parts is a map with " + PARTS_FORMAT_KEY + ": 1");
        }
        final Map<String, Node> entries = entries(top, PARTS_FILE_KEYS, "a file of shared parts");
        final Node format = entries.get(PARTS_FORMAT_KEY);
        if (format == null || !String.valueOf(FORMAT).equals(scalar(format, PARTS_FORMAT_KEY))) {
            throw new RecipeException(
                    line(top), "a file of shared parts starts with " + PARTS_FORMAT_KEY + ": 1");
        }
        if (entries.containsKey(ModelLibrary.PARAMETERS)) {
            for (Map.Entry<String, Node> parameter :
                    entries(
                                    map(
                                            entries.get(ModelLibrary.PARAMETERS),
                                            ModelLibrary.PARAMETERS),
                                    null,
                                    "")
                            .entrySet()) {
                includedParameters.put(
                        parameter.getKey(), scalar(parameter.getValue(), parameter.getKey()));
            }
        }
        final Node parts = entries.get(PARTS);
        if (parts == null) {
            return;
        }
        if (!(parts instanceof SequenceNode list)) {
            throw new RecipeException(line(parts), "parts must be a list");
        }
        for (Node part : list.getValue()) {
            final MappingNode map = map(part, WHAT_SHARED_PART);
            final Map<String, Node> keys = entries(map, null, WHAT_SHARED_PART);
            if (!keys.containsKey(ModelLibrary.NAME)) {
                throw new RecipeException(line(part), "a shared part needs a name");
            }
            final String partName = scalar(keys.get(ModelLibrary.NAME), ModelLibrary.NAME);
            if (shared.putIfAbsent(partName, new Shared(name, map)) != null) {
                throw new RecipeException(
                        line(part), "shared part " + partName + " is in two included files");
            }
        }
    }

    /**
     * Compile a variant given as a map of named values: its values become names, its parameters
     * become choices by name, and its extra parts are kept only for their value.
     *
     * @param key The variant's key.
     * @param choices Each value's settings, by its name.
     * @param parameters The recipe's parameters, which overridden ones are changed in.
     * @param extraParts Gets the node giving each value's extra parts.
     * @return The values, comma separated.
     */
    private String mapVariant(
            @NonNull String key,
            @NonNull MappingNode choices,
            @NonNull Map<String, String> parameters,
            @NonNull List<String> extraParts) {
        final Map<String, Node> values = entries(choices, null, VARIANT_PREFIX + key);
        if (values.isEmpty()) {
            throw new RecipeException(line(choices), VARIANT_PREFIX + key + " has no values");
        }
        // Each overridden parameter, its formula by value
        final Map<String, Map<String, String>> overrides = new LinkedHashMap<>();
        for (Map.Entry<String, Node> value : values.entrySet()) {
            final String test = key + " == " + value.getKey();
            if (value.getValue() instanceof ScalarNode scalar && scalar.getValue().isEmpty()) {
                continue;
            }
            final Map<String, Node> settings =
                    entries(
                            map(value.getValue(), VARIANT_PREFIX + value.getKey()),
                            VARIANT_KEYS,
                            VARIANT_PREFIX + value.getKey());
            if (settings.containsKey(ModelLibrary.PARAMETERS)) {
                for (Map.Entry<String, Node> parameter :
                        entries(
                                        map(
                                                settings.get(ModelLibrary.PARAMETERS),
                                                ModelLibrary.PARAMETERS),
                                        null,
                                        "")
                                .entrySet()) {
                    overrides
                            .computeIfAbsent(parameter.getKey(), k -> new LinkedHashMap<>())
                            .put(value.getKey(), scalar(parameter.getValue(), parameter.getKey()));
                }
            }
            // Names are unique within a value; its top-level parts replace base parts of their name
            final String valueScope = key + ": " + value.getKey();
            otherTests.put(valueScope, key + " != " + value.getKey());
            if (settings.containsKey(REMOVE)) {
                final Node removed = settings.get(REMOVE);
                final List<Node> names =
                        removed instanceof SequenceNode sequence
                                ? sequence.getValue()
                                : List.of(removed);
                for (Node name : names) {
                    removals.computeIfAbsent(valueScope, k -> new LinkedHashMap<>())
                            .put(scalar(name, REMOVE), line(name));
                }
            }
            if (settings.containsKey(PARTS)) {
                if (!(settings.get(PARTS) instanceof SequenceNode list)
                        || list.getValue().isEmpty()) {
                    throw new RecipeException(
                            line(settings.get(PARTS)), "a variant's parts must be a list");
                }
                scope = valueScope;
                final List<String> made = new ArrayList<>();
                for (Node part : list.getValue()) {
                    made.add(part(map(part, WHAT_PART), Map.of(), null));
                    topNames.computeIfAbsent(scope, k -> new LinkedHashMap<>())
                            .put(lastName, line(part));
                }
                scope = "";
                extraParts.add(
                        wrap(
                                joinAll(made),
                                ModelLibrary.CONDITION,
                                key,
                                Map.of(ModelLibrary.TEST, test)));
            }
        }
        for (Map.Entry<String, Map<String, String>> override : overrides.entrySet()) {
            final String fallback = parameters.get(override.getKey());
            String formula = fallback;
            final List<Map.Entry<String, String>> byValue =
                    new ArrayList<>(override.getValue().entrySet());
            for (int i = byValue.size() - 1; i >= 0; --i) {
                final String choice = "(" + byValue.get(i).getValue() + ")";
                formula =
                        formula == null
                                ? choice
                                : key
                                        + " == "
                                        + byValue.get(i).getKey()
                                        + " ? "
                                        + choice
                                        + " : ("
                                        + formula
                                        + ")";
            }
            if (fallback == null && byValue.size() < values.size()) {
                throw new RecipeException(
                        line(choices),
                        "parameter "
                                + override.getKey()
                                + " is set by only some values of "
                                + key
                                + "; give it a value at the top too");
            }
            parameters.remove(override.getKey());
            parameters.put(override.getKey(), formula);
        }
        return String.join(", ", values.keySet());
    }

    /**
     * Join nodes' parts in order, with as few join nodes as their inputs allow.
     *
     * @param nodes The nodes, at least one.
     * @return The node giving all their parts: the only node, or the last join.
     */
    private String joinAll(@NonNull List<String> nodes) {
        String joined = nodes.getFirst();
        int next = 1;
        final int inputs = ModelLibrary.JOIN_INPUTS.size();
        while (next < nodes.size()) {
            final Graph.Node join = graph.add(ModelLibrary.JOIN, COLUMN * 2, row++ * ROW);
            link(joined, ModelLibrary.PARTS, join.getId(), ModelLibrary.JOIN_INPUTS.getFirst());
            for (int pin = 1; pin < inputs && next < nodes.size(); ++pin, ++next) {
                link(
                        nodes.get(next),
                        ModelLibrary.PARTS,
                        join.getId(),
                        ModelLibrary.JOIN_INPUTS.get(pin));
            }
            joined = join.getId();
        }
        return joined;
    }

    /**
     * Set a parameter from a value or list, if it is there.
     *
     * @param node The graph node.
     * @param param The parameter.
     * @param value The YAML value, or null.
     * @param what What it is, for errors.
     */
    private void set(
            @NonNull Graph.Node node, @NonNull String param, Node value, @NonNull String what) {
        if (value != null) {
            graph.setParam(node.getId(), param, list(value, what));
        }
    }

    /**
     * Compile a list of parts and join them in order.
     *
     * @param parts The parts.
     * @param inherited Settings from a group, by parameter.
     * @param groupName The group's name, for children without one, or null at the top.
     * @return The node giving all their parts.
     */
    private String parts(
            @NonNull List<Node> parts, @NonNull Map<String, String> inherited, String groupName) {
        final List<String> made = new ArrayList<>();
        int index = 0;
        for (Node part : parts) {
            ++index;
            made.add(
                    part(
                            map(part, WHAT_PART),
                            inherited,
                            groupName == null ? null : groupName + "." + index));
        }
        return joinAll(made);
    }

    /**
     * Compile a part: its shape or group, then its copies and condition.
     *
     * @param part The part.
     * @param inherited Settings from a group.
     * @param defaultName The name to use if it has none, or null if it needs one.
     * @return The node giving its parts.
     */
    private String part(
            @NonNull MappingNode part, @NonNull Map<String, String> inherited, String defaultName) {
        final Map<String, Node> entries = new LinkedHashMap<>();
        final Map<String, Node> own = entries(part, null, WHAT_PART);
        if (own.containsKey(USE)) {
            final String used = scalar(own.get(USE), USE);
            final Shared template = shared.get(used);
            if (template == null) {
                throw new RecipeException(
                        line(own.get(USE)),
                        "there is no shared part "
                                + used
                                + (shared.isEmpty()
                                        ? "; include a file of shared parts"
                                        : " in the included files"));
            }
            entries.putAll(entries(template.part(), null, WHAT_SHARED_PART));
            if (!own.containsKey(ModelLibrary.NAME)) {
                entries.put(ModelLibrary.NAME, own.get(USE));
            }
            // A part's own settings replace the shared part's; its own shape replaces any shape
            if (own.keySet().stream().anyMatch(RecipeCompiler::isShape)) {
                entries.keySet().removeIf(RecipeCompiler::isShape);
            }
        }
        own.forEach(
                (key, value) -> {
                    if (!USE.equals(key)) {
                        entries.put(key, value);
                    }
                });
        final String name =
                entries.containsKey(ModelLibrary.NAME)
                        ? scalar(entries.get(ModelLibrary.NAME), ModelLibrary.NAME)
                        : defaultName;
        if (name == null || name.isBlank()) {
            throw new RecipeException(line(part), "a part needs a name");
        }
        if (scopedNames
                        .computeIfAbsent(scope, k -> new LinkedHashMap<>())
                        .putIfAbsent(name, line(part))
                != null) {
            throw new RecipeException(
                    line(part),
                    PART_PREFIX
                            + name
                            + " has the same name as another part"
                            + (scope.isEmpty() ? "" : " of " + scope));
        }
        partLines.putIfAbsent(name, line(part));
        final Map<String, String> settings = new LinkedHashMap<>(inherited);
        String shape = null;
        Node shapeValue = null;
        for (Map.Entry<String, Node> entry : entries.entrySet()) {
            final String key = entry.getKey();
            final Node value = entry.getValue();
            switch (key) {
                case ModelLibrary.NAME, IF, MIRROR, REPEAT, TURN, ARRAY -> {
                    // Read below, around the shape
                }
                case ModelLibrary.SLOT, ModelLibrary.HIDES -> settings.put(key, scalar(value, key));
                case ModelLibrary.UV -> settings.put(key, list(value, key));
                case FACE_SLOTS -> {
                    final List<String> faces = new ArrayList<>();
                    for (Map.Entry<String, Node> face :
                            entries(map(value, key), null, key).entrySet()) {
                        faces.add(face.getKey() + ": " + scalar(face.getValue(), face.getKey()));
                    }
                    settings.put(ModelLibrary.FACES, String.join(", ", faces));
                }
                default -> {
                    if (!isShape(key)) {
                        throw new RecipeException(
                                line(value), PART_PREFIX + name + " can't have " + key);
                    }
                    if (shape != null) {
                        throw new RecipeException(
                                line(value), PART_PREFIX + name + " has both " + shape + AND + key);
                    }
                    shape = key;
                    shapeValue = value;
                }
            }
        }
        if (shape == null) {
            throw new RecipeException(
                    line(part),
                    PART_PREFIX
                            + name
                            + " needs a shape: box, plane, diagonal, cross, voxels, spots, lathe,"
                            + " cluster, field, frame, panel, steps, group, union, subtract or"
                            + " intersect");
        }
        String last;
        if (GROUP.equals(shape)) {
            if (!(shapeValue instanceof SequenceNode children) || children.getValue().isEmpty()) {
                throw new RecipeException(
                        line(shapeValue), "group " + name + " needs a list of parts");
            }
            last = parts(children.getValue(), settings, name);
        } else if (COMBINES.containsKey(shape)) {
            if (!(shapeValue instanceof SequenceNode children) || children.getValue().size() < 2) {
                throw new RecipeException(
                        line(shapeValue),
                        shape + " " + name + " needs a list of two or more parts");
            }
            last = null;
            int index = 0;
            for (Node child : children.getValue()) {
                ++index;
                final String made = part(map(child, WHAT_PART), settings, name + "." + index);
                if (last == null) {
                    last = made;
                    continue;
                }
                final Graph.Node combine = graph.add(ShapeNodes.COMBINE, COLUMN, row++ * ROW);
                nodeParts.put(combine.getId(), name);
                graph.setParam(combine.getId(), ModelLibrary.NAME, name);
                graph.setParam(combine.getId(), ShapeNodes.OPERATION, COMBINES.get(shape));
                link(last, ModelLibrary.PARTS, combine.getId(), ModelLibrary.FIRST);
                link(made, ModelLibrary.PARTS, combine.getId(), ModelLibrary.SECOND);
                last = combine.getId();
            }
        } else {
            last = shape(name, SHAPES.get(shape), map(shapeValue, shape), settings);
        }
        if (entries.containsKey(REPEAT)) {
            final Map<String, Node> repeat =
                    entries(
                            map(entries.get(REPEAT), REPEAT),
                            Set.of(ModelLibrary.COUNT, ModelLibrary.STEP),
                            REPEAT);
            last =
                    wrap(
                            last,
                            ModelLibrary.REPEAT,
                            name,
                            Map.of(
                                    ModelLibrary.COUNT,
                                            need(repeat, ModelLibrary.COUNT, entries.get(REPEAT)),
                                    ModelLibrary.STEP,
                                            need(repeat, ModelLibrary.STEP, entries.get(REPEAT))));
        }
        if (entries.containsKey(ARRAY)) {
            final Map<String, Node> array =
                    entries(
                            map(entries.get(ARRAY), ARRAY),
                            Set.of(ModelLibrary.COUNT, ModelLibrary.STEP),
                            ARRAY);
            last =
                    wrap(
                            last,
                            ShapeNodes.ARRAY,
                            name,
                            Map.of(
                                    ModelLibrary.COUNT,
                                    need(array, ModelLibrary.COUNT, entries.get(ARRAY)),
                                    ModelLibrary.STEP,
                                    need(array, ModelLibrary.STEP, entries.get(ARRAY))));
        }
        if (entries.containsKey(MIRROR)) {
            last =
                    wrap(
                            last,
                            ModelLibrary.MIRROR,
                            name,
                            Map.of(ModelLibrary.AXES, list(entries.get(MIRROR), MIRROR)));
        }
        if (entries.containsKey(TURN)) {
            last =
                    wrap(
                            last,
                            ModelLibrary.TURN,
                            name,
                            Map.of(ModelLibrary.ROTATION, scalar(entries.get(TURN), TURN)));
        }
        if (entries.containsKey(IF)) {
            last =
                    wrap(
                            last,
                            ModelLibrary.CONDITION,
                            name,
                            Map.of(ModelLibrary.TEST, scalar(entries.get(IF), IF)));
        }
        // Set last, since a group's or combination's children are named in between
        lastName = name;
        return last;
    }

    /**
     * Whether a part's key gives its shape.
     *
     * @param key The key.
     * @return True for a shape, a group or a voxel operation.
     */
    private static boolean isShape(@NonNull String key) {
        return SHAPES.containsKey(key) || GROUP.equals(key) || COMBINES.containsKey(key);
    }

    /**
     * A setting that must be there, as text.
     *
     * @param entries The settings.
     * @param key The setting.
     * @param where Its map, for errors.
     * @return Its text.
     */
    private static String need(
            @NonNull Map<String, Node> entries, @NonNull String key, @NonNull Node where) {
        final Node value = entries.get(key);
        if (value == null) {
            throw new RecipeException(line(where), key + " is missing");
        }
        return list(value, key);
    }

    /**
     * Make a shape node.
     *
     * @param name The part's name.
     * @param type The node type.
     * @param shape The shape's settings.
     * @param settings The part's slot, hiding, texture origin and face slots.
     * @return The node's ID.
     */
    private String shape(
            @NonNull String name,
            @NonNull String type,
            @NonNull MappingNode shape,
            @NonNull Map<String, String> settings) {
        final Graph.Node node = graph.add(type, 0, row++ * ROW);
        nodeParts.put(node.getId(), name);
        graph.setParam(node.getId(), ModelLibrary.NAME, name);
        for (String key : INHERITED) {
            if (settings.containsKey(key)) {
                graph.setParam(node.getId(), key, settings.get(key));
            }
        }
        for (Map.Entry<String, Node> entry :
                entries(shape, SHAPE_KEYS.get(type), name).entrySet()) {
            final String key = entry.getKey();
            final Node value = entry.getValue();
            final String text;
            if (ModelLibrary.VOXELS.equals(type) && ModelLibrary.BOXES.equals(key)) {
                text = voxelBoxes(value);
            } else if (ModelLibrary.SPOTS.equals(type) && ModelLibrary.SPOT_LIST.equals(key)) {
                text = points(value);
            } else if ((ShapeNodes.CLUSTER.equals(type) || FieldNode.FIELD.equals(type))
                    && ShapeNodes.IN.equals(key)) {
                final Map<String, Node> corners =
                        entries(
                                map(value, ShapeNodes.IN),
                                Set.of(ModelLibrary.FROM, ModelLibrary.TO),
                                ShapeNodes.IN);
                text =
                        need(corners, ModelLibrary.FROM, value)
                                + " > "
                                + need(corners, ModelLibrary.TO, value);
            } else if (ShapeNodes.LATHE.equals(type) && ShapeNodes.LAYERS.equals(key)) {
                text = layers(value);
            } else {
                text = list(value, key);
            }
            graph.setParam(node.getId(), key, text);
        }
        if (FieldNode.FIELD.equals(type) && !fieldText.isEmpty()) {
            graph.setParam(node.getId(), FieldNode.FIELDS, fieldText);
        }
        return node.getId();
    }

    /**
     * The named fields, each a map of noise settings, as a field node's text: one a line, {@code
     * name: noise=gradient size=0.25 ...}.
     *
     * @param value The map of fields.
     * @return The text.
     */
    private static String fields(@NonNull Node value) {
        final StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Node> field :
                entries(map(value, FieldNode.FIELDS), null, "").entrySet()) {
            out.append(field.getKey()).append(':');
            for (Map.Entry<String, Node> setting :
                    entries(
                                    map(field.getValue(), field.getKey()),
                                    Set.copyOf(FieldNode.FIELD_KEYS),
                                    field.getKey())
                            .entrySet()) {
                final String text = scalar(setting.getValue(), setting.getKey()).strip();
                if (text.isEmpty() || text.contains(" ") || text.contains("=")) {
                    throw new RecipeException(
                            line(setting.getValue()),
                            "field " + field.getKey() + "'s " + setting.getKey() + " is one word");
                }
                out.append(' ').append(setting.getKey()).append('=').append(text);
            }
            out.append('\n');
        }
        return out.toString();
    }

    /**
     * A list of voxel boxes, each a map with from and to, as {@code from > to; ...}.
     *
     * @param value The list.
     * @return The text.
     */
    private static String voxelBoxes(@NonNull Node value) {
        if (!(value instanceof SequenceNode boxes)) {
            throw new RecipeException(line(value), "boxes must be a list of {from, to}");
        }
        final List<String> out = new ArrayList<>();
        for (Node box : boxes.getValue()) {
            final Map<String, Node> corners =
                    entries(map(box, "a box"), Set.of(ModelLibrary.FROM, ModelLibrary.TO), "a box");
            out.add(
                    need(corners, ModelLibrary.FROM, box)
                            + " > "
                            + need(corners, ModelLibrary.TO, box));
        }
        return String.join("; ", out);
    }

    /**
     * A lathe's layers, each a map with from, to and radius, as {@code from, to, radius; ...}.
     *
     * @param value The list.
     * @return The text.
     */
    private static String layers(@NonNull Node value) {
        if (!(value instanceof SequenceNode layers)) {
            throw new RecipeException(line(value), "layers must be a list of {from, to, radius}");
        }
        final List<String> out = new ArrayList<>();
        for (Node layer : layers.getValue()) {
            final Map<String, Node> sides =
                    entries(
                            map(layer, "a layer"),
                            Set.of(ModelLibrary.FROM, ModelLibrary.TO, ShapeNodes.RADIUS),
                            "a layer");
            out.add(
                    need(sides, ModelLibrary.FROM, layer)
                            + ", "
                            + need(sides, ModelLibrary.TO, layer)
                            + ", "
                            + need(sides, ShapeNodes.RADIUS, layer));
        }
        return String.join("; ", out);
    }

    /**
     * A list of points as {@code x, y, z; ...}.
     *
     * @param value The list of lists.
     * @return The text.
     */
    private static String points(@NonNull Node value) {
        if (!(value instanceof SequenceNode points)) {
            throw new RecipeException(line(value), "at must be a list of points");
        }
        final List<String> out = new ArrayList<>();
        for (Node point : points.getValue()) {
            out.add(list(point, "a point"));
        }
        return String.join("; ", out);
    }

    /**
     * Put a node after another.
     *
     * @param from The node whose parts go in.
     * @param type The new node's type.
     * @param name The part it is for.
     * @param params Its parameters.
     * @return The new node's ID.
     */
    private String wrap(
            @NonNull String from,
            @NonNull String type,
            @NonNull String name,
            @NonNull Map<String, String> params) {
        final Graph.Node node = graph.add(type, COLUMN, row++ * ROW);
        nodeParts.put(node.getId(), name);
        // Sorted, so the graph is the same whatever order the map gives
        params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> graph.setParam(node.getId(), e.getKey(), e.getValue()));
        link(from, ModelLibrary.PARTS, node.getId(), ModelLibrary.PARTS);
        return node.getId();
    }

    /**
     * Link two nodes' parts pins, which always fit.
     *
     * @param from The node the parts come from.
     * @param fromPin Its output.
     * @param to The node they go into.
     * @param toPin Its input.
     */
    private void link(
            @NonNull String from,
            @NonNull String fromPin,
            @NonNull String to,
            @NonNull String toPin) {
        if (graph.link(from, fromPin, to, toPin) != Graph.LinkResult.LINKED) {
            throw new IllegalStateException("model nodes " + from + AND + to + " didn't link");
        }
    }
}
