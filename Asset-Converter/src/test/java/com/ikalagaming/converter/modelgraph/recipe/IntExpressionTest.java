package com.ikalagaming.converter.modelgraph.recipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.recipe.IntExpression.ExpressionException;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

/** Tests for the whole-number formulas recipes use for their numbers. */
class IntExpressionTest {
    /** A parameter name used across tests. */
    private static final String WIDTH = "width";

    /** A second parameter name used across tests. */
    private static final String HEIGHT = "height";

    /** A slot name chosen by ternaries. */
    private static final String LEFT = "left";

    /** Another slot name chosen by ternaries. */
    private static final String RIGHT = "right";

    /** A ternary choosing between two slot names on the width. */
    private static final String CHOOSE_SLOT = "width > 2 ? left : right";

    /** The fixed-point scale finer parts use: quarters of a step. */
    private static final int QUARTERS = 4;

    /** No parameters. */
    private static final Map<String, Value> NONE = Map.of();

    /** Parameters with a width of 3 and a height of 5. */
    private static final Map<String, Value> SIZES = Map.of(WIDTH, Value.of(3), HEIGHT, Value.of(5));

    /**
     * Evaluate a formula with no parameters and read it as an int.
     *
     * @param text The formula.
     * @return Its value.
     */
    private static int eval(String text) {
        return IntExpression.evaluate(text, NONE).asInt(text);
    }

    /**
     * Evaluate a formula with parameters and read it as an int.
     *
     * @param text The formula.
     * @param variables The parameters.
     * @return Its value.
     */
    private static int eval(String text, Map<String, Value> variables) {
        return IntExpression.evaluate(text, variables).asInt(text);
    }

    /**
     * Evaluate a formula in quarters with no parameters.
     *
     * @param text The formula.
     * @return Its value in quarters.
     */
    private static long quarters(String text) {
        return new IntExpression(text, QUARTERS).evaluate(NONE).number();
    }

    /**
     * Assert that evaluating a formula throws an expression exception with a message.
     *
     * @param text The formula.
     * @param variables The parameters.
     * @param fragment Text the message must contain.
     */
    private static void assertFails(String text, Map<String, Value> variables, String fragment) {
        final ExpressionException e =
                assertThrows(
                        ExpressionException.class,
                        () -> IntExpression.evaluate(text, variables),
                        text);
        assertNotNull(e.getMessage(), text);
        assertTrue(
                e.getMessage().contains(fragment),
                "Message for \"" + text + "\" was: " + e.getMessage());
    }

    /**
     * Literal whole numbers, negatives and whitespace evaluate as written.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource({
        "0, 0",
        "7, 7",
        "'  42  ', 42",
        "-3, -3",
        "--3, 3",
        "- 3, -3",
        "2147483647, 2147483647",
        "-2147483648, -2147483648",
        "2.0, 2"
    })
    void testLiterals(String text, int expected) {
        assertEquals(expected, eval(text));
    }

    /**
     * Multiplication and division bind tighter than addition and subtraction, which go left to
     * right, unary minus binds tightest, and brackets override all of it.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource({
        "1 + 2 * 3, 7",
        "(1 + 2) * 3, 9",
        "10 - 4 - 3, 3",
        "10 - (4 - 3), 9",
        "12 / 3 * 2, 8",
        "12 / (3 * 2), 2",
        "-2 * -3, 6",
        "-(2 + 3), -5",
        "2 * (3 + (4 - 1)), 12",
        "((5)), 5"
    })
    void testPrecedence(String text, int expected) {
        assertEquals(expected, eval(text));
    }

    /**
     * Min and max take one or more arguments and nest, inside and around other operators.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource({
        "'min(3, 5)', 3",
        "'max(3, 5)', 5",
        "'min(4)', 4",
        "'max(1, 9, 4)', 9",
        "'min(7, -2, 3)', -2",
        "'max(min(8, 3), min(2, 6))', 3",
        "'min(max(1, 2), max(3, 4)) + 1', 3",
        "'2 * max(1 + 1, 3)', 6",
        "'max(1 ? 4 : 5, 2)', 4"
    })
    void testMinMax(String text, int expected) {
        assertEquals(expected, eval(text));
    }

    /**
     * Each comparison gives 1 when it holds and 0 when it doesn't, including at equality.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource({
        "1 < 2, 1",
        "2 < 2, 0",
        "3 < 2, 0",
        "1 > 2, 0",
        "2 > 2, 0",
        "3 > 2, 1",
        "1 <= 2, 1",
        "2 <= 2, 1",
        "3 <= 2, 0",
        "1 >= 2, 0",
        "2 >= 2, 1",
        "3 >= 2, 1",
        "2 == 2, 1",
        "2 == 3, 0",
        "2 != 3, 1",
        "2 != 2, 0",
        "1 + 1 == 2, 1",
        "-1 < 0, 1"
    })
    void testComparisons(String text, int expected) {
        assertEquals(expected, eval(text));
    }

    /**
     * And, or and not follow their truth tables, with 0 as false and any other number as true, and
     * always give 1 or 0.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource({
        "0 and 0, 0",
        "0 and 1, 0",
        "1 and 0, 0",
        "1 and 1, 1",
        "0 or 0, 0",
        "0 or 1, 1",
        "1 or 0, 1",
        "1 or 1, 1",
        "not 0, 1",
        "not 1, 0",
        "not not 1, 1",
        "5 and -2, 1",
        "0 or 7, 1",
        "not 9, 0",
        "1 or 1 and 0, 1",
        "(1 or 1) and 0, 0",
        "not 1 == 2, 1",
        "not 0 and 0, 0"
    })
    void testLogic(String text, int expected) {
        assertEquals(expected, eval(text));
    }

    /** And and or skip their right side when the left side decides the result. */
    @Test
    void testLogicShortCircuits() {
        assertEquals(0, eval("0 and 1 / 0"));
        assertEquals(1, eval("1 or 1 / 0"));
    }

    /**
     * A ternary chooses a number on its test, nests to the right, and only evaluates the side it
     * chooses.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource({
        "1 ? 10 : 20, 10",
        "0 ? 10 : 20, 20",
        "-4 ? 10 : 20, 10",
        "2 > 1 ? 3 + 4 : 0, 7",
        "0 ? 1 : 0 ? 2 : 3, 3",
        "0 ? 1 : 1 ? 2 : 3, 2",
        "1 ? 0 ? 5 : 6 : 7, 6",
        "(1 ? 2 : 3) * 4, 8",
        "1 ? 5 : 1 / 0, 5",
        "0 ? 1 / 0 : 5, 5"
    })
    void testTernaryNumbers(String text, int expected) {
        assertEquals(expected, eval(text));
    }

    /** A ternary chooses between names, words that aren't parameters, on a parameter. */
    @Test
    void testTernaryNames() {
        final Value wide = IntExpression.evaluate(CHOOSE_SLOT, SIZES);
        assertTrue(wide.isName());
        assertEquals(Value.name(LEFT), wide);
        assertEquals(LEFT, wide.toString());

        final Value narrow = IntExpression.evaluate(CHOOSE_SLOT, Map.of(WIDTH, Value.of(1)));
        assertEquals(Value.name(RIGHT), narrow);
    }

    /** A word that isn't a parameter is a name, and names compare with == and != only. */
    @Test
    void testNames() {
        final Value name = IntExpression.evaluate(LEFT, NONE);
        assertTrue(name.isName());
        assertEquals(LEFT, name.name());

        assertEquals(1, eval("left == left"));
        assertEquals(0, eval("left == right"));
        assertEquals(1, eval("left != right"));
        assertEquals(0, eval("left == 0"));
        assertEquals(1, eval("left != 0"));
        assertFails("left < right", NONE, "only compare names with == and !=");
    }

    /** A parameter bound to a name stands for that name, so it can be compared and chosen. */
    @Test
    void testParameterBoundToName() {
        final Map<String, Value> side = Map.of("side", Value.name(LEFT));
        assertEquals(Value.name(LEFT), IntExpression.evaluate("side", side));
        assertEquals(1, eval("side == left", side));
        assertEquals(0, eval("side == right", side));
    }

    /** Names can't be used as numbers: in arithmetic, as tests, or in min and max. */
    @Test
    void testNameAsNumberFails() {
        assertFails("depth + 1", NONE, "uses depth, which is not a parameter");
        assertFails("-depth", NONE, "depth");
        assertFails("depth ? 1 : 2", NONE, "depth");
        assertFails("not depth", NONE, "depth");
        assertFails("max(depth, 1)", NONE, "depth");
    }

    /** Parameters are read from the map and take part in arithmetic and comparisons. */
    @Test
    void testParameters() {
        assertEquals(3, eval(WIDTH, SIZES));
        assertEquals(15, eval("width * height", SIZES));
        assertEquals(8, eval("width + height", SIZES));
        assertEquals(5, eval("max(width, height)", SIZES));
        assertEquals(1, eval("width < height and height == 5", SIZES));
        assertEquals(-2, eval("width - height", SIZES));
        assertEquals(2, eval("width_2 - 1", Map.of("width_2", Value.of(3))));
    }

    /** A parsed formula is evaluated again for each set of parameters. */
    @Test
    void testReusedAcrossVariants() {
        final IntExpression expression = new IntExpression("width * 2 + 1");
        assertEquals(7, expression.evaluate(SIZES).asInt(WIDTH));
        assertEquals(11, expression.evaluate(Map.of(WIDTH, Value.of(5))).asInt(WIDTH));
    }

    /**
     * Exact division gives the quotient, including with negatives.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource({"6 / 3, 2", "-6 / 3, -2", "6 / -3, -2", "0 / 5, 0", "100 / 10 / 5, 2"})
    void testExactDivision(String text, int expected) {
        assertEquals(expected, eval(text));
    }

    /** Division that isn't exact is an error naming both numbers, not a rounded result. */
    @Test
    void testInexactDivisionFails() {
        assertFails("7 / 2", NONE, "divides 7 by 2, which isn't exact");
        assertFails("-7 / 2", NONE, "divides -7 by 2");
        assertFails("width / 2", SIZES, "divides 3 by 2");
        assertFails("1 / 0", NONE, "divides 1 by 0");
    }

    /** Inexact division fails when evaluated, not when parsed, so it can depend on parameters. */
    @Test
    void testDivisionCheckedPerVariant() {
        final IntExpression expression = new IntExpression("height / 2");
        assertEquals(2, expression.evaluate(Map.of(HEIGHT, Value.of(4))).asInt(HEIGHT));
        assertThrows(ExpressionException.class, () -> expression.evaluate(SIZES));
    }

    /** At the whole-number scale, a literal with a fraction is an error. */
    @Test
    void testFractionalLiteralWholeScaleFails() {
        final ExpressionException e =
                assertThrows(ExpressionException.class, () -> new IntExpression("7.5"));
        assertTrue(e.getMessage().contains("only finer parts take parts of a step"));
    }

    /**
     * In quarters, literals with halves and quarters are read as whole numbers of quarters.
     *
     * @param text The formula.
     * @param expected Its value in quarters.
     */
    @ParameterizedTest
    @CsvSource({
        "7.5, 30",
        "0.25, 1",
        "2, 8",
        "-1.75, -7",
        "2.50, 10",
        "1.5 * 2, 12",
        "1.5 * 1.5, 9",
        "3 / 2, 6",
        "1.5 + 0.25, 7",
        "'max(0.5, 0.75)', 3"
    })
    void testFixedPoint(String text, long expected) {
        assertEquals(expected, quarters(text));
    }

    /** In quarters, comparisons and logic give one whole step for true. */
    @Test
    void testFixedPointTruth() {
        assertEquals(QUARTERS, quarters("1 < 2"));
        assertEquals(0, quarters("1 > 2"));
        assertEquals(QUARTERS, quarters("not 0"));
        assertEquals(QUARTERS, quarters("1 and 0.25"));
        assertEquals(8, quarters("(1 < 2) * 2"));
    }

    /** In quarters, parameters are whole numbers scaled to quarters. */
    @Test
    void testFixedPointParameters() {
        final IntExpression expression = new IntExpression("width + 0.5", QUARTERS);
        assertEquals(14, expression.evaluate(SIZES).number());
    }

    /** In quarters, a literal, product or quotient finer than a quarter is an error. */
    @Test
    void testFixedPointTooFineFails() {
        final ExpressionException literal =
                assertThrows(ExpressionException.class, () -> new IntExpression("0.1", QUARTERS));
        assertTrue(literal.getMessage().contains("finer than this part's grid"));

        final IntExpression product = new IntExpression("0.25 * 0.5", QUARTERS);
        final ExpressionException multiplied =
                assertThrows(ExpressionException.class, () -> product.evaluate(NONE));
        assertTrue(
                multiplied.getMessage().contains("multiplies to 0.125"), multiplied.getMessage());

        final IntExpression quotient = new IntExpression("1 / 3", QUARTERS);
        final ExpressionException divided =
                assertThrows(ExpressionException.class, () -> quotient.evaluate(NONE));
        assertTrue(divided.getMessage().contains("divides 1 by 3"), divided.getMessage());
    }

    /** A scale below 1 is refused. */
    @Test
    void testBadScale() {
        assertThrows(IllegalArgumentException.class, () -> new IntExpression("1", 0));
    }

    /** As an int, a name is an error naming it, and a number too large for an int is an error. */
    @Test
    void testAsInt() {
        final ExpressionException name =
                assertThrows(ExpressionException.class, () -> Value.name(LEFT).asInt(LEFT));
        assertTrue(name.getMessage().contains("is the name left, not a number"));

        final String big = "3000000000";
        final Value value = IntExpression.evaluate(big, NONE);
        assertEquals(3_000_000_000L, value.number());
        final ExpressionException large =
                assertThrows(ExpressionException.class, () -> value.asInt(big));
        assertTrue(large.getMessage().contains("too large"));

        assertEquals(-5, Value.of(-5).asInt("-5"));
    }

    /** Values know whether they are names and print as their number or name. */
    @Test
    void testValue() {
        assertFalse(Value.of(3).isName());
        assertEquals("3", Value.of(3).toString());
        assertEquals("-3", Value.of(-3).toString());
        assertTrue(Value.name(RIGHT).isName());
        assertEquals(RIGHT, Value.name(RIGHT).toString());
        assertEquals(Value.of(4), Value.of(4));
    }

    /**
     * Text that isn't a formula is refused when parsed, with a message saying what is wrong.
     *
     * @param text The formula.
     * @param fragment Text the message must contain.
     */
    @ParameterizedTest
    @CsvSource({
        "'', a number is missing",
        "'   ', a number is missing",
        "(1 + 2, needs ) at the end",
        "((1), needs ) at the end",
        "1 + 2), something left over at )",
        "1 +, ends too soon",
        "2 *, ends too soon",
        "not, ends too soon",
        "* 2, unexpected *",
        "1 2, something left over at 2",
        "1 ? 2, needs : at the end",
        "1 < 2 < 3, something left over at <",
        "'floor(2)', 'calls floor, but only min and max are known'",
        "'min(1, 2', needs ) at the end",
        "'min()', unexpected )",
        "1 % 2, unexpected %",
        "1 = 2, unexpected =",
        "1.2.3, bad number 1.2.3",
        "99999999999999999999, number too large"
    })
    void testSyntaxErrors(String text, String fragment) {
        final ExpressionException e =
                assertThrows(ExpressionException.class, () -> new IntExpression(text));
        assertTrue(
                e.getMessage().contains(fragment),
                "Message for \"" + text + "\" was: " + e.getMessage());
    }

    /** Brackets nested past the limit are refused rather than overflowing the stack. */
    @Test
    void testNestedTooDeeply() {
        final String deep = "(".repeat(200) + "1" + ")".repeat(200);
        final ExpressionException e =
                assertThrows(ExpressionException.class, () -> new IntExpression(deep));
        assertTrue(e.getMessage().contains("nested too deeply"));

        final String fine = "(".repeat(50) + "1" + ")".repeat(50);
        assertEquals(1, eval(fine));
    }

    /** Long runs of minus signs or nots are refused too, rather than overflowing the stack. */
    @Test
    void testLongPrefixRunsRefused() {
        for (String prefix : List.of("- ", "not ")) {
            final String deep = prefix.repeat(5000) + "1";
            final ExpressionException e =
                    assertThrows(ExpressionException.class, () -> new IntExpression(deep), prefix);
            assertTrue(e.getMessage().contains("nested too deeply"), e.getMessage());
        }
        assertEquals(1, eval("- ".repeat(50) + "1"));
        assertEquals(1, eval("not ".repeat(50) + "1"));
        assertEquals(-1, eval("(".repeat(40) + "- ".repeat(41) + "1" + ")".repeat(40)));
    }

    /**
     * A value with no end as a decimal, as at a grid of thirds, is shown as a fraction, so the
     * message is made rather than failing.
     */
    @Test
    void testMessageFractions() {
        assertEquals("2.5", IntExpression.fraction(10, QUARTERS));
        assertEquals("-0.25", IntExpression.fraction(-1, QUARTERS));
        assertEquals("1/9", IntExpression.fraction(1, 9));
        assertEquals("-2/3", IntExpression.fraction(-6, 9));
        assertEquals("2/3", IntExpression.fraction(-6, -9));
        final ExpressionException e =
                assertThrows(
                        ExpressionException.class,
                        () -> new IntExpression("(1/3) * (1/3)", 3).evaluate(Map.of()));
        assertTrue(e.getMessage().contains("1/9"), e.getMessage());
    }

    /** Splitting a list breaks on top-level commas only, and trims each formula. */
    @Test
    void testSplit() {
        assertEquals(
                List.of("3", "seat + 1", "min(a, b)"),
                IntExpression.split("3, seat + 1, min(a, b)"));
        assertEquals(List.of("max(min(1, 2), 3)"), IntExpression.split(" max(min(1, 2), 3) "));
        assertEquals(List.of("1", ""), IntExpression.split("1,"));
        assertEquals(List.of("", "2"), IntExpression.split(",2"));
        assertEquals(List.of(), IntExpression.split(""));
        assertEquals(List.of(), IntExpression.split("   "));
    }
}
