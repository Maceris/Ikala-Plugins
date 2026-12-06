package com.ikalagaming.characters.view;

/**
 * How much posing a shown character gets for where it stands: how often {@link PoseScheduler}'s
 * ticks pose it, and whether its springs swing. Near characters are posed every tick, farther ones
 * every few, and ones the camera can't see least often, but still posed so they don't come back
 * into view in an old pose. A character whose distance isn't known yet, as before it is first
 * drawn, is posed every tick.
 *
 * @author Ches Burks
 */
final class PoseDetail {
    /** Up to this far from the camera, in meters, a character is posed every tick. */
    static final float NEAR = 20;

    /** Up to this far, a character is posed every {@link #MIDDLE_TICKS} ticks. */
    static final float MIDDLE = 60;

    /** Ticks between poses in the middle band: 30 a second. */
    static final int MIDDLE_TICKS = 2;

    /** Ticks between poses past the middle band: 15 a second. */
    static final int FAR_TICKS = 4;

    /**
     * Ticks between poses of a character the camera can't see: 7.5 a second, enough for a shadow it
     * may still cast.
     */
    static final int UNSEEN_TICKS = 8;

    /** Past this far, springs stop swinging and their chains follow the clips. */
    static final float SPRINGS = 40;

    private PoseDetail() {}

    /**
     * How many ticks apart to pose a character.
     *
     * @param seen Whether the camera could see it last frame.
     * @param distance How far it was from the camera, in meters, or NaN if unknown.
     * @return The ticks between poses, 1 for every tick.
     */
    static int ticks(boolean seen, float distance) {
        if (Float.isNaN(distance)) {
            return 1;
        }
        if (!seen) {
            return UNSEEN_TICKS;
        }
        if (distance <= NEAR) {
            return 1;
        }
        return distance <= MIDDLE ? MIDDLE_TICKS : FAR_TICKS;
    }

    /**
     * Whether a character's springs swing. Unseen ones' don't: their poses are too far apart for
     * the springs to step through, and only a shadow would show them.
     *
     * @param seen Whether the camera could see it last frame.
     * @param distance How far it was from the camera, in meters, or NaN if unknown.
     * @return True if they swing.
     */
    static boolean springs(boolean seen, float distance) {
        return Float.isNaN(distance) || seen && distance <= SPRINGS;
    }
}
