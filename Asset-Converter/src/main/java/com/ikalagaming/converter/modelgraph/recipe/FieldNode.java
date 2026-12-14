package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.modelgraph.grid.Voxels;
import com.ikalagaming.converter.noise.Hash;
import com.ikalagaming.converter.noise.Noise;
import com.ikalagaming.converter.texgraph.Expression;
import com.ikalagaming.converter.texgraph.TextureNode;

import lombok.NonNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A field part: voxels in a box filled where a formula of 3D noise and place is above a threshold,
 * for rocks, roots, crystals and anything else shaped by noise. The formula reads the voxel's
 * middle as {@code x}, {@code y} and {@code z} in meters and {@code px}, {@code py} and {@code pz}
 * in steps; the recipe's number parameters; each named field's noise there, 0 to 1; and slot names
 * as their numbers, for {@code paint}. It has the operators and functions of the texture graph's
 * Expression node. Every value comes from hashing with the seeds, so a field is the same on every
 * run.
 */
final class FieldNode {
    /** The node type. */
    public static final String FIELD = "model/field";

    /** The start of a problem about a named field; the field's name follows it. */
    public static final String FIELD_PREFIX = "field ";

    /** The box a field fills in, {@code from > to}. */
    public static final String IN = ShapeNodes.IN;

    /** The formula filled where it is above the threshold. */
    public static final String VALUE = "value";

    /** The formula's value voxels are filled above, 0.5 unless set. */
    public static final String THRESHOLD = "threshold";

    /** Which pieces are kept: all, largest or grounded. */
    public static final String KEEP = "keep";

    /** A formula giving each filled voxel's slot number; the part's slot unless set. */
    public static final String PAINT = "paint";

    /** The named fields, one a line: {@code name: noise=gradient size=0.25 ...}. */
    public static final String FIELDS = "fields";

    /** A named field's noise kind. */
    public static final String NOISE = "noise";

    /** A named field's cell size in meters. */
    public static final String SIZE = "size";

    /** A named field's octave count. */
    public static final String OCTAVES = "octaves";

    /** How much each octave counts, compared to the one before. */
    public static final String PERSISTENCE = "persistence";

    /** For cell noise: {@code nearest} or {@code edge}. */
    public static final String CELLS = "cells";

    /** Cell noise's distance to the nearest point. */
    public static final String NEAREST = "nearest";

    /** Cell noise's second-nearest minus nearest, small along the edges between cells. */
    public static final String EDGE = "edge";

    /** The keys a named field may set. */
    public static final List<String> FIELD_KEYS =
            List.of(NOISE, SIZE, OCTAVES, PERSISTENCE, ModelLibrary.SEED, CELLS);

    /** The variables every field formula has, by their slot. */
    private static final List<String> PLACE = List.of("x", "y", "z", "px", "py", "pz");

    /** The threshold unless set. */
    private static final double DEFAULT_THRESHOLD = 0.5;

    /** The persistence unless set. */
    private static final float DEFAULT_PERSISTENCE = 0.5f;

    /** The most octaves a field may have. */
    private static final int MAX_OCTAVES = 8;

    /** A name a formula reads. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9]*");

    /**
     * A named field.
     *
     * @param name Its name.
     * @param kind Its noise.
     * @param size Its cell size in meters.
     * @param octaves How many octaves.
     * @param persistence How much each octave counts.
     * @param seed Its seed.
     * @param edges Whether cell noise gives edges.
     */
    record Field(
            @NonNull String name,
            @NonNull Noise.Kind kind,
            double size,
            int octaves,
            float persistence,
            long seed,
            boolean edges) {
        /**
         * The noise at a place.
         *
         * @param x Along x, in meters.
         * @param y Along y.
         * @param z Along z.
         * @param nodeSeed The field node's seed, mixed into the field's.
         * @return The noise, 0 to 1.
         */
        double at(double x, double y, double z, long nodeSeed) {
            final long mixed = Hash.mix(Hash.mix(seed + nameHash(name)) + nodeSeed);
            final double u = x / size;
            final double v = y / size;
            final double w = z / size;
            if (kind != Noise.Kind.CELLS || !edges) {
                return Noise.fractal(kind, u, v, w, octaves, persistence, mixed);
            }
            float sum = 0;
            float total = 0;
            float amplitude = 1;
            for (int octave = 0; octave < octaves; ++octave) {
                final double scale = 1L << octave;
                sum +=
                        amplitude
                                * Noise.cells(
                                        u * scale,
                                        v * scale,
                                        w * scale,
                                        Hash.mix(mixed + octave),
                                        true);
                total += amplitude;
                amplitude *= persistence;
            }
            return sum / total;
        }
    }

    /** Not made. */
    private FieldNode() {}

    /**
     * Register the node type.
     *
     * @param library The library.
     */
    static void install(@NonNull ModelLibrary library) {
        library.shape(
                FIELD,
                "Field",
                List.of(
                        IN,
                        VALUE,
                        THRESHOLD,
                        KEEP,
                        PAINT,
                        FIELDS,
                        ModelLibrary.SEED,
                        ModelLibrary.RESOLUTION),
                FieldNode::field);
    }

    /**
     * A stable number for a field's name, so two fields with one seed differ.
     *
     * @param name The name.
     * @return The number.
     */
    private static long nameHash(String name) {
        long hash = 0;
        for (byte b : name.getBytes(StandardCharsets.UTF_8)) {
            hash = Hash.mix(hash + b);
        }
        return hash;
    }

    /**
     * Read the named fields.
     *
     * @param text One field a line, {@code name: key=value ...}.
     * @return The fields by name, in order.
     */
    static Map<String, Field> fields(@NonNull String text) {
        final Map<String, Field> fields = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            final String[] pair = line.split(":", 2);
            final String name = pair[0].strip();
            if (pair.length != 2 || !NAME.matcher(name).matches()) {
                throw new GridException("a field is name: noise=kind size=meters, not " + line);
            }
            if (PLACE.contains(name) || "pi".equals(name)) {
                throw new GridException("a field can't be called " + name);
            }
            final Map<String, String> settings = new LinkedHashMap<>();
            for (String setting : pair[1].strip().split("\\s+")) {
                if (setting.isEmpty()) {
                    continue;
                }
                final String[] kv = setting.split("=", 2);
                if (kv.length != 2 || !FIELD_KEYS.contains(kv[0])) {
                    throw new GridException(
                            FIELD_PREFIX
                                    + name
                                    + " sets "
                                    + String.join(", ", FIELD_KEYS)
                                    + ", not "
                                    + setting);
                }
                settings.put(kv[0], kv[1]);
            }
            fields.put(name, field(name, settings));
        }
        return fields;
    }

    /**
     * One named field from its settings.
     *
     * @param name Its name.
     * @param settings Its settings.
     * @return The field.
     */
    private static Field field(String name, Map<String, String> settings) {
        final String kindText = settings.getOrDefault(NOISE, "");
        Noise.Kind kind = null;
        for (Noise.Kind candidate : Noise.Kind.values()) {
            if (candidate.name().toLowerCase(Locale.ROOT).equals(kindText)) {
                kind = candidate;
            }
        }
        if (kind == null) {
            throw new GridException(
                    FIELD_PREFIX
                            + name
                            + "'s noise is value, gradient, cells, simplex, ridged or white, not "
                            + kindText);
        }
        try {
            final double size = Double.parseDouble(settings.getOrDefault(SIZE, ""));
            if (size <= 0 || Double.isInfinite(size)) {
                throw new GridException(FIELD_PREFIX + name + "'s size is above 0");
            }
            final int octaves = Integer.parseInt(settings.getOrDefault(OCTAVES, "1"));
            if (octaves < 1 || octaves > MAX_OCTAVES) {
                throw new GridException(
                        FIELD_PREFIX
                                + name
                                + " has 1 to "
                                + MAX_OCTAVES
                                + " octaves, not "
                                + octaves);
            }
            final float persistence =
                    settings.containsKey(PERSISTENCE)
                            ? Float.parseFloat(settings.get(PERSISTENCE))
                            : DEFAULT_PERSISTENCE;
            // A negative persistence can cancel the octave weights out to a total of 0
            if (persistence < 0 || Float.isInfinite(persistence)) { // NOSONAR: also rejects NaN
                throw new GridException(
                        FIELD_PREFIX + name + "'s persistence is 0 or more, not " + persistence);
            }
            final long seed = Long.parseLong(settings.getOrDefault(ModelLibrary.SEED, "0"));
            final String cells = settings.getOrDefault(CELLS, NEAREST);
            if (!NEAREST.equals(cells) && !EDGE.equals(cells)) {
                throw new GridException(
                        FIELD_PREFIX + name + "'s cells are nearest or edge, not " + cells);
            }
            if (EDGE.equals(cells) && kind != Noise.Kind.CELLS) {
                throw new GridException(FIELD_PREFIX + name + " has edges only with cells noise");
            }
            return new Field(name, kind, size, octaves, persistence, seed, EDGE.equals(cells));
        } catch (NumberFormatException e) {
            throw new GridException(FIELD_PREFIX + name + " has a setting that isn't a number");
        }
    }

    /**
     * A field node.
     *
     * @param input Its input.
     * @return The voxel part.
     */
    private static List<Part> field(@NonNull NodeInput input) {
        final String name = ModelLibrary.partName(input);
        return ModelLibrary.named(
                name,
                () -> {
                    final int resolution = input.resolution();
                    final String[] corners = input.text(IN).split(">");
                    if (corners.length != 2) {
                        throw new GridException(
                                "a field's box is from > to, not " + input.text(IN));
                    }
                    final Box in =
                            new Box(
                                    Vec.of(input.units(IN, corners[0], 3, resolution)),
                                    Vec.of(input.units(IN, corners[1], 3, resolution)));
                    final String valueText = input.text(VALUE);
                    if (valueText.isEmpty()) {
                        throw new GridException("a field needs a value");
                    }
                    final String paintText = input.text(PAINT);
                    final long seed =
                            input.text(ModelLibrary.SEED).isEmpty()
                                    ? 0
                                    : input.integer(ModelLibrary.SEED);
                    final Voxels.Keep keep =
                            input.text(KEEP).isEmpty()
                                    ? Voxels.Keep.ALL
                                    : Voxels.Keep.of(input.text(KEEP));
                    final Map<String, Field> fields = fields(input.text(FIELDS));
                    // Variables: the place, then fields, then parameters, then slot names
                    final Map<String, Integer> slots = new LinkedHashMap<>();
                    final List<Double> constants = new ArrayList<>();
                    for (String place : PLACE) {
                        slots.put(place, slots.size());
                        constants.add(0.0);
                    }
                    final List<Field> used = new ArrayList<>();
                    final String formulas = valueText + " " + paintText;
                    for (Field field : fields.values()) {
                        if (Pattern.compile("\\b" + field.name() + "\\b")
                                .matcher(formulas)
                                .find()) {
                            used.add(field);
                            slots.put(field.name(), slots.size());
                            constants.add(0.0);
                        }
                    }
                    input.variables()
                            .forEach(
                                    (variable, value) -> {
                                        if (!value.isName() && !slots.containsKey(variable)) {
                                            slots.put(variable, slots.size());
                                            constants.add(value.asDouble(variable));
                                        }
                                    });
                    for (int i = 0; i < input.slots().size(); ++i) {
                        if (!slots.containsKey(input.slots().get(i))) {
                            slots.put(input.slots().get(i), slots.size());
                            constants.add((double) i + 1);
                        }
                    }
                    final Expression.Term value = parse(VALUE, valueText, slots);
                    final Expression.Term paint =
                            paintText.isEmpty() ? null : parse(PAINT, paintText, slots);
                    final double[] vars = new double[slots.size()];
                    for (int i = 0; i < vars.length; ++i) {
                        vars[i] = constants.get(i);
                    }
                    final double threshold =
                            input.text(THRESHOLD).isEmpty()
                                    ? DEFAULT_THRESHOLD
                                    : parse(THRESHOLD, input.text(THRESHOLD), slots).value(vars);
                    final Part template = ModelLibrary.part(input, name, in);
                    final int slot = ShapeNodes.slotNumber(input, template);
                    final VoxelGrid grid = new VoxelGrid(in, resolution);
                    final int fieldStart = PLACE.size();
                    for (int y = 0; y < grid.count(1); ++y) {
                        for (int z = 0; z < grid.count(2); ++z) {
                            for (int x = 0; x < grid.count(0); ++x) {
                                final Vec middle = grid.middle(x, y, z);
                                final double mx = middle.x() / (2.0 * Grid.UNITS_PER_METER);
                                final double my = middle.y() / (2.0 * Grid.UNITS_PER_METER);
                                final double mz = middle.z() / (2.0 * Grid.UNITS_PER_METER);
                                vars[0] = mx;
                                vars[1] = my;
                                vars[2] = mz;
                                vars[3] = middle.x() / (2.0 * Grid.UNITS_PER_STEP);
                                vars[4] = middle.y() / (2.0 * Grid.UNITS_PER_STEP);
                                vars[5] = middle.z() / (2.0 * Grid.UNITS_PER_STEP);
                                for (int f = 0; f < used.size(); ++f) {
                                    vars[fieldStart + f] = used.get(f).at(mx, my, mz, seed);
                                }
                                if (value.value(vars) <= threshold) {
                                    continue;
                                }
                                grid.set(
                                        x,
                                        y,
                                        z,
                                        paint == null ? slot : painted(paint, vars, input));
                            }
                        }
                    }
                    Voxels.tidy(grid);
                    Voxels.keep(grid, keep);
                    return List.of(template.withShape(name, grid));
                });
    }

    /**
     * A voxel's slot number from the paint formula.
     *
     * @param paint The formula.
     * @param vars The voxel's variables.
     * @param input The node's input, for its slots.
     * @return The slot number, from 1, or 0 to leave it empty.
     */
    private static int painted(Expression.Term paint, double[] vars, NodeInput input) {
        final double number = paint.value(vars);
        final long rounded = Math.round(number);
        if (!Double.isFinite(number) || rounded < 0 || rounded > input.slots().size()) {
            throw new GridException(
                    "paint gave "
                            + number
                            + ", not 0 or a slot's number from 1 to "
                            + input.slots().size());
        }
        return (int) rounded;
    }

    /**
     * Parse one of a field's formulas.
     *
     * @param param Which parameter it is, for errors.
     * @param text The formula.
     * @param variables Its variables.
     * @return The tree.
     */
    private static Expression.Term parse(
            String param, String text, Map<String, Integer> variables) {
        try {
            return Expression.parse(text, variables);
        } catch (TextureNode.NodeException e) {
            throw new GridException("a field's " + param + " " + text + ": " + e.getMessage());
        }
    }
}
