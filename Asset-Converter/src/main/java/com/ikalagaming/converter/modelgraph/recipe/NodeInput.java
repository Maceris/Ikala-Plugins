package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * What a node is evaluated with: its parameters with defaults filled in, the recipe's parameters
 * and variant, the model's slots, and the parts linked into its inputs.
 *
 * @param params The node's parameters, as text.
 * @param variables The recipe's parameters and variant values, by name.
 * @param slots The model's slots, in order.
 * @param inputs The parts linked into each input, by pin; an input with no link has none.
 */
public record NodeInput(
        @NonNull Map<String, String> params,
        @NonNull Map<String, Value> variables,
        @NonNull List<String> slots,
        @NonNull Map<String, List<Part>> inputs) {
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
        return inputs.getOrDefault(pin, List.of());
    }
}
