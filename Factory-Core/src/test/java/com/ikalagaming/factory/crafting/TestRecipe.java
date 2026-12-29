package com.ikalagaming.factory.crafting;

import static com.ikalagaming.factory.crafting.PowerConstants.*;
import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.factory.item.Item;
import com.ikalagaming.factory.item.ItemStack;

import org.junit.jupiter.api.Test;

import java.util.List;

class TestRecipe {
    private final Ingredient input = new InputItem(new ItemStack(new Item("lotomation:sandwich")));
    private final Ingredient output = new OutputItem(new ItemStack(new Item("lotomation:sword")));
    private final Ingredient fluid = new IngredientFluid("lotomation:water", 1000);
    private final Ingredient power = new IngredientPower(KILOJOULE);

    @Test
    void testAndIngredientWithoutList() {
        var builder = Recipe.builder();

        assertThrows(UnsupportedOperationException.class, () -> builder.and(input));
    }

    @Test
    void testInputs() {
        var expected = List.of(input, fluid, power);

        assertEquals(expected, Recipe.builder().withInputs(expected).build().inputs());
        assertEquals(
                expected, Recipe.builder().withInput(input).and(fluid).and(power).build().inputs());
        assertEquals(
                expected,
                Recipe.builder().withInputs(List.of(input, fluid)).and(power).build().inputs());
    }

    /** An output isn't accepted as an input, however it is added. */
    @Test
    void testInputsWithOutputType() {
        var builder = Recipe.builder();
        var started = Recipe.builder().withInput(input);
        var outputs = List.of(output);

        assertThrows(IllegalArgumentException.class, () -> builder.withInput(output));
        assertThrows(IllegalArgumentException.class, () -> builder.withInputs(outputs));
        assertThrows(IllegalArgumentException.class, () -> started.and(output));
    }

    @Test
    void testOutputs() {
        var expected = List.of(output, fluid, power);

        assertEquals(
                expected,
                Recipe.builder().withInput(input).withOutputs(expected).build().outputs());
        assertEquals(
                expected,
                Recipe.builder()
                        .withInput(input)
                        .withOutputs(List.of(output, fluid))
                        .and(power)
                        .build()
                        .outputs());
        assertEquals(
                expected,
                Recipe.builder()
                        .withInput(input)
                        .withOutput(output)
                        .and(fluid)
                        .and(power)
                        .build()
                        .outputs());
    }

    /** An input isn't accepted as an output, however it is added. */
    @Test
    void testOutputsWithInputType() {
        var builder = Recipe.builder();
        var started = Recipe.builder().withOutput(output);
        var inputs = List.of(input);

        assertThrows(IllegalArgumentException.class, () -> builder.withOutput(input));
        assertThrows(IllegalArgumentException.class, () -> builder.withOutputs(inputs));
        assertThrows(IllegalArgumentException.class, () -> started.and(input));
    }

    @Test
    void testTime() {
        assertEquals(1, Recipe.builder().withTime(1).build().time());
    }

    @Test
    void testTimeNegative() {
        var builder = Recipe.builder();

        assertThrows(IllegalArgumentException.class, () -> builder.withTime(-1));
    }
}
