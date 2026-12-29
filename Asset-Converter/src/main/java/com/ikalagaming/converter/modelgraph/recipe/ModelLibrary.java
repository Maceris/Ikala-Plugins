package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.PartList;
import com.ikalagaming.converter.modelgraph.grid.Plane;
import com.ikalagaming.converter.modelgraph.grid.Primitive;
import com.ikalagaming.converter.modelgraph.grid.Transform;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.modelgraph.mesh.EdgeLines;
import com.ikalagaming.converter.modelgraph.mesh.ModelMesher;
import com.ikalagaming.graphics.bake.Face;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;
import com.ikalagaming.graphics.ui.graph.model.PinTypes;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The node types model graphs use, each with what it does. A recipe compiles into these; the node
 * editor shows the same types. Block nodes pass a list of parts along their {@value #PARTS} pins:
 * shape nodes make one part, copy nodes copy what is linked in, and a join puts two lists one after
 * the other. Merge on grid meshes the whole list as the block mesher does, and the block output
 * takes that {@value #MESH} (see {@link Geometry}).
 *
 * <p>Parameters are text. Numbers are whole recipe steps or formulas of the recipe's parameters
 * ({@link IntExpression}); points are numbers separated by commas; lists of points are separated by
 * semicolons.
 */
public final class ModelLibrary {
    /** The pin type, and the name of every pin, that carries parts. */
    public static final String PARTS = "parts";

    /** The pin type and pin name of a mesh. */
    public static final String MESH = "mesh";

    /** The pin type and pin name of a signed distance field. */
    public static final String FIELD = "field";

    /** A join's first input. */
    public static final String FIRST = "first";

    /** A join's second input. */
    public static final String SECOND = "second";

    /**
     * A join's inputs, in order: the first two are a combination's too, so graphs saved with a
     * two-input join still read.
     */
    public static final List<String> JOIN_INPUTS =
            List.of(FIRST, SECOND, "third", "fourth", "fifth", "sixth", "seventh", "eighth");

    /** A box. */
    public static final String BOX = "model/box";

    /** A plane facing along an axis. */
    public static final String PLANE = "model/plane";

    /** A standing plane at 45 degrees. */
    public static final String DIAGONAL = "model/diagonal";

    /** Two diagonal planes crossing in the cell. */
    public static final String CROSS = "model/cross";

    /** A voxel grid filled from boxes. */
    public static final String VOXELS = "model/voxels";

    /** Small boxes at fixed spots. */
    public static final String SPOTS = "model/spots";

    /** Two lists of parts, one after the other. */
    public static final String JOIN = "model/join";

    /** Copies mirrored across the origin cell's middle. */
    public static final String MIRROR = "model/mirror";

    /** Copies moved a step at a time. */
    public static final String REPEAT = "model/repeat";

    /** Parts turned about the origin cell's middle. */
    public static final String TURN = "model/turn";

    /** Parts kept only when a test passes. */
    public static final String CONDITION = "model/condition";

    /** The model: its parts, slots, cells, parameters and variants. */
    public static final String OUTPUT = "model/block";

    /**
     * The type ID older graph files gave the output, which took parts and meshed them itself; such
     * a file is read as Merge on grid and the block output (see {@code ModelGraphFile}).
     */
    public static final String LEGACY_OUTPUT = "model/output";

    /** The type ID of a node meshing grid parts as the block mesher does. */
    public static final String MERGE = "model/merge";

    /** Lines along a mesh's sharp edges and around it, like ink. */
    public static final String LINES = "model/lines";

    /** How wide lines are, in meters. */
    public static final String LINE_WIDTH = "width";

    /** How far apart two faces turn before their edge gets a line, in degrees. */
    public static final String LINE_ANGLE = "angle";

    /** The slots that get no lines. */
    public static final String LINE_WITHOUT = "without";

    /** Whether there is a line around the whole, {@code true} or {@code false}. */
    public static final String LINE_OUTLINE = "outline";

    /** The angle lines start at unless set: past that of a round part with 12 sides or more. */
    private static final double USUAL_ANGLE = 35;

    /** A part's name. */
    public static final String NAME = "name";

    /** A part's slot. */
    public static final String SLOT = "slot";

    /** A part's slots by face, like {@code +y: top, -y: top}. */
    public static final String FACES = "faces";

    /** Whether a part hides what it touches: empty for its shape's usual. */
    public static final String HIDES = "hides";

    /**
     * Where a part's texture starts, {@code model} or {@code part}, and {@code meters} to keep 16
     * texels per meter on finer voxels.
     */
    public static final String UV = "uv";

    /** A near corner, or a low height. */
    public static final String FROM = "from";

    /** A far corner, or a high height. */
    public static final String TO = "to";

    /** A plane's axis, or the axes a mirror copies across. */
    public static final String AXIS = "axis";

    /** Where a plane facing along an axis is on it. */
    public static final String AT = "at";

    /** Which sides of a plane are drawn: {@code front}, {@code back} or {@code both}. */
    public static final String FACING = "facing";

    /** Where a diagonal plane starts on the ground plan. */
    public static final String START = "start";

    /** Where a diagonal plane ends on the ground plan. */
    public static final String END = "end";

    /** How far a cross's planes are in from the cell's corners. */
    public static final String INSET = "inset";

    /** Voxels per step. */
    public static final String RESOLUTION = "resolution";

    /** Boxes to fill, as {@code from > to} separated by semicolons. */
    public static final String BOXES = "boxes";

    /** The size of each spot. */
    public static final String SIZE = "size";

    /** Where the spots are, separated by semicolons. */
    public static final String SPOT_LIST = "at";

    /** The axes a mirror copies across, like {@code x, z}. */
    public static final String AXES = "axes";

    /** How many a repeat makes, counting the first. */
    public static final String COUNT = "count";

    /** How far each repeated copy moves from the one before. */
    public static final String STEP = "step";

    /** A turn's {@code CubeRotations} index. */
    public static final String ROTATION = "rotation";

    /** A condition's test. */
    public static final String TEST = "test";

    /** The model's slots. */
    public static final String SLOTS = "slots";

    /** The model's footprint in cells. */
    public static final String CELLS = "cells";

    /** The recipe's parameters, one {@code name: formula} per line. */
    public static final String PARAMETERS = "parameters";

    /** The recipe's variants, one {@code name: value, value} per line. */
    public static final String VARIANTS = "variants";

    /** The mesh's name pattern; {@code {key}} is replaced by a variant's value. */
    public static final String MESH_NAME = "name";

    /** The triangles a mesh may have before the build warns; empty for the build's own. */
    public static final String BUDGET = "budget";

    /** A seed for a seeded choice or scatter. */
    public static final String SEED = "seed";

    /** The slot a model has when it names none. */
    public static final String DEFAULT_SLOT = "main";

    /** What a shape's {@link #HIDES} is set to. */
    private static final String TRUE = "true";

    /** What a shape's {@link #HIDES} is set to when it doesn't hide. */
    private static final String FALSE = "false";

    /** A texture starting at the model's origin, the default. */
    public static final String UV_MODEL = "model";

    /** A texture starting at the part's low corner. */
    public static final String UV_PART = "part";

    /** A finer voxel part keeping 16 texels per meter. */
    public static final String UV_METERS = "meters";

    /** Every node type's version. */
    private static final int VERSION = 1;

    /** Where shape nodes, which make parts, are listed in the editor's search. */
    public static final String SHAPES = "Shapes";

    /** Where nodes that copy, turn or filter the parts linked in are listed. */
    public static final String TRANSFORMS = "Transforms";

    /** Where nodes that put lists of parts together are listed. */
    public static final String COMBINING = "Combine";

    /** Where the model output is listed. */
    public static final String OUTPUTS = "Output";

    /** Axis names. */
    private static final String[] AXIS_NAMES = {"x", "y", "z"};

    /**
     * The node types, for graphs and the editor. -- GETTER -- The node types.
     *
     * @return The types.
     */
    @Getter private final NodeTypes nodeTypes = new NodeTypes();

    /**
     * The pin types. -- GETTER -- The pin types.
     *
     * @return The types.
     */
    @Getter private final PinTypes pinTypes = new PinTypes();

    /** What each node type does, by type ID. */
    private final Map<String, GeometryNode> nodes = new HashMap<>();

    /** Make the library with every node type. */
    public ModelLibrary() {
        pinTypes.register(new PinTypes.PinType(PARTS, "Parts", Color.rgba(0.55f, 0.7f, 0.95f, 1)));
        pinTypes.register(new PinTypes.PinType(MESH, "Mesh", Color.rgba(0.95f, 0.75f, 0.4f, 1)));
        pinTypes.register(new PinTypes.PinType(FIELD, "Field", Color.rgba(0.6f, 0.9f, 0.6f, 1)));
        final List<NodeTypes.Pin> in = List.of(new NodeTypes.Pin(PARTS, PARTS));
        final List<NodeTypes.Pin> out = List.of(new NodeTypes.Pin(PARTS, PARTS));
        shape(BOX, "Box", List.of(FROM, TO), this::box);
        shape(PLANE, "Plane", List.of(AXIS, AT, FROM, TO, FACING), this::plane);
        shape(DIAGONAL, "Diagonal Plane", List.of(START, END, FROM, TO, FACING), this::diagonal);
        shape(CROSS, "Cross", List.of(FROM, TO, INSET), this::cross);
        shape(VOXELS, "Voxels", List.of(RESOLUTION, BOXES), this::voxels);
        shape(SPOTS, "Spots", List.of(SIZE, SPOT_LIST, COUNT, SEED), this::spots);
        register(
                JOIN,
                "Join",
                COMBINING,
                JOIN_INPUTS.stream().map(pin -> new NodeTypes.Pin(pin, PARTS)).toList(),
                out,
                List.of(),
                input -> {
                    final List<Part> all = new ArrayList<>();
                    for (String pin : JOIN_INPUTS) {
                        all.addAll(input.parts(pin));
                    }
                    return all;
                });
        register(MIRROR, "Mirror", TRANSFORMS, in, out, List.of(AXES), ModelLibrary::mirror);
        register(REPEAT, "Repeat", TRANSFORMS, in, out, List.of(COUNT, STEP), ModelLibrary::repeat);
        register(TURN, "Turn", TRANSFORMS, in, out, List.of(ROTATION), ModelLibrary::turn);
        register(
                CONDITION,
                "Condition",
                TRANSFORMS,
                in,
                out,
                List.of(TEST),
                input -> passes(input) ? input.parts(PARTS) : List.of());
        ShapeNodes.install(this);
        FieldNode.install(this);
        SdfNodes.install(this);
        PartNodes.install(this);
        registerGeometry(
                MERGE,
                "Merge on Grid",
                OUTPUTS,
                in,
                List.of(new NodeTypes.Pin(MESH, MESH)),
                List.of(),
                ModelLibrary::merge);
        registerGeometry(
                LINES,
                "Lines",
                OUTPUTS,
                List.of(new NodeTypes.Pin(MESH, MESH)),
                List.of(new NodeTypes.Pin(MESH, MESH)),
                List.of(SLOT, LINE_WIDTH, LINE_ANGLE, LINE_WITHOUT, LINE_OUTLINE),
                ModelLibrary::lines);
        registerGeometry(
                OUTPUT,
                "Block Output",
                OUTPUTS,
                List.of(new NodeTypes.Pin(MESH, MESH)),
                List.of(),
                List.of(SLOTS, CELLS, PARAMETERS, VARIANTS, MESH_NAME, BUDGET),
                input -> input.mesh(MESH));
    }

    /**
     * Mesh grid parts as a block's are meshed: faces hidden where parts touch, merged where they
     * lie flat together, and split where a merged edge meets a corner.
     *
     * @param input The parts, with the model's footprint and slots.
     * @return The mesh, which remembers the parts it was made from.
     */
    private static Geometry merge(@NonNull NodeInput input) {
        final PartList list = new PartList(input.footprint());
        for (Part part : input.parts(PARTS)) {
            list.add(part);
        }
        return Geometry.Mesh.onGrid(ModelMesher.build(list, input.slots()), list);
    }

    /**
     * Draw lines on a mesh merged on the grid.
     *
     * @param input The mesh, and how to draw them.
     * @return The mesh with lines, which still remembers the parts it was made from.
     */
    private static Geometry lines(@NonNull NodeInput input) {
        final Geometry.Mesh mesh = input.mesh(MESH);
        if (mesh.grid() == null) {
            throw new GridException("lines go on a mesh on the grid, as Merge on Grid makes");
        }
        final String outline = input.text(LINE_OUTLINE);
        if (!outline.isEmpty() && !TRUE.equals(outline) && !FALSE.equals(outline)) {
            throw new GridException("outline is true or false, not " + outline);
        }
        final Set<String> without = new LinkedHashSet<>();
        for (String slot : input.text(LINE_WITHOUT).split(",")) {
            if (!slot.isBlank()) {
                without.add(slot.strip());
            }
        }
        return Geometry.Mesh.onGrid(
                EdgeLines.add(
                        mesh.grid().built(),
                        input.slots(),
                        new EdgeLines.Settings(
                                input.name(SLOT),
                                input.real(LINE_WIDTH),
                                input.real(LINE_ANGLE, USUAL_ANGLE),
                                without,
                                !FALSE.equals(outline))),
                mesh.grid().parts());
    }

    /**
     * Register a node type.
     *
     * @param id Its ID.
     * @param title Its title.
     * @param category Where it is listed in the editor's search.
     * @param inputs Its inputs.
     * @param outputs Its outputs.
     * @param params Its parameters, all defaulting to empty.
     * @param node What it does.
     */
    void register(
            @NonNull String id,
            @NonNull String title,
            @NonNull String category,
            @NonNull List<NodeTypes.Pin> inputs,
            @NonNull List<NodeTypes.Pin> outputs,
            @NonNull List<String> params,
            @NonNull ModelNode node) {
        registerGeometry(
                id,
                title,
                category,
                inputs,
                outputs,
                params,
                input -> new Geometry.Parts(node.evaluate(input)));
    }

    /**
     * Register a node type that gives something other than grid parts.
     *
     * @param id Its ID.
     * @param title Its title.
     * @param category Where it is listed in the editor's search.
     * @param inputs Its inputs.
     * @param outputs Its outputs.
     * @param params Its parameters, all defaulting to empty.
     * @param node What it does.
     */
    void registerGeometry(
            @NonNull String id,
            @NonNull String title,
            @NonNull String category,
            @NonNull List<NodeTypes.Pin> inputs,
            @NonNull List<NodeTypes.Pin> outputs,
            @NonNull List<String> params,
            @NonNull GeometryNode node) {
        final List<NodeTypes.Param> list = new ArrayList<>();
        for (String param : params) {
            list.add(new NodeTypes.Param(param, ""));
        }
        nodeTypes.register(
                new NodeTypes.NodeType(id, title, category, inputs, outputs, list, VERSION));
        nodes.put(id, node);
    }

    /**
     * Register a shape node: no inputs, and a part's name, slot, face slots, hiding and texture
     * origin besides its own parameters.
     *
     * @param id Its ID.
     * @param title Its title.
     * @param params Its own parameters.
     * @param node What it does.
     */
    void shape(
            @NonNull String id,
            @NonNull String title,
            @NonNull List<String> params,
            @NonNull ModelNode node) {
        final List<String> all = new ArrayList<>(List.of(NAME, SLOT, FACES, HIDES, UV));
        all.addAll(params);
        register(id, title, SHAPES, List.of(), List.of(new NodeTypes.Pin(PARTS, PARTS)), all, node);
    }

    /**
     * Whether a condition node's test passes.
     *
     * @param input The node's input; its parts aren't needed.
     * @return True if its test isn't 0.
     * @throws GridException If the test is missing or isn't a number.
     */
    public static boolean passes(@NonNull NodeInput input) {
        final String text = input.text(TEST);
        if (text.isEmpty()) {
            throw new GridException("a condition needs a test");
        }
        final IntExpression.Value test = input.evaluate(text);
        if (test.isName()) {
            throw new GridException("the test " + text + " isn't a number");
        }
        return test.number() != 0;
    }

    /**
     * What a node type does.
     *
     * @param type The type's ID.
     * @return What it does, or null for a type with no evaluation, like the editor's reroutes.
     */
    public GeometryNode get(@NonNull String type) {
        return nodes.get(type);
    }

    /**
     * An empty graph of this library's types.
     *
     * @return The graph.
     */
    public Graph newGraph() {
        return new Graph(nodeTypes, pinTypes);
    }

    /**
     * A part's name.
     *
     * @param input The node's input.
     * @return The name.
     */
    static String partName(@NonNull NodeInput input) {
        final String name = input.text(NAME);
        if (name.isEmpty()) {
            throw new GridException("a part needs a name");
        }
        return name;
    }

    /**
     * Make a part from a shape node's common parameters.
     *
     * @param input The node's input.
     * @param name The part's name.
     * @param shape Its shape.
     * @return The part.
     */
    static Part part(@NonNull NodeInput input, @NonNull String name, @NonNull Primitive shape) {
        final String slotText = input.name(SLOT);
        final String slot = slotText.isEmpty() ? input.slots().getFirst() : slotText;
        final Map<Face, String> faces = new EnumMap<>(Face.class);
        final String faceText = input.text(FACES);
        if (!faceText.isEmpty()) {
            for (String entry : faceText.split(",")) {
                final String[] pair = entry.split(":", 2);
                if (pair.length != 2) {
                    throw new GridException("face slots are like +y: top, not " + entry.strip());
                }
                faces.put(face(pair[0].strip()), input.evaluate(pair[1].strip()).toString());
            }
        }
        final String hides = input.text(HIDES);
        final boolean hide = hides.isEmpty() ? !(shape instanceof Plane) : TRUE.equals(hides);
        boolean fromPart = false;
        boolean meters = false;
        for (String word : input.text(UV).split("[\\s,]+")) {
            switch (word) {
                case "", UV_MODEL -> {
                    // The default
                }
                case UV_PART -> fromPart = true;
                case UV_METERS -> meters = true;
                default ->
                        throw new GridException(
                                "uv is model or part, and meters to keep 16 texels per meter on"
                                        + " finer voxels, not "
                                        + input.text(UV));
            }
        }
        if (!TRUE.equals(hides) && !FALSE.equals(hides) && !hides.isEmpty()) {
            throw new GridException("hides is true or false, not " + hides);
        }
        return new Part(name, shape, slot, faces, hide, fromPart, meters);
    }

    /**
     * A face from its recipe name.
     *
     * @param name Like {@code +y} or {@code -x}.
     * @return The face.
     */
    static Face face(@NonNull String name) {
        if (name.length() == 2 && (name.charAt(0) == '+' || name.charAt(0) == '-')) {
            final int axis = "xyz".indexOf(name.charAt(1));
            if (axis >= 0) {
                return Face.of(axis, name.charAt(0) == '+' ? 1 : -1);
            }
        }
        throw new GridException("a face is +x, -x, +y, -y, +z or -z, not " + name);
    }

    /**
     * An axis from its name.
     *
     * @param name x, y or z.
     * @return 0, 1 or 2.
     */
    static int axis(@NonNull String name) {
        final int axis = List.of(AXIS_NAMES).indexOf(name.strip());
        if (axis < 0) {
            throw new GridException("an axis is x, y or z, not " + name);
        }
        return axis;
    }

    /**
     * Which sides of a plane are drawn.
     *
     * @param input The node's input.
     * @return The facing; both when unset.
     */
    static Plane.Facing facing(@NonNull NodeInput input) {
        return switch (input.text(FACING)) {
            case "", "both" -> Plane.Facing.BOTH;
            case "front", "+" -> Plane.Facing.FRONT;
            case "back", "-" -> Plane.Facing.BACK;
            default ->
                    throw new GridException(
                            "facing is front, back or both, not " + input.text(FACING));
        };
    }

    /**
     * Points in steps, as units.
     *
     * @param steps The steps.
     * @return The units.
     */
    static int[] units(int @NonNull [] steps) {
        final int[] units = new int[steps.length];
        for (int i = 0; i < steps.length; ++i) {
            units[i] = Grid.steps(steps[i]);
        }
        return units;
    }

    /**
     * Run a shape's work, naming the part in any error.
     *
     * @param name The part's name.
     * @param work The work.
     * @return Its parts.
     */
    static List<Part> named(@NonNull String name, @NonNull Supplier<List<Part>> work) {
        try {
            return work.get();
        } catch (GridException e) {
            if (e.getMessage().startsWith("part ")) {
                throw e;
            }
            throw e.inPart(name);
        }
    }

    /**
     * A box node.
     *
     * @param input Its input.
     * @return The box part.
     */
    private List<Part> box(@NonNull NodeInput input) {
        final String name = partName(input);
        return named(
                name,
                () -> {
                    final int[] from = input.integers(FROM, 3);
                    final int[] to = input.integers(TO, 3);
                    return List.of(
                            part(
                                    input,
                                    name,
                                    Box.steps(from[0], from[1], from[2], to[0], to[1], to[2])));
                });
    }

    /**
     * A plane node.
     *
     * @param input Its input.
     * @return The plane part.
     */
    private List<Part> plane(@NonNull NodeInput input) {
        final String name = partName(input);
        return named(
                name,
                () -> {
                    final Plane plane =
                            Plane.facingAxis(
                                    axis(input.text(AXIS)),
                                    Grid.steps(input.integer(AT)),
                                    units(input.integers(FROM, 2)),
                                    units(input.integers(TO, 2)),
                                    facing(input));
                    return List.of(part(input, name, plane));
                });
    }

    /**
     * A diagonal plane node.
     *
     * @param input Its input.
     * @return The plane part.
     */
    private List<Part> diagonal(@NonNull NodeInput input) {
        final String name = partName(input);
        return named(
                name,
                () -> {
                    final Plane plane =
                            Plane.diagonal(
                                    units(input.integers(START, 2)),
                                    units(input.integers(END, 2)),
                                    Grid.steps(input.integer(FROM)),
                                    Grid.steps(input.integer(TO)),
                                    facing(input));
                    return List.of(part(input, name, plane));
                });
    }

    /**
     * A cross node: two two-sided diagonal planes through the cell, named after the part and the
     * part with {@code .2}.
     *
     * @param input Its input.
     * @return The two plane parts.
     */
    private List<Part> cross(@NonNull NodeInput input) {
        final String name = partName(input);
        return named(
                name,
                () -> {
                    final int inset = input.integer(INSET, 0);
                    final int low = Grid.steps(inset);
                    final int high = Grid.steps(Grid.STEPS_PER_CELL - inset);
                    final int bottom = Grid.steps(input.integer(FROM));
                    final int top = Grid.steps(input.integer(TO));
                    final Plane first =
                            Plane.diagonal(
                                    new int[] {low, low},
                                    new int[] {high, high},
                                    bottom,
                                    top,
                                    Plane.Facing.BOTH);
                    final Plane second =
                            Plane.diagonal(
                                    new int[] {high, low},
                                    new int[] {low, high},
                                    bottom,
                                    top,
                                    Plane.Facing.BOTH);
                    return List.of(part(input, name, first), part(input, name + ".2", second));
                });
    }

    /**
     * A voxels node: a grid over the boxes' bounds, each box filled with the part's slot.
     *
     * @param input Its input.
     * @return The voxel part.
     */
    private List<Part> voxels(@NonNull NodeInput input) {
        final String name = partName(input);
        return named(
                name,
                () -> {
                    final int resolution = input.integer(RESOLUTION, 1);
                    final List<Box> boxes = new ArrayList<>();
                    for (String entry : input.text(BOXES).split(";")) {
                        if (entry.isBlank()) {
                            continue;
                        }
                        boxes.add(input.box(BOXES, "a voxel box", entry.strip(), resolution));
                    }
                    if (boxes.isEmpty()) {
                        throw new GridException("voxels need at least one box");
                    }
                    Box bounds = boxes.getFirst();
                    for (Box box : boxes) {
                        bounds =
                                Box.around(
                                        bounds.from().min(box.from()), bounds.to().max(box.to()));
                    }
                    final VoxelGrid grid = new VoxelGrid(bounds, resolution);
                    final Part template = part(input, name, bounds);
                    final int slot = ShapeNodes.slotNumber(input, template);
                    for (Box box : boxes) {
                        grid.fill(box, slot);
                    }
                    return List.of(template.withShape(name, grid));
                });
    }

    /**
     * A spots node: a small box at each spot, named after the part and the spot's number from 1.
     *
     * @param input Its input.
     * @return The spot parts.
     */
    private List<Part> spots(@NonNull NodeInput input) {
        final String name = partName(input);
        return named(
                name,
                () -> {
                    final int[] size = input.integers(SIZE, 3);
                    final List<String> places = new ArrayList<>();
                    for (String entry : input.text(SPOT_LIST).split(";")) {
                        if (!entry.isBlank()) {
                            places.add(entry);
                        }
                    }
                    final boolean[] kept = keptSpots(input, places.size());
                    final List<Part> spots = new ArrayList<>();
                    for (int index = 0; index < places.size(); ++index) {
                        if (!kept[index]) {
                            continue;
                        }
                        final int[] at = input.integers(SPOT_LIST, places.get(index), 3);
                        final int number = index + 1;
                        spots.add(
                                part(
                                        input,
                                        name + "." + number,
                                        Box.steps(
                                                at[0],
                                                at[1],
                                                at[2],
                                                at[0] + size[0],
                                                at[1] + size[1],
                                                at[2] + size[2])));
                    }
                    return spots;
                });
    }

    /**
     * Which spots a spots node keeps: all of them, or with a count, that many picked by its seed.
     * The picks for a count are the first of one seeded order, so a larger count keeps every spot a
     * smaller one does, and each spot keeps its number.
     *
     * @param input The node's input.
     * @param places How many spots there are.
     * @return Whether each is kept.
     */
    private static boolean[] keptSpots(@NonNull NodeInput input, int places) {
        final boolean[] kept = new boolean[places];
        if (input.text(COUNT).isEmpty()) {
            Arrays.fill(kept, true);
            return kept;
        }
        final int count = input.integer(COUNT);
        if (count < 0) {
            throw new GridException("a spot count can't be below 0, not " + count);
        }
        final long seed = input.integer(SEED, 0);
        final List<Integer> order = new ArrayList<>();
        for (int i = 0; i < places; ++i) {
            order.add(i);
        }
        // Random's sequence for a seed is fixed by its specification, so picks never change
        Collections.shuffle(order, new Random(seed));
        for (int i = 0; i < Math.min(count, places); ++i) {
            kept[order.get(i)] = true;
        }
        return kept;
    }

    /**
     * A mirror node: the parts, then a copy for each combination of the axes, named with the axes'
     * letters, like {@code leg.x}, {@code leg.z} and {@code leg.xz}.
     *
     * @param input Its input.
     * @return The parts and their copies.
     */
    private static List<Part> mirror(@NonNull NodeInput input) {
        final List<Integer> axes = new ArrayList<>();
        for (String axis : input.text(AXES).split(",")) {
            if (!axis.isBlank()) {
                final int index = axis(axis);
                if (!axes.contains(index)) {
                    axes.add(index);
                }
            }
        }
        axes.sort(Integer::compare);
        final List<Part> parts = input.parts(PARTS);
        final List<Part> out = new ArrayList<>(parts);
        for (int mask = 1; mask < 1 << axes.size(); ++mask) {
            final boolean[] flip = new boolean[3];
            final StringBuilder suffix = new StringBuilder(".");
            for (int bit = 0; bit < axes.size(); ++bit) {
                if ((mask & (1 << bit)) != 0) {
                    flip[axes.get(bit)] = true;
                    suffix.append(AXIS_NAMES[axes.get(bit)]);
                }
            }
            final Transform transform = Transform.mirror(flip[0], flip[1], flip[2]);
            for (Part part : parts) {
                out.add(part.transformed(transform, part.name() + suffix));
            }
        }
        return out;
    }

    /**
     * A repeat node: the parts, then copies each a step further, named with their number, like
     * {@code rung.1}.
     *
     * @param input Its input.
     * @return The parts and their copies.
     */
    private static List<Part> repeat(@NonNull NodeInput input) {
        final int count = input.integer(COUNT);
        if (count < 1) {
            throw new GridException("a repeat's count is at least 1, not " + count);
        }
        final int[] step = units(input.integers(STEP, 3));
        final List<Part> parts = input.parts(PARTS);
        final List<Part> out = new ArrayList<>(parts);
        for (int copy = 1; copy < count; ++copy) {
            final Transform move = Transform.move(Vec.of(step).times(copy));
            for (Part part : parts) {
                out.add(part.transformed(move, part.name() + "." + copy));
            }
        }
        return out;
    }

    /**
     * A turn node: the parts turned about the origin cell's middle.
     *
     * @param input Its input.
     * @return The turned parts.
     */
    private static List<Part> turn(@NonNull NodeInput input) {
        final Transform turn = Transform.turn(input.integer(ROTATION));
        final List<Part> out = new ArrayList<>();
        for (Part part : input.parts(PARTS)) {
            out.add(part.transformed(turn, part.name()));
        }
        return out;
    }
}
