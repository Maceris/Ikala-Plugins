package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.field.Aabb;
import com.ikalagaming.converter.modelgraph.field.Operations;
import com.ikalagaming.converter.modelgraph.field.Primitives;
import com.ikalagaming.converter.modelgraph.field.Sdf;
import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.modelgraph.grid.Voxels;
import com.ikalagaming.converter.modelgraph.mesh.FieldMesher;
import com.ikalagaming.converter.texgraph.Expression;
import com.ikalagaming.converter.texgraph.TextureNode;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The signed distance field nodes: shapes in meters, the operations that combine and change them,
 * and Voxelize, which fills a part's voxels where a field is inside so a block can be shaped by
 * one. Their numbers are real formulas ({@link RealExpression}); points are three numbers separated
 * by commas, and lists of points are separated by semicolons.
 */
public final class SdfNodes {
    /** A sphere. */
    public static final String SPHERE = "field/sphere";

    /** An ellipsoid. */
    public static final String ELLIPSOID = "field/ellipsoid";

    /** A rounded box. */
    public static final String BOX = "field/box";

    /** A capsule, tapered or not. */
    public static final String CAPSULE = "field/capsule";

    /** A tube along a smooth curve. */
    public static final String SWEEP = "field/sweep";

    /** A pointed cone, curled into a hook or not. */
    public static final String CONE = "field/cone";

    /** Fields joined. */
    public static final String UNION = "field/union";

    /** One field cut by another. */
    public static final String SUBTRACT = "field/subtract";

    /** Where two fields overlap. */
    public static final String INTERSECT = "field/intersect";

    /** A field moved. */
    public static final String MOVE = "field/move";

    /** A field turned. */
    public static final String TURN = "field/turn";

    /** A field scaled. */
    public static final String SCALE = "field/scale";

    /** A field mirrored. */
    public static final String MIRROR = "field/mirror";

    /** Copies of a field in a row. */
    public static final String REPEAT = "field/repeat";

    /** A field bent. */
    public static final String BEND = "field/bend";

    /** A field twisted. */
    public static final String TWIST = "field/twist";

    /** A field tapered. */
    public static final String TAPER = "field/taper";

    /** A field's surface roughened with noise. */
    public static final String DISPLACE = "field/displace";

    /** A field's slots picked by a formula. */
    public static final String PAINT = "field/paint";

    /** Voxels filled where a field is inside. */
    public static final String VOXELIZE = "model/voxelize";

    /** Where field shapes are listed. */
    public static final String FIELDS = "Fields";

    /** Where field operations are listed. */
    public static final String FIELD_OPERATIONS = "Field operations";

    /** A shape's middle. */
    public static final String CENTER = "center";

    /** A sphere's or capsule's radius, a sweep's radii, or a cone's base radius. */
    public static final String RADIUS = "radius";

    /** An ellipsoid's radius along each axis. */
    public static final String RADII = "radii";

    /** A box's size, or a scale's factors. */
    public static final String SIZE = "size";

    /** How far a box's edges are rounded. */
    public static final String ROUND = "round";

    /** A sweep's control points. */
    public static final String POINTS = "points";

    /** Where a cone's wide end is. */
    public static final String BASE = "base";

    /** Which way a cone points. */
    public static final String DIRECTION = "direction";

    /** A cone's length. */
    public static final String LENGTH = "length";

    /** A cone's radius at its tip. */
    public static final String TIP = "tip";

    /** How far a cone curls, in degrees. */
    public static final String CURL = "curl";

    /** Which way a cone curls, or the axis a bend curls toward. */
    public static final String TOWARD = "toward";

    /** A blend radius. */
    public static final String BLEND = "blend";

    /** The field cut away. */
    public static final String CUT = "cut";

    /** A move. */
    public static final String BY = "by";

    /** Turns about each axis, in degrees. */
    public static final String ANGLES = "angles";

    /** The point a turn, scale, mirror or warp is about. */
    public static final String ABOUT = "about";

    /** A scale's factors: one for all axes, or one each. */
    public static final String FACTOR = "factor";

    /** How fast a bend or twist turns, in degrees per meter. */
    public static final String RATE = "rate";

    /** Where along its axis a taper starts. */
    public static final String START = "start";

    /** Where along its axis a taper ends. */
    public static final String END = "end";

    /** How far displacement moves the surface. */
    public static final String AMOUNT = "amount";

    /** Layers of finer noise. */
    public static final String OCTAVES = "octaves";

    /** A paint formula. */
    public static final String FORMULA = "paint";

    /** Mesh from Field: a field's surface as triangles, off the grid. */
    public static final String SURFACE = "model/surface";

    /** Mesh from Field's grid spacing, in meters. */
    public static final String SPACING = "spacing";

    /** Mesh from Field's finer boxes, as 'from > to @ spacing', separated by ;. */
    public static final String FINER = "finer";

    /** How far, in meters, reducing a field's mesh may move its surface. */
    public static final String ERROR = "error";

    /** The default spacing for meshing a field, in meters. */
    public static final double DEFAULT_SPACING = 0.002;

    /** The default error, as a part of the spacing. */
    public static final double DEFAULT_ERROR = 0.25;

    /** What separates a finer box from its spacing. */
    private static final String AT = "@";

    /** The places a paint formula reads, in meters. */
    private static final List<String> PLACE = List.of("x", "y", "z");

    /** The most voxels Voxelize fills without its box set, which a stray huge field would pass. */
    private static final long MAX_VOXELS = 1L << 21;

    /** How far from the origin a field's box may reach for Voxelize to find its own box. */
    private static final double MAX_METERS = 1000;

    /** Not made. */
    private SdfNodes() {}

    /**
     * Put the field nodes in a library.
     *
     * @param library The library.
     */
    static void install(@NonNull ModelLibrary library) {
        final List<NodeTypes.Pin> field =
                List.of(new NodeTypes.Pin(ModelLibrary.FIELD, ModelLibrary.FIELD));
        shape(
                library,
                SPHERE,
                "Sphere",
                List.of(CENTER, RADIUS),
                input ->
                        new Primitives.Sphere(
                                input.point(CENTER), input.real(RADIUS), slot(input)));
        shape(
                library,
                ELLIPSOID,
                "Ellipsoid",
                List.of(CENTER, RADII),
                input ->
                        new Primitives.Ellipsoid(
                                input.point(CENTER), input.point(RADII), slot(input)));
        shape(
                library,
                BOX,
                "Rounded Box",
                List.of(CENTER, SIZE, ROUND),
                input ->
                        new Primitives.RoundedBox(
                                input.point(CENTER),
                                input.point(SIZE),
                                input.real(ROUND, 0),
                                slot(input)));
        shape(
                library,
                CAPSULE,
                "Capsule",
                List.of(ModelLibrary.FROM, ModelLibrary.TO, RADIUS),
                input -> {
                    final double[] radii = input.reals(RADIUS, input.text(RADIUS), -1);
                    if (radii.length > 2) {
                        throw new GridException(
                                "a capsule's radius is one number, or one for each end");
                    }
                    return new Primitives.Capsule(
                            input.point(ModelLibrary.FROM),
                            input.point(ModelLibrary.TO),
                            radii[0],
                            radii[radii.length - 1],
                            slot(input));
                });
        shape(library, SWEEP, "Sweep", List.of(POINTS, RADIUS), SdfNodes::sweep);
        shape(
                library,
                CONE,
                "Cone",
                List.of(BASE, DIRECTION, LENGTH, RADIUS, TIP, CURL, TOWARD),
                input ->
                        Primitives.cone(
                                input.point(BASE),
                                input.point(DIRECTION),
                                input.real(LENGTH),
                                input.real(RADIUS),
                                input.real(TIP, 0),
                                input.real(CURL, 0),
                                input.point(TOWARD, new double[3]),
                                slot(input)));
        final List<NodeTypes.Pin> many =
                ModelLibrary.JOIN_INPUTS.stream()
                        .map(pin -> new NodeTypes.Pin(pin, ModelLibrary.FIELD))
                        .toList();
        operation(
                library,
                UNION,
                "Smooth Union",
                many,
                List.of(BLEND),
                input -> {
                    Sdf joined = null;
                    for (String pin : ModelLibrary.JOIN_INPUTS) {
                        if (input.linked(pin)) {
                            final Sdf next = input.field(pin);
                            joined =
                                    joined == null
                                            ? next
                                            : new Operations.Combined(
                                                    Operations.Blend.UNION,
                                                    joined,
                                                    next,
                                                    blend(input));
                        }
                    }
                    if (joined == null) {
                        throw new GridException("a union needs a field linked in");
                    }
                    return joined;
                });
        operation(
                library,
                SUBTRACT,
                "Smooth Subtract",
                List.of(
                        new NodeTypes.Pin(ModelLibrary.FIELD, ModelLibrary.FIELD),
                        new NodeTypes.Pin(CUT, ModelLibrary.FIELD)),
                List.of(BLEND),
                input ->
                        new Operations.Combined(
                                Operations.Blend.SUBTRACT,
                                input.field(ModelLibrary.FIELD),
                                input.field(CUT),
                                blend(input)));
        operation(
                library,
                INTERSECT,
                "Smooth Intersect",
                List.of(
                        new NodeTypes.Pin(ModelLibrary.FIRST, ModelLibrary.FIELD),
                        new NodeTypes.Pin(ModelLibrary.SECOND, ModelLibrary.FIELD)),
                List.of(BLEND),
                input ->
                        new Operations.Combined(
                                Operations.Blend.INTERSECT,
                                input.field(ModelLibrary.FIRST),
                                input.field(ModelLibrary.SECOND),
                                blend(input)));
        operation(
                library,
                MOVE,
                "Move",
                field,
                List.of(BY),
                input -> Operations.Placed.moved(input.field(ModelLibrary.FIELD), input.point(BY)));
        operation(
                library,
                TURN,
                "Turn",
                field,
                List.of(ANGLES, ABOUT),
                input ->
                        Operations.Placed.turned(
                                input.field(ModelLibrary.FIELD),
                                input.point(ANGLES),
                                about(input)));
        operation(
                library,
                SCALE,
                "Scale",
                field,
                List.of(FACTOR, ABOUT),
                input -> {
                    final double[] factor = input.reals(FACTOR, input.text(FACTOR), -1);
                    if (factor.length != 1 && factor.length != 3) {
                        throw new GridException(
                                "a scale's factor is one number, or one for each axis");
                    }
                    final double[] each =
                            factor.length == 1
                                    ? new double[] {factor[0], factor[0], factor[0]}
                                    : factor;
                    return new Operations.Scaled(
                            input.field(ModelLibrary.FIELD), each, about(input));
                });
        operation(
                library,
                MIRROR,
                "Mirror",
                field,
                List.of(ModelLibrary.AXES, ABOUT),
                input -> {
                    final boolean[] axes = new boolean[3];
                    for (String axis : input.text(ModelLibrary.AXES).split(",")) {
                        axes[axis(ModelLibrary.AXES, axis)] = true;
                    }
                    return new Operations.Mirrored(
                            input.field(ModelLibrary.FIELD), axes, about(input));
                });
        operation(
                library,
                REPEAT,
                "Repeat",
                field,
                List.of(ModelLibrary.COUNT, ModelLibrary.STEP),
                input ->
                        new Operations.Repeated(
                                input.field(ModelLibrary.FIELD),
                                input.integer(ModelLibrary.COUNT),
                                input.point(ModelLibrary.STEP)));
        operation(
                library,
                BEND,
                "Bend",
                field,
                List.of(ModelLibrary.AXIS, TOWARD, RATE, ABOUT),
                input ->
                        Operations.Warped.bend(
                                input.field(ModelLibrary.FIELD),
                                axis(ModelLibrary.AXIS, input.text(ModelLibrary.AXIS)),
                                axis(TOWARD, input.text(TOWARD)),
                                about(input),
                                input.real(RATE)));
        operation(
                library,
                TWIST,
                "Twist",
                field,
                List.of(ModelLibrary.AXIS, RATE, ABOUT),
                input ->
                        Operations.Warped.twist(
                                input.field(ModelLibrary.FIELD),
                                axis(ModelLibrary.AXIS, input.text(ModelLibrary.AXIS)),
                                about(input),
                                input.real(RATE)));
        operation(
                library,
                TAPER,
                "Taper",
                field,
                List.of(ModelLibrary.AXIS, START, END, FACTOR, ABOUT),
                input ->
                        Operations.Warped.taper(
                                input.field(ModelLibrary.FIELD),
                                axis(ModelLibrary.AXIS, input.text(ModelLibrary.AXIS)),
                                about(input),
                                input.real(START),
                                input.real(END),
                                input.real(FACTOR)));
        operation(
                library,
                DISPLACE,
                "Displace",
                field,
                List.of(AMOUNT, SIZE, OCTAVES, ModelLibrary.SEED),
                input ->
                        new Operations.Displaced(
                                input.field(ModelLibrary.FIELD),
                                input.real(AMOUNT),
                                input.real(SIZE),
                                input.text(OCTAVES).isEmpty() ? 1 : input.integer(OCTAVES),
                                input.text(ModelLibrary.SEED).isEmpty()
                                        ? 0
                                        : input.integer(ModelLibrary.SEED)));
        operation(library, PAINT, "Paint", field, List.of(FORMULA), SdfNodes::paint);
        library.register(
                VOXELIZE,
                "Voxelize",
                FIELD_OPERATIONS,
                field,
                List.of(new NodeTypes.Pin(ModelLibrary.PARTS, ModelLibrary.PARTS)),
                List.of(
                        ModelLibrary.NAME,
                        ModelLibrary.SLOT,
                        ModelLibrary.FACES,
                        ModelLibrary.HIDES,
                        ModelLibrary.UV,
                        ShapeNodes.IN,
                        ModelLibrary.RESOLUTION,
                        FieldNode.KEEP),
                SdfNodes::voxelize);
        library.registerGeometry(
                SURFACE,
                "Mesh from Field",
                ModelLibrary.OUTPUTS,
                field,
                List.of(new NodeTypes.Pin(ModelLibrary.MESH, ModelLibrary.MESH)),
                List.of(SPACING, FINER, ERROR),
                SdfNodes::surface);
    }

    /**
     * Mesh a field's surface.
     *
     * @param input The node's input.
     * @return The mesh.
     */
    private static Geometry surface(NodeInput input) {
        if (!input.linked(ModelLibrary.FIELD)) {
            throw new GridException("nothing is linked into field");
        }
        final double own = input.real(SPACING, DEFAULT_SPACING);
        final double spacing = Math.max(own, input.coarsest());
        final List<FieldMesher.Finer> finer = new ArrayList<>();
        for (String box : input.text(FINER).split(";")) {
            if (box.isBlank()) {
                continue;
            }
            final int at = box.indexOf(AT);
            if (at < 0) {
                throw new GridException(
                        "a finer box is 'from > to @ spacing', like '0, 0, 0 > 0.01, 0.01, 0.01"
                                + " @ 0.0005'");
            }
            final String[] ends = box.substring(0, at).split(">");
            if (ends.length != 2) {
                throw new GridException("a finer box is 'from > to @ spacing'");
            }
            final double[] from = input.reals(FINER, ends[0], 3);
            final double[] to = input.reals(FINER, ends[1], 3);
            final double fine = input.reals(FINER, box.substring(at + 1), 1)[0];
            if (input.coarsest() <= 0) {
                finer.add(new FieldMesher.Finer(Aabb.of(from, to), fine));
            }
        }
        final double error =
                spacing > own
                        ? spacing * DEFAULT_ERROR
                        : input.real(ERROR, spacing * DEFAULT_ERROR);
        try {
            final FieldMesher.Result result =
                    FieldMesher.mesh(
                            input.field(ModelLibrary.FIELD),
                            input.slots(),
                            new FieldMesher.Settings(spacing, finer, error));
            return new Geometry.Mesh(result.data(), result.slots(), Map.of(), null);
        } catch (IllegalArgumentException e) {
            throw new GridException(lowerFirst(e.getMessage()));
        }
    }

    /**
     * Register a field shape: no inputs, a slot, and its own parameters.
     *
     * @param library The library.
     * @param id Its ID.
     * @param title Its title.
     * @param params Its own parameters.
     * @param make What it makes.
     */
    private static void shape(
            ModelLibrary library,
            String id,
            String title,
            List<String> params,
            Function<NodeInput, Sdf> make) {
        final List<String> all = new ArrayList<>(params);
        all.add(ModelLibrary.SLOT);
        library.registerGeometry(
                id,
                title,
                FIELDS,
                List.of(),
                List.of(new NodeTypes.Pin(ModelLibrary.FIELD, ModelLibrary.FIELD)),
                all,
                input -> new Geometry.Field(made(make, input)));
    }

    /**
     * Register a field operation.
     *
     * @param library The library.
     * @param id Its ID.
     * @param title Its title.
     * @param inputs Its inputs.
     * @param params Its parameters.
     * @param make What it makes.
     */
    private static void operation(
            ModelLibrary library,
            String id,
            String title,
            List<NodeTypes.Pin> inputs,
            List<String> params,
            Function<NodeInput, Sdf> make) {
        library.registerGeometry(
                id,
                title,
                FIELD_OPERATIONS,
                inputs,
                List.of(new NodeTypes.Pin(ModelLibrary.FIELD, ModelLibrary.FIELD)),
                params,
                input -> new Geometry.Field(made(make, input)));
    }

    /**
     * Make a field, giving a shape's refusal of its settings as the node's error.
     *
     * @param make What makes it.
     * @param input The node's input.
     * @return The field.
     */
    private static Sdf made(Function<NodeInput, Sdf> make, NodeInput input) {
        try {
            return make.apply(input);
        } catch (IllegalArgumentException e) {
            throw new GridException(lowerFirst(e.getMessage()));
        }
    }

    /**
     * A message with its first letter lowercase, as node errors are.
     *
     * @param message The message.
     * @return It, lowercase first.
     */
    private static String lowerFirst(String message) {
        return message == null || message.isEmpty()
                ? "the settings don't make a field"
                : Character.toLowerCase(message.charAt(0)) + message.substring(1);
    }

    /**
     * A shape's slot: its own, or empty for the model's first.
     *
     * @param input The node's input.
     * @return The slot.
     */
    private static String slot(NodeInput input) {
        return input.name(ModelLibrary.SLOT);
    }

    /**
     * A blend radius, 0 when empty.
     *
     * @param input The node's input.
     * @return The radius.
     */
    private static double blend(NodeInput input) {
        return input.real(BLEND, 0);
    }

    /**
     * The point an operation is about, the origin when empty.
     *
     * @param input The node's input.
     * @return The point.
     */
    private static double[] about(NodeInput input) {
        return input.point(ABOUT, new double[3]);
    }

    /**
     * An axis by name.
     *
     * @param param The parameter, for errors.
     * @param text x, y or z.
     * @return 0, 1 or 2.
     */
    private static int axis(String param, String text) {
        return switch (text.strip()) {
            case "x" -> 0;
            case "y" -> 1;
            case "z" -> 2;
            default -> throw new GridException(param + " is x, y or z, not " + text.strip());
        };
    }

    /**
     * A sweep: its control points, and one radius for all or one each.
     *
     * @param input The node's input.
     * @return The sweep.
     */
    private static Sdf sweep(NodeInput input) {
        final List<double[]> points = input.points(POINTS);
        if (points.size() < 2) {
            throw new GridException("a sweep needs two points or more, separated by ;");
        }
        final double[] given = input.reals(RADIUS, input.text(RADIUS), -1);
        final double[] radii = new double[points.size()];
        if (given.length == 1) {
            java.util.Arrays.fill(radii, given[0]);
        } else if (given.length == points.size()) {
            System.arraycopy(given, 0, radii, 0, radii.length);
        } else {
            throw new GridException(
                    "a sweep's radius is one number, or one for each of its "
                            + points.size()
                            + " points");
        }
        return Primitives.Sweep.through(points, radii, slot(input));
    }

    /**
     * Paint: a formula of the place, x, y and z in meters, and the recipe's parameters, giving a
     * slot's number from 1, or 0 to keep the field's own. Slot names read as their numbers.
     *
     * @param input The node's input.
     * @return The painted field.
     */
    private static Sdf paint(NodeInput input) {
        final String text = input.text(FORMULA);
        if (text.isEmpty()) {
            throw new GridException("paint needs a formula");
        }
        final Map<String, Integer> variables = new LinkedHashMap<>();
        final List<Double> constants = new ArrayList<>();
        for (String place : PLACE) {
            variables.put(place, variables.size());
            constants.add(0.0);
        }
        input.variables()
                .forEach(
                        (name, value) -> {
                            if (!value.isName() && !variables.containsKey(name)) {
                                variables.put(name, variables.size());
                                constants.add(value.asDouble(name));
                            }
                        });
        for (int i = 0; i < input.slots().size(); ++i) {
            if (!variables.containsKey(input.slots().get(i))) {
                variables.put(input.slots().get(i), variables.size());
                constants.add((double) i + 1);
            }
        }
        final Expression.Term formula;
        try {
            formula = Expression.parse(text, variables);
        } catch (TextureNode.NodeException e) {
            throw new GridException("paint " + text + ": " + e.getMessage());
        }
        final double[] fixed = new double[constants.size()];
        for (int i = 0; i < fixed.length; ++i) {
            fixed[i] = constants.get(i);
        }
        final List<String> slots = input.slots();
        return new Operations.Painted(
                input.field(ModelLibrary.FIELD),
                place -> {
                    final double[] vars = fixed.clone();
                    System.arraycopy(place, 0, vars, 0, 3);
                    final double number = formula.value(vars);
                    if (!Double.isFinite(number)) {
                        return -1;
                    }
                    return (int) Math.round(number);
                },
                slots);
    }

    /**
     * Voxelize: fill a part's voxels whose middles are inside a field, each with the slot the field
     * gives there. Its box is the one set, or the field's own grown to whole voxels.
     *
     * @param input The node's input.
     * @return The voxel part.
     */
    private static List<Part> voxelize(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final Sdf field = input.field(ModelLibrary.FIELD);
                    final int resolution = input.resolution();
                    final Box in;
                    if (input.text(ShapeNodes.IN).isEmpty()) {
                        in = around(field.bounds(), resolution);
                    } else {
                        final String[] corners = input.text(ShapeNodes.IN).split(">");
                        if (corners.length != 2) {
                            throw new GridException(
                                    "a voxelized box is from > to, not "
                                            + input.text(ShapeNodes.IN));
                        }
                        in =
                                new Box(
                                        Vec.of(
                                                input.units(
                                                        ShapeNodes.IN, corners[0], 3, resolution)),
                                        Vec.of(
                                                input.units(
                                                        ShapeNodes.IN, corners[1], 3, resolution)));
                    }
                    final Part template = ModelLibrary.part(input, name, in);
                    final int own = ShapeNodes.slotNumber(input, template);
                    final VoxelGrid grid = new VoxelGrid(in, resolution);
                    final Map<String, Integer> numbers = new LinkedHashMap<>();
                    for (int y = 0; y < grid.count(1); ++y) {
                        for (int z = 0; z < grid.count(2); ++z) {
                            for (int x = 0; x < grid.count(0); ++x) {
                                final Vec middle = grid.middle(x, y, z);
                                final double mx = middle.x() / (2.0 * Grid.UNITS_PER_METER);
                                final double my = middle.y() / (2.0 * Grid.UNITS_PER_METER);
                                final double mz = middle.z() / (2.0 * Grid.UNITS_PER_METER);
                                if (field.distance(mx, my, mz) >= 0) {
                                    continue;
                                }
                                final String slot = field.slot(mx, my, mz);
                                grid.set(
                                        x,
                                        y,
                                        z,
                                        slot.isEmpty()
                                                ? own
                                                : numbers.computeIfAbsent(
                                                        slot, s -> number(input, s)));
                            }
                        }
                    }
                    Voxels.tidy(grid);
                    Voxels.keep(
                            grid,
                            input.text(FieldNode.KEEP).isEmpty()
                                    ? Voxels.Keep.ALL
                                    : Voxels.Keep.of(input.text(FieldNode.KEEP)));
                    return List.of(template.withShape(name, grid));
                });
    }

    /**
     * A slot's number in the model's list, from 1.
     *
     * @param input The node's input.
     * @param slot The slot.
     * @return The number.
     */
    private static int number(NodeInput input, String slot) {
        final int number = input.slots().indexOf(slot) + 1;
        if (number == 0) {
            throw new GridException(
                    "the field's slot "
                            + slot
                            + " is not one of the model's slots "
                            + input.slots());
        }
        return number;
    }

    /**
     * The grid box holding a field's box, grown out to whole voxels.
     *
     * @param bounds The field's box, in meters.
     * @param resolution The part's resolution.
     * @return The box, in units.
     */
    private static Box around(Aabb bounds, int resolution) {
        if (bounds.isEmpty()) {
            throw new GridException("the field is empty");
        }
        for (int axis = 0; axis < 3; ++axis) {
            if (Math.abs(bounds.min(axis)) > MAX_METERS
                    || Math.abs(bounds.max(axis)) > MAX_METERS) {
                throw new GridException(
                        "the field's box " + bounds + " is too large; set in to the part to fill");
            }
        }
        final int size = Grid.voxelSize(resolution);
        final int[] low = new int[3];
        final int[] high = new int[3];
        long voxels = 1;
        for (int axis = 0; axis < 3; ++axis) {
            low[axis] =
                    Math.floorDiv((int) Math.floor(bounds.min(axis) * Grid.UNITS_PER_METER), size)
                            * size;
            high[axis] =
                    -Math.floorDiv(-(int) Math.ceil(bounds.max(axis) * Grid.UNITS_PER_METER), size)
                            * size;
            voxels *= Math.max(1, (high[axis] - low[axis]) / size);
        }
        if (voxels > MAX_VOXELS) {
            throw new GridException(
                    "the field's box "
                            + bounds
                            + " holds "
                            + voxels
                            + " voxels; set in to the part of it to fill");
        }
        return new Box(Vec.of(low), Vec.of(high));
    }
}
