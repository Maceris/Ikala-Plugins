package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

/**
 * The space a shape takes up: a box between two corners, in units, that may be flat on an axis, as
 * a plane facing along it is.
 *
 * @param low The lowest corner.
 * @param high The highest corner, not below {@code low} on any axis.
 */
public record Bounds(@NonNull Vec low, @NonNull Vec high) {
    /**
     * Check the corners.
     *
     * @param low The lowest corner.
     * @param high The highest corner, not below {@code low} on any axis.
     */
    public Bounds {
        if (!low.min(high).equals(low)) {
            throw new IllegalArgumentException("Bounds whose high corner is below the low one");
        }
    }

    /**
     * Whether other bounds lie wholly inside these, touching allowed.
     *
     * @param other The other bounds.
     * @return True if inside.
     */
    public boolean contains(@NonNull Bounds other) {
        return low.min(other.low).equals(low) && high.max(other.high).equals(high);
    }

    /**
     * The smallest bounds around these and others.
     *
     * @param other The other bounds.
     * @return The union.
     */
    public Bounds union(@NonNull Bounds other) {
        return new Bounds(low.min(other.low), high.max(other.high));
    }
}
