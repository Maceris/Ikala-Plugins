package com.ikalagaming.graphics.gui.util;

/**
 * A function to a float, which unlike {@code Function<T, Float>} boxes nothing, for callbacks asked
 * every frame.
 *
 * @param <T> What it takes.
 */
@FunctionalInterface
public interface ToFloatFunction<T> {
    /**
     * Apply the function.
     *
     * @param value What it takes.
     * @return The result.
     */
    float applyAsFloat(T value);
}
