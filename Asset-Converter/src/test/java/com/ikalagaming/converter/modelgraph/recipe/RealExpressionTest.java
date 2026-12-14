package com.ikalagaming.converter.modelgraph.recipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.recipe.IntExpression.ExpressionException;
import com.ikalagaming.converter.modelgraph.recipe.IntExpression.Value;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Map;

/** Tests for the real-number formulas field nodes read, and how grid formulas take their values. */
class RealExpressionTest {
    /** A parameter used across tests. */
    private static final String RADIUS = "radius";

    /** Parameters: a real radius and a whole count. */
    private static final Map<String, Value> VALUES =
            Map.of(RADIUS, Value.real(0.012), "count", Value.of(4));

    /**
     * Formulas and what they come to.
     *
     * @param text The formula.
     * @param expected Its value.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "0.5 | 0.5",
                ".25 * 2 | 0.5",
                "1 / 4 | 0.25",
                "radius * 2 | 0.024",
                "radius * count | 0.048",
                "-radius + 0.012 | 0",
                "min(3, radius, 1) | 0.012",
                "max(1, 2.5) | 2.5",
                "abs(-0.3) | 0.3",
                "sqrt(0.25) | 0.5",
                "floor(2.7) + ceil(0.2) | 3",
                "clamp(5, 1, 2) | 2",
                "clamp(-5, 2, 1) | 1",
                "mix(1, 3, 0.25) | 1.5",
                "sin(30) | 0.49999999999999994",
                "cos(90) | 0",
                "sin(90) | 1",
                "radius < 0.02 ? 1 : 2 | 1",
                "not (count > 3) or radius == 0.012 | 1",
            })
    void testValues(String text, double expected) {
        assertEquals(expected, RealExpression.evaluate(text, VALUES).asDouble(text), 1e-15, text);
    }

    /** Whole results come out whole, so a grid formula can take them. */
    @Test
    void testWholeResults() {
        final Value two = RealExpression.evaluate("0.5 * 4", Map.of());
        assertFalse(two.isReal());
        assertEquals(2, two.asInt("0.5 * 4"));
        assertEquals("2", two.toString());
        final Value half = RealExpression.evaluate("1 / 2", Map.of());
        assertTrue(half.isReal());
        assertEquals("0.5", half.toString());
    }

    /** Names still choose, as for slots. */
    @Test
    void testNames() {
        assertEquals("claw", RealExpression.evaluate("radius < 0.1 ? claw : fur", VALUES).name());
        assertEquals(1, RealExpression.evaluate("fur == fur", Map.of()).number());
    }

    /**
     * Formulas that can't be read or evaluated.
     *
     * @param text The formula.
     * @param message Part of the error.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "1 / 0 | divides by 0",
                "sqrt(-1) | square root of -1",
                "tan(1) | calls tan",
                "clamp(1, 2) | takes 3 numbers",
                "fur + 1 | uses fur, which is not a parameter",
                "1 + | ends too soon",
                "1.2.3 | bad number",
                "fur < 1 | can only compare names with == and !=",
            })
    void testErrors(String text, String message) {
        final ExpressionException e =
                assertThrows(
                        ExpressionException.class, () -> RealExpression.evaluate(text, VALUES));
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    /** A grid formula refuses a real value, but a finer part takes one on its grid. */
    @Test
    void testGridFormulas() {
        final ExpressionException whole =
                assertThrows(
                        ExpressionException.class, () -> IntExpression.evaluate("radius", VALUES));
        assertTrue(whole.getMessage().contains("not a whole number"), whole.getMessage());
        assertThrows(ExpressionException.class, () -> IntExpression.evaluate("radius + 1", VALUES));
        final ExpressionException asInt =
                assertThrows(ExpressionException.class, () -> Value.real(0.5).asInt("half"));
        assertTrue(asInt.getMessage().contains("0.5, not a whole number"), asInt.getMessage());
        final Map<String, Value> half = Map.of("step", Value.real(7.5));
        assertEquals(15, new IntExpression("step", 2).evaluate(half).number());
        final ExpressionException finer =
                assertThrows(
                        ExpressionException.class,
                        () -> new IntExpression("step", 1).evaluate(half));
        assertTrue(finer.getMessage().contains("7.5"), finer.getMessage());
    }

    /** Recipe parameters read whole formulas as before, and real ones that a grid can't. */
    @Test
    void testEither() {
        assertEquals(Value.of(4), RealExpression.evaluateEither("8 / 2", Map.of()));
        assertEquals(Value.real(3.5), RealExpression.evaluateEither("7 / 2", Map.of()));
        assertEquals(Value.real(0.012), RealExpression.evaluateEither("0.012", Map.of()));
        // Neither reads it: the grid formula's error is the one given
        final ExpressionException e =
                assertThrows(
                        ExpressionException.class,
                        () -> RealExpression.evaluateEither("1 +", Map.of()));
        assertEquals(
                assertThrows(
                                ExpressionException.class,
                                () -> IntExpression.evaluate("1 +", Map.of()))
                        .getMessage(),
                e.getMessage());
    }
}
