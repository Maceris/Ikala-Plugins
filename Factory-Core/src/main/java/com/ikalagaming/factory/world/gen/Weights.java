package com.ikalagaming.factory.world.gen;

import lombok.NonNull;

import java.util.List;

/** Chooses among things that are more or less likely. */
final class Weights {

    /**
     * Choose by weight.
     *
     * @param <T> The type of thing.
     * @param from What to choose from; not empty.
     * @param weights How likely each is, in the same order.
     * @param roll A roll from 0 up to 1.
     * @return The one whose share of the total weight the roll falls in.
     */
    static <T> T pick(@NonNull List<T> from, double @NonNull [] weights, double roll) {
        double total = 0;
        for (double weight : weights) {
            total += weight;
        }
        double left = roll * total;
        for (int i = 0; i < weights.length; ++i) {
            left -= weights[i];
            if (left < 0) {
                return from.get(i);
            }
        }
        return from.getLast();
    }

    /** Private constructor so that this class is not instantiated. */
    private Weights() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
