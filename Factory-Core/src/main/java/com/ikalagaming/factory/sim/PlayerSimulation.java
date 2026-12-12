package com.ikalagaming.factory.sim;

import com.ikalagaming.ecs.ComponentType;
import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.Schedule;
import com.ikalagaming.ecs.World;

import lombok.NonNull;

/**
 * The simulation the server runs and clients predict: the component types, and the systems that
 * step them each command frame. Both sides build their schedule here, so they step exactly alike.
 */
public final class PlayerSimulation {

    /** Where something is and how it moves. */
    public static final ComponentType<Movement> MOVEMENT =
            ComponentType.simulated("lotomation:movement", Movement.class);

    /** The input for the frame being stepped. */
    public static final ComponentType<PlayerInput> INPUT =
            ComponentType.simulated("lotomation:input", PlayerInput.class);

    /** Each player's game mode, which decides how they move. Survival when missing. */
    public static final ComponentType<GameMode> GAME_MODE =
            ComponentType.simulated("lotomation:game_mode", GameMode.class);

    /**
     * The blocks an entity moves through, which differ by player on the server since each has been
     * sent different chunks. Local: blocks aren't rolled back with the frames. An entity without
     * one moves as if everything were solid.
     */
    public static final ComponentType<BlockView> BLOCKS =
            ComponentType.local("lotomation:blocks", BlockView.class);

    /** Half the player's width: the box is 0.6 m across. */
    public static final long HALF_WIDTH = Fixed.ofMeters(3, 10);

    /** The player's height: 1.8 m. */
    public static final long HEIGHT = Fixed.ofMeters(18, 10);

    /**
     * The highest ledge walking climbs without a jump: half a block, so slabs and stairs are walked
     * up.
     */
    public static final long STEP_HEIGHT = Fixed.ONE / 2;

    /** Walking speed: 4.3 m/s. */
    public static final long WALK_SPEED = Fixed.perFrame(43, 10);

    /** Sprinting speed: 5.6 m/s. */
    public static final long SPRINT_SPEED = Fixed.perFrame(56, 10);

    /** How much of the gap to the wanted speed closes each frame on the ground. */
    static final long GROUND_CONTROL = Fixed.ONE / 4;

    /** How much of the gap to the wanted speed closes each frame in the air. */
    static final long AIR_CONTROL = Fixed.ONE / 32;

    /** Gravity: 25 m/s^2. */
    public static final long GRAVITY = Fixed.perFrameSquared(25, 1);

    /** The fastest fall: 60 m/s. */
    public static final long TERMINAL_SPEED = Fixed.perFrame(60, 1);

    /** The speed a jump starts with: 8.3 m/s, which rises a little over 1.3 m. */
    public static final long JUMP_SPEED = Fixed.perFrame(83, 10);

    /** How fast a player swims, in {@link Fixed} units per frame: 2 m/s. */
    public static final long SWIM_SPEED = Fixed.perFrame(2, 1);

    /** How fast a body in a fluid sinks while it doesn't swim up or down: 0.5 m/s. */
    public static final long SINK_SPEED = Fixed.perFrame(5, 10);

    /** How fast a body wades with its feet in a fluid, against its speed on land. */
    public static final int WADE_DIVISOR = 2;

    /** Climbing up a ladder: 2.35 m/s, as in Minecraft. */
    public static final long CLIMB_SPEED = Fixed.perFrame(235, 100);

    /** The fastest slide down a ladder: 3 m/s. */
    public static final long CLIMB_SLIDE_SPEED = Fixed.perFrame(3, 1);

    /** The fastest move across a ladder, along each of x and z: 3 m/s. */
    public static final long CLIMB_SIDE_SPEED = Fixed.perFrame(3, 1);

    /** Flying speed: 10 m/s. */
    static final long FLY_SPEED = Fixed.perFrame(10, 1);

    /** How fast creative flight goes while sprinting, per frame. */
    static final long CREATIVE_SPRINT_SPEED = Fixed.perFrame(20, 1);

    /** Flying speed when sprinting: 40 m/s. */
    static final long FLY_SPRINT_SPEED = Fixed.perFrame(40, 1);

    /** One over the square root of two, so diagonal moves are no faster than straight ones. */
    static final long DIAGONAL = 46_341;

    /**
     * Players and bots: entities that take input and move, but not creatures, which step in world
     * frames.
     */
    private static final Query DRIVEN = Query.of(MOVEMENT, INPUT).without(Creatures.CREATURE);

    /** Not made. */
    private PlayerSimulation() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * The systems, in the order they run each frame.
     *
     * @return A new schedule.
     */
    public static Schedule schedule() {
        return new Schedule().add("move", PlayerSimulation::move).add("break", Breaking::run);
    }

    /**
     * Step everything that takes input by its input.
     *
     * @param world The world.
     */
    private static void move(World world) {
        world.each(
                DRIVEN,
                entity -> {
                    final BlockView blocks =
                            world.has(BLOCKS, entity) ? world.get(BLOCKS, entity) : BlockView.SOLID;
                    final GameMode gameMode =
                            world.has(GAME_MODE, entity)
                                    ? world.get(GAME_MODE, entity)
                                    : GameMode.SURVIVAL;
                    world.set(
                            MOVEMENT,
                            entity,
                            step(
                                    world.get(MOVEMENT, entity),
                                    world.get(INPUT, entity),
                                    blocks,
                                    gameMode));
                });
    }

    /**
     * Step a player's movement one frame.
     *
     * <ul>
     *   <li><b>Survival:</b> walks; the flight button does nothing.
     *   <li><b>Creative:</b> walks, or while the flight button is held, flies: hovering, at {@link
     *       #FLY_SPEED} or {@link #CREATIVE_SPRINT_SPEED}, still stopped by blocks. Landing marks
     *       the movement on the ground, so the client can let go of flight.
     *   <li><b>Spectator:</b> flies through everything.
     * </ul>
     *
     * @param before The movement after the frame before.
     * @param input The player's input for this frame.
     * @param blocks The blocks they move through.
     * @param gameMode Their game mode.
     * @return The movement after this frame.
     */
    public static Movement step(
            @NonNull Movement before,
            @NonNull PlayerInput input,
            @NonNull BlockView blocks,
            @NonNull GameMode gameMode) {
        return switch (gameMode) {
            case SURVIVAL -> walk(before, input, blocks);
            case CREATIVE ->
                    input.held(PlayerInput.FLY)
                            ? hover(before, input, blocks)
                            : walk(before, input, blocks);
            case SPECTATOR -> fly(before, input);
        };
    }

    /**
     * One frame on foot: walking, jumping and falling, or climbing while the feet are in a cell
     * with a climbable face, as a ladder's.
     *
     * <ul>
     *   <li>Climbing caps the speed across the ladder at {@link #CLIMB_SIDE_SPEED} along each of x
     *       and z;
     *   <li>moving into a climbable face, or holding jump, climbs up at {@link #CLIMB_SPEED};
     *   <li>sneaking (holding down) holds the body where it is;
     *   <li>with neither, it slides down, at most at {@link #CLIMB_SLIDE_SPEED}.
     * </ul>
     *
     * <p>At the top, climbing lifts the feet out of the ladder's cell, and moving on walks onto the
     * block above the wall.
     *
     * @param before The movement before.
     * @param input The input.
     * @param blocks The blocks.
     * @return The movement after.
     */
    static Movement walk(Movement before, PlayerInput input, BlockView blocks) {
        return walk(before, input, blocks, Body.PLAYER, Gait.PLAYER);
    }

    /**
     * One frame on foot for any body, as {@link #walk(Movement, PlayerInput, BlockView)} is for a
     * player's.
     *
     * @param before The movement before.
     * @param input The input.
     * @param blocks The blocks.
     * @param body The box it moves as.
     * @param gait Its speeds.
     * @return The movement after.
     */
    public static Movement walk(
            @NonNull Movement before,
            @NonNull PlayerInput input,
            @NonNull BlockView blocks,
            @NonNull Body body,
            @NonNull Gait gait) {
        final long halfWidth = body.halfWidth();
        final long height = body.height();
        final int column = (int) (before.x() >> Fixed.SHIFT);
        final int row = (int) (before.z() >> Fixed.SHIFT);
        // In a fluid: swimming once it is over two thirds of the body's height, wading while only
        // the feet are in it
        final boolean submerged =
                blocks.fluid(column, (int) ((before.y() + height * 2 / 3) >> Fixed.SHIFT), row);
        final boolean wading =
                !submerged && blocks.fluid(column, (int) (before.y() >> Fixed.SHIFT), row);
        final long onLand = input.held(PlayerInput.SPRINT) ? gait.sprintSpeed() : gait.walkSpeed();
        // The ability button: a leaper leaps from the ground and steers in the air; a glider glides
        final boolean ability = input.held(PlayerInput.ABILITY) && !submerged && !wading;
        final boolean leaping = ability && gait.leaps();
        final boolean gliding = ability && gait.glides() && !before.onGround();
        final long speed;
        if (gliding) {
            speed = gait.glideSpeed();
        } else if (leaping) {
            speed = gait.leapSpeed();
        } else if (submerged && gait.swims()) {
            speed = gait.swimSpeed();
        } else if (submerged || wading) {
            // Wading, or walking the bottom for one that doesn't swim
            speed = onLand / WADE_DIVISOR;
        } else {
            speed = onLand;
        }
        final long[] wanted = direction(input, speed);
        final long[] min = {before.x() - halfWidth, before.y(), before.z() - halfWidth};
        final long[] max = {before.x() + halfWidth, before.y() + height, before.z() + halfWidth};
        int walls = 0;
        boolean ceiling = false;
        if (gait.clings()) {
            walls = wallFaces(blocks, min, max);
            ceiling = !before.onGround() && holdsToward(blocks, min, max, BoxSweep.Y, 1);
        }
        final boolean moving = wanted[0] != 0 || wanted[1] != 0;
        // A ceiling holds unless sneaking lets go, or, in a corner with a wall, nothing is pressed
        // and the body slides down the wall as on a ladder
        final boolean hanging =
                ceiling
                        && !input.held(PlayerInput.DOWN)
                        && (walls == 0 || moving || input.held(PlayerInput.UP));
        // On the ground a wall is only climbed by moving into it or holding jump
        final boolean clinging =
                walls != 0
                        && (!before.onGround()
                                || input.held(PlayerInput.UP)
                                || into(walls, wanted));
        final int climb =
                blocks.climbFaces(
                                (int) (before.x() >> Fixed.SHIFT),
                                (int) (before.y() >> Fixed.SHIFT),
                                (int) (before.z() >> Fixed.SHIFT))
                        | (clinging ? walls : 0);
        final boolean swimming = submerged && climb == 0 && !hanging;
        final long control =
                before.onGround() || climb != 0 || hanging || swimming || leaping
                        ? GROUND_CONTROL
                        : AIR_CONTROL;
        long vx = approach(before.vx(), wanted[0], control);
        long vz = approach(before.vz(), wanted[1], control);
        if (gliding && climb == 0 && !hanging) {
            // A glide goes where the keys point at its glide speed, from the first frame
            vx = wanted[0];
            vz = wanted[1];
        }
        long vy = before.mode() == MoveMode.WALKING ? before.vy() : 0;
        if (hanging) {
            vx = Math.clamp(vx, -gait.climbSideSpeed(), gait.climbSideSpeed());
            vz = Math.clamp(vz, -gait.climbSideSpeed(), gait.climbSideSpeed());
            vy = 0;
        } else if (climb != 0) {
            vx = Math.clamp(vx, -gait.climbSideSpeed(), gait.climbSideSpeed());
            vz = Math.clamp(vz, -gait.climbSideSpeed(), gait.climbSideSpeed());
            if (input.held(PlayerInput.UP) || into(climb, wanted)) {
                vy = gait.climbSpeed();
            } else if (input.held(PlayerInput.DOWN)) {
                vy = 0;
            } else {
                vy = Math.max(vy - GRAVITY, -gait.climbSlideSpeed());
            }
        } else if (swimming && vy <= gait.swimSpeed()) {
            final long target;
            if (gait.swims() && input.held(PlayerInput.UP)) {
                target = gait.swimSpeed();
            } else if (gait.swims() && input.held(PlayerInput.DOWN)) {
                target = -gait.swimSpeed();
            } else {
                target = -SINK_SPEED;
            }
            // The fluid drags the rise or fall toward the speed wanted, a quarter a frame
            vy = approach(vy, target, GROUND_CONTROL);
        } else {
            // Out of a fluid, wading, or leaping out of one faster than it swims
            final boolean out =
                    !before.onGround() && climbsOut(blocks, min, max, input, wanted, gait);
            if (before.onGround() && leaping) {
                vy = gait.leapJumpSpeed();
            } else if (before.onGround() && input.held(PlayerInput.UP)) {
                vy = gait.jumpSpeed();
            } else if (out && wading) {
                // Up the bank while the feet are in the fluid, as a ladder is climbed
                vy = Math.max(vy, gait.swimSpeed());
            } else if (out
                    && vy > 0
                    && vy <= gait.swimSpeed()
                    && blocks.fluid(column, (int) ((before.y() - vy - 1) >> Fixed.SHIFT), row)) {
                // The feet just left the fluid: a jump onto the bank
                vy = gait.jumpSpeed();
            }
            vy = Math.max(vy - GRAVITY, -TERMINAL_SPEED);
            if (gliding) {
                vy = Math.max(vy, -gait.glideSink());
            }
        }

        final long dy = slide(blocks, min, max, BoxSweep.Y, vy);
        boolean onGround = vy < 0 && dy != vy;
        if (dy != vy) {
            vy = 0;
        }
        final long[] stepMin = min.clone();
        final long[] stepMax = max.clone();
        long dx = slide(blocks, min, max, BoxSweep.X, vx);
        long dz = slide(blocks, min, max, BoxSweep.Z, vz);
        if ((dx != vx || dz != vz) && (before.onGround() || onGround)) {
            // Blocked on the ground: try the same move from up to a step higher, then back down
            final long up = slide(blocks, stepMin, stepMax, BoxSweep.Y, STEP_HEIGHT);
            final long stepX = slide(blocks, stepMin, stepMax, BoxSweep.X, vx);
            final long stepZ = slide(blocks, stepMin, stepMax, BoxSweep.Z, vz);
            final long down = slide(blocks, stepMin, stepMax, BoxSweep.Y, -up);
            if (stepX * stepX + stepZ * stepZ > dx * dx + dz * dz) {
                System.arraycopy(stepMin, 0, min, 0, 3);
                System.arraycopy(stepMax, 0, max, 0, 3);
                dx = stepX;
                dz = stepZ;
                onGround = onGround || down != -up;
                vy = 0;
            }
        }
        if (dx != vx) {
            vx = 0;
        }
        if (dz != vz) {
            vz = 0;
        }
        return new Movement(
                MoveMode.WALKING,
                min[BoxSweep.X] + halfWidth,
                min[BoxSweep.Y],
                min[BoxSweep.Z] + halfWidth,
                vx,
                vy,
                vz,
                input.yaw(),
                input.pitch(),
                onGround);
    }

    /**
     * Whether a swimmer climbs out of a fluid onto the bank: holding jump while moving into a wall
     * beside it. It rises along the wall while its feet are in the fluid, and jumps as they leave
     * it.
     *
     * @param blocks The blocks.
     * @param min The body's lowest corner.
     * @param max The body's highest corner.
     * @param input The input.
     * @param wanted The wanted x and z speed.
     * @param gait Its speeds.
     * @return True if it leaps.
     */
    private static boolean climbsOut(
            BlockView blocks, long[] min, long[] max, PlayerInput input, long[] wanted, Gait gait) {
        return gait.swims()
                && input.held(PlayerInput.UP)
                && into(wallFaces(blocks, min, max), wanted);
    }

    /**
     * Whether the keys move toward one of a cell's climbable faces.
     *
     * @param faces The faces, a mask of {@code 1 << face}.
     * @param wanted The wanted x and z speed.
     * @return True if the move has a part toward one of them.
     */
    private static boolean into(int faces, long[] wanted) {
        return (faces & 1 << Aim.WEST) != 0 && wanted[0] < 0
                || (faces & 1 << Aim.EAST) != 0 && wanted[0] > 0
                || (faces & 1 << Aim.NORTH) != 0 && wanted[1] < 0
                || (faces & 1 << Aim.SOUTH) != 0 && wanted[1] > 0;
    }

    /**
     * The sides of a box that touch a collision box something that clings can hold on to.
     *
     * @param blocks The blocks.
     * @param min The box's low corner.
     * @param max The box's high corner.
     * @return A mask of {@code 1 << face}, faces as {@link Aim#WEST} to {@link Aim#SOUTH}.
     */
    private static int wallFaces(BlockView blocks, long[] min, long[] max) {
        int faces = 0;
        if (holdsToward(blocks, min, max, BoxSweep.X, -1)) {
            faces |= 1 << Aim.WEST;
        }
        if (holdsToward(blocks, min, max, BoxSweep.X, 1)) {
            faces |= 1 << Aim.EAST;
        }
        if (holdsToward(blocks, min, max, BoxSweep.Z, -1)) {
            faces |= 1 << Aim.NORTH;
        }
        if (holdsToward(blocks, min, max, BoxSweep.Z, 1)) {
            faces |= 1 << Aim.SOUTH;
        }
        return faces;
    }

    /**
     * Whether a box touches, on one side, a collision box of a block that can be held: one the box
     * would overlap if it moved the smallest step that way.
     *
     * @param blocks The blocks.
     * @param min The box's low corner.
     * @param max The box's high corner.
     * @param axis The axis.
     * @param sign Which way along it, 1 or -1.
     * @return True if it touches one.
     */
    private static boolean holdsToward(
            BlockView blocks, long[] min, long[] max, int axis, int sign) {
        final long[] lo = min.clone();
        final long[] hi = max.clone();
        lo[axis] += sign;
        hi[axis] += sign;
        final long[] first = new long[3];
        final long[] last = new long[3];
        for (int i = 0; i < 3; ++i) {
            first[i] = Math.floorDiv(lo[i], Fixed.ONE);
            last[i] = Math.floorDiv(hi[i] - 1, Fixed.ONE);
        }
        for (long x = first[0]; x <= last[0]; ++x) {
            for (long y = first[1]; y <= last[1]; ++y) {
                for (long z = first[2]; z <= last[2]; ++z) {
                    if (touchesHeld(blocks, (int) x, (int) y, (int) z, lo, hi, min, max)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a block can be held and one of its collision boxes overlaps a nudged box but not the
     * box before the nudge.
     *
     * @param blocks The blocks.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param lo The nudged box's low corner.
     * @param hi The nudged box's high corner.
     * @param min The box's low corner before the nudge.
     * @param max The box's high corner before the nudge.
     * @return True if it does.
     */
    @SuppressWarnings("java:S107") // A cell and two boxes
    private static boolean touchesHeld(
            BlockView blocks, int x, int y, int z, long[] lo, long[] hi, long[] min, long[] max) {
        final BlockShape shape = blocks.shape(x, y, z);
        if (shape.boxCount() == 0 || !blocks.holds(x, y, z)) {
            return false;
        }
        final long[] origin = {(long) x * Fixed.ONE, (long) y * Fixed.ONE, (long) z * Fixed.ONE};
        final long[] from = new long[3];
        final long[] to = new long[3];
        for (int box = 0; box < shape.boxCount(); ++box) {
            for (int axis = 0; axis < 3; ++axis) {
                from[axis] = origin[axis] + shape.get(box, axis) * Fixed.GRID;
                to[axis] = origin[axis] + shape.get(box, axis + 3) * Fixed.GRID;
            }
            if (overlaps(from, to, lo, hi) && !overlaps(from, to, min, max)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether two boxes overlap, strictly, so boxes that only touch don't.
     *
     * @param aMin The first box's low corner.
     * @param aMax The first box's high corner.
     * @param bMin The second box's low corner.
     * @param bMax The second box's high corner.
     * @return True if they overlap.
     */
    private static boolean overlaps(long[] aMin, long[] aMax, long[] bMin, long[] bMax) {
        for (int axis = 0; axis < 3; ++axis) {
            if (aMin[axis] >= bMax[axis] || aMax[axis] <= bMin[axis]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Move a box along an axis as far as the blocks let it.
     *
     * @param blocks The blocks.
     * @param min The box's low corner, moved.
     * @param max The box's high corner, moved.
     * @param axis The axis.
     * @param distance How far to try.
     * @return How far it went.
     */
    private static long slide(BlockView blocks, long[] min, long[] max, int axis, long distance) {
        final long moved = BoxSweep.move(blocks, min, max, axis, distance);
        min[axis] += moved;
        max[axis] += moved;
        return moved;
    }

    /**
     * A speed brought part of the way to a wanted one, or all the way once the step would round to
     * nothing.
     *
     * @param speed The speed now.
     * @param wanted The speed wanted.
     * @param control The share of the gap to close.
     * @return The new speed.
     */
    private static long approach(long speed, long wanted, long control) {
        final long step = Fixed.mul(wanted - speed, control);
        return step == 0 ? wanted : speed + step;
    }

    /**
     * Where the keys point, turned by the yaw, at a speed.
     *
     * @param input The input.
     * @param speed The speed.
     * @return The x and z of the velocity.
     */
    private static long[] direction(PlayerInput input, long speed) {
        final long forward = axis(input, PlayerInput.FORWARD, PlayerInput.BACK);
        final long right = axis(input, PlayerInput.RIGHT, PlayerInput.LEFT);
        final long sin = Angle.sin(input.yaw());
        final long cos = Angle.cos(input.yaw());
        // Forward is (sin, -cos) and right is (cos, sin) in x and z, as fractions of one
        long dirX = forward * sin + right * cos;
        long dirZ = -forward * cos + right * sin;
        if (forward != 0 && right != 0) {
            dirX = Fixed.mul(dirX, DIAGONAL);
            dirZ = Fixed.mul(dirZ, DIAGONAL);
        }
        return new long[] {Fixed.mul(speed, dirX), Fixed.mul(speed, dirZ)};
    }

    /**
     * Creative flight: moves at a steady speed, hovering when nothing is held, stopped by blocks.
     *
     * @param before The movement before.
     * @param input The input.
     * @param blocks The blocks in the way.
     * @return The movement after.
     */
    static Movement hover(Movement before, PlayerInput input, BlockView blocks) {
        final long speed = input.held(PlayerInput.SPRINT) ? CREATIVE_SPRINT_SPEED : FLY_SPEED;
        return hover(before, input, blocks, Body.PLAYER, speed);
    }

    /**
     * One frame of a creature's movement: flying while the flight button is held, if its gait
     * flies, as creative flight does at its own speed; otherwise on foot or swimming. Letting go of
     * flight starts a fall from rest. One that never leaves a fluid finds every other block solid.
     *
     * @param before The movement before.
     * @param input The input.
     * @param blocks The blocks.
     * @param body The box it moves as.
     * @param gait Its speeds.
     * @return The movement after.
     */
    public static Movement move(
            @NonNull Movement before,
            @NonNull PlayerInput input,
            @NonNull BlockView blocks,
            @NonNull Body body,
            @NonNull Gait gait) {
        final BlockView in = gait.leavesFluid() ? blocks : BlockView.fluidOnly(blocks);
        if (gait.flies() && input.held(PlayerInput.FLY)) {
            return hover(before, input, in, body, gait.flySpeed());
        }
        return walk(before, input, in, body, gait);
    }

    /**
     * A teleport: the body moved to its feet at a point, at rest, if its box fits there without
     * overlapping any block's collision. What is in between doesn't matter. One that never leaves
     * a fluid finds every other block solid, as it does when it moves.
     *
     * @param before The movement before.
     * @param x The x of the feet, in {@link Fixed} units.
     * @param y The y of the feet, in units.
     * @param z The z of the feet, in units.
     * @param blocks The blocks.
     * @param body The box it moves as.
     * @param gait Its speeds.
     * @return The movement after, or null if the body doesn't fit there.
     */
    public static Movement teleport(
            @NonNull Movement before,
            long x,
            long y,
            long z,
            @NonNull BlockView blocks,
            @NonNull Body body,
            @NonNull Gait gait) {
        final BlockView in = gait.leavesFluid() ? blocks : BlockView.fluidOnly(blocks);
        final long halfWidth = body.halfWidth();
        final long[] min = {x - halfWidth, y, z - halfWidth};
        final long[] max = {x + halfWidth, y + body.height(), z + halfWidth};
        if (overlapsBlocks(in, min, max)) {
            return null;
        }
        // Standing on something just under the feet, it lands on the ground
        final long[] below = {min[0], y - 1, min[2]};
        final long[] under = {max[0], y, max[2]};
        return new Movement(
                MoveMode.WALKING,
                x,
                y,
                z,
                0,
                0,
                0,
                before.yaw(),
                before.pitch(),
                overlapsBlocks(in, below, under));
    }

    /**
     * Whether a box overlaps any block's collision boxes, strictly, so touching doesn't count.
     *
     * @param blocks The blocks.
     * @param min The box's low corner.
     * @param max The box's high corner.
     * @return True if it overlaps one.
     */
    private static boolean overlapsBlocks(BlockView blocks, long[] min, long[] max) {
        final long[] from = new long[3];
        final long[] to = new long[3];
        for (long cx = Math.floorDiv(min[0], Fixed.ONE);
                cx <= Math.floorDiv(max[0] - 1, Fixed.ONE);
                ++cx) {
            for (long cy = Math.floorDiv(min[1], Fixed.ONE);
                    cy <= Math.floorDiv(max[1] - 1, Fixed.ONE);
                    ++cy) {
                for (long cz = Math.floorDiv(min[2], Fixed.ONE);
                        cz <= Math.floorDiv(max[2] - 1, Fixed.ONE);
                        ++cz) {
                    final BlockShape shape = blocks.shape((int) cx, (int) cy, (int) cz);
                    final long[] origin = {cx * Fixed.ONE, cy * Fixed.ONE, cz * Fixed.ONE};
                    for (int box = 0; box < shape.boxCount(); ++box) {
                        for (int axis = 0; axis < 3; ++axis) {
                            from[axis] = origin[axis] + shape.get(box, axis) * Fixed.GRID;
                            to[axis] = origin[axis] + shape.get(box, axis + 3) * Fixed.GRID;
                        }
                        if (overlaps(from, to, min, max)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Flight for any body: moves at a steady speed where the keys point, hovering when nothing is
     * held, stopped by blocks. Landing marks the movement on the ground.
     *
     * @param before The movement before.
     * @param input The input.
     * @param blocks The blocks in the way.
     * @param body The box it moves as.
     * @param speed The speed, in units per frame.
     * @return The movement after.
     */
    static Movement hover(
            Movement before, PlayerInput input, BlockView blocks, Body body, long speed) {
        final long halfWidth = body.halfWidth();
        final long[] flat = direction(input, speed);
        long vx = flat[0];
        long vy = axis(input, PlayerInput.UP, PlayerInput.DOWN) * speed;
        long vz = flat[1];
        final long[] min = {before.x() - halfWidth, before.y(), before.z() - halfWidth};
        final long[] max = {
            before.x() + halfWidth, before.y() + body.height(), before.z() + halfWidth
        };
        final long dy = slide(blocks, min, max, BoxSweep.Y, vy);
        final boolean landed = vy < 0 && dy != vy;
        if (dy != vy) {
            vy = 0;
        }
        if (slide(blocks, min, max, BoxSweep.X, vx) != vx) {
            vx = 0;
        }
        if (slide(blocks, min, max, BoxSweep.Z, vz) != vz) {
            vz = 0;
        }
        return new Movement(
                MoveMode.FLYING,
                min[BoxSweep.X] + halfWidth,
                min[BoxSweep.Y],
                min[BoxSweep.Z] + halfWidth,
                vx,
                vy,
                vz,
                input.yaw(),
                input.pitch(),
                landed);
    }

    /**
     * One frame of flying: move at a steady speed where the keys point, turned by the yaw, and
     * straight up or down. The pitch only sets where the player looks.
     *
     * @param before The movement after the previous frame.
     * @param input This frame's input.
     * @return The movement after this frame.
     */
    static Movement fly(Movement before, PlayerInput input) {
        final long speed = input.held(PlayerInput.SPRINT) ? FLY_SPRINT_SPEED : FLY_SPEED;
        final long[] flat = direction(input, speed);
        final long vx = flat[0];
        final long vy = axis(input, PlayerInput.UP, PlayerInput.DOWN) * speed;
        final long vz = flat[1];
        return new Movement(
                MoveMode.FLYING,
                before.x() + vx,
                before.y() + vy,
                before.z() + vz,
                vx,
                vy,
                vz,
                input.yaw(),
                input.pitch(),
                false);
    }

    /**
     * One axis of the keys.
     *
     * @param input The input.
     * @param plus The button for the positive way.
     * @param minus The button for the negative way.
     * @return 1, -1, or 0 when both or neither are held.
     */
    private static long axis(PlayerInput input, int plus, int minus) {
        return (input.held(plus) ? 1 : 0) - (input.held(minus) ? 1 : 0);
    }
}
