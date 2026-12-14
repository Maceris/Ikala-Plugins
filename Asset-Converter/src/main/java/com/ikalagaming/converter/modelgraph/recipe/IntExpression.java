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
public final class IntExpression {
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

    /** A parsed part of a formula. */
    @FunctionalInterface
    private interface Term {
        /**
         * Its value.
         *
         * @param variables The parameters, by name.
         * @return The value.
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

    /** Operators two characters long. */
    private static final List<String> TWO_CHARACTER = List.of("<=", ">=", "==", "!=");

    /** The deepest nesting a formula may have. */
    private static final int MAX_DEPTH = 100;

    /** How deep parsing is. */
    private int depth;

    /** How many parts of one each number counts: 1 for whole numbers. */
    private final int scale;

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
        if (scale < 1) {
            throw new IllegalArgumentException("A scale is at least 1, not " + scale);
        }
        this.scale = scale;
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
        return new IntExpression(text).evaluate(variables);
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

    /** Split the text into words. */
    private void tokenize() {
        int i = 0;
        while (i < text.length()) {
            final char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                ++i;
            } else if (Character.isDigit(c)) {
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

    /**
     * The next word, without taking it.
     *
     * @return The word, or empty at the end.
     */
    private String peek() {
        return at < tokens.size() ? tokens.get(at) : "";
    }

    /**
     * Take a word that must be there.
     *
     * @param expected The word.
     */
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

    /**
     * {@code test ? a : b}, or what is below it.
     *
     * @return The term.
     */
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
                            truth(test.value(variables))
                                    ? yes.value(variables)
                                    : no.value(variables);
        }
        --depth;
        return result;
    }

    /**
     * Whether a value counts as true.
     *
     * @param value The value.
     * @return True for a number other than 0.
     */
    private boolean truth(@NonNull Value value) {
        return number(value) != 0;
    }

    /**
     * A value's number.
     *
     * @param value The value.
     * @return Its number.
     * @throws ExpressionException If it is a name.
     */
    private long number(@NonNull Value value) {
        if (value.isName()) {
            throw new ExpressionException(
                    "\"" + text + "\" uses " + value.name() + ", which is not a parameter");
        }
        if (value.isReal()) {
            throw new ExpressionException(
                    "\"" + text + "\" uses " + value + ", which isn't a whole number");
        }
        return value.number();
    }

    /**
     * {@code a or b}.
     *
     * @return The term.
     */
    private Term or() {
        Term left = and();
        while ("or".equals(peek())) {
            ++at;
            final Term a = left;
            final Term b = and();
            left = v -> Value.of(truth(a.value(v)) || truth(b.value(v)) ? scale : 0);
        }
        return left;
    }

    /**
     * {@code a and b}.
     *
     * @return The term.
     */
    private Term and() {
        Term left = not();
        while ("and".equals(peek())) {
            ++at;
            final Term a = left;
            final Term b = not();
            left = v -> Value.of(truth(a.value(v)) && truth(b.value(v)) ? scale : 0);
        }
        return left;
    }

    /**
     * Go a level deeper into the formula, refusing one nested too deeply to read without running
     * out of stack.
     *
     * @throws ExpressionException If it is nested too deeply.
     */
    private void enter() {
        if (++depth > MAX_DEPTH) {
            throw new ExpressionException("\"" + text + "\" is nested too deeply");
        }
    }

    /**
     * {@code not a}.
     *
     * @return The term.
     */
    private Term not() {
        if ("not".equals(peek())) {
            ++at;
            enter();
            final Term a = not();
            --depth;
            return v -> Value.of(truth(a.value(v)) ? 0 : scale);
        }
        return comparison();
    }

    /**
     * A comparison.
     *
     * @return The term.
     */
    private Term comparison() {
        final Term left = sum();
        final String op = peek();
        if (!List.of("<", ">", "<=", ">=", "==", "!=").contains(op)) {
            return left;
        }
        ++at;
        final Term right = sum();
        return v -> {
            final Value a = left.value(v);
            final Value b = right.value(v);
            if (a.isName() || b.isName()) {
                final boolean same = a.equals(b);
                return switch (op) {
                    case "==" -> Value.of(same ? scale : 0);
                    case "!=" -> Value.of(same ? 0 : scale);
                    default ->
                            throw new ExpressionException(
                                    "\"" + text + "\" can only compare names with == and !=");
                };
            }
            final long x = number(a);
            final long y = number(b);
            final boolean result =
                    switch (op) {
                        case "<" -> x < y;
                        case ">" -> x > y;
                        case "<=" -> x <= y;
                        case ">=" -> x >= y;
                        case "==" -> x == y;
                        default -> x != y;
                    };
            return Value.of(result ? scale : 0);
        };
    }

    /**
     * Sums and differences.
     *
     * @return The term.
     */
    private Term sum() {
        Term left = product();
        while ("+".equals(peek()) || "-".equals(peek())) {
            final boolean plus = "+".equals(tokens.get(at++));
            final Term a = left;
            final Term b = product();
            left =
                    v -> {
                        final long x = number(a.value(v));
                        final long y = number(b.value(v));
                        return Value.of(plus ? Math.addExact(x, y) : Math.subtractExact(x, y));
                    };
        }
        return left;
    }

    /**
     * Products and exact quotients.
     *
     * @return The term.
     */
    private Term product() {
        Term left = unary();
        while ("*".equals(peek()) || "/".equals(peek())) {
            final boolean times = "*".equals(tokens.get(at++));
            final Term a = left;
            final Term b = unary();
            left =
                    v -> {
                        final long x = number(a.value(v));
                        final long y = number(b.value(v));
                        if (times) {
                            final long product = Math.multiplyExact(x, y);
                            if (product % scale != 0) {
                                throw new ExpressionException(
                                        "\""
                                                + text
                                                + "\" multiplies to "
                                                + fraction(product, (long) scale * scale)
                                                + ", which is finer than this part's grid");
                            }
                            return Value.of(product / scale);
                        }
                        final long scaled = Math.multiplyExact(x, scale);
                        if (y == 0 || scaled % y != 0) {
                            throw new ExpressionException(
                                    "\""
                                            + text
                                            + "\" divides "
                                            + fraction(x, scale)
                                            + " by "
                                            + fraction(y, scale)
                                            + ", which isn't exact");
                        }
                        return Value.of(scaled / y);
                    };
        }
        return left;
    }

    /**
     * A negated value, or a value.
     *
     * @return The term.
     */
    private Term unary() {
        if ("-".equals(peek())) {
            ++at;
            enter();
            final Term a = unary();
            --depth;
            return v -> Value.of(Math.negateExact(number(a.value(v))));
        }
        return primary();
    }

    /**
     * A number, a parameter or name, a function call, or a bracketed formula.
     *
     * @return The term.
     */
    private Term primary() {
        final String token = peek();
        if (token.isEmpty()) {
            throw new ExpressionException("\"" + text + "\" ends too soon");
        }
        ++at;
        if (Character.isDigit(token.charAt(0))) {
            final BigDecimal scaled;
            try {
                scaled = new BigDecimal(token).multiply(BigDecimal.valueOf(scale));
            } catch (NumberFormatException e) {
                throw new ExpressionException("\"" + text + "\" has a bad number " + token);
            }
            if (scaled.stripTrailingZeros().scale() > 0) {
                throw new ExpressionException(
                        "\""
                                + text
                                + "\" has "
                                + token
                                + (scale == 1
                                        ? ", but only finer parts take parts of a step"
                                        : ", which is finer than this part's grid"));
            }
            final long value;
            try {
                value = scaled.longValueExact();
            } catch (ArithmeticException e) {
                throw new ExpressionException("\"" + text + "\" has a number too large");
            }
            return v -> Value.of(value);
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
                if (bound == null) {
                    return Value.name(token);
                }
                if (bound.isName()) {
                    return bound;
                }
                if (bound.isReal()) {
                    return scaled(token, bound.real());
                }
                return Value.of(Math.multiplyExact(bound.number(), (long) scale));
            };
        }
        throw new ExpressionException("\"" + text + "\" has an unexpected " + token);
    }

    /**
     * A call of min or max.
     *
     * @param function The function's name.
     * @return The term.
     */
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
        final double parts = value * scale;
        if (parts != Math.rint(parts)) {
            throw new ExpressionException(
                    "\""
                            + text
                            + "\" uses "
                            + name
                            + ", which is "
                            + Value.real(value)
                            + (scale == 1
                                    ? " and not a whole number"
                                    : ", finer than this part's grid"));
        }
        return Value.of((long) parts);
    }

    private Term call(@NonNull String function) {
        if (!"min".equals(function) && !"max".equals(function)) {
            throw new ExpressionException(
                    "\"" + text + "\" calls " + function + ", but only min and max are known");
        }
        expect("(");
        final List<Term> args = new ArrayList<>();
        args.add(ternary());
        while (",".equals(peek())) {
            ++at;
            args.add(ternary());
        }
        expect(")");
        final boolean min = "min".equals(function);
        return v -> {
            long result = number(args.getFirst().value(v));
            for (int i = 1; i < args.size(); ++i) {
                final long next = number(args.get(i).value(v));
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
