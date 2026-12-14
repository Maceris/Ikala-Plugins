package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import lombok.NonNull;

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
 */
public record NodeInput(
        @NonNull Map<String, String> params,
        @NonNull Map<String, Value> variables,
        @NonNull List<String> slots,
        @NonNull Footprint footprint,
        @NonNull Map<String, Geometry> inputs) {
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
