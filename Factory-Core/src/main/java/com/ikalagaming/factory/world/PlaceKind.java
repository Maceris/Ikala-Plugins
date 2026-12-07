package com.ikalagaming.factory.world;

import lombok.NonNull;

import java.util.Locale;
import java.util.Optional;

/**
 * How placing a block sets its state, as a block file's {@code place} names it. {@link Placing}
 * applies it, the same on the server and in the client's prediction. See the Block States design
 * doc, "Placement Rules".
 */
public enum PlaceKind {
    /** Nothing is set: the default state. */
    PLAIN,
    /** {@code facing} the way the player looks, so the block's front is toward them. */
    FACING_PLAYER,
    /** {@code facing} into the face clicked; the top and bottom of a block refuse it. */
    FACING_FACE,
    /** {@code axis} along the clicked face's normal. */
    AXIS_FACE,
    /**
     * {@code facing} the way the player looks, {@code half} top against a ceiling or the upper half
     * of a side, then {@code shape} from the stairs beside it.
     */
    STAIRS,
    /** {@code half} as for stairs. */
    SLAB,
    /**
     * A door: {@code facing} the way the player looks, the lower half in the cell placed into and
     * the upper half above, which must be free too, and {@code hinge} against a wall or away from
     * a door beside it, so two doors side by side make a double door.
     */
    DOOR;

    /**
     * The kind a block file names.
     *
     * @param name The name, like {@code facing_face}.
     * @return The kind, or empty if there is none by that name.
     */
    public static Optional<PlaceKind> named(@NonNull String name) {
        for (PlaceKind kind : values()) {
            if (kind.fileName().equals(name)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }

    /**
     * Its name in block files.
     *
     * @return The name, like {@code facing_player}.
     */
    public String fileName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
