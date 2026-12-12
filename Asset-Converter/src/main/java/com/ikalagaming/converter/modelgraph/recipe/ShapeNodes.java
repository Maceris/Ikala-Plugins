package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Round;
import com.ikalagaming.converter.modelgraph.grid.Transform;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.modelgraph.grid.Voxels;
import com.ikalagaming.graphics.bake.Face;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The shapes and operations beyond the basic ones: lathes, frames, panels, steps, arrays of copies,
 * and voxel union, subtraction and intersection. They are registered in {@link ModelLibrary} like
 * the others, so recipes and the node editor see one set of node types.
 */
final class ShapeNodes {
    /** Stacked rings of voxels. */
    public static final String LATHE = "model/lathe";

    /** A rectangle of four bars. */
    public static final String FRAME = "model/frame";

    /** A box flush to a face of the origin cell. */
    public static final String PANEL = "model/panel";

    /** A bevel or stair as stepped boxes. */
    public static final String STEPS = "model/steps";

    /** Copies on a grid in two or three dimensions. */
    public static final String ARRAY = "model/array";

    /** Two lists of parts combined into one voxel part. */
    public static final String COMBINE = "model/combine";

    /** A lathe's middle on the ground plan, x and z. */
    public static final String CENTER = "center";

    /** A lathe's layers, each {@code from, to, radius}, separated by semicolons. */
    public static final String LAYERS = "layers";

    /** A lathe layer's radius. */
    public static final String RADIUS = "radius";

    /** Boxes scattered by a seed, as voxels, like a plant's leaves. */
    public static final String CLUSTER = "model/cluster";

    /** The box a cluster scatters in. */
    public static final String IN = "in";

    /** A smooth lathe's side count; voxels when unset. */
    public static final String SIDES = "sides";

    /** A hollow lathe's wall. */
    public static final String WALL = "wall";

    /** A frame's bar width. */
    public static final String WIDTH = "width";

    /** A panel's cell face, or the way steps climb. */
    public static final String FACE = "face";

    /** How far a panel stands out from its face. */
    public static final String DEPTH = "depth";

    /** Which way steps climb, like {@code +z}. */
    public static final String TOWARD = "toward";

    /** Which way steps rise, {@code +y} unless set. */
    public static final String UP = "up";

    /** A combination's operation: union, subtract or intersect. */
    public static final String OPERATION = "operation";

    /** Not made. */
    private ShapeNodes() {}

    /**
     * Register the node types.
     *
     * @param library The library.
     */
    static void install(@NonNull ModelLibrary library) {
        library.shape(
                LATHE,
                "Lathe",
                List.of(CENTER, LAYERS, WALL, ModelLibrary.RESOLUTION, SIDES, ModelLibrary.AXIS),
                ShapeNodes::lathe);
        library.shape(
                CLUSTER,
                "Cluster",
                List.of(
                        IN,
                        ModelLibrary.COUNT,
                        ModelLibrary.SIZE,
                        ModelLibrary.SEED,
                        ModelLibrary.RESOLUTION),
                ShapeNodes::cluster);
        library.shape(
                FRAME,
                "Frame",
                List.of(ModelLibrary.FROM, ModelLibrary.TO, WIDTH, ModelLibrary.AXIS),
                ShapeNodes::frame);
        library.shape(
                PANEL,
                "Panel",
                List.of(FACE, ModelLibrary.FROM, ModelLibrary.TO, DEPTH),
                ShapeNodes::panel);
        library.shape(
                STEPS,
                "Steps",
                List.of(ModelLibrary.FROM, ModelLibrary.TO, ModelLibrary.COUNT, TOWARD, UP),
                ShapeNodes::steps);
        final List<NodeTypes.Pin> in =
                List.of(new NodeTypes.Pin(ModelLibrary.PARTS, ModelLibrary.PARTS));
        final List<NodeTypes.Pin> out =
                List.of(new NodeTypes.Pin(ModelLibrary.PARTS, ModelLibrary.PARTS));
        library.register(
                ARRAY,
                "Array",
                ModelLibrary.TRANSFORMS,
                in,
                out,
                List.of(ModelLibrary.COUNT, ModelLibrary.STEP),
                ShapeNodes::array);
        library.register(
                COMBINE,
                "Combine Voxels",
                ModelLibrary.COMBINING,
                List.of(
                        new NodeTypes.Pin(ModelLibrary.FIRST, ModelLibrary.PARTS),
                        new NodeTypes.Pin(ModelLibrary.SECOND, ModelLibrary.PARTS)),
                out,
                List.of(ModelLibrary.NAME, OPERATION),
                ShapeNodes::combine);
    }

    /**
     * The slot number a part's voxels hold: its slot's place in the model's list, from 1.
     *
     * @param input The node's input.
     * @param part The part.
     * @return The number.
     */
    static int slotNumber(@NonNull NodeInput input, @NonNull Part part) {
        final int slot = input.slots().indexOf(part.slot()) + 1;
        if (slot == 0) {
            throw new GridException(
                    "slot " + part.slot() + " is not one of the model's slots " + input.slots());
        }
        return slot;
    }

    /**
     * A lathe: layers of voxels whose middles are within a radius of a center on the ground plan,
     * keeping only a ring a wall thick when the wall is set.
     *
     * @param input Its input.
     * @return The voxel part.
     */
    private static List<Part> lathe(@NonNull NodeInput input) {
        if (!input.text(SIDES).isEmpty()) {
            return roundLathe(input);
        }
        if (!input.text(ModelLibrary.AXIS).isEmpty()) {
            throw new GridException("a lathe's axis needs sides; a voxel lathe stands on y");
        }
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final int resolution = input.resolution();
                    final int[] center = input.units(CENTER, input.text(CENTER), 2, resolution);
                    final int wall = input.text(WALL).isEmpty() ? 0 : input.unit(WALL, resolution);
                    if (wall < 0) {
                        throw new GridException("a lathe's wall can't be below 0");
                    }
                    final List<int[]> layers = new ArrayList<>();
                    Box bounds = null;
                    for (String entry : input.text(LAYERS).split(";")) {
                        if (entry.isBlank()) {
                            continue;
                        }
                        final int[] layer = input.units(LAYERS, entry, 3, resolution);
                        if (layer[2] <= 0) {
                            throw new GridException("a lathe layer's radius is above 0");
                        }
                        final Box box =
                                new Box(
                                        new Vec(
                                                center[0] - layer[2],
                                                layer[0],
                                                center[1] - layer[2]),
                                        new Vec(
                                                center[0] + layer[2],
                                                layer[1],
                                                center[1] + layer[2]));
                        bounds =
                                bounds == null
                                        ? box
                                        : Box.around(
                                                bounds.from().min(box.from()),
                                                bounds.to().max(box.to()));
                        layers.add(layer);
                    }
                    if (bounds == null) {
                        throw new GridException("a lathe needs at least one layer");
                    }
                    final Part template = ModelLibrary.part(input, name, bounds);
                    final int slot = slotNumber(input, template);
                    final VoxelGrid grid = new VoxelGrid(bounds, resolution);
                    for (int y = 0; y < grid.count(1); ++y) {
                        for (int z = 0; z < grid.count(2); ++z) {
                            for (int x = 0; x < grid.count(0); ++x) {
                                final Vec middle = grid.middle(x, y, z);
                                final long dx = middle.x() - 2L * center[0];
                                final long dz = middle.z() - 2L * center[1];
                                final long distance = dx * dx + dz * dz;
                                for (int[] layer : layers) {
                                    if (middle.y() < 2 * layer[0] || middle.y() > 2 * layer[1]) {
                                        continue;
                                    }
                                    final long outer = 2L * layer[2];
                                    final long inner = 2L * (layer[2] - wall);
                                    if (distance <= outer * outer
                                            && (wall == 0
                                                    || inner <= 0
                                                    || distance > inner * inner)) {
                                        grid.set(x, y, z, slot);
                                    }
                                }
                            }
                        }
                    }
                    return List.of(template.withShape(name, grid));
                });
    }

    /**
     * A smooth lathe: layers of a regular polygon with flat sides a radius from a middle, about an
     * axis.
     *
     * @param input Its input.
     * @return The round part.
     */
    private static List<Part> roundLathe(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final int resolution = input.resolution();
                    final int axis =
                            input.text(ModelLibrary.AXIS).isEmpty()
                                    ? 1
                                    : ModelLibrary.axis(input.text(ModelLibrary.AXIS));
                    final int u = axis == 0 ? 1 : 0;
                    final int v = axis == 2 ? 1 : 2;
                    final int[] center = input.units(CENTER, input.text(CENTER), 2, resolution);
                    final int wall = input.text(WALL).isEmpty() ? 0 : input.unit(WALL, resolution);
                    final List<Box> layers = new ArrayList<>();
                    for (String entry : input.text(LAYERS).split(";")) {
                        if (entry.isBlank()) {
                            continue;
                        }
                        final int[] layer = input.units(LAYERS, entry, 3, resolution);
                        if (layer[2] <= 0) {
                            throw new GridException("a lathe layer's radius is above 0");
                        }
                        final int[] low = new int[3];
                        final int[] high = new int[3];
                        low[axis] = layer[0];
                        high[axis] = layer[1];
                        low[u] = center[0] - layer[2];
                        high[u] = center[0] + layer[2];
                        low[v] = center[1] - layer[2];
                        high[v] = center[1] + layer[2];
                        layers.add(new Box(Vec.of(low), Vec.of(high)));
                    }
                    final Round round = new Round(axis, layers, wall, input.integer(SIDES));
                    return List.of(ModelLibrary.part(input, name, round));
                });
    }

    /**
     * A cluster: boxes of one size at places in a box picked by a seed, on the cluster's voxels, as
     * one voxel part. Each box lies wholly in the box it scatters in.
     *
     * @param input Its input.
     * @return The voxel part.
     */
    private static List<Part> cluster(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final int resolution = input.resolution();
                    final String[] corners = input.text(IN).split(">");
                    if (corners.length != 2) {
                        throw new GridException(
                                "a cluster's box is from > to, not " + input.text(IN));
                    }
                    final Box in =
                            new Box(
                                    Vec.of(input.units(IN, corners[0], 3, resolution)),
                                    Vec.of(input.units(IN, corners[1], 3, resolution)));
                    final int[] size =
                            input.units(
                                    ModelLibrary.SIZE,
                                    input.text(ModelLibrary.SIZE),
                                    3,
                                    resolution);
                    final int count = input.integer(ModelLibrary.COUNT);
                    final long seed =
                            input.text(ModelLibrary.SEED).isEmpty()
                                    ? 0
                                    : input.integer(ModelLibrary.SEED);
                    final int voxel = Grid.voxelSize(resolution);
                    final int[] places = new int[3];
                    for (int axis = 0; axis < 3; ++axis) {
                        if (size[axis] <= 0 || size[axis] > in.size(axis)) {
                            throw new GridException(
                                    "a cluster's boxes are bigger than 0 and fit in its box");
                        }
                        places[axis] = (in.size(axis) - size[axis]) / voxel + 1;
                    }
                    final Part template = ModelLibrary.part(input, name, in);
                    final int slot = slotNumber(input, template);
                    final VoxelGrid grid = new VoxelGrid(in, resolution);
                    // Random's sequence for a seed is fixed by its specification
                    final java.util.Random random = new java.util.Random(seed);
                    for (int i = 0; i < count; ++i) {
                        final int[] low = new int[3];
                        final int[] high = new int[3];
                        for (int axis = 0; axis < 3; ++axis) {
                            low[axis] = in.from().get(axis) + random.nextInt(places[axis]) * voxel;
                            high[axis] = low[axis] + size[axis];
                        }
                        grid.fill(new Box(Vec.of(low), Vec.of(high)), slot);
                    }
                    return List.of(template.withShape(name, grid));
                });
    }

    /**
     * A frame: four bars around a rectangle, in the box's two axes other than the one the hole goes
     * through, which is its thinnest unless set.
     *
     * @param input Its input.
     * @return The bars: {@code name.1} and {@code .2} along the first axis, {@code .3} and {@code
     *     .4} between them.
     */
    private static List<Part> frame(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final int[] from = ModelLibrary.units(input.integers(ModelLibrary.FROM, 3));
                    final int[] to = ModelLibrary.units(input.integers(ModelLibrary.TO, 3));
                    final Box outer = new Box(Vec.of(from), Vec.of(to));
                    final int width = Grid.steps(input.integer(WIDTH));
                    int axis;
                    if (input.text(ModelLibrary.AXIS).isEmpty()) {
                        axis = 0;
                        for (int a = 1; a < 3; ++a) {
                            if (outer.size(a) < outer.size(axis)) {
                                axis = a;
                            }
                        }
                    } else {
                        axis = ModelLibrary.axis(input.text(ModelLibrary.AXIS));
                    }
                    final int u = axis == 0 ? 1 : 0;
                    final int v = axis == 2 ? 1 : 2;
                    if (width <= 0 || 2 * width >= outer.size(u) || 2 * width >= outer.size(v)) {
                        throw new GridException(
                                "a frame's bars are wider than 0 and leave a hole, not "
                                        + Grid.format(width));
                    }
                    final List<Part> bars = new ArrayList<>();
                    final int[][] corners = {
                        // Along u, at the low and high v
                        {from[u], from[v], to[u], from[v] + width},
                        {from[u], to[v] - width, to[u], to[v]},
                        // Along v, between them, at the low and high u
                        {from[u], from[v] + width, from[u] + width, to[v] - width},
                        {to[u] - width, from[v] + width, to[u], to[v] - width}
                    };
                    for (int i = 0; i < corners.length; ++i) {
                        final int[] low = from.clone();
                        final int[] high = to.clone();
                        low[u] = corners[i][0];
                        low[v] = corners[i][1];
                        high[u] = corners[i][2];
                        high[v] = corners[i][3];
                        bars.add(
                                ModelLibrary.part(
                                        input,
                                        name + "." + (i + 1),
                                        new Box(Vec.of(low), Vec.of(high))));
                    }
                    return bars;
                });
    }

    /**
     * A panel: a box flush to a face of the origin cell, standing out by its depth.
     *
     * @param input Its input.
     * @return The panel part.
     */
    private static List<Part> panel(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final Face face = ModelLibrary.face(input.text(FACE));
                    final int axis = face.getAxis();
                    final int depth =
                            Grid.steps(input.text(DEPTH).isEmpty() ? 1 : input.integer(DEPTH));
                    final int[] from = ModelLibrary.units(input.integers(ModelLibrary.FROM, 2));
                    final int[] to = ModelLibrary.units(input.integers(ModelLibrary.TO, 2));
                    final int[] low = new int[3];
                    final int[] high = new int[3];
                    int other = 0;
                    for (int a = 0; a < 3; ++a) {
                        if (a == axis) {
                            continue;
                        }
                        low[a] = from[other];
                        high[a] = to[other];
                        ++other;
                    }
                    if (face.getSign() > 0) {
                        low[axis] = Grid.UNITS_PER_CELL - depth;
                        high[axis] = Grid.UNITS_PER_CELL;
                    } else {
                        low[axis] = 0;
                        high[axis] = depth;
                    }
                    return List.of(
                            ModelLibrary.part(input, name, new Box(Vec.of(low), Vec.of(high))));
                });
    }

    /**
     * Steps: the box cut into layers along the way it rises, each reaching from the far side a
     * little less far than the one below, so they climb toward a face.
     *
     * @param input Its input.
     * @return The steps, {@code name.1} at the bottom.
     */
    private static List<Part> steps(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final int[] from = ModelLibrary.units(input.integers(ModelLibrary.FROM, 3));
                    final int[] to = ModelLibrary.units(input.integers(ModelLibrary.TO, 3));
                    final int count = input.integer(ModelLibrary.COUNT);
                    final Face toward = ModelLibrary.face(input.text(TOWARD));
                    final Face up =
                            input.text(UP).isEmpty()
                                    ? Face.of(1, 1)
                                    : ModelLibrary.face(input.text(UP));
                    if (toward.getAxis() == up.getAxis()) {
                        throw new GridException("steps can't climb toward the way they rise");
                    }
                    if (count < 1) {
                        throw new GridException("steps need a count of at least 1");
                    }
                    final int rise = up.getAxis();
                    final int run = toward.getAxis();
                    final int height = to[rise] - from[rise];
                    final int depth = to[run] - from[run];
                    if (height % count != 0 || depth % count != 0) {
                        throw new GridException(
                                "steps of "
                                        + Grid.format(height)
                                        + " by "
                                        + Grid.format(depth)
                                        + " don't split into "
                                        + count
                                        + " whole steps");
                    }
                    final int stepHeight = height / count;
                    final int stepDepth = depth / count;
                    final List<Part> steps = new ArrayList<>();
                    for (int k = 0; k < count; ++k) {
                        final int[] low = from.clone();
                        final int[] high = to.clone();
                        if (up.getSign() > 0) {
                            low[rise] = from[rise] + k * stepHeight;
                            high[rise] = low[rise] + stepHeight;
                        } else {
                            high[rise] = to[rise] - k * stepHeight;
                            low[rise] = high[rise] - stepHeight;
                        }
                        if (toward.getSign() > 0) {
                            low[run] = from[run] + k * stepDepth;
                        } else {
                            high[run] = to[run] - k * stepDepth;
                        }
                        steps.add(
                                ModelLibrary.part(
                                        input,
                                        name + "." + (k + 1),
                                        new Box(Vec.of(low), Vec.of(high))));
                    }
                    return steps;
                });
    }

    /**
     * An array: the parts, then copies on a grid, named with their place along each axis that has
     * more than one, like {@code post.2.1} for the third along x and second along z.
     *
     * @param input Its input.
     * @return The parts and their copies.
     */
    private static List<Part> array(@NonNull NodeInput input) {
        final int[] count = input.integers(ModelLibrary.COUNT, 3);
        final int[] step = ModelLibrary.units(input.integers(ModelLibrary.STEP, 3));
        for (int c : count) {
            if (c < 1) {
                throw new GridException("an array's counts are at least 1");
            }
        }
        final List<Part> parts = input.parts(ModelLibrary.PARTS);
        final List<Part> out = new ArrayList<>(parts);
        for (int y = 0; y < count[1]; ++y) {
            for (int z = 0; z < count[2]; ++z) {
                for (int x = 0; x < count[0]; ++x) {
                    if (x == 0 && y == 0 && z == 0) {
                        continue;
                    }
                    final int[] at = {x, y, z};
                    final StringBuilder suffix = new StringBuilder();
                    for (int axis = 0; axis < 3; ++axis) {
                        if (count[axis] > 1) {
                            suffix.append('.').append(at[axis]);
                        }
                    }
                    final Transform move =
                            Transform.move(new Vec(x * step[0], y * step[1], z * step[2]));
                    for (Part part : parts) {
                        out.add(part.transformed(move, part.name() + suffix));
                    }
                }
            }
        }
        return out;
    }

    /**
     * Combine parts into one voxel part: everything linked into the first input, unioned, then
     * combined with everything in the second. The part takes the first part's slot and settings;
     * each voxel keeps the slot it came from.
     *
     * @param input Its input.
     * @return The voxel part, or nothing when the first input has no parts.
     */
    private static List<Part> combine(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final Voxels.Operation operation = Voxels.Operation.of(input.text(OPERATION));
                    final List<Part> first = input.parts(ModelLibrary.FIRST);
                    final List<Part> second = input.parts(ModelLibrary.SECOND);
                    if (first.isEmpty()) {
                        return List.of();
                    }
                    final List<Part> all = new ArrayList<>(first);
                    all.addAll(second);
                    int resolution = 1;
                    Box box = null;
                    for (Part part : all) {
                        resolution = Math.max(resolution, Voxels.resolutionOf(part.shape()));
                    }
                    final List<Part> covering = operation == Voxels.Operation.UNION ? all : first;
                    for (Part part : covering) {
                        final Box shape = Voxels.boxOf(part.shape());
                        box =
                                box == null
                                        ? shape
                                        : Box.around(
                                                box.from().min(shape.from()),
                                                box.to().max(shape.to()));
                    }
                    final VoxelGrid result = voxels(input, first, box, resolution);
                    if (!second.isEmpty()) {
                        Voxels.combine(operation, result, voxels(input, second, box, resolution));
                    }
                    return List.of(first.getFirst().withShape(name, result));
                });
    }

    /**
     * Put parts into one grid, later parts over earlier ones.
     *
     * @param input The node's input, for the slots.
     * @param parts The parts.
     * @param box The grid's box.
     * @param resolution Its resolution.
     * @return The grid.
     */
    private static VoxelGrid voxels(
            @NonNull NodeInput input, @NonNull List<Part> parts, @NonNull Box box, int resolution) {
        VoxelGrid grid = null;
        for (Part part : parts) {
            final VoxelGrid one;
            try {
                one = Voxels.of(part.shape(), slotNumber(input, part), box, resolution);
            } catch (GridException e) {
                throw e.inPart(part.name());
            }
            grid = grid == null ? one : Voxels.combine(Voxels.Operation.UNION, grid, one);
        }
        return grid;
    }
}
