package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.recipe.IntExpression.ExpressionException;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads the grammar {@link IntExpression} and {@link RealExpression} share, leaving to each what
 * its numbers are, how they are calculated with, and which functions there are.
 */
abstract class FormulaParser {
    /** A parsed part of a formula. */
    @FunctionalInterface
    interface Term {
        /**
         * Its value.
         *
         * @param variables The parameters, by name.
         * @return The value: a number, or a name.
         */
        Value value(Map<String, Value> variables);
    }

    /** Operators two characters long. */
    private static final List<String> TWO_CHARACTER = List.of("<=", ">=", "==", "!=");

    /** Comparison operators. */
    private static final List<String> COMPARISONS = List.of("<", ">", "<=", ">=", "==", "!=");

    /** The deepest nesting a formula may have. */
    private static final int MAX_DEPTH = 100;

    /** The formula's text. */
    final String text;

    /** The number that stands for one, which is what true comes to. */
    final int one;

    /** The parsed formula. */
    private final Term root;

    /** The words in the formula. */
    private final List<String> tokens = new ArrayList<>();

    /** Which token parsing is at. */
    private int at;

    /** How deep parsing is. */
    private int depth;

    /**
     * Parse a formula. The methods a kind of formula fills in are called from here, so they can use
     * only the text and what stands for one.
     *
     * @param text The formula.
     * @param one The number that stands for one.
     * @throws ExpressionException If it isn't one.
     */
    FormulaParser(@NonNull String text, int one) {
        this.one = one;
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

    /** Whether a number can start with this. */
    abstract boolean startsNumber(char c);

    /** The value of a number in the formula. */
    abstract Value constant(String token);

    /** The value of a parameter in the formula, given what it is set to. */
    abstract Value parameter(String name, Value bound);

    /** Whether a value counts as true: a number other than 0. */
    abstract boolean isTrue(Value value);

    /** Compares two numbers: below 0 if the first is less, 0 if they are the same. */
    abstract int compare(Value a, Value b);

    /** A sum, difference, product or quotient, by its operator. */
    abstract Term calculate(String operator, Term a, Term b);

    /** A negated number. */
    abstract Term negate(Term a);

    /**
     * Refuse a function there isn't.
     *
     * @throws ExpressionException If there is none by that name.
     */
    abstract void checkFunction(String function);

    /** A call of a function that was checked, with at least one argument. */
    abstract Term call(String function, List<Term> arguments);

    /**
     * Evaluate the formula.
     *
     * @param variables The parameters, by name.
     * @return Its value.
     */
    public Value evaluate(@NonNull Map<String, Value> variables) {
        return root.value(variables);
    }

    /** Refuse a name where a number is needed. */
    final void checkNumber(Value value) {
        if (value.isName()) {
            throw new ExpressionException(
                    "\"" + text + "\" uses " + value.name() + ", which is not a parameter");
        }
    }

    private Value truth(boolean value) {
        return Value.of(value ? one : 0);
    }

    /** Split the text into words. */
    private void tokenize() {
        int i = 0;
        while (i < text.length()) {
            final char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                ++i;
            } else if (startsNumber(c)) {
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
                            isTrue(test.value(variables))
                                    ? yes.value(variables)
                                    : no.value(variables);
        }
        --depth;
        return result;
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
            left = v -> truth(isTrue(a.value(v)) || isTrue(b.value(v)));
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
            left = v -> truth(isTrue(a.value(v)) && isTrue(b.value(v)));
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
            enter();
            final Term a = not();
            --depth;
            return v -> truth(!isTrue(a.value(v)));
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
            final int order = compare(a, b);
            return truth(
                    switch (op) {
                        case "<" -> order < 0;
                        case ">" -> order > 0;
                        case "<=" -> order <= 0;
                        case ">=" -> order >= 0;
                        case "==" -> order == 0;
                        default -> order != 0;
                    });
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
            left = calculate(tokens.get(at++), left, product());
        }
        return left;
    }

    /**
     * Products and quotients.
     *
     * @return The term.
     */
    private Term product() {
        Term left = unary();
        while ("*".equals(peek()) || "/".equals(peek())) {
            left = calculate(tokens.get(at++), left, unary());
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
            return negate(a);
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
        if (startsNumber(token.charAt(0))) {
            final Value value = constant(token);
            return v -> value;
        }
        if ("(".equals(token)) {
            final Term inner = ternary();
            expect(")");
            return inner;
        }
        if (Character.isLetter(token.charAt(0)) || token.charAt(0) == '_') {
            if ("(".equals(peek())) {
                checkFunction(token);
                return call(token, arguments());
            }
            return v -> {
                final Value bound = v.get(token);
                return bound == null ? Value.name(token) : parameter(token, bound);
            };
        }
        throw new ExpressionException("\"" + text + "\" has an unexpected " + token);
    }

    /** The arguments of a call, in brackets. */
    private List<Term> arguments() {
        expect("(");
        final List<Term> arguments = new ArrayList<>();
        arguments.add(ternary());
        while (",".equals(peek())) {
            ++at;
            arguments.add(ternary());
        }
        expect(")");
        return arguments;
    }
}
