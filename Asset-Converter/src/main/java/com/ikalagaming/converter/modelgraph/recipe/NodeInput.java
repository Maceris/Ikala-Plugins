package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.field.Sdf;
import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import lombok.NonNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What a node is evaluated with: its parameters with defaults filled in, the recipe's parameters
 * and variant, the model's slots and footprint, and the values linked into its inputs.
 *
 * @param params The node's parameters, as text.
 * @param variables The recipe's parameters and variant values, by name.
 * @param slots The model's slots, in order.
 * @param footprint The model's cells.
 * @param inputs The values linked into each input, by pin; an input with no link has none.
 * @param folder The folder files a node names are relative to: the graph's own.
 * @param coarsest The finest spacing, in meters, a field may be meshed at, as the editor's quick
 *     preview sets; 0 for each node's own.
 */
public record NodeInput(
        @NonNull Map<String, String> params,
        @NonNull Map<String, Value> variables,
        @NonNull List<String> slots,
        @NonNull Footprint footprint,
        @NonNull Map<String, Geometry> inputs,
        @NonNull Path folder,
        double coarsest) {
    /**
     * A file a parameter names, relative to the graph's folder.
     *
     * @param name The parameter.
     * @return The file.
     * @throws GridException If it is missing.
     */
    public Path file(@NonNull String name) {
        final String text = text(name);
        if (text.isEmpty()) {
            throw new GridException(name + " is missing");
        }
        return folder.resolve(text).normalize();
    }

    /**
     * A parameter's text.
     *
     * @param name The parameter.
     * @return Its text, empty if unset.
     */
    public String text(@NonNull String name) {
        return params.getOrDefault(name, "").strip();
    }

    /**
     * A parameter evaluated as a whole number.
     *
     * @param name The parameter.
     * @return The number.
     * @throws GridException If it is missing or isn't a number.
     */
    public int integer(@NonNull String name) {
        final String text = text(name);
        if (text.isEmpty()) {
            throw new GridException(name + " is missing");
        }
        return evaluate(text).asInt(text);
    }

    /**
     * A whole number parameter that may be left empty.
     *
     * @param name The parameter.
     * @param otherwise Its value when empty.
     * @return Its value.
     */
    public int integer(@NonNull String name, int otherwise) {
        return text(name).isEmpty() ? otherwise : integer(name);
    }

    /**
     * A finer part's box, written {@code from > to}.
     *
     * @param name The parameter it is in, for errors.
     * @param what What the box is, for errors, like {@code a field's box}.
     * @param text The box.
     * @param resolution The part's voxels per step.
     * @return The box, in units.
     * @throws GridException If it isn't one.
     */
    public Box box(
            @NonNull String name, @NonNull String what, @NonNull String text, int resolution) {
        final String[] corners = text.split(">");
        if (corners.length != 2) {
            throw new GridException(what + " is from > to, not " + text);
        }
        return new Box(
                Vec.of(units(name, corners[0], 3, resolution)),
                Vec.of(units(name, corners[1], 3, resolution)));
    }

    /**
     * Give a formula worked out at many places the recipe's numbers and the slots' numbers, from 1,
     * as variables, after those it has, which hide any of the same name.
     *
     * @param variables Each variable's place in the values.
     * @param values The values.
     */
    void addVariables(@NonNull Map<String, Integer> variables, @NonNull List<Double> values) {
        this.variables.forEach(
                (name, value) -> {
                    if (!value.isName() && !variables.containsKey(name)) {
                        variables.put(name, variables.size());
                        values.add(value.asDouble(name));
                    }
                });
        for (int i = 0; i < slots.size(); ++i) {
            if (variables.putIfAbsent(slots.get(i), variables.size()) == null) {
                values.add((double) i + 1);
            }
        }
    }

    /**
     * A parameter evaluated as a list of whole numbers.
     *
     * @param name The parameter.
     * @param count How many it must have.
     * @return The numbers.
     * @throws GridException If it has the wrong count or something isn't a number.
     */
    public int[] integers(@NonNull String name, int count) {
        return integers(name, text(name), count);
    }

    /**
     * Evaluate a list of whole numbers.
     *
     * @param name What it is, for errors.
     * @param text The list, comma separated.
     * @param count How many it must have.
     * @return The numbers.
     * @throws GridException If it has the wrong count or something isn't a number.
     */
    public int[] integers(@NonNull String name, @NonNull String text, int count) {
        final List<String> parts = IntExpression.split(text);
        if (parts.size() != count) {
            throw new GridException(
                    name + " needs " + count + " numbers, not [" + text.strip() + "]");
        }
        final int[] values = new int[count];
        for (int i = 0; i < count; ++i) {
            values[i] = evaluate(parts.get(i)).asInt(parts.get(i));
        }
        return values;
    }

    /**
     * A finer part's points, in units: numbers may be halves or quarters of a step, as fine as the
     * part's resolution.
     *
     * @param name What it is, for errors.
     * @param text The list, comma separated.
     * @param count How many it must have.
     * @param resolution The part's voxels per step: 1, 2 or 4.
     * @return The numbers, in units.
     * @throws GridException If it has the wrong count, something isn't a number, or a number is
     *     finer than the resolution.
     */
    public int[] units(@NonNull String name, @NonNull String text, int count, int resolution) {
        final int size = Grid.voxelSize(resolution);
        final List<String> parts = IntExpression.split(text);
        if (parts.size() != count) {
            throw new GridException(
                    name + " needs " + count + " numbers, not [" + text.strip() + "]");
        }
        final int[] values = new int[count];
        for (int i = 0; i < count; ++i) {
            final Value value;
            try {
                value = new IntExpression(parts.get(i), Grid.UNITS_PER_STEP).evaluate(variables);
            } catch (IntExpression.ExpressionException | ArithmeticException e) {
                throw new GridException(e.getMessage());
            }
            values[i] = value.asInt(parts.get(i));
            if (Math.floorMod(values[i], size) != 0) {
                throw new GridException(
                        name
                                + " has "
                                + Grid.format(values[i])
                                + ", which is finer than resolution "
                                + resolution);
            }
        }
        return values;
    }

    /**
     * A finer part's parameter, in units.
     *
     * @param name The parameter.
     * @param resolution The part's voxels per step.
     * @return The number, in units.
     * @throws GridException If it is missing, isn't a number or is too fine.
     */
    public int unit(@NonNull String name, int resolution) {
        final String text = text(name);
        if (text.isEmpty()) {
            throw new GridException(name + " is missing");
        }
        return units(name, text, 1, resolution)[0];
    }

    /**
     * A finer part's resolution, 1 when unset.
     *
     * @return 1, 2 or 4.
     * @throws GridException If it is another number.
     */
    public int resolution() {
        final int resolution =
                text(ModelLibrary.RESOLUTION).isEmpty() ? 1 : integer(ModelLibrary.RESOLUTION);
        Grid.voxelSize(resolution);
        return resolution;
    }

    /**
     * A parameter evaluated as a name, or a number written as text.
     *
     * @param name The parameter.
     * @return Its value as text, empty if unset.
     */
    public String name(@NonNull String name) {
        final String text = text(name);
        return text.isEmpty() ? "" : evaluate(text).toString();
    }

    /**
     * Evaluate a formula with the recipe's values.
     *
     * @param text The formula.
     * @return Its value.
     * @throws GridException If it can't be read or evaluated.
     */
    public Value evaluate(@NonNull String text) {
        try {
            return IntExpression.evaluate(text, variables);
        } catch (IntExpression.ExpressionException | ArithmeticException e) {
            throw new GridException(e.getMessage());
        }
    }

    /**
     * The parts linked into an input.
     *
     * @param pin The input.
     * @return The parts, empty if nothing is linked.
     */
    public List<Part> parts(@NonNull String pin) {
        final Geometry value = inputs.get(pin);
        if (value == null) {
            return List.of();
        }
        if (value instanceof Geometry.Parts parts) {
            return parts.parts();
        }
        throw new GridException(pin + " takes parts, not a " + value.kind());
    }

    /**
     * The field linked into an input.
     *
     * @param pin The input.
     * @return The field.
     * @throws GridException If nothing is linked, or what is isn't a field.
     */
    public Sdf field(@NonNull String pin) {
        final Geometry value = inputs.get(pin);
        if (value instanceof Geometry.Field field) {
            return field.sdf();
        }
        throw new GridException(
                value == null
                        ? pin + " needs a field linked in"
                        : pin + " takes a field, not " + value.kind());
    }

    /**
     * Whether something is linked into an input.
     *
     * @param pin The input.
     * @return True if it is.
     */
    public boolean linked(@NonNull String pin) {
        return inputs.containsKey(pin);
    }

    /**
     * A real number parameter, as a field's sizes in meters are.
     *
     * @param name The parameter.
     * @return Its value.
     * @throws GridException If it is missing or isn't a number.
     */
    public double real(@NonNull String name) {
        final String text = text(name);
        if (text.isEmpty()) {
            throw new GridException(name + " is missing");
        }
        return reals(name, text, 1)[0];
    }

    /**
     * A real number parameter that may be left empty.
     *
     * @param name The parameter.
     * @param otherwise Its value when empty.
     * @return Its value.
     */
    public double real(@NonNull String name, double otherwise) {
        return text(name).isEmpty() ? otherwise : real(name);
    }

    /**
     * A point parameter: three real numbers, x, y, z.
     *
     * @param name The parameter.
     * @return The point.
     */
    public double[] point(@NonNull String name) {
        return reals(name, text(name), 3);
    }

    /**
     * A point parameter that may be left empty.
     *
     * @param name The parameter.
     * @param otherwise Its value when empty.
     * @return The point.
     */
    public double[] point(@NonNull String name, double @NonNull [] otherwise) {
        return text(name).isEmpty() ? otherwise.clone() : point(name);
    }

    /**
     * A list of real numbers, separated by commas.
     *
     * @param name What it is, for errors.
     * @param text The list.
     * @param count How many it must have, or -1 for any number from 1.
     * @return The numbers.
     */
    public double[] reals(@NonNull String name, @NonNull String text, int count) {
        final List<String> parts = IntExpression.split(text);
        if (count >= 0 ? parts.size() != count : parts.isEmpty()) {
            throw new GridException(
                    name
                            + " needs "
                            + (count >= 0 ? count + " numbers" : "numbers")
                            + ", not ["
                            + text.strip()
                            + "]");
        }
        final double[] values = new double[parts.size()];
        for (int i = 0; i < values.length; ++i) {
            try {
                values[i] = RealExpression.evaluate(parts.get(i), variables).asDouble(parts.get(i));
            } catch (IntExpression.ExpressionException e) {
                throw new GridException(name + ": " + e.getMessage());
            }
        }
        return values;
    }

    /**
     * A list of points, separated by semicolons.
     *
     * @param name The parameter.
     * @return The points.
     */
    public List<double[]> points(@NonNull String name) {
        final List<double[]> points = new ArrayList<>();
        for (String point : text(name).split(";")) {
            if (!point.isBlank()) {
                points.add(reals(name, point, 3));
            }
        }
        return points;
    }

    /**
     * The mesh linked into an input.
     *
     * @param pin The input.
     * @return The mesh.
     * @throws GridException If nothing is linked, or what is isn't a mesh.
     */
    public Geometry.Mesh mesh(@NonNull String pin) {
        final Geometry value = inputs.get(pin);
        if (value instanceof Geometry.Mesh mesh) {
            return mesh;
        }
        throw new GridException(
                value == null
                        ? pin + " needs a mesh linked in"
                        : pin + " takes a mesh, not " + value.kind());
    }
}
