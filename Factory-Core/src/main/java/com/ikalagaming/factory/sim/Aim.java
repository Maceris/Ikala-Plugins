package com.ikalagaming.factory.sim;

import lombok.NonNull;

/**
 * What a player is aiming at: a ray from their eyes along their look, in fixed point, against the
 * blocks' outlines, which are the shapes movement collides with except where a block without
 * collision gives one. The server and clients find the same block and face from the same movement
 * and blocks, so placing and breaking can be predicted. See the Block States design doc, "Placing
 * and Breaking".
 */
public final class Aim {

    /** The eyes' height above the feet: 1.62 m. */
    public static final long EYE_HEIGHT = Fixed.ofMeters(162, 100);

    /** How far a player reaches in survival: 4.5 m. */
    public static final long SURVIVAL_REACH = Fixed.ofMeters(45, 10);

    /** How far a player reaches in creative: 5 m. */
    public static final long CREATIVE_REACH = Fixed.ofMeters(5);

    /** The face toward -x. */
    public static final int WEST = 0;

    /** The face toward +x. */
    public static final int EAST = 1;

    /** The face toward -y. */
    public static final int DOWN = 2;

    /** The face toward +y. */
    public static final int UP = 3;

    /** The face toward -z, the way yaw 0 looks. */
    public static final int NORTH = 4;

    /** The face toward +z. */
    public static final int SOUTH = 5;

    /** Each face's step in x, by face. */
    private static final int[] STEP_X = {-1, 1, 0, 0, 0, 0};

    /** Each face's step in y, by face. */
    private static final int[] STEP_Y = {0, 0, -1, 1, 0, 0};

    /** Each face's step in z, by face. */
    private static final int[] STEP_Z = {0, 0, 0, 0, -1, 1};

    /** No distance yet, or none along an axis the ray doesn't move on. */
    private static final long FAR = Long.MAX_VALUE;

    /**
     * A block aimed at.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param face The face the ray went in through, from {@link #WEST} to {@link #SOUTH}.
     * @param distance How far along the ray it is, in fixed point meters.
     * @param hitX The x the ray went in at, in fixed point meters, for the side of a block clicked.
     * @param hitY The height the ray went in at, in fixed point meters, for placing the top or
     *     bottom half of a block.
     * @param hitZ The z the ray went in at, in fixed point meters.
     */
    public record Hit(
            int x, int y, int z, int face, long distance, long hitX, long hitY, long hitZ) {

        /**
         * A block aimed at through the middle of its width and depth.
         *
         * @param x The block's x.
         * @param y The block's y.
         * @param z The block's z.
         * @param face The face the ray went in through.
         * @param distance How far along the ray it is, in fixed point meters.
         * @param hitY The height the ray went in at, in fixed point meters.
         */
        public Hit(int x, int y, int z, int face, long distance, long hitY) {
            this(
                    x,
                    y,
                    z,
                    face,
                    distance,
                    ((long) x << Fixed.SHIFT) + Fixed.ONE / 2,
                    hitY,
                    ((long) z << Fixed.SHIFT) + Fixed.ONE / 2);
        }

        /**
         * A block aimed at through the middle of its height.
         *
         * @param x The block's x.
         * @param y The block's y.
         * @param z The block's z.
         * @param face The face the ray went in through.
         * @param distance How far along the ray it is, in fixed point meters.
         */
        public Hit(int x, int y, int z, int face, long distance) {
            this(x, y, z, face, distance, ((long) y << Fixed.SHIFT) + Fixed.ONE / 2);
        }

        /**
         * The x of the block beside the face aimed at.
         *
         * @return The x.
         */
        public int besideX() {
            return x + STEP_X[face];
        }

        /**
         * The y of the block beside the face aimed at.
         *
         * @return The y.
         */
        public int besideY() {
            return y + STEP_Y[face];
        }

        /**
         * The z of the block beside the face aimed at.
         *
         * @return The z.
         */
        public int besideZ() {
            return z + STEP_Z[face];
        }
    }

    /**
     * How far x steps through a face, to the block beyond it.
     *
     * @param face The face, {@link #WEST} to {@link #SOUTH}.
     * @return -1, 0 or 1.
     */
    public static int stepX(int face) {
        return STEP_X[face];
    }

    /**
     * How far y steps through a face, to the block beyond it.
     *
     * @param face The face, {@link #WEST} to {@link #SOUTH}.
     * @return -1, 0 or 1.
     */
    public static int stepY(int face) {
        return STEP_Y[face];
    }

    /**
     * How far z steps through a face, to the block beyond it.
     *
     * @param face The face, {@link #WEST} to {@link #SOUTH}.
     * @return -1, 0 or 1.
     */
    public static int stepZ(int face) {
        return STEP_Z[face];
    }

    /** Not made. */
    private Aim() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * How far a player reaches in a game mode.
     *
     * @param gameMode The game mode.
     * @return The reach in fixed point meters, 0 for spectators, who don't touch blocks.
     */
    public static long reach(@NonNull GameMode gameMode) {
        return switch (gameMode) {
            case SURVIVAL -> SURVIVAL_REACH;
            case CREATIVE -> CREATIVE_REACH;
            case SPECTATOR -> 0;
        };
    }

    /**
     * What a player aims at from where a frame left them, looking the way they looked in it.
     *
     * @param blocks The blocks they see.
     * @param movement Their movement after the frame.
     * @param gameMode Their game mode, for their reach.
     * @return The block, or null if none is in reach.
     */
    public static Hit from(
            @NonNull BlockView blocks, @NonNull Movement movement, @NonNull GameMode gameMode) {
        return from(blocks, movement, EYE_HEIGHT, reach(gameMode));
    }

    /**
     * What a body aims at from where a frame left it, looking the way it looked in it.
     *
     * @param blocks The blocks it sees.
     * @param movement Its movement after the frame.
     * @param eyeHeight How high its eyes are above its feet, in fixed point.
     * @param reach How far it reaches, in fixed point meters.
     * @return The block, or null if none is in reach.
     */
    public static Hit from(
            @NonNull BlockView blocks, @NonNull Movement movement, long eyeHeight, long reach) {
        return cast(
                blocks,
                movement.x(),
                movement.y() + eyeHeight,
                movement.z(),
                movement.yaw(),
                movement.pitch(),
                reach);
    }

    /**
     * The first block shape a ray meets. Yaw 0 looks toward -z and turns toward +x; positive pitch
     * looks down. A box the ray starts inside is passed through.
     *
     * @param blocks The blocks.
     * @param x The ray's start x, in fixed point.
     * @param y The ray's start y.
     * @param z The ray's start z.
     * @param yaw The look's yaw, a 16-bit angle.
     * @param pitch The look's pitch, a 16-bit angle.
     * @param reach How far the ray goes, in fixed point meters.
     * @return The block, or null if none is within reach.
     */
    public static Hit cast(
            @NonNull BlockView blocks, long x, long y, long z, int yaw, int pitch, long reach) {
        if (reach <= 0) {
            return null;
        }
        final long cosPitch = Angle.cos(pitch);
        final long[] origin = {x, y, z};
        final long[] dir = {
            Fixed.mul(cosPitch, Angle.sin(yaw)),
            -Angle.sin(pitch),
            -Fixed.mul(cosPitch, Angle.cos(yaw))
        };
        final long[] cell = {Fixed.block(x), Fixed.block(y), Fixed.block(z)};
        final long[] next = new long[3];
        for (int axis = 0; axis < 3; ++axis) {
            next[axis] = boundary(origin[axis], dir[axis], cell[axis]);
        }
        while (true) {
            final Hit hit = inCell(blocks, origin, dir, cell, reach);
            if (hit != null) {
                return hit;
            }
            int axis = 0;
            if (next[1] < next[axis]) {
                axis = 1;
            }
            if (next[2] < next[axis]) {
                axis = 2;
            }
            if (next[axis] > reach) {
                return null;
            }
            cell[axis] += dir[axis] > 0 ? 1 : -1;
            next[axis] = boundary(origin[axis], dir[axis], cell[axis]);
        }
    }

    /**
     * How far along the ray it leaves a cell on one axis.
     *
     * @param origin The ray's start on the axis.
     * @param dir The ray's direction on the axis, as a fraction of one.
     * @param cell The cell on the axis.
     * @return The distance, or {@link #FAR} if the ray doesn't move on the axis.
     */
    private static long boundary(long origin, long dir, long cell) {
        if (dir > 0) {
            return Math.floorDiv((((cell + 1) << Fixed.SHIFT) - origin) << Fixed.SHIFT, dir);
        }
        if (dir < 0) {
            return Math.floorDiv((origin - (cell << Fixed.SHIFT)) << Fixed.SHIFT, -dir);
        }
        return FAR;
    }

    /**
     * The nearest box of a cell's shape the ray meets within reach.
     *
     * @param blocks The blocks.
     * @param origin The ray's start.
     * @param dir The ray's direction.
     * @param cell The cell.
     * @param reach How far the ray goes.
     * @return The hit, or null if it meets none of them.
     */
    private static Hit inCell(
            BlockView blocks, long[] origin, long[] dir, long[] cell, long reach) {
        final BlockShape shape = blocks.outline((int) cell[0], (int) cell[1], (int) cell[2]);
        Hit best = null;
        for (int box = 0; box < shape.boxCount(); ++box) {
            long enter = Long.MIN_VALUE;
            long exit = FAR;
            int face = -1;
            boolean missed = false;
            for (int axis = 0; axis < 3 && !missed; ++axis) {
                final long low =
                        (cell[axis] << Fixed.SHIFT)
                                + shape.get(box, BlockShape.MIN_X + axis) * Fixed.GRID;
                final long high =
                        (cell[axis] << Fixed.SHIFT)
                                + shape.get(box, BlockShape.MAX_X + axis) * Fixed.GRID;
                if (dir[axis] == 0) {
                    missed = origin[axis] < low || origin[axis] >= high;
                    continue;
                }
                final long near = dir[axis] > 0 ? low : high;
                final long far = dir[axis] > 0 ? high : low;
                final long tNear = Math.floorDiv((near - origin[axis]) << Fixed.SHIFT, dir[axis]);
                final long tFar = Math.floorDiv((far - origin[axis]) << Fixed.SHIFT, dir[axis]);
                if (tNear > enter) {
                    enter = tNear;
                    face = 2 * axis + (dir[axis] > 0 ? 0 : 1);
                }
                exit = Math.min(exit, tFar);
            }
            if (missed || face < 0 || enter < 0 || enter > exit || enter > reach) {
                continue;
            }
            if (best == null || enter < best.distance()) {
                best =
                        new Hit(
                                (int) cell[0],
                                (int) cell[1],
                                (int) cell[2],
                                face,
                                enter,
                                origin[0] + Fixed.mul(dir[0], enter),
                                origin[1] + Fixed.mul(dir[1], enter),
                                origin[2] + Fixed.mul(dir[2], enter));
            }
        }
        return best;
    }
}
