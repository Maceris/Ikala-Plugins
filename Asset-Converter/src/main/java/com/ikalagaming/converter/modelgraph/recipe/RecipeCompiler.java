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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles a text recipe ({@code <name>.model.yml}) into a model graph, the same graph the node
 * editor edits, so the two can't build differently. Each part becomes a shape node; its copies
 * become repeat, mirror and turn nodes after it, in that order; its {@code if} becomes a condition
 * node; groups join their children; and every part joins, in order, into the model output. Problems
 * are reported with the line they are on.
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

    /** The keys a recipe may have. */
    private static final Set<String> TOP_KEYS =
            Set.of(
                    FORMAT_KEY,
                    ModelLibrary.SLOTS,
                    ModelLibrary.CELLS,
                    ModelLibrary.PARAMETERS,
                    ModelLibrary.VARIANTS,
                    ModelLibrary.MESH_NAME,
                    PARTS);

    /** Shape keys, by the node type they make. */
    private static final Map<String, String> SHAPES =
            Map.of(
                    "box", ModelLibrary.BOX,
                    "plane", ModelLibrary.PLANE,
                    "diagonal", ModelLibrary.DIAGONAL,
                    "cross", ModelLibrary.CROSS,
                    "voxels", ModelLibrary.VOXELS,
                    "spots", ModelLibrary.SPOTS);

    /** The keys each shape's settings may have. */
    private static final Map<String, Set<String>> SHAPE_KEYS =
            Map.of(
                    ModelLibrary.BOX, Set.of(ModelLibrary.FROM, ModelLibrary.TO),
                    ModelLibrary.PLANE,
                            Set.of(
                                    ModelLibrary.AXIS,
                                    ModelLibrary.AT,
                                    ModelLibrary.FROM,
                                    ModelLibrary.TO,
                                    ModelLibrary.FACING),
                    ModelLibrary.DIAGONAL,
                            Set.of(
                                    ModelLibrary.START,
                                    ModelLibrary.END,
                                    ModelLibrary.FROM,
                                    ModelLibrary.TO,
                                    ModelLibrary.FACING),
                    ModelLibrary.CROSS,
                            Set.of(ModelLibrary.FROM, ModelLibrary.TO, ModelLibrary.INSET),
                    ModelLibrary.VOXELS, Set.of(ModelLibrary.RESOLUTION, ModelLibrary.BOXES),
                    ModelLibrary.SPOTS, Set.of(ModelLibrary.SIZE, ModelLibrary.SPOT_LIST));

    /** Settings a group passes to its children, unless a child sets its own. */
    private static final List<String> INHERITED =
            List.of(ModelLibrary.SLOT, ModelLibrary.HIDES, ModelLibrary.UV, ModelLibrary.FACES);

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
     */
    public record Compiled(
            @NonNull Graph graph,
            @NonNull String defaultName,
            @NonNull Map<String, Integer> partLines,
            @NonNull Map<String, String> nodeParts) {}

    /** The library the graph is made of. */
    private final ModelLibrary library;

    /** The graph being made. */
    private final Graph graph;

    /** The line each part starts on. */
    private final Map<String, Integer> partLines = new LinkedHashMap<>();

    /** The part each node was made for. */
    private final Map<String, String> nodeParts = new HashMap<>();

    /** The next row nodes are laid out on. */
    private int row;

    /**
     * Start compiling.
     *
     * @param library The node types.
     */
    private RecipeCompiler(@NonNull ModelLibrary library) {
        this.library = library;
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
        final String defaultName =
                fileName.endsWith(SUFFIX)
                        ? fileName.substring(0, fileName.length() - SUFFIX.length())
                        : fileName;
        final Node root;
        try {
            root =
                    new Yaml(new SafeConstructor(new LoaderOptions()))
                            .compose(new StringReader(text));
        } catch (YAMLException e) {
            throw new RecipeException(1, "the YAML can't be read: " + e.getMessage());
        }
        if (!(root instanceof MappingNode top)) {
            throw new RecipeException(1, "a recipe is a map with block model: 1 and parts");
        }
        final RecipeCompiler compiler = new RecipeCompiler(library);
        compiler.top(top);
        return new Compiled(compiler.graph, defaultName, compiler.partLines, compiler.nodeParts);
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
        final Graph.Node output = graph.add(ModelLibrary.OUTPUT, COLUMN * 3, 0);
        set(output, ModelLibrary.SLOTS, entries.get(ModelLibrary.SLOTS), ModelLibrary.SLOTS);
        set(output, ModelLibrary.CELLS, entries.get(ModelLibrary.CELLS), ModelLibrary.CELLS);
        if (entries.containsKey(ModelLibrary.MESH_NAME)) {
            graph.setParam(
                    output.getId(),
                    ModelLibrary.MESH_NAME,
                    scalar(entries.get(ModelLibrary.MESH_NAME), ModelLibrary.MESH_NAME));
        }
        if (entries.containsKey(ModelLibrary.PARAMETERS)) {
            final StringBuilder lines = new StringBuilder();
            for (Map.Entry<String, Node> parameter :
                    entries(
                                    map(
                                            entries.get(ModelLibrary.PARAMETERS),
                                            ModelLibrary.PARAMETERS),
                                    null,
                                    "")
                            .entrySet()) {
                lines.append(parameter.getKey())
                        .append(": ")
                        .append(scalar(parameter.getValue(), parameter.getKey()))
                        .append('\n');
            }
            graph.setParam(output.getId(), ModelLibrary.PARAMETERS, lines.toString());
        }
        if (entries.containsKey(ModelLibrary.VARIANTS)) {
            final StringBuilder lines = new StringBuilder();
            for (Map.Entry<String, Node> variant :
                    entries(
                                    map(entries.get(ModelLibrary.VARIANTS), ModelLibrary.VARIANTS),
                                    null,
                                    "")
                            .entrySet()) {
                if (!(variant.getValue() instanceof SequenceNode)) {
                    throw new RecipeException(
                            line(variant.getValue()),
                            "variant " + variant.getKey() + " must be a list of values");
                }
                lines.append(variant.getKey())
                        .append(": ")
                        .append(list(variant.getValue(), variant.getKey()))
                        .append('\n');
            }
            graph.setParam(output.getId(), ModelLibrary.VARIANTS, lines.toString());
        }
        final Node parts = entries.get(PARTS);
        if (!(parts instanceof SequenceNode list) || list.getValue().isEmpty()) {
            throw new RecipeException(
                    parts == null ? line(top) : line(parts), "a recipe needs a list of parts");
        }
        final String joined = parts(list.getValue(), Map.of(), null);
        link(joined, ModelLibrary.PARTS, output.getId(), ModelLibrary.PARTS);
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
        String joined = null;
        int index = 0;
        for (Node part : parts) {
            ++index;
            final String made =
                    part(
                            map(part, "a part"),
                            inherited,
                            groupName == null ? null : groupName + "." + index);
            if (joined == null) {
                joined = made;
            } else {
                final Graph.Node join = graph.add(ModelLibrary.JOIN, COLUMN * 2, row++ * ROW);
                link(joined, ModelLibrary.PARTS, join.getId(), ModelLibrary.FIRST);
                link(made, ModelLibrary.PARTS, join.getId(), ModelLibrary.SECOND);
                joined = join.getId();
            }
        }
        return joined;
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
        final Map<String, Node> entries = entries(part, null, "a part");
        final String name =
                entries.containsKey(ModelLibrary.NAME)
                        ? scalar(entries.get(ModelLibrary.NAME), ModelLibrary.NAME)
                        : defaultName;
        if (name == null || name.isBlank()) {
            throw new RecipeException(line(part), "a part needs a name");
        }
        if (partLines.putIfAbsent(name, line(part)) != null) {
            throw new RecipeException(
                    line(part), "part " + name + " has the same name as another part");
        }
        final Map<String, String> settings = new LinkedHashMap<>(inherited);
        String shape = null;
        Node shapeValue = null;
        for (Map.Entry<String, Node> entry : entries.entrySet()) {
            final String key = entry.getKey();
            final Node value = entry.getValue();
            switch (key) {
                case ModelLibrary.NAME, IF, MIRROR, REPEAT, TURN -> {
                    // Read below, around the shape
                }
                case ModelLibrary.SLOT, ModelLibrary.HIDES, ModelLibrary.UV ->
                        settings.put(key, scalar(value, key));
                case FACE_SLOTS -> {
                    final List<String> faces = new ArrayList<>();
                    for (Map.Entry<String, Node> face :
                            entries(map(value, key), null, key).entrySet()) {
                        faces.add(face.getKey() + ": " + scalar(face.getValue(), face.getKey()));
                    }
                    settings.put(ModelLibrary.FACES, String.join(", ", faces));
                }
                default -> {
                    if (!SHAPES.containsKey(key) && !GROUP.equals(key)) {
                        throw new RecipeException(
                                line(value), "part " + name + " can't have " + key);
                    }
                    if (shape != null) {
                        throw new RecipeException(
                                line(value), "part " + name + " has both " + shape + " and " + key);
                    }
                    shape = key;
                    shapeValue = value;
                }
            }
        }
        if (shape == null) {
            throw new RecipeException(
                    line(part),
                    "part "
                            + name
                            + " needs a shape: box, plane, diagonal, cross, voxels, spots or group");
        }
        String last;
        if (GROUP.equals(shape)) {
            if (!(shapeValue instanceof SequenceNode children) || children.getValue().isEmpty()) {
                throw new RecipeException(
                        line(shapeValue), "group " + name + " needs a list of parts");
            }
            last = parts(children.getValue(), settings, name);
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
        return last;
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
            } else {
                text = list(value, key);
            }
            graph.setParam(node.getId(), key, text);
        }
        return node.getId();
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
            throw new IllegalStateException("model nodes " + from + " and " + to + " didn't link");
        }
    }
}
