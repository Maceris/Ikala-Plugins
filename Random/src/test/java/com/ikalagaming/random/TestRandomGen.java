package com.ikalagaming.random;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Tests for the random number generation.
 *
 * @author Ches Burks
 */
class TestRandomGen {
    /**
     * Used to test the selection of random enum values.
     *
     * @author Ches Burks
     * @see TestRandomGen#testSelectEnumValue()
     */
    private enum TestEnum {
        VALUE_1,
        VALUE_2,
        VALUE_3,
        VALUE_4,
        VALUE_5,
        VALUE_6,
        VALUE_7,
        VALUE_8,
        VALUE_9,
        VALUE_10;
    }

    /**
     * One of the {@code selectUpToWeight} overloads, in the array form so both can share a test.
     */
    @FunctionalInterface
    interface UpToWeight {
        /**
         * Select indices up to a total weight.
         *
         * @param weights The weights, may be null.
         * @param maxWeight The maximum total weight.
         * @return The selected indices.
         */
        int[] select(int[] weights, int maxWeight);
    }

    /**
     * One of the {@code selectFromWeightedList} overloads, in the array form so both can share a
     * test.
     */
    @FunctionalInterface
    interface FromWeighted {
        /**
         * Make weighted selections.
         *
         * @param weights The weights, may be null.
         * @param count The number of selections.
         * @return The selected indices.
         */
        int[] select(double[] weights, int count);
    }

    /**
     * Seed for the inputs the tests generate. The selections themselves come from {@link
     * java.util.concurrent.ThreadLocalRandom}, which can't be seeded, so failure messages include
     * this to reproduce the inputs.
     */
    private static final long SEED = 0x5EED_1234L;

    /** How many weights the generated weight lists have. */
    private static final int WEIGHT_COUNT = 100;

    /**
     * The array and list forms of {@link RandomGen#selectUpToWeight(int[], int)}. The list form
     * boxes its input, and a null array becomes a null list.
     *
     * @return Both variants, named.
     */
    static Stream<Named<UpToWeight>> upToWeightVariants() {
        UpToWeight array = RandomGen::selectUpToWeight;
        UpToWeight list =
                (weights, maxWeight) ->
                        RandomGen.selectUpToWeight(
                                        weights == null
                                                ? null
                                                : IntStream.of(weights).boxed().toList(),
                                        maxWeight)
                                .stream()
                                .mapToInt(Integer::intValue)
                                .toArray();
        return Stream.of(Named.of("array", array), Named.of("list", list));
    }

    /**
     * The array and list forms of {@link RandomGen#selectFromWeightedList(double[], int)}. The list
     * form boxes its input, and a null array becomes a null list.
     *
     * @return Both variants, named.
     */
    static Stream<Named<FromWeighted>> fromWeightedVariants() {
        FromWeighted array = RandomGen::selectFromWeightedList;
        FromWeighted list =
                (weights, count) ->
                        RandomGen.selectFromWeightedList(
                                        weights == null
                                                ? null
                                                : DoubleStream.of(weights).boxed().toList(),
                                        count)
                                .stream()
                                .mapToInt(Integer::intValue)
                                .toArray();
        return Stream.of(Named.of("array", array), Named.of("list", list));
    }

    /**
     * Helper function for testing if a list is normalized.
     *
     * @param items The list of values.
     * @return true if all the values add to very nearly 1, false otherwise.
     */
    private boolean isNormalized(double[] items) {
        double total = 0;
        for (int i = 0; i < items.length; ++i) {
            total += items[i];
        }
        return Math.abs(total - 1d) < 0.0001d;
    }

    /** Test the normalization of double values. */
    @Test
    void testNormalization() {
        double[] one = {2};
        double[] two = {4, 6};
        double[] three = {123, 3, 0};
        double[] many = new double[WEIGHT_COUNT];
        SplittableRandom rand = new SplittableRandom(SEED);
        for (int i = 0; i < many.length; ++i) {
            many[i] = rand.nextDouble();
        }
        double[] weird = {Double.NaN, Double.MIN_NORMAL, Double.NEGATIVE_INFINITY, 7d, 45};

        RandomGen.normalize(one);
        RandomGen.normalize(two);
        RandomGen.normalize(three);
        RandomGen.normalize(many);
        RandomGen.normalize(weird);

        Assertions.assertTrue(isNormalized(one));
        Assertions.assertTrue(isNormalized(two));
        Assertions.assertTrue(isNormalized(three));
        Assertions.assertTrue(isNormalized(many), () -> "Seed " + SEED);
        Assertions.assertTrue(isNormalized(weird));
    }

    /**
     * Test the selection of a random enum value. The selection uses {@link
     * java.util.concurrent.ThreadLocalRandom}, which can't be seeded, so this only checks every
     * value turns up at least half as often as it should; the counts are in the message.
     */
    @Test
    void testSelectEnumValue() {
        Map<TestEnum, Integer> selections = new EnumMap<>(TestEnum.class);
        for (TestEnum value : TestEnum.values()) {
            selections.put(value, 0);
        }
        final int queries = 10_000;
        for (int i = 0; i < queries; ++i) {
            TestEnum selection = RandomGen.selectEnumValue(TestEnum.class);
            selections.put(selection, selections.get(selection) + 1);
        }

        final int minimum = (queries / TestEnum.values().length) / 2;
        for (TestEnum value : TestEnum.values()) {
            Assertions.assertTrue(
                    selections.get(value) > minimum, () -> value + " in " + selections);
        }
    }

    /**
     * Tests {@link RandomGen#selectUpToWeight(int[], int)} and its list form. The selected weights
     * must not add up to more than the maximum. Selection is with replacement and keeps going while
     * anything still fits, so the smallest weight must not fit in what is left over.
     *
     * @param variant The overload to test.
     */
    @ParameterizedTest
    @MethodSource("upToWeightVariants")
    void testSelectUpToWeight(UpToWeight variant) {
        SplittableRandom rand = new SplittableRandom(SEED);
        int[] weights = new int[WEIGHT_COUNT];
        int smallest = Integer.MAX_VALUE;
        for (int i = 0; i < weights.length; ++i) {
            weights[i] = rand.nextInt(20, 200);
            smallest = Math.min(smallest, weights[i]);
        }

        final int maxWeight = 5000;
        int[] selections = variant.select(weights, maxWeight);

        Assertions.assertTrue(selections.length > 0, () -> "Nothing selected, seed " + SEED);
        int total = 0;
        for (int index : selections) {
            Assertions.assertTrue(
                    index >= 0 && index < weights.length,
                    () -> "Index " + index + ", seed " + SEED);
            total += weights[index];
        }
        final int finalTotal = total;
        Assertions.assertTrue(
                total <= maxWeight,
                () -> "Total " + finalTotal + " > " + maxWeight + ", seed " + SEED);
        final int leftOver = maxWeight - total;
        final int finalSmallest = smallest;
        Assertions.assertTrue(
                smallest > leftOver,
                () ->
                        "Weight "
                                + finalSmallest
                                + " still fits in "
                                + leftOver
                                + " left over, seed "
                                + SEED);
    }

    /**
     * Tests the error scenarios of {@link RandomGen#selectUpToWeight(int[], int)} and its list
     * form.
     *
     * @param variant The overload to test.
     */
    @ParameterizedTest
    @MethodSource("upToWeightVariants")
    void testSelectUpToWeightErrors(UpToWeight variant) {
        Assertions.assertThrows(NullPointerException.class, () -> variant.select(null, 10));

        Assertions.assertEquals(0, variant.select(new int[0], 10).length);

        int[] weights = {1};
        Assertions.assertEquals(0, variant.select(weights, 0).length);
        Assertions.assertEquals(0, variant.select(weights, -1).length);
    }

    /**
     * Test the distribution of {@link RandomGen#selectFromWeightedList(double[], int)} and its list
     * form matches the weights.
     *
     * @param variant The overload to test.
     */
    @ParameterizedTest
    @MethodSource("fromWeightedVariants")
    void testWeightedListSelectionDistribution(FromWeighted variant) {
        double[] weights = new double[WEIGHT_COUNT];
        SplittableRandom rand = new SplittableRandom(SEED);
        for (int i = 0; i < weights.length; ++i) {
            weights[i] = rand.nextDouble() * 100;
        }

        int[] selections = variant.select(weights, 1_000_000);

        double[] counts = new double[weights.length];
        for (int value : selections) {
            Assertions.assertTrue(
                    value >= 0 && value < weights.length,
                    () -> "Index " + value + ", seed " + SEED);
            counts[value] = counts[value] + 1;
        }
        RandomGen.normalize(weights);
        RandomGen.normalize(counts);
        for (int i = 0; i < weights.length; ++i) {
            final double error = Math.abs(weights[i] - counts[i]);
            final int index = i;
            Assertions.assertTrue(
                    error < 0.001, () -> "Index " + index + " off by " + error + ", seed " + SEED);
        }
    }

    /**
     * Test {@link RandomGen#selectFromWeightedList(double[], int)} and its list form handle invalid
     * inputs correctly.
     *
     * @param variant The overload to test.
     */
    @ParameterizedTest
    @MethodSource("fromWeightedVariants")
    void testWeightedListSelectionErrors(FromWeighted variant) {
        Assertions.assertThrows(NullPointerException.class, () -> variant.select(null, 10));

        Assertions.assertEquals(0, variant.select(new double[0], 10).length);

        double[] weights = {1};
        Assertions.assertEquals(0, variant.select(weights, 0).length);
        Assertions.assertEquals(0, variant.select(weights, -1).length);
    }

    /** Zero weights must not loop forever, and negative weights count by their size. */
    @Test
    void testSelectUpToWeightWithZeroAndNegativeWeights() {
        Assertions.assertTimeoutPreemptively(
                java.time.Duration.ofSeconds(5),
                () -> {
                    for (int i = 0; i < 1000; ++i) {
                        int[] selections = RandomGen.selectUpToWeight(new int[] {0, 5}, 3);
                        Assertions.assertEquals(0, selections.length);

                        int total = 0;
                        for (int index : RandomGen.selectUpToWeight(new int[] {0, -4, 3}, 10)) {
                            Assertions.assertNotEquals(0, index);
                            total += index == 1 ? 4 : 3;
                        }
                        Assertions.assertTrue(total <= 10);
                        Assertions.assertTrue(total > 10 - 3);

                        Assertions.assertEquals(
                                0,
                                RandomGen.selectUpToWeight(List.of(Integer.MIN_VALUE), 100).size());
                    }
                });
    }

    /** Weighted selections must always be valid indices, and never pick a zero weight. */
    @Test
    void testSelectFromWeightedListIndices() {
        int[] selections = RandomGen.selectFromWeightedList(new double[] {0, 1, 0, 3, 0}, 10_000);
        for (int index : selections) {
            Assertions.assertTrue(index == 1 || index == 3, "Selected " + index);
        }
        selections = RandomGen.selectFromWeightedList(new double[] {0, 0, Double.NaN}, 1000);
        for (int index : selections) {
            Assertions.assertTrue(index >= 0 && index < 3, "Selected " + index);
        }
    }
}
