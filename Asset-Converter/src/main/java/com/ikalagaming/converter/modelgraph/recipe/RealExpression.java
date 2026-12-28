package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.recipe.IntExpression.ExpressionException;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * A formula in real numbers, as field nodes read their sizes in meters: the grammar of {@link
 * IntExpression} (parameters, {@code + - * /}, comparisons, {@code and or not}, {@code test ? a :
 * b} and names), with numbers that needn't be whole and division that needn't be exact. It also has
 * {@code abs}, {@code sqrt}, {@code floor}, {@code ceil}, {@code clamp(x, low, high)}, {@code
 * mix(a, b, t)}, and {@code sin} and {@code cos} of an angle in degrees, as turns are given. A
 * result that is a whole number comes out as one, so it can still feed a grid formula.
 */
public final class RealExpression extends FormulaParser {
    /**
     * Parse a formula.
     *
     * @param text The formula.
     * @throws ExpressionException If it isn't one.
     */
    public RealExpression(@NonNull String text) {
        super(text, 1);
    }

    /**
     * Evaluate a formula once.
     *
     * @param text The formula.
     * @param variables The parameters, by name.
     * @return Its value.
     */
    public static Value evaluate(@NonNull String text, @NonNull Map<String, Value> variables) {
        return new RealExpression(text).evaluate(variables);
    }

    /**
     * Evaluate a formula as a whole number if it is one, else as a real number: a grid formula's
     * answer and errors are kept for anything a grid formula reads, so whole-number recipes read as
     * they always have.
     *
     * @param text The formula.
     * @param variables The parameters, by name.
     * @return Its value.
     * @throws ExpressionException With the grid formula's message, if neither reads it.
     */
    public static Value evaluateEither(
            @NonNull String text, @NonNull Map<String, Value> variables) {
        try {
            return IntExpression.evaluate(text, variables);
        } catch (ExpressionException | ArithmeticException whole) {
            try {
                return evaluate(text, variables);
            } catch (ExpressionException real) {
                throw whole;
            }
        }
    }

    /**
     * Evaluate the formula to a number.
     *
     * @param variables The parameters, by name.
     * @return The number.
     * @throws ExpressionException If it gives a name.
     */
    public double number(@NonNull Map<String, Value> variables) {
        return evaluate(variables).asDouble(text);
    }

    private double number(@NonNull Value value) {
        checkNumber(value);
        return value.isReal() ? value.real() : value.number();
    }

    @Override
    boolean startsNumber(char c) {
        return Character.isDigit(c) || c == '.';
    }

    @Override
    Value constant(String token) {
        try {
            return Value.real(Double.parseDouble(token));
        } catch (NumberFormatException e) {
            throw new ExpressionException("\"" + text + "\" has a bad number " + token);
        }
    }

    @Override
    Value parameter(String name, Value bound) {
        return bound;
    }

    @Override
    boolean isTrue(Value value) {
        return number(value) != 0;
    }

    @Override
    int compare(Value a, Value b) {
        return Double.compare(number(a), number(b));
    }

    @Override
    Term negate(Term a) {
        return v -> Value.real(-number(a.value(v)));
    }

    @Override
    Term calculate(String operator, Term a, Term b) {
        return v -> {
            final double x = number(a.value(v));
            final double y = number(b.value(v));
            return Value.real(
                    switch (operator) {
                        case "+" -> x + y;
                        case "-" -> x - y;
                        case "*" -> x * y;
                        default -> {
                            if (y == 0) {
                                throw new ExpressionException("\"" + text + "\" divides by 0");
                            }
                            yield x / y;
                        }
                    });
        };
    }

    /** How many numbers a function takes, or -1 for any. */
    private int count(String function) {
        return switch (function) {
            case "min", "max" -> -1;
            case "abs", "sqrt", "floor", "ceil", "sin", "cos" -> 1;
            case "clamp", "mix" -> 3;
            default ->
                    throw new ExpressionException(
                            "\""
                                    + text
                                    + "\" calls "
                                    + function
                                    + ", which isn't one of min, max, abs, sqrt, floor,"
                                    + " ceil, clamp, mix, sin and cos");
        };
    }

    @Override
    void checkFunction(String function) {
        count(function);
    }

    @Override
    Term call(String function, List<Term> arguments) {
        final int count = count(function);
        if (count > 0 && arguments.size() != count) {
            throw new ExpressionException(
                    "\"" + text + "\": " + function + " takes " + count + " numbers");
        }
        return v -> {
            final double[] x = new double[arguments.size()];
            for (int i = 0; i < x.length; ++i) {
                x[i] = number(arguments.get(i).value(v));
            }
            return Value.real(apply(function, x));
        };
    }

    /**
     * Round a sine or cosine that is a hair from a whole number to it, so cos(90) is 0.
     *
     * @param value The value.
     * @return It, or the whole number it is within a trillionth of.
     */
    private static double nearWhole(double value) {
        final double whole = Math.rint(value);
        return Math.abs(value - whole) < 1e-12 ? whole : value;
    }

    private double apply(@NonNull String function, double[] x) {
        return switch (function) {
            case "min" -> {
                double result = x[0];
                for (double next : x) {
                    result = Math.min(result, next);
                }
                yield result;
            }
            case "max" -> {
                double result = x[0];
                for (double next : x) {
                    result = Math.max(result, next);
                }
                yield result;
            }
            case "abs" -> Math.abs(x[0]);
            case "sqrt" -> {
                if (x[0] < 0) {
                    throw new ExpressionException(
                            "\"" + text + "\" takes the square root of " + Value.real(x[0]));
                }
                yield Math.sqrt(x[0]);
            }
            case "floor" -> Math.floor(x[0]);
            case "ceil" -> Math.ceil(x[0]);
            case "sin" -> nearWhole(Math.sin(Math.toRadians(x[0])));
            case "cos" -> nearWhole(Math.cos(Math.toRadians(x[0])));
            case "clamp" -> Math.clamp(x[0], Math.min(x[1], x[2]), Math.max(x[1], x[2]));
            default -> x[0] + (x[1] - x[0]) * x[2];
        };
    }
}
