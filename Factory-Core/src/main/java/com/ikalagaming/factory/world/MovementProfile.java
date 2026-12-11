package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.Gait;
import com.ikalagaming.factory.sim.PlayerSimulation;

import lombok.NonNull;

import java.util.Locale;
import java.util.Optional;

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
 * @param climbing What it climbs.
 * @param climbSpeed How fast it climbs, in m/s; unused when it climbs nothing.
 * @param opensDoors Whether it opens doors and gates; for one that doesn't, a closed door is a
 *     wall.
 * @param harmful What it does about places with harmful blocks, such as fire.
 * @param harmfulCost What entering a harmful place costs on top of the move, in milliseconds, for a
 *     profile that avoids them.
 * @param flySpeed How fast it flies, in m/s; 0 for one that doesn't fly.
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
        double hurtCost,
        @NonNull Climbing climbing,
        double climbSpeed,
        boolean opensDoors,
        @NonNull Harmful harmful,
        double harmfulCost,
        double flySpeed,
        double swimSpeed,
        boolean leavesFluid) {

    /** What a creature climbs. See the Navigation design doc, "Movement Profiles". */
    public enum Climbing {
        /** Nothing. */
        NONE,
        /** Blocks with climbable faces, such as ladders. */
        CLIMBABLE,
        /** Any solid face that isn't unclimbable, walls and ceilings included, as a spider does. */
        ANY;

        /**
         * The name profile files use.
         *
         * @return The name, lower case.
         */
        public String fileName() {
            return name().toLowerCase(Locale.ROOT);
        }

        /**
         * The climbing a profile file names.
         *
         * @param name The name, such as {@code climbable}.
         * @return The climbing, or empty if there is none by that name.
         */
        public static Optional<Climbing> named(@NonNull String name) {
            for (Climbing each : values()) {
                if (each.fileName().equals(name)) {
                    return Optional.of(each);
                }
            }
            return Optional.empty();
        }
    }

    /** What a creature does about places with harmful blocks. */
    public enum Harmful {
        /** Walks through them as if they weren't. */
        IGNORE,
        /** Goes through them only when the way round costs more than their extra cost. */
        AVOID,
        /** Never enters them. */
        REFUSE;

        /**
         * The name profile files use.
         *
         * @return The name, lower case.
         */
        public String fileName() {
            return name().toLowerCase(Locale.ROOT);
        }

        /**
         * The choice a profile file names.
         *
         * @param name The name, such as {@code avoid}.
         * @return The choice, or empty if there is none by that name.
         */
        public static Optional<Harmful> named(@NonNull String name) {
            for (Harmful each : values()) {
                if (each.fileName().equals(name)) {
                    return Optional.of(each);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * What entering a harmful place costs by default, in milliseconds: about 20 blocks' walk, so a
     * creature goes a long way round first.
     */
    public static final double HARMFUL_COST = 5000;

    /** Milliseconds in a second. */
    private static final double MILLIS = 1000;

    /** The name of the profile players move by. */
    public static final String PLAYER_NAME = "player";

    /**
     * How a player moves, from the movement code's numbers: medium sized, jumping as high as a jump
     * rises less a little, across two blocks at a walk, and up ladders. It opens doors, and avoids
     * harmful places.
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
                    500,
                    Climbing.CLIMBABLE,
                    perSecond(PlayerSimulation.CLIMB_SPEED),
                    true,
                    Harmful.AVOID,
                    HARMFUL_COST,
                    0,
                    perSecond(PlayerSimulation.SWIM_SPEED),
                    true);

    /**
     * Check the numbers.
     *
     * @throws IllegalArgumentException If a number isn't a number (NaN), a speed isn't positive, a
     *     height, the gap or a cost is negative, the safe drop is above the highest, or a climber's
     *     climbing speed isn't above 0.
     */
    public MovementProfile {
        // Comparisons with NaN are all false, so the range checks below would let it through
        if (Double.isNaN(walkSpeed)
                || Double.isNaN(sprintSpeed)
                || Double.isNaN(jumpHeight)
                || Double.isNaN(safeDrop)
                || Double.isNaN(maxDrop)
                || Double.isNaN(hurtCost)
                || Double.isNaN(climbSpeed)
                || Double.isNaN(harmfulCost)
                || Double.isNaN(flySpeed)
                || Double.isNaN(swimSpeed)) {
            throw new IllegalArgumentException("Movement numbers can't be NaN");
        }
        if (walkSpeed <= 0 || sprintSpeed <= 0) {
            throw new IllegalArgumentException("Speeds must be above 0");
        }
        if (jumpHeight < 0 || gap < 0 || safeDrop < 0 || hurtCost < 0 || harmfulCost < 0) {
            throw new IllegalArgumentException("Heights, the gap and costs can't be negative");
        }
        if (flySpeed < 0 || swimSpeed < 0) {
            throw new IllegalArgumentException("Flying and swimming speeds can't be negative");
        }
        if (!leavesFluid && swimSpeed == 0) {
            throw new IllegalArgumentException("One that never leaves a fluid must swim");
        }
        if (maxDrop < safeDrop) {
            throw new IllegalArgumentException("The highest drop can't be below the safe one");
        }
        if (climbing != Climbing.NONE && climbSpeed <= 0) {
            throw new IllegalArgumentException("A climber's climbing speed must be above 0");
        }
    }

    /**
     * A profile that climbs nothing.
     *
     * @param name The profile's full name.
     * @param size The class of box it plans with.
     * @param walkSpeed How fast it walks, in m/s.
     * @param sprintSpeed How fast it sprints, in m/s.
     * @param jumpHeight How high its feet rise in a jump, in meters.
     * @param gap The most empty blocks in a row it jumps across.
     * @param safeDrop The highest drop that doesn't hurt it, in meters.
     * @param maxDrop The highest drop it will take at all, in meters.
     * @param hurtCost How much a meter of drop beyond the safe one costs, in milliseconds.
     */
    @SuppressWarnings("java:S107") // The record's numbers, less the climbing
    public MovementProfile(
            @NonNull String name,
            @NonNull SizeClass size,
            double walkSpeed,
            double sprintSpeed,
            double jumpHeight,
            int gap,
            double safeDrop,
            double maxDrop,
            double hurtCost) {
        this(
                name,
                size,
                walkSpeed,
                sprintSpeed,
                jumpHeight,
                gap,
                safeDrop,
                maxDrop,
                hurtCost,
                Climbing.NONE,
                0);
    }

    /**
     * A profile that keeps out of closed doors and avoids harmful places at the default cost.
     *
     * @param name The profile's full name.
     * @param size The class of box it plans with.
     * @param walkSpeed How fast it walks, in m/s.
     * @param sprintSpeed How fast it sprints, in m/s.
     * @param jumpHeight How high its feet rise in a jump, in meters.
     * @param gap The most empty blocks in a row it jumps across.
     * @param safeDrop The highest drop that doesn't hurt it, in meters.
     * @param maxDrop The highest drop it will take at all, in meters.
     * @param hurtCost How much a meter of drop beyond the safe one costs, in milliseconds.
     * @param climbing What it climbs.
     * @param climbSpeed How fast it climbs, in m/s.
     */
    @SuppressWarnings("java:S107") // The record's numbers, less doors and harm
    public MovementProfile(
            @NonNull String name,
            @NonNull SizeClass size,
            double walkSpeed,
            double sprintSpeed,
            double jumpHeight,
            int gap,
            double safeDrop,
            double maxDrop,
            double hurtCost,
            @NonNull Climbing climbing,
            double climbSpeed) {
        this(
                name,
                size,
                walkSpeed,
                sprintSpeed,
                jumpHeight,
                gap,
                safeDrop,
                maxDrop,
                hurtCost,
                climbing,
                climbSpeed,
                false,
                Harmful.AVOID,
                HARMFUL_COST);
    }

    /**
     * A profile that doesn't fly.
     *
     * @param name The profile's full name.
     * @param size The class of box it plans with.
     * @param walkSpeed How fast it walks, in m/s.
     * @param sprintSpeed How fast it sprints, in m/s.
     * @param jumpHeight How high its feet rise in a jump, in meters.
     * @param gap The most empty blocks in a row it jumps across.
     * @param safeDrop The highest drop that doesn't hurt it, in meters.
     * @param maxDrop The highest drop it will take at all, in meters.
     * @param hurtCost How much a meter of drop beyond the safe one costs, in milliseconds.
     * @param climbing What it climbs.
     * @param climbSpeed How fast it climbs, in m/s.
     * @param opensDoors Whether it opens doors and gates.
     * @param harmful What it does about places with harmful blocks.
     * @param harmfulCost What entering a harmful place costs, in milliseconds.
     */
    @SuppressWarnings("java:S107") // The record's numbers, less flying
    public MovementProfile(
            @NonNull String name,
            @NonNull SizeClass size,
            double walkSpeed,
            double sprintSpeed,
            double jumpHeight,
            int gap,
            double safeDrop,
            double maxDrop,
            double hurtCost,
            @NonNull Climbing climbing,
            double climbSpeed,
            boolean opensDoors,
            @NonNull Harmful harmful,
            double harmfulCost) {
        this(
                name,
                size,
                walkSpeed,
                sprintSpeed,
                jumpHeight,
                gap,
                safeDrop,
                maxDrop,
                hurtCost,
                climbing,
                climbSpeed,
                opensDoors,
                harmful,
                harmfulCost,
                0);
    }

    /**
     * A profile that may fly but doesn't swim, and leaves fluids.
     *
     * @param name The name.
     * @param size The size class.
     * @param walkSpeed Walking speed, in m/s.
     * @param sprintSpeed Sprinting speed, in m/s.
     * @param jumpHeight How high it jumps, in meters.
     * @param gap The longest gap it jumps, in blocks.
     * @param safeDrop The highest drop that doesn't hurt, in meters.
     * @param maxDrop The highest drop it takes, in meters.
     * @param hurtCost What a hurting drop costs per meter past the safe one, in milliseconds.
     * @param climbing What it climbs.
     * @param climbSpeed Climbing speed, in m/s.
     * @param opensDoors Whether it opens doors.
     * @param harmful How it treats harm.
     * @param harmfulCost What going into harm costs one that avoids it, in milliseconds.
     * @param flySpeed Flying speed, in m/s; 0 for one that doesn't fly.
     */
    @SuppressWarnings("java:S107") // The record's numbers, less swimming
    public MovementProfile(
            @NonNull String name,
            @NonNull SizeClass size,
            double walkSpeed,
            double sprintSpeed,
            double jumpHeight,
            int gap,
            double safeDrop,
            double maxDrop,
            double hurtCost,
            @NonNull Climbing climbing,
            double climbSpeed,
            boolean opensDoors,
            @NonNull Harmful harmful,
            double harmfulCost,
            double flySpeed) {
        this(
                name,
                size,
                walkSpeed,
                sprintSpeed,
                jumpHeight,
                gap,
                safeDrop,
                maxDrop,
                hurtCost,
                climbing,
                climbSpeed,
                opensDoors,
                harmful,
                harmfulCost,
                flySpeed,
                0,
                true);
    }

    /**
     * Whether it flies.
     *
     * @return True if it has a flying speed.
     */
    public boolean flies() {
        return flySpeed > 0;
    }

    /**
     * Whether it swims.
     *
     * @return True if it has a swimming speed.
     */
    public boolean swims() {
        return swimSpeed > 0;
    }

    /**
     * How long swimming a distance takes.
     *
     * @param meters The distance.
     * @return The time in milliseconds, or infinity if it doesn't swim.
     */
    public double swimMillis(double meters) {
        return swimSpeed > 0 ? meters / swimSpeed * MILLIS : Double.POSITIVE_INFINITY;
    }

    /**
     * How long flying a distance takes.
     *
     * @param meters The distance.
     * @return The time, in milliseconds; infinite for a profile that doesn't fly.
     */
    public double flyMillis(double meters) {
        return flySpeed > 0 ? meters / flySpeed * MILLIS : Double.POSITIVE_INFINITY;
    }

    /**
     * The least time a meter takes, walking or flying, for search estimates, which must never
     * overestimate.
     *
     * @return The time, in milliseconds.
     */
    public double cheapestMillisPerMeter() {
        return Math.min(walkMillis(1), Math.min(flyMillis(1), swimMillis(1)));
    }

    /**
     * What entering a harmful place costs this profile on top of the move.
     *
     * @return The cost, in milliseconds: 0 for one that ignores them; infinite for one that
     *     refuses.
     */
    public double harmfulMillis() {
        return switch (harmful) {
            case IGNORE -> 0;
            case AVOID -> harmfulCost;
            case REFUSE -> Double.POSITIVE_INFINITY;
        };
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
     * The speeds movement gives a creature with this profile. The jump starts at the slowest speed
     * that rises the jump height, stepped as movement steps it; climbing slides and moves across as
     * a player does.
     *
     * @return The gait.
     */
    public Gait gait() {
        return new Gait(
                Meters.perFrame(walkSpeed),
                Meters.perFrame(sprintSpeed),
                Gait.jumpSpeedFor(Meters.units(jumpHeight)),
                climbing == Climbing.NONE ? 0 : Meters.perFrame(climbSpeed),
                PlayerSimulation.CLIMB_SLIDE_SPEED,
                PlayerSimulation.CLIMB_SIDE_SPEED,
                climbing == Climbing.ANY,
                Meters.perFrame(flySpeed),
                Meters.perFrame(swimSpeed),
                leavesFluid);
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
     * How long climbing a distance takes.
     *
     * @param meters The distance.
     * @return The time, in milliseconds; infinite for a profile that climbs nothing.
     */
    public double climbMillis(double meters) {
        return climbing == Climbing.NONE ? Double.POSITIVE_INFINITY : meters / climbSpeed * MILLIS;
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
