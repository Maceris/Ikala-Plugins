package com.ikalagaming.converter.modelgraph.recipe;

import lombok.NonNull;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A recipe's number: a whole number, or a formula of the recipe's parameters, parsed once and
 * evaluated for each variant. It has {@code + - * /}, {@code min} and {@code max}, comparisons
 * giving 1 or 0, {@code and}, {@code or} and {@code not}, and {@code test ? a : b}, which can also
 * choose between names, like slot names: a word that isn't a parameter is a name. Division that
 * isn't exact is an error, so nothing is rounded off the grid.
 *
 * <p>A formula can also be evaluated in fixed point, as a whole number of parts of one ({@link
 * #IntExpression(String, int)}), which is how finer parts read halves and quarters of a step like
 * {@code 7.5}: numbers are then scaled, and a result or step finer than the scale is an error.
 */
public final class IntExpression extends FormulaParser {
    /** Why a formula can't be read or evaluated. */
    public static final class ExpressionException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        /**
         * Make the exception.
         *
         * @param message What is wrong.
         */
        public ExpressionException(@NonNull String message) {
            super(message);
        }
    }

    /**
     * A value: a whole number, a real number that isn't whole, or a name. Grid formulas take only
     * whole numbers; a real one comes from a {@link RealExpression}, as for a field's sizes.
     *
     * @param number The number, when a whole number.
     * @param name The name, or null for a number.
     * @param real The number, when a real number that isn't whole; else null.
     */
    public record Value(long number, String name, Double real) {
        /**
         * A whole number.
         *
         * @param number The number.
         * @return The value.
         */
        public static Value of(long number) {
            return new Value(number, null, null);
        }

        /**
         * A real number, kept as a whole number when it is one.
         *
         * @param number The number.
         * @return The value.
         * @throws ExpressionException If it is infinite or not a number.
         */
        public static Value real(double number) {
            if (!Double.isFinite(number)) {
                throw new ExpressionException("a formula came to " + number);
            }
            if (number == Math.rint(number) && Math.abs(number) < 0x1p53) {
                return of((long) number);
            }
            return new Value(0, null, number);
        }

        /**
         * A name.
         *
         * @param name The name.
         * @return The value.
         */
        public static Value name(@NonNull String name) {
            return new Value(0, name, null);
        }

        /**
         * Whether it is a name.
         *
         * @return True for a name.
         */
        public boolean isName() {
            return name != null;
        }

        /**
         * Whether it is a real number that isn't whole.
         *
         * @return True for one.
         */
        public boolean isReal() {
            return real != null;
        }

        /**
         * The number, whole or not.
         *
         * @param text The formula, for errors.
         * @return The number.
         */
        public double asDouble(@NonNull String text) {
            if (isName()) {
                throw new ExpressionException(
                        "\"" + text + "\" is the name " + name + ", not a number");
            }
            return isReal() ? real : number;
        }

        /**
         * The number, which must be whole and fit an int.
         *
         * @param text The formula, for errors.
         * @return The number.
         */
        public int asInt(@NonNull String text) {
            if (isName()) {
                throw new ExpressionException(
                        "\"" + text + "\" is the name " + name + ", not a number");
            }
            if (isReal()) {
                throw new ExpressionException(
                        "\"" + text + "\" is " + this + ", not a whole number");
            }
            if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
                throw new ExpressionException("\"" + text + "\" is too large");
            }
            return (int) number;
        }

        @Override
        public String toString() {
            if (isName()) {
                return name;
            }
            return isReal()
                    ? BigDecimal.valueOf(real).stripTrailingZeros().toPlainString()
                    : Long.toString(number);
        }
    }

    /**
     * Parse a formula.
     *
     * @param text The formula.
     * @throws ExpressionException If it isn't one.
     */
    public IntExpression(@NonNull String text) {
        this(text, 1);
    }

    /**
     * Parse a formula to evaluate in fixed point.
     *
     * @param text The formula.
     * @param scale How many parts of one each number counts, like 4 for quarters; its result is in
     *     those parts.
     * @throws ExpressionException If it isn't one.
     */
    public IntExpression(@NonNull String text, int scale) {
        super(text, checked(scale));
    }

    private static int checked(int scale) {
        if (scale < 1) {
            throw new IllegalArgumentException("A scale is at least 1, not " + scale);
        }
        return scale;
    }

    /**
     * Evaluate a formula once.
     *
     * @param text The formula.
     * @param variables The parameters, by name.
     * @return Its value.
     */
    public static Value evaluate(@NonNull String text, @NonNull Map<String, Value> variables) {
        return new IntExpression(text).evaluate(variables);
    }

    /**
     * A value's number.
     *
     * @param value The value.
     * @return Its number.
     * @throws ExpressionException If it is a name.
     */
    private long number(@NonNull Value value) {
        checkNumber(value);
        if (value.isReal()) {
            throw new ExpressionException(
                    "\"" + text + "\" uses " + value + ", which isn't a whole number");
        }
        return value.number();
    }

    @Override
    boolean startsNumber(char c) {
        return Character.isDigit(c);
    }

    @Override
    Value constant(String token) {
        final BigDecimal scaled;
        try {
            scaled = new BigDecimal(token).multiply(BigDecimal.valueOf(one));
        } catch (NumberFormatException e) {
            throw new ExpressionException("\"" + text + "\" has a bad number " + token);
        }
        if (scaled.stripTrailingZeros().scale() > 0) {
            throw new ExpressionException(
                    "\""
                            + text
                            + "\" has "
                            + token
                            + (one == 1
                                    ? ", but only finer parts take parts of a step"
                                    : ", which is finer than this part's grid"));
        }
        final long value;
        try {
            value = scaled.longValueExact();
        } catch (ArithmeticException e) {
            throw new ExpressionException("\"" + text + "\" has a number too large");
        }
        return Value.of(value);
    }

    @Override
    Value parameter(String name, Value bound) {
        if (bound.isName()) {
            return bound;
        }
        if (bound.isReal()) {
            return scaled(name, bound.real());
        }
        return Value.of(Math.multiplyExact(bound.number(), (long) one));
    }

    /**
     * A parameter that isn't a whole number, in this formula's parts of one: a half step is whole
     * in a part of resolution 2.
     *
     * @param name The parameter.
     * @param value Its value.
     * @return The value in parts of one.
     * @throws ExpressionException If it is finer than those parts.
     */
    private Value scaled(@NonNull String name, double value) {
        final double parts = value * one;
        if (parts != Math.rint(parts)) {
            throw new ExpressionException(
                    "\""
                            + text
                            + "\" uses "
                            + name
                            + ", which is "
                            + Value.real(value)
                            + (one == 1
                                    ? " and not a whole number"
                                    : ", finer than this part's grid"));
        }
        return Value.of((long) parts);
    }

    @Override
    boolean isTrue(Value value) {
        return number(value) != 0;
    }

    @Override
    int compare(Value a, Value b) {
        return Long.compare(number(a), number(b));
    }

    @Override
    Term negate(Term a) {
        return v -> Value.of(Math.negateExact(number(a.value(v))));
    }

    @Override
    Term calculate(String operator, Term a, Term b) {
        return v -> {
            final long x = number(a.value(v));
            final long y = number(b.value(v));
            return Value.of(
                    switch (operator) {
                        case "+" -> Math.addExact(x, y);
                        case "-" -> Math.subtractExact(x, y);
                        case "*" -> times(x, y);
                        default -> divided(x, y);
                    });
        };
    }

    /** A product, which has to be whole in parts of one. */
    private long times(long x, long y) {
        final long product = Math.multiplyExact(x, y);
        if (product % one != 0) {
            throw new ExpressionException(
                    "\""
                            + text
                            + "\" multiplies to "
                            + fraction(product, (long) one * one)
                            + ", which is finer than this part's grid");
        }
        return product / one;
    }

    /** A quotient, which has to be whole in parts of one. */
    private long divided(long x, long y) {
        final long scaled = Math.multiplyExact(x, one);
        if (y == 0 || scaled % y != 0) {
            throw new ExpressionException(
                    "\""
                            + text
                            + "\" divides "
                            + fraction(x, one)
                            + " by "
                            + fraction(y, one)
                            + ", which isn't exact");
        }
        return scaled / y;
    }

    @Override
    void checkFunction(String function) {
        if (!"min".equals(function) && !"max".equals(function)) {
            throw new ExpressionException(
                    "\"" + text + "\" calls " + function + ", but only min and max are known");
        }
    }

    @Override
    Term call(String function, List<Term> arguments) {
        final boolean min = "min".equals(function);
        return v -> {
            long result = number(arguments.getFirst().value(v));
            for (int i = 1; i < arguments.size(); ++i) {
                final long next = number(arguments.get(i).value(v));
                result = min ? Math.min(result, next) : Math.max(result, next);
            }
            return Value.of(result);
        };
    }

    /**
     * A fixed-point number as text, for messages: a decimal where it ends, else a fraction in
     * lowest terms, as a third of a step is.
     *
     * @param value The number, in parts.
     * @param parts The parts in one.
     * @return Like {@code 2.5} or {@code 1/3}.
     */
    static String fraction(long value, long parts) {
        try {
            return BigDecimal.valueOf(value)
                    .divide(BigDecimal.valueOf(parts))
                    .stripTrailingZeros()
                    .toPlainString();
        } catch (ArithmeticException neverEnds) {
            final long common = gcd(Math.abs(value), Math.abs(parts));
            final long top = value / common;
            final long bottom = parts / common;
            return (bottom < 0 ? -top : top) + "/" + Math.abs(bottom);
        }
    }

    /**
     * The greatest common divisor.
     *
     * @param a A number, 0 or above.
     * @param b Another, 0 or above.
     * @return Their greatest common divisor, at least 1.
     */
    private static long gcd(long a, long b) {
        while (b != 0) {
            final long next = a % b;
            a = b;
            b = next;
        }
        return Math.max(a, 1);
    }

    /**
     * Split a list of formulas on the commas between them, not those inside brackets.
     *
     * @param list The list, like {@code 3, seat + 1, min(a, b)}.
     * @return The formulas.
     */
    public static List<String> split(@NonNull String list) {
        final List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < list.length(); ++i) {
            final char c = list.charAt(i);
            if (c == '(') {
                ++depth;
            } else if (c == ')') {
                --depth;
            } else if (c == ',' && depth == 0) {
                parts.add(list.substring(start, i).strip());
                start = i + 1;
            }
        }
        final String last = list.substring(start).strip();
        if (!last.isEmpty() || !parts.isEmpty()) {
            parts.add(last);
        }
        return parts;
    }
}
