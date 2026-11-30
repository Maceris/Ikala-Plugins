package com.ikalagaming.graphics.ui;

/** A layout axis. */
enum Axis {
    /** Horizontal. */
    X,
    /** Vertical. */
    Y;

    /** Both axes, X then Y, kept rather than copied by {@code values()} each time. */
    static final java.util.List<Axis> BOTH = java.util.List.of(values());

    /**
     * The index of this axis in size and position arrays.
     *
     * @return 0 for x, 1 for y.
     */
    int index() {
        return ordinal();
    }

    /**
     * The other axis.
     *
     * @return The perpendicular axis.
     */
    Axis other() {
        return this == X ? Y : X;
    }
}
