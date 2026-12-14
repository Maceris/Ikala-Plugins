package com.ikalagaming.factory.world;

import lombok.NonNull;

import java.util.Locale;
import java.util.Optional;

/**
 * What fills the open part of a block, for things that move through it: creatures swim in fluids
 * and are slowed by thick blocks such as cobwebs. Shared data, like a block's shape.
 */
public enum Medium {
    /** Nothing in particular: air, or a tuft of grass. */
    AIR,
    /** A fluid to swim in, like water. */
    FLUID,
    /** Passable but slow going, like a cobweb. */
    THICK;

    /**
     * The medium a definition names, by its lowercase name.
     *
     * @param name The name, like {@code "fluid"}.
     * @return The medium, or empty if the name isn't one.
     */
    public static Optional<Medium> named(@NonNull String name) {
        final String wanted = name.trim().toLowerCase(Locale.ROOT);
        for (Medium medium : values()) {
            if (medium.fileName().equals(wanted)) {
                return Optional.of(medium);
            }
        }
        return Optional.empty();
    }

    /**
     * The name definition files use for it.
     *
     * @return The lowercase name, like {@code "fluid"}.
     */
    public String fileName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
