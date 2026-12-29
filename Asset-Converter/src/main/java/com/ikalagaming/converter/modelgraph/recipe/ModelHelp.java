package com.ikalagaming.converter.modelgraph.recipe;

import lombok.NonNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What each model node type and each of its settings does, in a sentence or two, for the editor's
 * tooltips and properties panel. Numbers are in steps of 1/16 m, the size of a texel.
 */
public final class ModelHelp {
    /** What each node type does, by type ID. */
    private static final Map<String, String> NODES = new HashMap<>();

    /** What each setting does, by its name, where it means the same on every node. */
    private static final Map<String, String> PARAMS = new HashMap<>();

    /** What a setting does on one node type, by {@code type/setting}, where it differs. */
    private static final Map<String, String> OVERRIDES = new HashMap<>();

    static {
        describe(ModelLibrary.BOX, "A solid box between two corners, with six faces.");
        describe(
                ModelLibrary.PLANE,
                "One flat rectangle facing along an axis, like a sign or a sheet of glass.");
        describe(
                ModelLibrary.DIAGONAL,
                "A standing plane between two points on the ground plan, like one blade of a"
                        + " grass tuft.");
        describe(
                ModelLibrary.CROSS,
                "Two standing planes crossing along the cell's diagonals, like a grass tuft or a"
                        + " flower.");
        describe(ModelLibrary.VOXELS, "A voxel grid filled with a list of boxes.");
        describe(
                ModelLibrary.SPOTS,
                "Small boxes of one size at some of a list of places, picked by a seed, like"
                        + " berries on a bush.");
        describe(
                ShapeNodes.LATHE,
                "A round shape of stacked rings around a middle, like a pot, barrel or mushroom"
                        + " stem; solid, or hollow with a wall. Made of voxels, or with sides set,"
                        + " a smooth polygon of that many sides about an axis.");
        describe(
                ShapeNodes.CLUSTER,
                "Boxes of one size scattered by a seed inside a box, as voxels, like a plant's"
                        + " leaves.");
        describe(
                FieldNode.FIELD,
                "Voxels in a box wherever a formula, usually noise, reaches a threshold: rocks,"
                        + " rubble, canopies, snow piles.");
        describe(
                ShapeNodes.FRAME,
                "Four bars around a rectangle, open along an axis, like a window.");
        describe(
                ShapeNodes.PANEL,
                "A box flush against one face of the cell, standing out by its depth, like a"
                        + " door or a button.");
        describe(ShapeNodes.STEPS, "A box cut into steps climbing toward one side, like stairs.");
        describe(
                ModelLibrary.JOIN,
                "Puts up to eight lists of parts together, in the order of its inputs; inputs left"
                        + " open add nothing.");
        describe(
                ShapeNodes.COMBINE,
                "Combines two lists of parts into one voxel part: their union, the first minus"
                        + " the second, or where they overlap.");
        describe(
                ModelLibrary.MIRROR,
                "Keeps its parts and adds copies mirrored across the cell's middle on each"
                        + " axis.");
        describe(
                ModelLibrary.REPEAT,
                "Makes copies of its parts in a row, each moved a step from the one before.");
        describe(
                ShapeNodes.ARRAY,
                "Makes copies of its parts on a grid, a count and a step along each axis.");
        describe(
                ModelLibrary.TURN,
                "Turns its parts about the cell's middle by one of the 24 cube turns.");
        describe(
                ModelLibrary.CONDITION,
                "Passes its parts on only when a test of the parameters passes, as for growth"
                        + " stages or variant shapes.");
        describe(
                ModelLibrary.MERGE,
                "Meshes grid parts as a block's are: faces hidden where parts touch, merged where"
                        + " they lie flat together, and split where an edge meets a corner.");
        describe(
                ModelLibrary.LINES,
                "Draws lines along a mesh's sharp edges and around it, like ink, as triangles in a"
                        + " slot of their own.");
        describe(
                ModelLibrary.OUTPUT,
                "The block model: a mesh merged on the grid, with its slots, footprint,"
                        + " parameters and variants.");

        describeParam(
                ModelLibrary.NAME,
                "The part's name, unique in the model, used in reports and errors.");
        describeParam(
                ModelLibrary.SLOT,
                "The material slot its faces belong to; the model's first slot if empty.");
        describeParam(
                ModelLibrary.FACES,
                "Slots for single faces, like '+y: top, -y: top' to give a log's ends their own.");
        describeParam(
                ModelLibrary.HIDES,
                "true or false: whether it hides the faces of parts it touches. Empty for the"
                        + " shape's usual: boxes and voxels hide, planes don't.");
        describeParam(
                ModelLibrary.UV,
                "Where its texture starts: model (the default), or part to start at its own low"
                        + " corner; meters keeps 16 texels per meter on finer voxels.");
        describeParam(ModelLibrary.FROM, "The low corner, as x, y, z.");
        describeParam(ModelLibrary.TO, "The high corner, as x, y, z.");
        describeParam(ModelLibrary.AXIS, "The axis it faces along: x, y or z.");
        describeParam(
                ModelLibrary.FACING,
                "Which sides are drawn: + (front), - (back) or both, the default.");
        describeParam(
                ModelLibrary.RESOLUTION,
                "Voxels per step: 1, or 2 or 4 for 1/32 m or 1/64 m voxels; numbers may then be"
                        + " halves or quarters.");
        describeParam(ModelLibrary.SIZE, "Each box's size, as x, y, z.");
        describeParam(
                ModelLibrary.SEED, "Picks the choice or scatter; another seed gives another one.");
        describeParam(ModelLibrary.COUNT, "How many.");
        describeParam(
                ModelLibrary.STEP, "How far each copy moves from the one before, as x, y, z.");
        describeParam(ModelLibrary.AXES, "The axes to mirror across, like 'x, z'.");
        describeParam(
                ModelLibrary.ROTATION,
                "Which of the 24 cube turns, 0 to 23; 0 leaves it as it is.");
        describeParam(
                ModelLibrary.TEST,
                "A formula of the parameters, like 'stage > 1'; the parts pass when it isn't 0.");
        describeParam(
                ModelLibrary.BOXES,
                "The boxes to fill, each 'from > to', separated by semicolons.");
        describeParam(ModelLibrary.START, "Where it starts on the ground plan, as x, z.");
        describeParam(ModelLibrary.END, "Where it ends on the ground plan, as x, z.");
        describeParam(
                ModelLibrary.INSET,
                "How far the planes are in from the cell's corners; 0 unless set.");
        describeParam(ShapeNodes.CENTER, "The middle on the ground plan, as x, z.");
        describeParam(
                ShapeNodes.LAYERS,
                "The rings, each 'from, to, radius' (a bottom, a top and a radius), separated by"
                        + " semicolons, like '0, 2, 5; 2, 10, 4'.");
        describeParam(ShapeNodes.WALL, "How thick a hollow shape's wall is; empty or 0 for solid.");
        describeParam(
                ShapeNodes.IN, "The box it fills, as 'from > to', like '0, 0, 0 > 16, 12, 16'.");
        describeParam(ShapeNodes.WIDTH, "How wide each bar is.");
        describeParam(ShapeNodes.FACE, "The cell face it is flush to: +x, -x, +y, -y, +z or -z.");
        describeParam(ShapeNodes.DEPTH, "How far it stands out from its face; 1 unless set.");
        describeParam(ShapeNodes.TOWARD, "The side the steps climb toward, like +z.");
        describeParam(ShapeNodes.UP, "The way the steps rise; +y unless set.");
        describeParam(
                ShapeNodes.OPERATION, "union, subtract (the first minus the second) or intersect.");
        describeParam(
                FieldNode.VALUE,
                "The formula sampled at each voxel's middle, like 'lump - py / 16'. It can read x,"
                        + " y, z in meters, px, py, pz in steps, the parameters and the named"
                        + " fields.");
        describeParam(
                FieldNode.THRESHOLD,
                "Voxels are filled where the value reaches this; 0.5 unless set.");
        describeParam(
                FieldNode.KEEP,
                "Which pieces are kept: grounded (touching the floor, the default), largest or"
                        + " all.");
        describeParam(
                FieldNode.PAINT,
                "A formula picking each voxel's slot, like 'py > 10 ? snow : stone'; the part's"
                        + " slot unless set.");
        describeParam(
                FieldNode.FIELDS,
                "Named noise the formulas read, one a line, like 'lump: noise=gradient size=6"
                        + " octaves=2 seed=3'. Noise is value, gradient, simplex, ridged, white or"
                        + " cells.");
        describeParam(ModelLibrary.SLOTS, "The material slots, in order, like 'frame, cushion'.");
        describeParam(
                ModelLibrary.CELLS, "The footprint in cells, as x, y, z; 1, 1, 1 unless set.");
        describeParam(
                ModelLibrary.PARAMETERS,
                "Whole numbers any setting can use, one 'name: formula' a line.");
        describeParam(
                ModelLibrary.VARIANTS,
                "Each combination is its own mesh: one 'name: value, value' a line, each value"
                        + " set as a parameter.");
        describeParam(
                ModelLibrary.BUDGET,
                "The triangles a mesh may have before the build warns; empty for the build's"
                        + " own.");

        describeParam(
                ShapeNodes.SIDES,
                "A smooth round shape's side count, a multiple of 4 from 8 to 128; empty for"
                        + " voxels.");
        describeOn(
                ShapeNodes.LATHE,
                ModelLibrary.AXIS,
                "The axis it is round about, with sides set: y (the default), x or z. The middle"
                        + " is then given along the other two axes, in x, y, z order.");
        describeOn(
                ModelLibrary.PLANE,
                ModelLibrary.AT,
                "Where the plane is along its axis, in steps from the cell's low side.");
        describeOn(
                ModelLibrary.PLANE,
                ModelLibrary.FROM,
                "One corner of the rectangle, as two numbers along the other two axes.");
        describeOn(
                ModelLibrary.PLANE,
                ModelLibrary.TO,
                "The far corner of the rectangle, as two numbers along the other two axes.");
        describeOn(ModelLibrary.DIAGONAL, ModelLibrary.FROM, "The height it starts at.");
        describeOn(ModelLibrary.DIAGONAL, ModelLibrary.TO, "The height it ends at.");
        describeOn(ModelLibrary.CROSS, ModelLibrary.FROM, "The height the planes start at.");
        describeOn(ModelLibrary.CROSS, ModelLibrary.TO, "The height the planes end at.");
        describeOn(
                ModelLibrary.SPOTS,
                ModelLibrary.SPOT_LIST,
                "The places a spot can go, each as x, y, z, separated by semicolons.");
        describeOn(
                ModelLibrary.SPOTS,
                ModelLibrary.COUNT,
                "How many of the places get a spot; all of them if empty.");
        describeOn(ShapeNodes.CLUSTER, ModelLibrary.COUNT, "How many boxes to scatter.");
        describeOn(ModelLibrary.REPEAT, ModelLibrary.COUNT, "How many, counting the first.");
        describeOn(
                ShapeNodes.ARRAY,
                ModelLibrary.COUNT,
                "How many along each axis, as x, y, z, counting the first.");
        describeOn(ShapeNodes.STEPS, ModelLibrary.COUNT, "How many steps.");
        describeOn(
                ShapeNodes.FRAME,
                ModelLibrary.AXIS,
                "The axis the frame is open along: x, y or z.");
        describeOn(
                ShapeNodes.COMBINE,
                ModelLibrary.NAME,
                "The combined part's name, unique in the model.");
        describeOn(ModelLibrary.LINES, ModelLibrary.SLOT, "The slot the lines belong to.");
        describeOn(
                ModelLibrary.LINES, ModelLibrary.LINE_WIDTH, "How wide the lines are, in meters.");
        describeOn(
                ModelLibrary.LINES,
                ModelLibrary.LINE_ANGLE,
                "How many degrees two faces turn before their edge gets a line; 35 if empty.");
        describeOn(
                ModelLibrary.LINES,
                ModelLibrary.LINE_WITHOUT,
                "Slots that get no lines, separated by commas, like flames.");
        describeOn(
                ModelLibrary.LINES,
                ModelLibrary.LINE_OUTLINE,
                "true or false: whether there is a line around the whole, too. It is if empty.");
        describeOn(
                ModelLibrary.OUTPUT,
                ModelLibrary.MESH_NAME,
                "The mesh's name; {key} is replaced by a variant's value, like 'bush_{stage}'.");
        describeFields();
    }

    /** Describe the signed distance field nodes, whose sizes are in meters. */
    private static void describeFields() {
        describe(SdfNodes.SPHERE, "A ball, as a field.");
        describe(
                SdfNodes.ELLIPSOID,
                "A ball stretched along the axes; its distance is a bound rather than exact.");
        describe(SdfNodes.BOX, "A box with its edges rounded, as a field.");
        describe(
                SdfNodes.CAPSULE,
                "A segment with a radius at each end: a capsule, or a tapered one, as for a toe"
                        + " bone.");
        describe(
                SdfNodes.SWEEP,
                "A tube along a smooth curve through its points, its radius changing from point"
                        + " to point: legs, tails, horns and toes.");
        describe(
                SdfNodes.CONE,
                "A pointed cone, curled along an arc when curl isn't 0: claws, spikes and"
                        + " talons.");
        describe(
                SdfNodes.UNION,
                "Joins fields, rounding the seams by the blend radius; the nearer shape's slot"
                        + " wins.");
        describe(SdfNodes.SUBTRACT, "Cuts the second field out of the first, rounding the edge.");
        describe(SdfNodes.INTERSECT, "Keeps where two fields overlap, rounding the edge.");
        describe(SdfNodes.MOVE, "Moves a field.");
        describe(SdfNodes.TURN, "Turns a field about a point, about x, then y, then z.");
        describe(SdfNodes.SCALE, "Scales a field about a point, the same along each axis or not.");
        describe(
                SdfNodes.MIRROR,
                "Mirrors a field across planes through a point: the high side is copied over the"
                        + " low.");
        describe(SdfNodes.REPEAT, "Copies of a field in a row, each a step from the one before.");
        describe(
                SdfNodes.BEND,
                "Curls a field along an arc from a point: its length along the axis bends toward"
                        + " another.");
        describe(
                SdfNodes.TWIST,
                "Turns a field's cross sections about an axis, more further along.");
        describe(
                SdfNodes.TAPER,
                "Scales a field's cross sections across an axis, from 1 at the start to the"
                        + " factor at the end.");
        describe(
                SdfNodes.DISPLACE,
                "Roughens a field's surface with noise, for clumps, scales and bark.");
        describe(
                SdfNodes.PAINT,
                "Picks slots by a formula of the place, like 'y < 0.03 ? pad : 0'.");
        describe(
                SdfNodes.VOXELIZE,
                "Fills a part's voxels whose middles are inside a field, so a block can be shaped"
                        + " smoothly and still come out on the grid.");

        describe(
                SdfNodes.SURFACE,
                "Meshes a field's surface off the grid, for character parts: surface nets, then"
                        + " reduced where it can be without moving the surface past the error.");
        describeParam(
                SdfNodes.SPACING, "The grid spacing it is meshed at, in meters; 0.002 if empty.");
        describeParam(
                SdfNodes.FINER,
                "Boxes meshed finer and kept whole, as 'from > to @ spacing' in meters, separated"
                        + " by ;: for claw tips and other small detail.");
        describeParam(
                SdfNodes.ERROR,
                "How far, in meters, reducing may move the surface; a quarter of the spacing if"
                        + " empty, 0 not to reduce.");
        describe(
                PartNodes.BODY,
                "The mannequin's slots as a field, closed across their open seams: to build a"
                        + " part on, and to start it where the body's seams are.");
        describe(
                PartNodes.PART,
                "A character part's mesh, which buildParts writes as a .glb beside the graph for"
                        + " partgen to fit, a material for each slot.");
        describeParam(
                PartNodes.REFERENCE,
                "A mannequin reference, as partgen's mannequin command writes, relative to the"
                        + " graph.");
        describeOn(
                PartNodes.PART,
                PartNodes.REFERENCE,
                "A mannequin reference, relative to the graph, whose seam rings go in the part as"
                        + " point groups; none if empty.");
        describeParam(
                PartNodes.BODY_SLOTS, "The mannequin's slots it gives, like 'lowerLeg.L, foot.L'.");
        describeParam(
                PartNodes.FORM,
                "A clothing form, like 'bulky', to give the slots pushed out as far as it lets a"
                        + " part stand out; the skin if empty.");
        describeParam(
                PartNodes.COLORS,
                "Each slot's color as #rrggbb, separated by commas, which partgen bakes as its tint"
                        + " groups; a default for each if empty.");
        describeParam(
                PartNodes.COVERS,
                "The mannequin's slots the part fills, like 'lowerLeg.L, foot.L', for partgen's"
                        + " brief; needed to send it to partgen.");
        describeParam(
                PartNodes.UNCLOTHED,
                "Those of its slots clothing never covers, like a bird's scaled lower leg.");
        describeParam(
                PartNodes.CHANNELS,
                "The palette channel each slot's color takes, in order, like 'skin, eyes'; partgen"
                        + " picks them if empty.");
        describeParam(
                PartNodes.HIDES_LAYERS,
                "The layers the part hides, like 'hair, facialHair'; 'none' for none; the rule's"
                        + " if empty (a head hides hair and beards).");
        describeParam(PartNodes.HIDES_SOCKETS, "The sockets the part hides, like 'horns'.");
        describeParam(
                PartNodes.LOCKS,
                "Sliders or slider groups the editor locks while the part is worn, besides those"
                        + " that move nothing on it.");
        describeParam(
                PartNodes.REPLACES,
                "The tags of the body parts it may take the place of when worn as an item, like"
                        + " 'human' for a closed helmet.");
        describeParam(
                PartNodes.MATERIAL,
                "partgen's material for the part: fur or standard; standard if empty.");
        describeParam(PartNodes.DESCRIPTION, "What the part is, for partgen's brief.");
        describeParam(PartNodes.TAGS, "The part's tags, separated by commas.");
        describeParam(SdfNodes.CENTER, "The middle, as x, y, z in meters.");
        describeParam(SdfNodes.RADIUS, "The radius, in meters.");
        describeParam(SdfNodes.RADII, "The radius along each axis, as x, y, z in meters.");
        describeParam(SdfNodes.ROUND, "How far the edges are rounded, in meters; 0 if empty.");
        describeParam(
                SdfNodes.POINTS,
                "The points the curve passes through, x, y, z in meters, separated by ;.");
        describeParam(SdfNodes.BASE, "Where the wide end is, as x, y, z in meters.");
        describeParam(SdfNodes.DIRECTION, "Which way it points, as x, y, z of any length.");
        describeParam(SdfNodes.LENGTH, "Its length along its middle, in meters.");
        describeParam(SdfNodes.TIP, "The radius at the tip, in meters; 0 if empty, for a point.");
        describeParam(SdfNodes.CURL, "How far it curls from base to tip, in degrees; 0 if empty.");
        describeParam(SdfNodes.TOWARD, "Which way it curls, as x, y, z.");
        describeParam(
                SdfNodes.BLEND, "How wide the rounded seam is, in meters; 0 for a sharp one.");
        describeParam(SdfNodes.BY, "The move, as x, y, z in meters.");
        describeParam(SdfNodes.ANGLES, "The turn about x, y and z, in degrees.");
        describeParam(
                SdfNodes.ABOUT, "The point it is about, as x, y, z in meters; 0, 0, 0 if empty.");
        describeParam(
                SdfNodes.FACTOR, "The scale: one number for every axis, or one each as x, y, z.");
        describeParam(SdfNodes.RATE, "How fast it turns, in degrees a meter along the axis.");
        describeParam(SdfNodes.AMOUNT, "How far the surface moves at most, in meters.");
        describeParam(SdfNodes.OCTAVES, "Layers of finer noise, 1 to 8; 1 if empty.");
        describeOn(
                SdfNodes.BOX,
                SdfNodes.SIZE,
                "The full size along each axis, as x, y, z in meters.");
        describeOn(SdfNodes.DISPLACE, SdfNodes.SIZE, "The size of the bumps, in meters.");
        describeOn(
                SdfNodes.CAPSULE,
                SdfNodes.RADIUS,
                "The radius in meters: one, or one for each end, like '0.02, 0.01'.");
        describeOn(
                SdfNodes.SWEEP,
                SdfNodes.RADIUS,
                "The radius in meters: one for the whole tube, or one for each point.");
        describeOn(SdfNodes.CONE, SdfNodes.RADIUS, "The radius at the base, in meters.");
        describeOn(SdfNodes.CAPSULE, ModelLibrary.FROM, "One end, as x, y, z in meters.");
        describeOn(SdfNodes.CAPSULE, ModelLibrary.TO, "The other end, as x, y, z in meters.");
        describeOn(SdfNodes.BEND, SdfNodes.TOWARD, "The axis it curls toward, x, y or z.");
        describeOn(
                SdfNodes.BEND,
                SdfNodes.RATE,
                "How fast it curls, in degrees a meter along the arc; negative curls away.");
        describeOn(SdfNodes.TAPER, SdfNodes.FACTOR, "The scale at the end.");
        describeOn(
                SdfNodes.TAPER, SdfNodes.START, "Where along the axis the scale is 1, in meters.");
        describeOn(SdfNodes.TAPER, SdfNodes.END, "Where along the axis the scale is the factor.");
        for (String warp : List.of(SdfNodes.BEND, SdfNodes.TWIST, SdfNodes.TAPER)) {
            describeOn(warp, ModelLibrary.AXIS, "The axis along the shape's length, x, y or z.");
        }
        describeOn(
                SdfNodes.REPEAT,
                ModelLibrary.STEP,
                "How far each copy moves from the one before, as x, y, z in meters.");
        describeOn(SdfNodes.MIRROR, ModelLibrary.AXES, "The axes to mirror across, like 'x, z'.");
        describeOn(
                SdfNodes.PAINT,
                SdfNodes.FORMULA,
                "A formula of x, y and z in meters and the parameters, giving a slot (by name or"
                        + " number from 1), or 0 to keep the field's own.");
        describeOn(
                SdfNodes.VOXELIZE,
                ShapeNodes.IN,
                "The box to fill, as 'from > to' in steps; the field's own box if empty.");
        describeOn(
                SdfNodes.VOXELIZE,
                ModelLibrary.SLOT,
                "The slot for voxels whose field has none; the model's first if empty.");
    }

    /** Not made. */
    private ModelHelp() {}

    /**
     * Say what a node type does.
     *
     * @param type The type ID.
     * @param text What it does.
     */
    private static void describe(String type, String text) {
        NODES.put(type, text);
    }

    /**
     * Say what a setting does wherever it appears.
     *
     * @param param The setting.
     * @param text What it does.
     */
    private static void describeParam(String param, String text) {
        PARAMS.put(param, text);
    }

    /**
     * Say what a setting does on one node type.
     *
     * @param type The type ID.
     * @param param The setting.
     * @param text What it does there.
     */
    private static void describeOn(String type, String param, String text) {
        OVERRIDES.put(type + "/" + param, text);
    }

    /**
     * What a node type does.
     *
     * @param type The type ID.
     * @return A sentence or two, or null if it isn't a model node.
     */
    public static @Nullable String node(@NonNull String type) {
        return NODES.get(type);
    }

    /**
     * What a node type's setting does.
     *
     * @param type The type ID.
     * @param param The setting.
     * @return A sentence or two, or null if there is none.
     */
    public static @Nullable String param(@NonNull String type, @NonNull String param) {
        final String own = OVERRIDES.get(type + "/" + param);
        return own != null ? own : PARAMS.get(param);
    }
}
