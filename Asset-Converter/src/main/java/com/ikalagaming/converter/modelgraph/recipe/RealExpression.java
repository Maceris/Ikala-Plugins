package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.recipe.IntExpression.ExpressionException;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import lombok.NonNull;

import java.util.ArrayList;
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
public final class RealExpression {
    /** Operators two characters long. */
    private static final List<String> TWO_CHARACTER = List.of("<=", ">=", "==", "!=");

    /** Comparison operators. */
    private static final List<String> COMPARISONS = List.of("<", ">", "<=", ">=", "==", "!=");

    /** The deepest nesting a formula may have. */
    private static final int MAX_DEPTH = 100;

    /** A parsed part of a formula. */
    @FunctionalInterface
    private interface Term {
        /**
         * Its value.
         *
         * @param variables The parameters, by name.
         * @return The value: a number, or a name.
         */
        Value value(Map<String, Value> variables);
    }

    /** The formula's text. */
    private final String text;

    /** The parsed formula. */
    private final Term root;

    /** The words in the formula. */
    private final List<String> tokens = new ArrayList<>();

    /** Which token parsing is at. */
    private int at;

    /** How deep parsing is. */
    private int depth;

    /**
     * Parse a formula.
     *
     * @param text The formula.
     * @throws ExpressionException If it isn't one.
     */
    public RealExpression(@NonNull String text) {
        this.text = text.strip();
        tokenize();
        if (tokens.isEmpty()) {
            throw new ExpressionException("a number is missing");
        }
        root = ternary();
        if (at < tokens.size()) {
            throw new ExpressionException(
                    "\"" + this.text + "\" has something left over at " + tokens.get(at));
        }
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
     * Evaluate the formula.
     *
     * @param variables The parameters, by name.
     * @return Its value.
     */
    public Value evaluate(@NonNull Map<String, Value> variables) {
        return root.value(variables);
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

    private void tokenize() {
        int i = 0;
        while (i < text.length()) {
            final char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                ++i;
            } else if (Character.isDigit(c) || c == '.') {
                int end = i;
                while (end < text.length()
                        && (Character.isDigit(text.charAt(end)) || text.charAt(end) == '.')) {
                    ++end;
                }
                tokens.add(text.substring(i, end));
                i = end;
            } else if (Character.isLetter(c) || c == '_') {
                int end = i;
                while (end < text.length()
                        && (Character.isLetterOrDigit(text.charAt(end))
                                || text.charAt(end) == '_')) {
                    ++end;
                }
                tokens.add(text.substring(i, end));
                i = end;
            } else if (i + 1 < text.length() && TWO_CHARACTER.contains(text.substring(i, i + 2))) {
                tokens.add(text.substring(i, i + 2));
                i += 2;
            } else if ("+-*/()<>?:,".indexOf(c) >= 0) {
                tokens.add(String.valueOf(c));
                ++i;
            } else {
                throw new ExpressionException("\"" + text + "\" has an unexpected " + c);
            }
        }
    }

    private String peek() {
        return at < tokens.size() ? tokens.get(at) : "";
    }

    private void expect(@NonNull String expected) {
        if (!expected.equals(peek())) {
            throw new ExpressionException(
                    "\""
                            + text
                            + "\" needs "
                            + expected
                            + (peek().isEmpty() ? " at the end" : " before " + peek()));
        }
        ++at;
    }

    private void enter() {
        if (++depth > MAX_DEPTH) {
            throw new ExpressionException("\"" + text + "\" is nested too deeply");
        }
    }

    private double number(@NonNull Value value) {
        if (value.isName()) {
            throw new ExpressionException(
                    "\"" + text + "\" uses " + value.name() + ", which is not a parameter");
        }
        return value.isReal() ? value.real() : value.number();
    }

    private static Value truth(boolean value) {
        return Value.of(value ? 1 : 0);
    }

    private Term ternary() {
        enter();
        final Term test = or();
        Term result = test;
        if ("?".equals(peek())) {
            ++at;
            final Term yes = ternary();
            expect(":");
            final Term no = ternary();
            result =
                    variables ->
                            number(test.value(variables)) != 0
                                    ? yes.value(variables)
                                    : no.value(variables);
        }
        --depth;
        return result;
    }

    private Term or() {
        Term left = and();
        while ("or".equals(peek())) {
            ++at;
            final Term a = left;
            final Term b = and();
            left = v -> truth(number(a.value(v)) != 0 || number(b.value(v)) != 0);
        }
        return left;
    }

    private Term and() {
        Term left = not();
        while ("and".equals(peek())) {
            ++at;
            final Term a = left;
            final Term b = not();
            left = v -> truth(number(a.value(v)) != 0 && number(b.value(v)) != 0);
        }
        return left;
    }

    private Term not() {
        if ("not".equals(peek())) {
            ++at;
            enter();
            final Term a = not();
            --depth;
            return v -> truth(number(a.value(v)) == 0);
        }
        return comparison();
    }

    private Term comparison() {
        final Term left = sum();
        final String op = peek();
        if (!COMPARISONS.contains(op)) {
            return left;
        }
        ++at;
        final Term right = sum();
        return v -> {
            final Value a = left.value(v);
            final Value b = right.value(v);
            if (a.isName() || b.isName()) {
                return switch (op) {
                    case "==" -> truth(a.equals(b));
                    case "!=" -> truth(!a.equals(b));
                    default ->
                            throw new ExpressionException(
                                    "\"" + text + "\" can only compare names with == and !=");
                };
            }
            final double x = number(a);
            final double y = number(b);
            return truth(
                    switch (op) {
                        case "<" -> x < y;
                        case ">" -> x > y;
                        case "<=" -> x <= y;
                        case ">=" -> x >= y;
                        case "==" -> x == y;
                        default -> x != y;
                    });
        };
    }

    private Term sum() {
        Term left = product();
        while ("+".equals(peek()) || "-".equals(peek())) {
            final boolean plus = "+".equals(tokens.get(at++));
            final Term a = left;
            final Term b = product();
            left =
                    v -> {
                        final double x = number(a.value(v));
                        final double y = number(b.value(v));
                        return Value.real(plus ? x + y : x - y);
                    };
        }
        return left;
    }

    private Term product() {
        Term left = unary();
        while ("*".equals(peek()) || "/".equals(peek())) {
            final boolean times = "*".equals(tokens.get(at++));
            final Term a = left;
            final Term b = unary();
            left =
                    v -> {
                        final double x = number(a.value(v));
                        final double y = number(b.value(v));
                        if (!times && y == 0) {
                            throw new ExpressionException("\"" + text + "\" divides by 0");
                        }
                        return Value.real(times ? x * y : x / y);
                    };
        }
        return left;
    }

    private Term unary() {
        if ("-".equals(peek())) {
            ++at;
            enter();
            final Term a = unary();
            --depth;
            return v -> Value.real(-number(a.value(v)));
        }
        return primary();
    }

    private Term primary() {
        final String token = peek();
        if (token.isEmpty()) {
            throw new ExpressionException("\"" + text + "\" ends too soon");
        }
        ++at;
        if (Character.isDigit(token.charAt(0)) || token.charAt(0) == '.') {
            final Value value;
            try {
                value = Value.real(Double.parseDouble(token));
            } catch (NumberFormatException e) {
                throw new ExpressionException("\"" + text + "\" has a bad number " + token);
            }
            return v -> value;
        }
        if ("(".equals(token)) {
            final Term inner = ternary();
            expect(")");
            return inner;
        }
        if (Character.isLetter(token.charAt(0)) || token.charAt(0) == '_') {
            if ("(".equals(peek())) {
                return call(token);
            }
            return v -> {
                final Value bound = v.get(token);
                return bound == null ? Value.name(token) : bound;
            };
        }
        throw new ExpressionException("\"" + text + "\" has an unexpected " + token);
    }

    private Term call(@NonNull String function) {
        final int count =
                switch (function) {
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
        expect("(");
        final List<Term> args = new ArrayList<>();
        args.add(ternary());
        while (",".equals(peek())) {
            ++at;
            args.add(ternary());
        }
        expect(")");
        if (count > 0 && args.size() != count) {
            throw new ExpressionException(
                    "\"" + text + "\": " + function + " takes " + count + " numbers");
        }
        return v -> {
            final double[] x = new double[args.size()];
            for (int i = 0; i < x.length; ++i) {
                x[i] = number(args.get(i).value(v));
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
