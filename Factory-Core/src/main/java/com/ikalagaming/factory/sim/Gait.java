package com.ikalagaming.factory.sim;

/**
 * The speeds something moves at. Gravity, the fastest fall and how quickly speeds change are the
 * same for everyone, in {@link PlayerSimulation}.
 *
 * @param walkSpeed Walking speed, in {@link Fixed} units per frame.
 * @param sprintSpeed Sprinting speed, in units per frame.
 * @param jumpSpeed The upward speed a jump starts with, in units per frame; 0 for something that
 *     doesn't jump.
 * @param climbSpeed Climbing up, in units per frame.
 * @param climbSlideSpeed The fastest slide down while climbing, in units per frame.
 * @param climbSideSpeed The fastest move across while climbing, along each of x and z, in units per
 *     frame.
 * @param clings Whether it holds on to any solid wall or ceiling it touches, as a spider does, and
 *     not only to ladders.
 * @param flySpeed Flying speed, in units per frame; 0 for something that doesn't fly.
 */
public record Gait(
        long walkSpeed,
        long sprintSpeed,
        long jumpSpeed,
        long climbSpeed,
        long climbSlideSpeed,
        long climbSideSpeed,
        boolean clings,
        long flySpeed,
        long swimSpeed,
        boolean leavesFluid) {

    /** The player's speeds, from {@link PlayerSimulation}. */
    public static final Gait PLAYER =
            new Gait(
                    PlayerSimulation.WALK_SPEED,
                    PlayerSimulation.SPRINT_SPEED,
                    PlayerSimulation.JUMP_SPEED,
                    PlayerSimulation.CLIMB_SPEED,
                    PlayerSimulation.CLIMB_SLIDE_SPEED,
                    PlayerSimulation.CLIMB_SIDE_SPEED,
                    false,
                    0,
                    PlayerSimulation.SWIM_SPEED,
                    true);

    /**
     * Speeds for something that climbs ladders at most, not walls and ceilings.
     *
     * @param walkSpeed Walking speed, in {@link Fixed} units per frame.
     * @param sprintSpeed Sprinting speed, in units per frame.
     * @param jumpSpeed The upward speed a jump starts with, in units per frame.
     * @param climbSpeed Climbing up, in units per frame.
     * @param climbSlideSpeed The fastest slide down while climbing, in units per frame.
     * @param climbSideSpeed The fastest move across while climbing, in units per frame.
     */
    public Gait(
            long walkSpeed,
            long sprintSpeed,
            long jumpSpeed,
            long climbSpeed,
            long climbSlideSpeed,
            long climbSideSpeed) {
        this(walkSpeed, sprintSpeed, jumpSpeed, climbSpeed, climbSlideSpeed, climbSideSpeed, false);
    }

    /**
     * Speeds for something that doesn't fly.
     *
     * @param walkSpeed Walking speed, in {@link Fixed} units per frame.
     * @param sprintSpeed Sprinting speed, in units per frame.
     * @param jumpSpeed The upward speed a jump starts with, in units per frame.
     * @param climbSpeed Climbing up, in units per frame.
     * @param climbSlideSpeed The fastest slide down while climbing, in units per frame.
     * @param climbSideSpeed The fastest move across while climbing, in units per frame.
     * @param clings Whether it holds on to any solid wall or ceiling it touches.
     */
    public Gait(
            long walkSpeed,
            long sprintSpeed,
            long jumpSpeed,
            long climbSpeed,
            long climbSlideSpeed,
            long climbSideSpeed,
            boolean clings) {
        this(
                walkSpeed,
                sprintSpeed,
                jumpSpeed,
                climbSpeed,
                climbSlideSpeed,
                climbSideSpeed,
                clings,
                0);
    }

    /**
     * A gait that may fly but doesn't swim, and leaves fluids.
     *
     * @param walkSpeed Walking, in {@link Fixed} units per frame.
     * @param sprintSpeed Sprinting, in {@link Fixed} units per frame.
     * @param jumpSpeed The upward speed of a jump, in {@link Fixed} units per frame.
     * @param climbSpeed Climbing up, in {@link Fixed} units per frame.
     * @param climbSlideSpeed The fastest slide down, in {@link Fixed} units per frame.
     * @param climbSideSpeed The fastest move across a climb, in {@link Fixed} units per frame.
     * @param clings Whether it holds on to any wall or ceiling.
     * @param flySpeed Flying, in {@link Fixed} units per frame; 0 for one that doesn't fly.
     */
    @SuppressWarnings("java:S107") // The record's numbers, less swimming
    public Gait(
            long walkSpeed,
            long sprintSpeed,
            long jumpSpeed,
            long climbSpeed,
            long climbSlideSpeed,
            long climbSideSpeed,
            boolean clings,
            long flySpeed) {
        this(
                walkSpeed,
                sprintSpeed,
                jumpSpeed,
                climbSpeed,
                climbSlideSpeed,
                climbSideSpeed,
                clings,
                flySpeed,
                0,
                true);
    }

    /**
     * Whether it swims: rises, dives and moves at its swimming speed in a fluid, rather than
     * sinking.
     *
     * @return True if it has a swimming speed.
     */
    public boolean swims() {
        return swimSpeed > 0;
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
     * Checks the speeds.
     *
     * @throws IllegalArgumentException If a speed is negative.
     */
    public Gait {
        if (walkSpeed < 0
                || sprintSpeed < 0
                || jumpSpeed < 0
                || climbSpeed < 0
                || climbSlideSpeed < 0
                || climbSideSpeed < 0
                || flySpeed < 0
                || swimSpeed < 0) {
            throw new IllegalArgumentException("Speeds can't be negative");
        }
        if (!leavesFluid && swimSpeed == 0) {
            throw new IllegalArgumentException("One that never leaves a fluid must swim");
        }
    }

    /**
     * How high a jump's feet rise, stepped as walking steps it: each frame takes gravity off the
     * speed, then moves by what is left.
     *
     * @param jumpSpeed The speed the jump starts with, in units per frame.
     * @return The rise, in units.
     */
    public static long rise(long jumpSpeed) {
        long rise = 0;
        for (long speed = jumpSpeed - PlayerSimulation.GRAVITY;
                speed > 0;
                speed -= PlayerSimulation.GRAVITY) {
            rise += speed;
        }
        return rise;
    }

    /**
     * The smallest jump speed whose jump rises at least a height.
     *
     * @param height The height, in units.
     * @return The speed, in units per frame; 0 for a height of 0 or less.
     */
    public static long jumpSpeedFor(long height) {
        if (height <= 0) {
            return 0;
        }
        // rise() grows with the speed, so search between a speed that falls short and one that
        // reaches
        long low = 0;
        long high = PlayerSimulation.GRAVITY;
        while (rise(high) < height) {
            low = high;
            high *= 2;
        }
        while (high - low > 1) {
            final long middle = low + (high - low) / 2;
            if (rise(middle) >= height) {
                high = middle;
            } else {
                low = middle;
            }
        }
        return high;
    }
}
