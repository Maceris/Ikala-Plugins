package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.PlayerSimulation;

import lombok.NonNull;

/**
 * How a kind of creature moves, for navigation to plan with: its body's size class and what it can
 * do on foot. Data, like everything else a creature is, in {@code movement/<name>.kvt}. See the
 * Navigation design doc, "Movement Profiles".
 *
 * @param name The profile's full name.
 * @param size The class of box it plans with.
 * @param walkSpeed How fast it walks, in m/s.
 * @param sprintSpeed How fast it sprints, in m/s.
 * @param jumpHeight How high its feet rise in a jump, in meters: it jumps onto ledges up to this
 *     high.
 * @param gap The most empty blocks in a row it jumps across.
 * @param safeDrop The highest drop that doesn't hurt it, in meters.
 * @param maxDrop The highest drop it will take at all, in meters; anything more could kill it.
 * @param hurtCost How much a meter of drop beyond the safe one costs, in milliseconds, so it takes
 *     a hurting drop only when the way round is much longer.
 */
public record MovementProfile(
        @NonNull String name,
        @NonNull SizeClass size,
        double walkSpeed,
        double sprintSpeed,
        double jumpHeight,
        int gap,
        double safeDrop,
        double maxDrop,
        double hurtCost) {

    /** Milliseconds in a second. */
    private static final double MILLIS = 1000;

    /** The name of the profile players move by. */
    public static final String PLAYER_NAME = "player";

    /**
     * How a player moves, from the movement code's numbers: medium sized, jumping as high as a jump
     * rises less a little, and across two blocks at a walk.
     */
    public static final MovementProfile PLAYER =
            new MovementProfile(
                    PLAYER_NAME,
                    SizeClass.MEDIUM,
                    perSecond(PlayerSimulation.WALK_SPEED),
                    perSecond(PlayerSimulation.SPRINT_SPEED),
                    1.25,
                    2,
                    3,
                    12,
                    500);

    /**
     * Check the numbers.
     *
     * @throws IllegalArgumentException If a number isn't a number (NaN), a speed isn't positive, a
     *     height or the gap is negative, or the safe drop is above the highest.
     */
    public MovementProfile {
        // Comparisons with NaN are all false, so the range checks below would let it through
        if (Double.isNaN(walkSpeed)
                || Double.isNaN(sprintSpeed)
                || Double.isNaN(jumpHeight)
                || Double.isNaN(safeDrop)
                || Double.isNaN(maxDrop)
                || Double.isNaN(hurtCost)) {
            throw new IllegalArgumentException("Movement numbers can't be NaN");
        }
        if (walkSpeed <= 0 || sprintSpeed <= 0) {
            throw new IllegalArgumentException("Speeds must be above 0");
        }
        if (jumpHeight < 0 || gap < 0 || safeDrop < 0 || hurtCost < 0) {
            throw new IllegalArgumentException(
                    "Heights, the gap and the hurt cost can't be negative");
        }
        if (maxDrop < safeDrop) {
            throw new IllegalArgumentException("The highest drop can't be below the safe one");
        }
    }

    /**
     * A movement speed in meters per second.
     *
     * @param perFrame The speed in {@link Fixed} units per frame.
     * @return The speed.
     */
    private static double perSecond(long perFrame) {
        return (double) perFrame / Fixed.ONE * MILLIS / Frames.FRAME_MILLIS;
    }

    /**
     * Gravity, as the movement code pulls everything down.
     *
     * @return The pull, in m/s^2.
     */
    public static double gravity() {
        final double perSecond = MILLIS / Frames.FRAME_MILLIS;
        return (double) PlayerSimulation.GRAVITY / Fixed.ONE * perSecond * perSecond;
    }

    /**
     * How long walking a distance takes.
     *
     * @param meters The distance.
     * @return The time, in milliseconds.
     */
    public double walkMillis(double meters) {
        return meters / walkSpeed * MILLIS;
    }

    /**
     * How long a fall takes.
     *
     * @param meters How far it falls.
     * @return The time, in milliseconds.
     */
    public static double fallMillis(double meters) {
        return Math.sqrt(2 * Math.max(0, meters) / gravity()) * MILLIS;
    }

    /**
     * How long a jump is in the air, from leaving the ground to landing.
     *
     * @param rise How much higher it lands than it took off, in meters; negative when it lands
     *     lower.
     * @return The time, in milliseconds.
     */
    public double airMillis(double rise) {
        return fallMillis(jumpHeight) + fallMillis(jumpHeight - rise);
    }
}
