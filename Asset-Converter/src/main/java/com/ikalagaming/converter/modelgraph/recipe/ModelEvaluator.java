package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.PartList;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Evaluates model graphs: finds the block output, works out each variant's values, and evaluates
 * the nodes linked into it. Each node's value is cached by a key made from its type, parameters,
 * the recipe's values, the time and size of a reference file it reads and the keys of what is
 * linked into it, so after an edit only the nodes that changed, or lie downstream, run again. The
 * keys are hashed, as a node's holds those of what it reads. A text recipe compiles into the same
 * graph, so this is the only way a model is ever built. Not thread safe; one evaluator per graph
 * being edited.
 */
public final class ModelEvaluator {
    /**
     * One model a graph makes: a variant's mesh name, slots, parts and mesh.
     *
     * @param name The mesh's name.
     * @param variant The variant's values, by key, in the order the variants are listed.
     * @param slots The model's slots, in order.
     * @param parts The parts the mesh was merged from, checked against the footprint.
     * @param mesh The mesh the block output took.
     * @param budget The triangles the mesh may have before the build warns, 0 for the build's own.
     */
    public record Model(
            @NonNull String name,
            @NonNull Map<String, Value> variant,
            @NonNull List<String> slots,
            @NonNull PartList parts,
            @NonNull BuiltMesh mesh,
            int budget) {}

    /**
     * A character part a graph makes.
     *
     * @param mesh Its mesh, off the grid, with the reference's seam rings as point groups.
     * @param slots Its slots, in order.
     * @param colors Each slot's color, linear red, green, blue and alpha.
     */
    public record PartModel(
            @NonNull Geometry.Mesh mesh,
            @NonNull List<String> slots,
            @NonNull List<float[]> colors) {}

    /** A node that couldn't be evaluated, and why. */
    public static final class NodeFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        /**
         * The node's ID. -- GETTER -- The node.
         *
         * @return The node's ID.
         */
        @Getter private final String node;

        /**
         * Make the failure.
         *
         * @param node The node's ID.
         * @param message Why it failed.
         * @param cause What was thrown.
         */
        public NodeFailure(@NonNull String node, @NonNull String message, Throwable cause) {
            super(message, cause);
            this.node = node;
        }
    }

    /** A {@code name: value} line of a parameter or variant list. */
    private static final Pattern LINE = Pattern.compile("^\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*:(.*)$");

    /** A {@code {key}} in a name pattern. */
    private static final Pattern KEY = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_]*)}");

    /** The library the nodes come from. */
    private final ModelLibrary library;

    /** Each node's last value, by node ID. */
    private final Map<String, Cached> cache = new HashMap<>();

    /**
     * How many nodes ran, rather than came from the cache, since this evaluator was made. -- GETTER
     * -- How many nodes ran.
     *
     * @return The count.
     */
    @Getter private long runs;

    /** The folder files nodes name are relative to: the graph's own, or the working folder. */
    @Getter @Setter @NonNull private Path folder = Path.of("");

    /**
     * The finest spacing, in meters, fields are meshed at, for a quick preview: meshes from fields
     * are made no finer and without their finer boxes. 0 for each node's own.
     */
    @Getter @Setter private double coarsest;

    /**
     * A node's cached value.
     *
     * @param key The key it was made with, hashed.
     * @param value The value.
     */
    private record Cached(@NonNull String key, @NonNull Geometry value) {}

    /**
     * One evaluation of a graph.
     *
     * @param graph The graph.
     * @param values The recipe's values.
     * @param slots The model's slots.
     * @param footprint The model's cells.
     * @param done What each node came to, by its ID, so one that several others read is visited
     *     once.
     */
    private record Pass(
            Graph graph,
            Map<String, Value> values,
            List<String> slots,
            Footprint footprint,
            Map<String, Cached> done) {}

    /**
     * Make an evaluator.
     *
     * @param library The node types.
     */
    public ModelEvaluator(@NonNull ModelLibrary library) {
        this.library = library;
    }

    /**
     * Evaluate a graph: every variant's model.
     *
     * @param graph The graph.
     * @param defaultName The mesh's name when the output names none, as the recipe's file name.
     * @return The models, in variant order.
     * @throws NodeFailure If a node can't be evaluated.
     * @throws GridException If the output's settings are bad or two variants share a name.
     */
    public List<Model> evaluate(@NonNull Graph graph, @NonNull String defaultName) {
        return evaluate(graph, defaultName, -1);
    }

    /**
     * Evaluate a graph, the given variant last, so what {@link #cached} gives each node is that
     * variant's, as the node editor shows.
     *
     * @param graph The graph.
     * @param defaultName The mesh's name when the output names none, as the recipe's file name.
     * @param last The variant to evaluate last, by its place in the list; out of range for the last
     *     one.
     * @return The models, in variant order.
     * @throws NodeFailure If a node can't be evaluated.
     * @throws GridException If the output's settings are bad or two variants share a name.
     */
    public List<Model> evaluate(@NonNull Graph graph, @NonNull String defaultName, int last) {
        Graph.Node output = null;
        for (Graph.Node node : graph.nodes()) {
            if (ModelLibrary.OUTPUT.equals(node.getType())) {
                if (output != null) {
                    throw new GridException("a model graph has one model output, not two");
                }
                output = node;
            }
        }
        if (output == null) {
            throw new GridException("a model graph needs a model output");
        }
        final String id = output.getId();
        final Map<String, String> settings = output.getParams();
        try {
            final List<String> slots = slots(settings.getOrDefault(ModelLibrary.SLOTS, ""));
            final Footprint footprint = cells(settings.getOrDefault(ModelLibrary.CELLS, ""));
            final List<Map<String, Value>> variants =
                    variants(settings.getOrDefault(ModelLibrary.VARIANTS, ""));
            final String pattern = settings.getOrDefault(ModelLibrary.MESH_NAME, "").strip();
            final String budgetText = settings.getOrDefault(ModelLibrary.BUDGET, "").strip();
            final int budget =
                    budgetText.isEmpty()
                            ? 0
                            : IntExpression.evaluate(budgetText, Map.of()).asInt(budgetText);
            if (budget < 0) {
                throw new GridException("a budget can't be below 0");
            }
            if (variants.size() > 1 && !KEY.matcher(pattern).find()) {
                throw new GridException(
                        "the recipe has variants, so its name needs a {key} to tell them apart");
            }
            final Map<String, Map<String, Value>> names = new LinkedHashMap<>();
            final List<String> made = new ArrayList<>();
            for (Map<String, Value> variant : variants) {
                final String name = name(pattern.isEmpty() ? defaultName : pattern, variant);
                final Map<String, Value> clash = names.put(name, variant);
                if (clash != null) {
                    throw new GridException(
                            "variants " + clash + " and " + variant + " both make " + name);
                }
                made.add(name);
            }
            final List<Integer> order = new ArrayList<>();
            for (int i = 0; i < variants.size(); ++i) {
                order.add(i);
            }
            if (last >= 0 && last < variants.size()) {
                order.remove(Integer.valueOf(last));
                order.add(last);
            }
            final Model[] models = new Model[variants.size()];
            for (int i : order) {
                final Map<String, Value> variant = variants.get(i);
                final Map<String, Value> values = new LinkedHashMap<>(variant);
                parameters(settings.getOrDefault(ModelLibrary.PARAMETERS, ""), values);
                final Geometry value =
                        run(new Pass(graph, values, slots, footprint, new HashMap<>()), id).value();
                if (!(value instanceof Geometry.Mesh mesh) || mesh.grid() == null) {
                    throw new NodeFailure(
                            id,
                            "a block output takes a mesh on the grid, as Merge on grid makes",
                            null);
                }
                models[i] =
                        new Model(
                                made.get(i),
                                Map.copyOf(variant),
                                slots,
                                mesh.grid().parts(),
                                mesh.grid().built(),
                                budget);
            }
            return List.of(models);
        } catch (IntExpression.ExpressionException | ArithmeticException e) {
            throw new NodeFailure(id, e.getMessage(), e);
        }
    }

    /**
     * Whether a graph makes a character part rather than a block: it has a part output.
     *
     * @param graph The graph.
     * @return Whether it does.
     */
    public static boolean makesPart(@NonNull Graph graph) {
        for (Graph.Node node : graph.nodes()) {
            if (PartNodes.PART.equals(node.getType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Evaluate a graph that makes a character part.
     *
     * @param graph The graph.
     * @return The part.
     * @throws NodeFailure If a node can't be evaluated.
     * @throws GridException If there isn't one part output, or its settings are bad.
     */
    public PartModel part(@NonNull Graph graph) {
        Graph.Node output = null;
        for (Graph.Node node : graph.nodes()) {
            if (PartNodes.PART.equals(node.getType())) {
                if (output != null) {
                    throw new GridException("a part graph has one part output, not two");
                }
                output = node;
            } else if (ModelLibrary.OUTPUT.equals(node.getType())) {
                throw new GridException("a graph makes a block or a part, not both");
            }
        }
        if (output == null) {
            throw new GridException("a part graph needs a part output");
        }
        final String id = output.getId();
        final Map<String, String> settings = output.getParams();
        try {
            final List<String> slots = slots(settings.getOrDefault(ModelLibrary.SLOTS, ""));
            final List<float[]> colors =
                    PartNodes.colors(settings.getOrDefault(PartNodes.COLORS, ""), slots);
            final Map<String, Value> values = new LinkedHashMap<>();
            parameters(settings.getOrDefault(ModelLibrary.PARAMETERS, ""), values);
            final Geometry value =
                    run(new Pass(graph, values, slots, Footprint.ONE, new HashMap<>()), id).value();
            if (!(value instanceof Geometry.Mesh mesh)) {
                throw new NodeFailure(id, "a part output takes a mesh", null);
            }
            return new PartModel(mesh, slots, colors);
        } catch (IntExpression.ExpressionException | ArithmeticException e) {
            throw new NodeFailure(id, e.getMessage(), e);
        } catch (GridException e) {
            throw new NodeFailure(id, e.getMessage(), e);
        }
    }

    /**
     * The parts a node made the last time it was evaluated, for the node editor's previews.
     *
     * @param node The node's ID.
     * @return Its parts, or null if it hasn't been evaluated or doesn't make parts. A node that
     *     failed keeps its last.
     */
    public @Nullable List<Part> cached(@NonNull String node) {
        return value(node) instanceof Geometry.Parts parts ? parts.parts() : null;
    }

    /**
     * What a node gave the last time it was evaluated.
     *
     * @param node The node's ID.
     * @return Its value, or null if it hasn't been evaluated. A node that failed keeps its last.
     */
    public @Nullable Geometry value(@NonNull String node) {
        final Cached cached = cache.get(node);
        return cached == null ? null : cached.value();
    }

    /** Forget every node's parts, as when another graph is opened. */
    public void clear() {
        cache.clear();
    }

    /**
     * Read the model's slots.
     *
     * @param text Slot names, comma separated; empty for one slot, main.
     * @return The slots.
     */
    private static List<String> slots(@NonNull String text) {
        final List<String> slots = new ArrayList<>();
        for (String slot : text.split(",")) {
            if (!slot.isBlank()) {
                if (slots.contains(slot.strip())) {
                    throw new GridException("slot " + slot.strip() + " is listed twice");
                }
                slots.add(slot.strip());
            }
        }
        return slots.isEmpty() ? List.of(ModelLibrary.DEFAULT_SLOT) : List.copyOf(slots);
    }

    /**
     * Read the footprint.
     *
     * @param text Cells along x, y and z, comma separated; empty for one cell.
     * @return The footprint.
     */
    private static Footprint cells(@NonNull String text) {
        if (text.isBlank()) {
            return Footprint.ONE;
        }
        final List<String> parts = IntExpression.split(text);
        if (parts.size() != 3) {
            throw new GridException("cells needs 3 numbers, not [" + text.strip() + "]");
        }
        final int[] counts = new int[3];
        for (int i = 0; i < 3; ++i) {
            counts[i] = IntExpression.evaluate(parts.get(i), Map.of()).asInt(parts.get(i));
        }
        return new Footprint(counts[0], counts[1], counts[2]);
    }

    /**
     * Every combination of the variants' values, the first variant changing slowest.
     *
     * @param text One {@code key: value, value} per line.
     * @return The combinations; one empty combination when there are no variants.
     */
    private static List<Map<String, Value>> variants(@NonNull String text) {
        List<Map<String, Value>> combinations = new ArrayList<>();
        combinations.add(new LinkedHashMap<>());
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            final Matcher matcher = LINE.matcher(line);
            if (!matcher.matches()) {
                throw new GridException("a variant is key: value, value, not " + line.strip());
            }
            final List<Value> values = new ArrayList<>();
            for (String value : IntExpression.split(matcher.group(2))) {
                values.add(RealExpression.evaluateEither(value, Map.of()));
            }
            if (values.isEmpty()) {
                throw new GridException("variant " + matcher.group(1) + " has no values");
            }
            final List<Map<String, Value>> next = new ArrayList<>();
            for (Map<String, Value> combination : combinations) {
                for (Value value : values) {
                    final Map<String, Value> more = new LinkedHashMap<>(combination);
                    more.put(matcher.group(1), value);
                    next.add(more);
                }
            }
            combinations = next;
        }
        return combinations;
    }

    /**
     * Work out the recipe's parameters, in order, each able to use the variant and those before it.
     *
     * @param text One {@code name: formula} per line.
     * @param values The variant's values, which the parameters are added to.
     */
    private static void parameters(@NonNull String text, @NonNull Map<String, Value> values) {
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            final Matcher matcher = LINE.matcher(line);
            if (!matcher.matches()) {
                throw new GridException("a parameter is name: formula, not " + line.strip());
            }
            if (values.containsKey(matcher.group(1))) {
                throw new GridException(matcher.group(1) + " is set twice");
            }
            values.put(matcher.group(1), RealExpression.evaluateEither(matcher.group(2), values));
        }
    }

    /**
     * Fill in a name pattern.
     *
     * @param pattern The pattern.
     * @param variant The variant's values.
     * @return The name.
     */
    private static String name(@NonNull String pattern, @NonNull Map<String, Value> variant) {
        final Matcher matcher = KEY.matcher(pattern);
        final StringBuilder name = new StringBuilder();
        while (matcher.find()) {
            final Value value = variant.get(matcher.group(1));
            if (value == null) {
                throw new GridException(
                        "the name uses {" + matcher.group(1) + "}, which isn't a variant");
            }
            matcher.appendReplacement(name, Matcher.quoteReplacement(value.toString()));
        }
        matcher.appendTail(name);
        return name.toString();
    }

    /**
     * Evaluate a node, and what is linked into it first, unless this pass already did.
     *
     * @param pass The evaluation.
     * @param id The node's ID.
     * @return The node's value, with the key it was made with.
     */
    private Cached run(@NonNull Pass pass, @NonNull String id) {
        final Cached done = pass.done().get(id);
        if (done != null) {
            return done;
        }
        final Cached result = evaluate(pass, id);
        cache.put(id, result);
        pass.done().put(id, result);
        return result;
    }

    /**
     * Evaluate a node, and what is linked into it first, from the cache when nothing changed.
     *
     * @param pass The evaluation.
     * @param id The node's ID.
     * @return The node's value, with the key it was made with.
     */
    private Cached evaluate(@NonNull Pass pass, @NonNull String id) {
        final Graph graph = pass.graph();
        final Graph.Node node = graph.node(id);
        final NodeTypes.NodeType type = graph.typeOf(id);
        final GeometryNode work = library.get(node.getType());
        if (type == null || work == null) {
            throw new NodeFailure(id, "node " + id + " is of a type models don't have", null);
        }
        final Map<String, String> params = new TreeMap<>();
        for (NodeTypes.Param param : type.params()) {
            params.put(param.name(), param.defaultValue());
        }
        params.putAll(node.getParams());
        final Map<String, Geometry> inputs = new LinkedHashMap<>();
        final StringBuilder key = new StringBuilder(node.getType());
        key.append('|')
                .append(params)
                .append('|')
                .append(new TreeMap<>(pass.values()))
                .append('|')
                .append(pass.slots())
                .append('|')
                .append(pass.footprint())
                .append('|')
                .append(folder.toAbsolutePath())
                .append('|')
                .append(coarsest)
                .append('|')
                .append(PartNodes.referenceStamp(params, folder));
        if (ModelLibrary.CONDITION.equals(node.getType()) && !passes(pass, id, params)) {
            // What a failed test would drop isn't evaluated, as it may only make sense when it
            // passes
            return new Cached(hash(key.append("|skipped").toString()), Geometry.Parts.NONE);
        }
        for (NodeTypes.Pin pin : type.inputs()) {
            final Graph.Link link = graph.linkInto(id, pin.name());
            if (link == null) {
                key.append("|-");
                continue;
            }
            final Cached from = run(pass, link.fromNode());
            inputs.put(pin.name(), from.value());
            key.append("|(").append(from.key()).append(')');
        }
        final String made = hash(key.toString());
        final Cached cached = cache.get(id);
        if (cached != null && cached.key().equals(made)) {
            return cached;
        }
        final Geometry value;
        try {
            value =
                    work.evaluate(
                            new NodeInput(
                                    params,
                                    pass.values(),
                                    pass.slots(),
                                    pass.footprint(),
                                    inputs,
                                    folder,
                                    coarsest));
        } catch (GridException | IntExpression.ExpressionException | ArithmeticException e) {
            throw new NodeFailure(id, e.getMessage(), e);
        }
        ++runs;
        return new Cached(made, value);
    }

    /**
     * A key's hash, long enough that no two keys met in practice share one.
     *
     * @param key The key.
     * @return The hash.
     */
    private static String hash(@NonNull String key) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java has SHA-256", e);
        }
    }

    /**
     * Whether a condition node's test passes.
     *
     * @param pass The evaluation.
     * @param id The node's ID.
     * @param params Its parameters.
     * @return True if its parts are kept.
     */
    private static boolean passes(
            @NonNull Pass pass, @NonNull String id, @NonNull Map<String, String> params) {
        final NodeInput input =
                new NodeInput(
                        params,
                        pass.values(),
                        pass.slots(),
                        pass.footprint(),
                        Map.of(),
                        Path.of(""),
                        0);
        try {
            return ModelLibrary.passes(input);
        } catch (GridException e) {
            throw new NodeFailure(id, e.getMessage(), e);
        }
    }
}
