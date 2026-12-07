package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Aim;

import java.util.Locale;
import java.util.Optional;

/**
 * A face of a block named from the block's own point of view, as block files write them: the front
 * is the face it faces, so for a block written facing north, the north face. The block's state
 * turns it with the rest of the block. See the Block States design doc, "Ladders".
 */
public enum RelativeFace {
    /** The face it faces: north as written. */
    FRONT(Aim.NORTH),
    /** The face opposite the front: south as written. */
    BACK(Aim.SOUTH),
    /** The face on the left of something facing the way it faces: west as written. */
    LEFT(Aim.WEST),
    /** The face on the right: east as written. */
    RIGHT(Aim.EAST),
    /** The top. */
    UP(Aim.UP),
    /** The bottom. */
    DOWN(Aim.DOWN);

    /** The face as written, facing north, from {@link Aim#WEST} to {@link Aim#SOUTH}. */
    private final int face;

    /**
     * A face.
     *
     * @param face The face as written.
     */
    RelativeFace(int face) {
        this.face = face;
    }

    /**
     * The face as written, before the block's state turns it.
     *
     * @return The face, from {@link Aim#WEST} to {@link Aim#SOUTH}.
     */
    public int face() {
        return face;
    }

    /**
     * The name block files use.
     *
     * @return The name, lower case.
     */
    public String fileName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * The face a block file names.
     *
     * @param name The name, such as {@code front}.
     * @return The face, or empty if there is none by that name.
     */
    public static Optional<RelativeFace> named(String name) {
        for (RelativeFace each : values()) {
            if (each.fileName().equals(name)) {
                return Optional.of(each);
            }
        }
        return Optional.empty();
    }
}
