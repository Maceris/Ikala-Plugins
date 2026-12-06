package com.ikalagaming.converter.modelgraph.recipe;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A recipe's number: a whole number, or a formula of the recipe's parameters, parsed once and
 * evaluated for each variant. It has {@code + - * /}, {@code min} and {@code max}, comparisons
 * giving 1 or 0, {@code and}, {@code or} and {@code not}, and {@code test ? a : b}, which can also
 * choose between names, like slot names: a word that isn't a parameter is a name. Division that
 * isn't exact is an error, so nothing is rounded off the grid.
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
     * A value: a whole number or a name.
     *
     * @param number The number, when not a name.
     * @param name The name, or null for a number.
     */
    public record Value(long number, String name) {
        /**
         * A number.
         *
         * @param number The number.
         * @return The value.
         */
        public static Value of(long number) {
            return new Value(number, null);
        }

        /**
         * A name.
         *
         * @param name The name.
         * @return The value.
         */
        public static Value name(@NonNull String name) {
            return new Value(0, name);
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
         * The number, which must fit an int.
         *
         * @param text The formula, for errors.
         * @return The number.
         */
        public int asInt(@NonNull String text) {
            if (isName()) {
                throw new ExpressionException(
                        "\"" + text + "\" is the name " + name + ", not a number");
            }
            if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
                throw new ExpressionException("\"" + text + "\" is too large");
            }
            return (int) number;
        }

        @Override
        public String toString() {
            return isName() ? name : Long.toString(number);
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

    /**
     * Parse a formula.
     *
     * @param text The formula.
     * @throws ExpressionException If it isn't one.
     */
    public IntExpression(@NonNull String text) {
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
                while (end < text.length() && Character.isDigit(text.charAt(end))) {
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
        if (++depth > MAX_DEPTH) {
            throw new ExpressionException("\"" + text + "\" is nested too deeply");
        }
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
            left = v -> Value.of(truth(a.value(v)) || truth(b.value(v)) ? 1 : 0);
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
            left = v -> Value.of(truth(a.value(v)) && truth(b.value(v)) ? 1 : 0);
        }
        return left;
    }

    /**
     * {@code not a}.
     *
     * @return The term.
     */
    private Term not() {
        if ("not".equals(peek())) {
            ++at;
            final Term a = not();
            return v -> Value.of(truth(a.value(v)) ? 0 : 1);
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
                    case "==" -> Value.of(same ? 1 : 0);
                    case "!=" -> Value.of(same ? 0 : 1);
                    default ->
                            throw new ExpressionException(
                                    "\"" + text + "\" can only compare names with == and !=");
                };
            }
            final long x = a.number();
            final long y = b.number();
            final boolean result =
                    switch (op) {
                        case "<" -> x < y;
                        case ">" -> x > y;
                        case "<=" -> x <= y;
                        case ">=" -> x >= y;
                        case "==" -> x == y;
                        default -> x != y;
                    };
            return Value.of(result ? 1 : 0);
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
                            return Value.of(Math.multiplyExact(x, y));
                        }
                        if (y == 0 || x % y != 0) {
                            throw new ExpressionException(
                                    "\""
                                            + text
                                            + "\" divides "
                                            + x
                                            + " by "
                                            + y
                                            + ", which isn't exact");
                        }
                        return Value.of(x / y);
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
            final Term a = unary();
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
            final long value;
            try {
                value = Long.parseLong(token);
            } catch (NumberFormatException e) {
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
                return bound != null ? bound : Value.name(token);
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
            long result = number(args.get(0).value(v));
            for (int i = 1; i < args.size(); ++i) {
                final long next = number(args.get(i).value(v));
                result = min ? Math.min(result, next) : Math.max(result, next);
            }
            return Value.of(result);
        };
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
