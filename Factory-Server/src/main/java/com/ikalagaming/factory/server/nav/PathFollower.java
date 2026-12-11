package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.server.BotBehavior;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.List;

/**
 * Turns a path into the input a player would give, a frame at a time: where to look, when to walk
 * and when to jump. It never moves the body itself, so creatures follow the same movement rules as
 * players. It lives outside {@code sim} and needn't be deterministic; its input is where the
 * simulation starts. See the Navigation design doc, "Following a Path".
 *
 * <p>It heads for the middle of each move's end place in turn, slowing before ledges it jumps onto
 * and edges it drops off, so the jump clears the ledge and the fall doesn't carry it past the place
 * below.
 *
 * <p>On a ladder it holds jump to climb until its feet are at the place climbed to, steering for it
 * all the while, so at the top it climbs until it clears the wall and steps off onto it. Going down
 * or getting on, it lets go to slide and sneaks once its feet are at the place, which holds it
 * there. Walking off a ladder it climbs or holds on to keep its feet level with the floor beside.
 */
public final class PathFollower {

    /** How the following is going. */
    public enum Status {
        /** On the way. */
        FOLLOWING,
        /** At the end of the path. */
        ARRIVED,
        /** No nearer to the next place for a while: the path needs replacing. */
        STUCK
    }

    /** Frames without getting nearer before it counts as stuck: a second. */
    static final int STUCK_FRAMES = 1000 / Frames.FRAME_MILLIS;

    /** How much nearer counts as progress, in meters. */
    private static final double PROGRESS = 0.05;

    /** How near the middle of the last place counts as there, in meters. */
    private static final double ARRIVE = 0.3;

    /** How far off a place's floor the feet may be and still be at it, in meters. */
    private static final double FEET_SLACK = 0.6;

    /**
     * How far off a place climbed to the feet may be and still be at it, in meters: close, since
     * the body hangs where it stops.
     */
    private static final double CLIMB_SLACK = 0.1;

    /** How far below an air leaf the feet may be and still be in it, in meters. */
    private static final double FLY_SLACK = 0.05;

    /** How far below where it is aimed a flier may be before it rises, in meters. */
    private static final double RISE_SLACK = 0.01;

    /** How near over a place a flier lands, along x and z, in meters. */
    private static final double LAND_DISTANCE = 0.2;

    /** How far above a place slid down to it sneaks to stop, in meters. */
    private static final double BRAKE = 0.05;

    /** How slowly it walks up to a ledge it will jump onto, or an edge it will drop off, in m/s. */
    private static final double CAREFUL_SPEED = 1.1;

    /** How far from a ledge or edge it slows down, in meters from the middle of its body. */
    private static final double CAREFUL_DISTANCE = 1.2;

    /** How far from a ledge's face it jumps, in meters from the middle of its body. */
    private static final double JUMP_UP_DISTANCE = 0.55;

    /** How far past the edge the middle of its body is when it jumps a gap, in meters. */
    private static final double GAP_TAKEOFF = 0.1;

    /** How much slower or faster than wanted it may go before it brakes, in m/s. */
    private static final double SPEED_SLACK = 1;

    /** How fast it closes on a place it stops at, per meter away, in m/s. */
    private static final double ARRIVE_RATE = 3;

    /** Meters per second in a {@link Fixed} unit per frame. */
    private static final double SPEED_UNIT = 1000.0 / Frames.FRAME_MILLIS / Fixed.ONE;

    /** The moves. */
    private final List<Move> moves;

    /** How near the wall it climbs down the body's side must be to touch it, in meters. */
    private static final double TOUCH = 1.0 / Fixed.ONE;

    /** How the body moves. */
    private final MovementProfile profile;

    /** Where the water is, or null to walk everywhere as on land. */
    private final NavView view;

    /** Half the body's width, in meters. */
    private final double halfWidth;

    /** The move being made: its index in {@link #moves}. */
    private int next = 1;

    /** The nearest it has been to the next place, in meters. */
    private double nearest = Double.MAX_VALUE;

    /** Frames since it last got nearer. */
    private int idle;

    /** How it is going. */
    private Status status;

    /**
     * Follow a path.
     *
     * @param path The path.
     * @param profile How the body moves.
     */
    public PathFollower(@NonNull NavPath path, @NonNull MovementProfile profile) {
        this(path, profile, Body.PLAYER);
    }

    /**
     * Follow a path with a body.
     *
     * @param path The path.
     * @param profile How the body moves.
     * @param body The body, whose width tells when it touches a wall it climbs down.
     */
    public PathFollower(
            @NonNull NavPath path, @NonNull MovementProfile profile, @NonNull Body body) {
        this(path, profile, body, null);
    }

    /**
     * Follow a path with a body, through water: it walks at the speed movement gives it in the
     * water it stands in, swimming along the bottom or wading.
     *
     * @param path The path.
     * @param profile How the body moves.
     * @param body The body, whose width tells when it touches a wall it climbs down.
     * @param view Where the water is, or null to walk everywhere as on land.
     */
    public PathFollower(
            @NonNull NavPath path,
            @NonNull MovementProfile profile,
            @NonNull Body body,
            NavView view) {
        moves = path.moves();
        this.profile = profile;
        this.view = view;
        halfWidth = (double) body.halfWidth() / Fixed.ONE;
        status = path.isEmpty() ? Status.ARRIVED : Status.FOLLOWING;
    }

    /**
     * How fast the body walks where it is, as movement moves it: at its swim speed with two thirds
     * of it in water and a swim speed, at half its walk speed wading or walking the bottom, else at
     * its walk speed.
     *
     * @param x The feet's x, in meters.
     * @param y The feet's y.
     * @param z The feet's z.
     * @return The speed, in m/s.
     */
    private double walkSpeed(double x, double y, double z) {
        if (view == null) {
            return profile.walkSpeed();
        }
        final int cx = (int) Math.floor(x);
        final int cz = (int) Math.floor(z);
        if (view.under(profile.size(), cx, (int) Math.floor(y * BlockShape.CELL), cz)) {
            return profile.swims()
                    ? profile.swimSpeed()
                    : profile.walkSpeed() / PlayerSimulation.WADE_DIVISOR;
        }
        return view.fluid(cx, (int) Math.floor(y), cz)
                ? profile.walkSpeed() / PlayerSimulation.WADE_DIVISOR
                : profile.walkSpeed();
    }

    /**
     * How the following is going.
     *
     * @return The status.
     */
    public Status status() {
        return status;
    }

    /**
     * Which move it is making.
     *
     * @return The index of the move in the path, past the end once it arrived.
     */
    public int moveIndex() {
        return next;
    }

    /**
     * The input for a frame.
     *
     * @param self Where the body is after the frame before.
     * @return The input.
     */
    public PlayerInput input(@NonNull Movement self) {
        final double x = (double) self.x() / Fixed.ONE;
        final double y = (double) self.y() / Fixed.ONE;
        final double z = (double) self.z() / Fixed.ONE;
        while (status == Status.FOLLOWING && reached(moves.get(next), self, x, y, z)) {
            ++next;
            nearest = Double.MAX_VALUE;
            idle = 0;
            if (next >= moves.size()) {
                status = Status.ARRIVED;
            }
        }
        if (status != Status.FOLLOWING) {
            return new PlayerInput(hovering(self), self.yaw(), 0);
        }
        final Move move = moves.get(next);
        final Move from = moves.get(next - 1);
        final double tx = move.middleX();
        final double tz = move.middleZ();
        final double ty = move.middleFeet();
        final double dx = tx - x;
        final double dz = tz - z;
        final double distance = Math.hypot(dx, dz);
        trackProgress(distance + Math.abs(ty - y));
        if (status == Status.STUCK) {
            return new PlayerInput(hovering(self), self.yaw(), 0);
        }
        if (move.kind().flies() || move.kind().swims()) {
            return fly(self, move, distance, y - ty, dx, dz);
        }
        // How fast it goes toward the place now, and how far its middle is from the face of the
        // cell it is leaving, along the move
        final double vx = self.vx() * SPEED_UNIT;
        final double vz = self.vz() * SPEED_UNIT;
        final double toward = distance > 1e-6 ? (vx * dx + vz * dz) / distance : 0;
        final double face = toFace(from, move, x, z);
        final double walk = walkSpeed(x, y, z);
        double wanted = walk;
        boolean jump = false;
        int climb = 0;
        switch (move.kind()) {
            case JUMP_UP -> {
                if (face < CAREFUL_DISTANCE) {
                    wanted = CAREFUL_SPEED;
                }
                jump = self.onGround() && face <= JUMP_UP_DISTANCE;
            }
            case DROP, WALL_DOWN -> {
                if (self.onGround() && face < CAREFUL_DISTANCE) {
                    wanted = CAREFUL_SPEED;
                }
            }
            case GAP -> {
                final double across = Math.hypot(move.x() - from.x(), move.z() - from.z());
                final double air = profile.airMillis(ty - (double) from.feet() / BlockShape.CELL);
                wanted =
                        Math.clamp(
                                (across - 0.5 - GAP_TAKEOFF) / (air / 1000),
                                CAREFUL_SPEED,
                                profile.walkSpeed());
                jump = self.onGround() && face <= -GAP_TAKEOFF;
            }
            case CLIMB_UP -> climb = y < ty ? PlayerInput.UP : 0;
            case CLIMB_DOWN, CLIMB_ON -> climb = hold(y, ty);
            default -> {
                if (!self.onGround() && (from.kind().climbs() || from.kind() == Move.Kind.START)) {
                    // Off a ladder: climb to the floor beside, or hold on level with it
                    climb = hold(y, ty);
                }
            }
        }
        if (next == moves.size() - 1 && (self.onGround() || move.kind() != Move.Kind.GAP)) {
            wanted = Math.min(wanted, ARRIVE_RATE * distance);
        }
        if (!self.onGround()) {
            // In the air only a little steering is left: aim for the place
            wanted = Math.min(walk, ARRIVE_RATE * distance);
        }
        int buttons = 0;
        // Over a ladder it slides down or holds onto, moving toward its face would climb it
        final boolean hanging =
                (move.kind() == Move.Kind.CLIMB_DOWN || move.kind() == Move.Kind.CLIMB_ON)
                        && inColumn(move, x, z)
                        && !self.onGround();
        // Over the edge of a wall it climbs down, it backs into the wall until it touches, then
        // lets go of the keys to slide down it: pressing into the wall would climb it
        final boolean descending =
                move.kind() == Move.Kind.WALL_DOWN && inColumn(move, x, z) && !self.onGround();
        if (hanging) {
            // Let it be
        } else if (descending) {
            if (-face > halfWidth + TOUCH) {
                buttons |= PlayerInput.BACK;
            }
        } else if (toward < wanted) {
            buttons |= PlayerInput.FORWARD;
        } else if (toward > wanted + SPEED_SLACK) {
            buttons |= PlayerInput.BACK;
        }
        if (jump) {
            buttons |= PlayerInput.UP;
        }
        buttons |= climb;
        final int yaw = distance > 1e-6 ? BotBehavior.yawToward(dx, dz) : self.yaw();
        return new PlayerInput(buttons, yaw, 0);
    }

    /**
     * Whether the body is at a move's end place: its middle over the place's cell and its feet at
     * the floor, on the ground unless it is walking, and near the middle at the path's end.
     *
     * @param move The move.
     * @param self The body's movement.
     * @param x The body's x, in meters.
     * @param y The body's feet, in meters.
     * @param z The body's z, in meters.
     * @return True if it is there.
     */
    private boolean reached(Move move, Movement self, double x, double y, double z) {
        if (move.kind().intoLeaf()) {
            // Anywhere in the leaf
            final int side = move.side();
            return x >= move.x()
                    && x < move.x() + side
                    && z >= move.z()
                    && z < move.z() + side
                    && y >= move.y() - FLY_SLACK
                    && y < move.y() + side;
        }
        if ((int) Math.floor(x) != move.x() || (int) Math.floor(z) != move.z()) {
            return false;
        }
        final boolean climbs = move.kind().climbs();
        final double slack = climbs ? CLIMB_SLACK : FEET_SLACK;
        if (Math.abs(y - (double) move.feet() / BlockShape.CELL) > slack) {
            return false;
        }
        // A climb may end hanging on a ladder
        if (move.kind() != Move.Kind.WALK && !climbs && !self.onGround()) {
            return false;
        }
        if (move == moves.getLast()) {
            // Hanging on a ladder, anywhere in its cell will do
            return climbs
                    || self.onGround()
                            && Math.hypot(move.x() + 0.5 - x, move.z() + 0.5 - z) < ARRIVE;
        }
        return true;
    }

    /**
     * The buttons that keep a flier where it is once it has stopped following: the flight button
     * while it is up in the air at the end of a flight, so it hovers there rather than falling.
     *
     * @param self Where the body is.
     * @return The buttons.
     */
    private int hovering(Movement self) {
        final Move last = moves.get(Math.min(next, moves.size() - 1));
        final boolean up =
                profile.flies()
                        && !self.onGround()
                        && (last.kind().flies() && last.kind().intoLeaf()
                                || last.kind() == Move.Kind.START && last.side() > 1);
        return up ? PlayerInput.FLY : 0;
    }

    /**
     * The input for a flying or swimming move: hold flight to fly, steer for the place's middle
     * along x and z, and rise or sink to its feet; landing, or swimming out, rise until over the
     * place and sink only then. Swimming out onto a bank, rising into it climbs out.
     *
     * @param self Where the body is.
     * @param move The move.
     * @param distance How far the middle of the place is along x and z, in meters.
     * @param above How far the feet are above where they are aimed, in meters.
     * @param dx The middle's x from the body, in meters.
     * @param dz The middle's z from the body, in meters.
     * @return The input.
     */
    private PlayerInput fly(
            Movement self, Move move, double distance, double above, double dx, double dz) {
        // A frame's flight or swim, so it doesn't swing back and forth around the middle
        final boolean swims = move.kind().swims();
        final double speed = swims ? profile.swimSpeed() : profile.flySpeed();
        final double step = speed * Frames.FRAME_MILLIS / 1000.0;
        int buttons = swims ? 0 : PlayerInput.FLY;
        if (distance > step) {
            buttons |= PlayerInput.FORWARD;
        }
        final boolean over = distance < LAND_DISTANCE;
        if (move.kind() == Move.Kind.LAND || move.kind() == Move.Kind.SWIM_OUT) {
            if (over) {
                buttons |= PlayerInput.DOWN;
            } else if (above < 0) {
                buttons |= PlayerInput.UP;
            }
        } else if (above < -RISE_SLACK) {
            // Rising even a little, so it clears the edge of a floor it is aimed level with
            buttons |= PlayerInput.UP;
        } else if (above > step) {
            buttons |= PlayerInput.DOWN;
        }
        final int yaw = distance > 1e-6 ? BotBehavior.yawToward(dx, dz) : self.yaw();
        return new PlayerInput(buttons, yaw, 0);
    }

    /**
     * Whether the body's middle is over a move's end place.
     *
     * @param move The move.
     * @param x The body's x, in meters.
     * @param z The body's z, in meters.
     * @return True if it is.
     */
    private static boolean inColumn(Move move, double x, double z) {
        return (int) Math.floor(x) == move.x() && (int) Math.floor(z) == move.z();
    }

    /**
     * What to hold on a ladder to bring the feet to a height and keep them there: climb when below
     * it, sneak to hold on at it, and let go to slide down from above it.
     *
     * @param y The feet, in meters.
     * @param ty The height wanted, in meters.
     * @return The buttons: {@link PlayerInput#UP}, {@link PlayerInput#DOWN} or none.
     */
    private static int hold(double y, double ty) {
        if (y < ty - BRAKE) {
            return PlayerInput.UP;
        }
        return y <= ty + BRAKE ? PlayerInput.DOWN : 0;
    }

    /**
     * Count frames without getting nearer, and call it stuck after a second of them.
     *
     * @param distance How far from the next place, in meters.
     */
    private void trackProgress(double distance) {
        if (distance < nearest - PROGRESS) {
            nearest = distance;
            idle = 0;
            return;
        }
        if (++idle >= STUCK_FRAMES) {
            status = Status.STUCK;
        }
    }

    /**
     * How far the body's middle is from the face of the cell a move leaves, measured along the
     * move: positive before it, negative past it.
     *
     * @param from Where the move starts.
     * @param move The move.
     * @param x The body's x, in meters.
     * @param z The body's z, in meters.
     * @return The distance, in meters.
     */
    private static double toFace(Move from, Move move, double x, double z) {
        final int sx = Integer.signum(move.x() - from.x());
        final int sz = Integer.signum(move.z() - from.z());
        double face = Double.MAX_VALUE;
        if (sx != 0) {
            final double edge = sx > 0 ? from.x() + 1 : from.x();
            face = Math.min(face, (edge - x) * sx);
        }
        if (sz != 0) {
            final double edge = sz > 0 ? from.z() + 1 : from.z();
            face = Math.min(face, (edge - z) * sz);
        }
        return face == Double.MAX_VALUE ? 0 : face;
    }
}
