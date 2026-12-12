package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.Gait;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.NavShape;
import com.ikalagaming.factory.world.SizeClass;

import lombok.NonNull;

import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Makes the moves out of a place for a movement profile: the edges of the level 0 graph. See the
 * Navigation design doc, "Moves".
 *
 * <ul>
 *   <li><b>Walk</b> to any of the 8 neighbors, up or down at most a step, or up stairs whose rise
 *       from the side walked onto is at most a step. A diagonal needs both side columns clear, so
 *       it never cuts a corner.
 *   <li><b>Jump up</b> onto a ledge in the 4 straight directions, up to the profile's jump height,
 *       with room above the start.
 *   <li><b>Gap:</b> where the neighbor has no floor to walk to, jump in the 4 straight directions
 *       across up to the profile's gap to the first floor no higher than the start and at most a
 *       safe drop lower, with room for the jump's arc over every column on the way.
 *   <li><b>Drop</b> off an edge in any of the 8 directions to the first floor below, as long as the
 *       fall is at most the profile's highest drop.
 * </ul>
 *
 * <p>A climber also holds onto climbable faces, such as ladders, at clinging places, where it walks
 * and drops off but doesn't jump:
 *
 * <ul>
 *   <li><b>Climb up</b> from a cell with a climbable face to the clinging place above, or from the
 *       top one out onto a floor beside it, in the 4 straight directions, at most a step above the
 *       ladder's top.
 *   <li><b>Climb down</b> to the clinging place below, or off the bottom onto the floor under it.
 *   <li><b>Climb on</b> in the 4 straight directions, from a place beside a ladder onto the highest
 *       clinging place within a block and a step below the feet: over the top or from the side, or
 *       from one ladder to the next.
 * </ul>
 *
 * <p>Special moves come from a profile's abilities, and are links between groups unless every
 * profile of the class makes them:
 *
 * <ul>
 *   <li><b>Leap</b> in the 4 straight directions, to each standing place up to the profile's leap
 *       away that its arc reaches, from the leap height above the start down to a safe drop below
 *       it, where the arc clears everything in between.
 *   <li><b>Glide</b> off an edge in the 4 straight directions, along a line that sinks a block for
 *       every glide ratio's worth of blocks across, onto each floor at most a block under the line
 *       before something blocks it, at most {@link #GLIDE_BLOCKS} across.
 *   <li><b>Blink</b> to every standing place within the profile's teleport, straight out in the 8
 *       directions or straight up or down, through anything in between.
 * </ul>
 *
 * <p>A generator {@link #forSearch for a search} also follows the profile's rules for doors and
 * harmful places: going into a closed door from outside one is only for profiles that open doors,
 * and costs {@link #DOOR_COST} more; going into a harmful place from outside one costs the
 * profile's harmful cost more, or isn't made for one that refuses. Building groups uses every move.
 */
public final class MoveGenerator {

    /** The highest ledge walking climbs, in grid steps, as the movement code steps. */
    public static final int STEP =
            (int) (PlayerSimulation.STEP_HEIGHT * BlockShape.CELL / Fixed.ONE);

    /** The 8 directions, straight ones first, as x and z. */
    private static final int[][] DIRECTIONS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    /** What opening a door on the way costs, in milliseconds. */
    public static final int DOOR_COST = 500;

    /** The highest wall a climber goes up in one move, in blocks. */
    public static final int WALL_BLOCKS = 16;

    /** The farthest a glide goes across, in blocks, and the farthest it sinks. */
    public static final int GLIDE_BLOCKS = 16;

    /** Frames a leap takes to get up to speed: closing a quarter of the gap a frame. */
    private static final double LEAP_RAMP_FRAMES =
            MovementProfile.LEAP_RAMP * 1000 / Frames.FRAME_MILLIS;

    /** Meters in a {@link Fixed} unit. */
    private static final double UNIT_METERS = 1.0 / Fixed.ONE;

    /** How many of {@link #DIRECTIONS} are straight. */
    private static final int STRAIGHT = 4;

    /** A grid step in meters. */
    private static final double STEP_METERS = 1.0 / BlockShape.CELL;

    /** The world. */
    private final NavView view;

    /** How the body moves. */
    private final MovementProfile profile;

    /** The body's class. */
    private final SizeClass size;

    /** The highest ledge it jumps onto, in grid steps. */
    private final int jump;

    /** The highest drop that doesn't hurt, in grid steps. */
    private final int safeDrop;

    /** The highest drop it takes, in grid steps. */
    private final int maxDrop;

    /** What walking one block straight costs. */
    private final int straightCost;

    /** What walking one block diagonally costs. */
    private final int diagonalCost;

    /** Whether it climbs climbable faces. */
    private final boolean climbs;

    /** Whether it climbs any solid wall. */
    private final boolean clings;

    /** Whether it flies. */
    private final boolean flies;

    /** Whether it swims. */
    private final boolean swims;

    /** The leaves it moves in: {@link NavView#AIR_LEAVES} and {@link NavView#WATER_LEAVES} bits. */
    private final int leaves;

    /** The six faces of a cube, as x, y and z steps out of it. */
    private static final int[][] FACES = {
        {-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}
    };

    /**
     * What walking the bottom under water costs a swimmer, as a fraction of swimming the same way:
     * the numerator.
     */
    static final int BOTTOM_NUMERATOR = 3;

    /** The fraction's denominator. */
    static final int BOTTOM_DENOMINATOR = 2;

    /** How far up from a water leaf's top the water's surface is looked for. */
    private static final int MAX_SURFACE = 4;

    /** The faces a take-off leaves a standing place by: up and the four sides. */
    private static final int[][] TAKE_OFF_FACES = {
        {0, 1, 0}, {-1, 0, 0}, {1, 0, 0}, {0, 0, -1}, {0, 0, 1}
    };

    /** The longest leap, in blocks; 0 for one that doesn't leap. */
    private final int leap;

    /** How high a leap rises, in grid steps. */
    private final int leapRise;

    /** The upward speed a leap starts with, in {@link Fixed} units per frame. */
    private final long leapJump;

    /** The fastest a leap goes across, in meters per frame. */
    private final double leapPerFrame;

    /** How far a glide goes across for each block it sinks, in sixteenths; 0 for none. */
    private final int glide;

    /** How fast a glide goes across, in meters per frame. */
    private final double glidePerFrame;

    /** How fast a glide sinks at most, in {@link Fixed} units per frame. */
    private final long glideSink;

    /** How far a blink goes, in whole blocks; 0 for one that doesn't blink. */
    private final int blink;

    /** What a blink costs, in milliseconds. */
    private final int blinkCost;

    /** Half the class's box's width, in blocks. */
    private final double halfWidth;

    /** Whether moves follow the profile's rules for doors and harmful places. */
    private final boolean search;

    /** What going into a harmful place costs on top, possibly infinite. */
    private final double harmfulCost;

    /**
     * A generator.
     *
     * @param view The world.
     * @param profile How the body moves.
     */
    public MoveGenerator(@NonNull NavView view, @NonNull MovementProfile profile) {
        this(view, profile, false);
    }

    /**
     * A generator for a search, following the profile's rules for doors and harmful places.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @return The generator.
     */
    public static MoveGenerator forSearch(@NonNull NavView view, @NonNull MovementProfile profile) {
        return new MoveGenerator(view, profile, true);
    }

    /**
     * A generator.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param search Whether to follow the profile's rules for doors and harmful places.
     */
    private MoveGenerator(NavView view, MovementProfile profile, boolean search) {
        this.search = search;
        harmfulCost = profile.harmfulMillis();
        this.view = view;
        this.profile = profile;
        size = profile.size();
        final Reach reach = Reach.of(profile);
        jump = reach.jump();
        safeDrop = reach.safeDrop();
        maxDrop = reach.maxDrop();
        straightCost = millis(profile.walkMillis(1));
        diagonalCost = millis(profile.walkMillis(Math.sqrt(2)));
        climbs = reach.climbs();
        clings = reach.clings();
        flies = reach.fly();
        swims = reach.swim();
        leaves = reach.leaves();
        leap = reach.leap();
        leapRise = reach.leapHeight();
        leapJump = profile.leapJumpSpeed();
        leapPerFrame = profile.leapSpeed() * Frames.FRAME_MILLIS / 1000;
        glide = reach.glide();
        glidePerFrame = profile.specials().glideSpeed() * Frames.FRAME_MILLIS / 1000;
        glideSink = Meters.perFrame(profile.specials().glideSink());
        blink = reach.blink();
        blinkCost = blink > 0 ? millis(profile.teleportMillis()) : 0;
        halfWidth = (double) size.width() / BlockShape.CELL / 2;
    }

    /**
     * A time as a cost: whole milliseconds, at least 1.
     *
     * @param millis The time.
     * @return The cost.
     */
    private static int millis(double millis) {
        return (int) Math.max(1, Math.round(millis));
    }

    /**
     * What walking a block straight costs, for estimates.
     *
     * @return The cost, in milliseconds.
     */
    public int straightCost() {
        return straightCost;
    }

    /**
     * Make the moves out of a place.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param out Gets each move.
     */
    public void moves(int x, int y, int z, @NonNull Consumer<Move> out) {
        if (profile.leavesFluid()) {
            filtered(x, y, z, out);
            return;
        }
        // Kept to the water, as movement keeps it
        filtered(
                x,
                y,
                z,
                move -> {
                    if (inWater(move)) {
                        out.accept(move);
                    }
                });
    }

    /**
     * Make the moves out of a place, following the profile's rules for doors and harm in a search.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param out Gets each move.
     */
    private void filtered(int x, int y, int z, Consumer<Move> out) {
        if (!search) {
            allMoves(x, y, z, out);
            return;
        }
        final int from = view.marks(size, x, y, z);
        allMoves(
                x,
                y,
                z,
                move -> {
                    final int into = view.marks(size, move.x(), move.y(), move.z());
                    final int entered = ChunkGroups.entered(from, into);
                    if (entered == 0) {
                        out.accept(move);
                        return;
                    }
                    double extra = 0;
                    if ((entered & NavView.MARK_DOOR) != 0 && (into & NavView.MARK_CLOSED) != 0) {
                        if (!profile.opensDoors()) {
                            return;
                        }
                        extra += DOOR_COST;
                    }
                    if ((entered & NavView.MARK_HARMFUL) != 0) {
                        extra += harmfulCost;
                    }
                    if (Double.isInfinite(extra)) {
                        return;
                    }
                    out.accept(move.withCost(move.cost() + (int) Math.round(extra)));
                });
    }

    /**
     * Whether a move ends with the body all in water: in a water leaf, or at a standing place whose
     * cells from the feet to the top of the body are fluid.
     *
     * @param move The move.
     * @return True if it does.
     */
    private boolean inWater(Move move) {
        if (view.leaf(size, NavView.WATER_LEAVES, move.x(), move.y(), move.z()) >= 0) {
            return true;
        }
        final int top = Math.floorDiv(move.feet() + size.height() - 1, BlockShape.CELL);
        for (int y = Math.floorDiv(move.feet(), BlockShape.CELL); y <= top; ++y) {
            if (!view.fluid(move.x(), y, move.z())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Make every move out of a place, whatever the profile's rules for doors and harm.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param out Gets each move.
     */
    private void allMoves(int x, int y, int z, Consumer<Move> out) {
        final boolean standing = view.fits(size, x, y, z);
        if (!standing && leaves != 0 && view.corner(size, leaves, x, y, z)) {
            inLeaf(x, y, z, out);
            return;
        }
        if (!standing && !(climbs && view.clings(size, x, y, z))) {
            return;
        }
        final int h0 = view.heldFeet(x, y, z);
        // Under water to two thirds of its height, a body swims or sinks: it can't jump
        final boolean jumps = standing && !view.under(size, x, h0, z);
        for (int d = 0; d < DIRECTIONS.length; ++d) {
            final int dx = DIRECTIONS[d][0];
            final int dz = DIRECTIONS[d][1];
            final boolean straight = d < STRAIGHT;
            final boolean walked = stepTo(x, y, z, h0, dx, dz, straight, jumps, out);
            if (walked) {
                continue;
            }
            // Nothing to walk to: off the edge, or across, or both
            if (!view.clear(size, x + dx, z + dz, h0, h0 + size.height())) {
                continue;
            }
            if (straight && jumps) {
                gap(x, y, z, h0, dx, dz, out);
            }
            drop(x, y, z, h0, dx, dz, straight, out);
            if (straight && jumps && glide > 0) {
                glide(x, y, z, h0, dx, dz, out);
            }
        }
        if (jumps && leap > 0) {
            for (int d = 0; d < STRAIGHT; ++d) {
                leap(x, y, z, h0, DIRECTIONS[d][0], DIRECTIONS[d][1], out);
            }
        }
        if (standing && blink > 0) {
            blink(x, y, z, h0, out);
        }
        if (climbs) {
            climb(x, y, z, h0, standing, out);
        }
        if (flies && standing) {
            takeOff(x, y, z, h0, NavView.AIR_LEAVES, out);
        }
        if (swims && standing) {
            takeOff(x, y, z, h0, NavView.WATER_LEAVES, out);
            swimIn(x, y, z, h0, out);
        }
        if (clings && standing) {
            for (int d = 0; d < STRAIGHT; ++d) {
                wallUp(x, y, z, h0, DIRECTIONS[d][0], DIRECTIONS[d][1], out);
                wallDown(x, y, z, h0, DIRECTIONS[d][0], DIRECTIONS[d][1], out);
            }
        }
    }

    /**
     * Make the moves out of a leaf: to each leaf of the same kind and standing place across its
     * faces, by the straight line between their middles; and out of water, up onto the banks around
     * it.
     *
     * @param x The leaf's lowest x.
     * @param y Its lowest y.
     * @param z Its lowest z.
     * @param out Gets each move.
     */
    private void inLeaf(int x, int y, int z, Consumer<Move> out) {
        final boolean water = view.isWater(x, y, z);
        final int kind = water ? NavView.WATER_LEAVES : NavView.AIR_LEAVES;
        final Move.Kind across = water ? Move.Kind.SWIM : Move.Kind.FLY;
        final Move.Kind out0 = water ? Move.Kind.SWIM_OUT : Move.Kind.LAND;
        final int side = view.leafSide(size, kind, x, y, z);
        final Move here = new Move(Move.Kind.START, x, y, z, y * BlockShape.CELL, 0, side);
        final double mx = here.middleX();
        final double my = here.middleFeet();
        final double mz = here.middleZ();
        // A leaf touches at most side * side cells across a face; skip ones already made
        final long[] made = new long[FACES.length * side * side];
        int count = 0;
        for (int[] face : FACES) {
            for (int u = 0; u < side; ++u) {
                for (int v = 0; v < side; ++v) {
                    final int nx = face[0] != 0 ? (face[0] < 0 ? x - 1 : x + side) : x + u;
                    final int ny =
                            face[1] != 0
                                    ? (face[1] < 0 ? y - 1 : y + side)
                                    : y + (face[0] != 0 ? u : v);
                    final int nz = face[2] != 0 ? (face[2] < 0 ? z - 1 : z + side) : z + v;
                    final long leaf = view.leaf(size, kind, nx, ny, nz);
                    final long place;
                    final Move.Kind made0;
                    if (leaf >= 0) {
                        place = leaf;
                        made0 = across;
                    } else if (view.fits(size, nx, ny, nz)) {
                        place = NavView.pack(nx, ny, nz);
                        made0 = out0;
                    } else {
                        continue;
                    }
                    if (contains(made, count, place)) {
                        continue;
                    }
                    made[count++] = place;
                    out.accept(toward(made0, place, mx, my, mz));
                }
            }
        }
        if (water) {
            climbOut(x, y, z, side, mx, my, mz, out);
        }
    }

    /**
     * Make the climbs out of a water leaf onto the banks beside its top layer: a swimmer rises
     * along the bank while its feet are in the water and jumps as they leave it, so it reaches a
     * floor up to a jump above the water's surface.
     *
     * @param x The leaf's lowest x.
     * @param y Its lowest y.
     * @param z Its lowest z.
     * @param side The leaf's side.
     * @param mx The leaf's middle x, in blocks.
     * @param my The leaf's middle feet, in blocks.
     * @param mz The leaf's middle z, in blocks.
     * @param out Gets each move.
     */
    @SuppressWarnings("java:S107") // A leaf, its middle and where moves go
    private void climbOut(
            int x, int y, int z, int side, double mx, double my, double mz, Consumer<Move> out) {
        final int top = y + side - 1;
        for (int u = 0; u < side; ++u) {
            for (int v = 0; v < side; ++v) {
                final int cx = x + u;
                final int cz = z + v;
                // The water's surface over this column
                int surface = top + 1;
                while (surface < top + 1 + MAX_SURFACE && view.fluid(cx, surface, cz)) {
                    ++surface;
                }
                final int reach = surface * BlockShape.CELL + jump;
                for (int d = 0; d < STRAIGHT; ++d) {
                    final int nx = cx + DIRECTIONS[d][0];
                    final int nz = cz + DIRECTIONS[d][1];
                    if (nx >= x && nx < x + side && nz >= z && nz < z + side) {
                        continue;
                    }
                    for (int ny = Math.floorDiv(reach, BlockShape.CELL); ny > top; --ny) {
                        if (!view.fits(size, nx, ny, nz)) {
                            continue;
                        }
                        final int feet = view.feet(nx, ny, nz);
                        if (feet <= reach
                                && view.clear(
                                        size,
                                        cx,
                                        cz,
                                        top * BlockShape.CELL,
                                        feet + size.height())) {
                            out.accept(
                                    toward(
                                            Move.Kind.SWIM_OUT,
                                            NavView.pack(nx, ny, nz),
                                            mx,
                                            my,
                                            mz));
                        }
                        break;
                    }
                }
            }
        }
    }

    /**
     * Make the swims in off a bank: walking off the edge beside a standing place and falling into
     * the first water leaf below.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param out Gets each move.
     */
    private void swimIn(int x, int y, int z, int h0, Consumer<Move> out) {
        final double mx = x + 0.5;
        final double my = (double) h0 / BlockShape.CELL;
        final double mz = z + 0.5;
        for (int d = 0; d < STRAIGHT; ++d) {
            final int nx = x + DIRECTIONS[d][0];
            final int nz = z + DIRECTIONS[d][1];
            if (view.leaf(size, NavView.WATER_LEAVES, nx, y, nz) >= 0
                    || view.fits(size, nx, y, nz)) {
                // Straight in at the feet, made as a take-off, or a walk
                continue;
            }
            final int lowest =
                    y - Math.ceilDiv(Math.max(maxDrop, BlockShape.CELL), BlockShape.CELL);
            for (int ny = y - 1; ny >= lowest; --ny) {
                if (view.fits(size, nx, ny, nz)) {
                    break;
                }
                final long leaf = view.leaf(size, NavView.WATER_LEAVES, nx, ny, nz);
                if (leaf < 0) {
                    continue;
                }
                if (view.clear(size, nx, nz, ny * BlockShape.CELL, h0 + size.height())) {
                    out.accept(toward(Move.Kind.SWIM_IN, leaf, mx, my, mz));
                }
                break;
            }
        }
    }

    /**
     * Make the moves from a standing place into the leaf of a kind above it or beside it: taking
     * off into air, or swimming up or across into water.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param kind {@link NavView#AIR_LEAVES} or {@link NavView#WATER_LEAVES}.
     * @param out Gets each move.
     */
    private void takeOff(int x, int y, int z, int h0, int kind, Consumer<Move> out) {
        final Move.Kind made =
                kind == NavView.WATER_LEAVES ? Move.Kind.SWIM_IN : Move.Kind.TAKE_OFF;
        final double mx = x + 0.5;
        final double my = (double) h0 / BlockShape.CELL;
        final double mz = z + 0.5;
        for (int[] face : TAKE_OFF_FACES) {
            final int nx = x + face[0];
            final int ny = y + face[1];
            final int nz = z + face[2];
            final long leaf = view.leaf(size, kind, nx, ny, nz);
            if (leaf < 0) {
                continue;
            }
            // The box rises or moves across from the feet without touching anything
            final boolean clear =
                    face[1] > 0
                            ? view.clear(size, x, z, h0, ny * BlockShape.CELL + size.height())
                            : view.clear(size, nx, nz, h0, h0 + size.height());
            if (clear) {
                out.accept(toward(made, leaf, mx, my, mz));
            }
        }
    }

    /**
     * A flying or swimming move to a place, costed by the straight line from a point to the place's
     * middle at the flying or swimming speed: a leaf's middle, or a standing place's feet in the
     * middle of its cell.
     *
     * @param kind The kind of move.
     * @param place The packed place.
     * @param fromX The point's x, in blocks.
     * @param fromY The point's y.
     * @param fromZ The point's z.
     * @return The move.
     */
    private Move toward(Move.Kind kind, long place, double fromX, double fromY, double fromZ) {
        final int px = NavView.unpackX(place);
        final int py = NavView.unpackY(place);
        final int pz = NavView.unpackZ(place);
        final boolean landing = kind == Move.Kind.LAND || kind == Move.Kind.SWIM_OUT;
        final Move to =
                new Move(
                        kind,
                        px,
                        py,
                        pz,
                        landing ? view.feet(px, py, pz) : py * BlockShape.CELL,
                        0,
                        landing ? 1 : view.leafSide(size, leaves, px, py, pz));
        final double dx = to.middleX() - fromX;
        final double dy = to.middleFeet() - fromY;
        final double dz = to.middleZ() - fromZ;
        final double meters = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return to.withCost(
                millis(kind.swims() ? profile.swimMillis(meters) : profile.flyMillis(meters)));
    }

    /**
     * Whether the first entries of an array hold a value.
     *
     * @param values The array.
     * @param count How many entries are used.
     * @param value The value.
     * @return True if one of them is it.
     */
    private static boolean contains(long[] values, int count, long value) {
        for (int i = 0; i < count; ++i) {
            if (values[i] == value) {
                return true;
            }
        }
        return false;
    }

    /**
     * Make the climb up a wall beside a standing place, if there is one higher than a jump: up the
     * wall to the first floor on top, at most {@link #WALL_BLOCKS} up. The wall must be solid and
     * holdable from the feet to the top, and the climber's own column open the whole way.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param out Gets the move.
     */
    private void wallUp(int x, int y, int z, int h0, int dx, int dz, Consumer<Move> out) {
        final int nx = x + dx;
        final int nz = z + dz;
        if (view.clear(size, nx, nz, h0, h0 + size.height())) {
            // No wall here: walking, jumping and dropping cover it
            return;
        }
        for (int ny = y + 1; ny <= y + WALL_BLOCKS; ++ny) {
            final NavCell below = view.cell(nx, ny - 1, nz);
            if (below.kind() == BlockShape.Kind.OPEN || !below.holdable()) {
                // A hole or a slick block in the wall: nothing to hold on to
                return;
            }
            if (view.fits(size, nx, ny, nz)) {
                final int h1 = view.feet(nx, ny, nz);
                if (h1 - h0 <= jump
                        || !view.clear(size, x, z, h0, h1 + size.height())
                        || !view.clear(size, nx, nz, h1, h1 + size.height())) {
                    return;
                }
                out.accept(
                        new Move(
                                Move.Kind.WALL_UP,
                                nx,
                                ny,
                                nz,
                                h1,
                                climbCost(h1 - h0) + straightCost));
                return;
            }
            if (!view.clear(size, x, z, h0, (ny + 1) * BlockShape.CELL + size.height())) {
                return;
            }
        }
    }

    /**
     * Make the climbing moves out of a place.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param standing Whether it is a standing place, not a clinging one.
     * @param out Gets each move.
     */
    private void climb(int x, int y, int z, int h0, boolean standing, Consumer<Move> out) {
        if (view.cell(x, y, z).climbFaces() != 0) {
            climbUp(x, y, z, h0, out);
            if (!standing) {
                climbDown(x, y, z, h0, out);
            }
        }
        for (int d = 0; d < STRAIGHT; ++d) {
            climbOn(x, y, z, h0, standing, DIRECTIONS[d][0], DIRECTIONS[d][1], out);
        }
    }

    /**
     * Make the move up a climbable face: to the clinging place above, or at the top, out onto a
     * floor beside it.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param out Gets each move.
     */
    private void climbUp(int x, int y, int z, int h0, Consumer<Move> out) {
        final int top = (y + 1) * BlockShape.CELL;
        if (view.cell(x, y + 1, z).climbFaces() != 0) {
            if (view.clings(size, x, y + 1, z)) {
                out.accept(new Move(Move.Kind.CLIMB_UP, x, y + 1, z, top, climbCost(top - h0)));
            }
            return;
        }
        // Over the top: the feet rise out of the ladder's cell, then step off onto a floor beside
        for (int d = 0; d < STRAIGHT; ++d) {
            final int nx = x + DIRECTIONS[d][0];
            final int nz = z + DIRECTIONS[d][1];
            if (!view.fits(size, nx, y + 1, nz)) {
                continue;
            }
            final int h1 = view.feet(nx, y + 1, nz);
            if (h1 - top > STEP
                    || !view.clear(size, x, z, h0, h1 + size.height())
                    || !view.clear(size, nx, nz, h1, h1 + size.height())) {
                continue;
            }
            out.accept(
                    new Move(
                            Move.Kind.CLIMB_UP,
                            nx,
                            y + 1,
                            nz,
                            h1,
                            climbCost(h1 - h0) + straightCost));
        }
    }

    /**
     * Make the move down a climbable face from a clinging place: to the clinging place below, or
     * off the bottom onto the floor under it.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param out Gets each move.
     */
    private void climbDown(int x, int y, int z, int h0, Consumer<Move> out) {
        if (view.clings(size, x, y - 1, z)) {
            final int h1 = (y - 1) * BlockShape.CELL;
            out.accept(new Move(Move.Kind.CLIMB_DOWN, x, y - 1, z, h1, climbCost(h0 - h1)));
            return;
        }
        if (view.fits(size, x, y - 1, z)) {
            final int h1 = view.feet(x, y - 1, z);
            out.accept(new Move(Move.Kind.CLIMB_DOWN, x, y - 1, z, h1, climbCost(h0 - h1)));
        }
    }

    /**
     * Make the move onto a climbable face beside a place, if there is one: the highest clinging
     * place in the next column at most a block and a step below the feet, and no higher than them.
     * From a clinging place, only across to the one beside it.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param standing Whether it is a standing place.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param out Gets the move.
     */
    private void climbOn(
            int x, int y, int z, int h0, boolean standing, int dx, int dz, Consumer<Move> out) {
        final int nx = x + dx;
        final int nz = z + dz;
        final int highest = Math.floorDiv(h0, BlockShape.CELL);
        final int lowest =
                standing ? Math.floorDiv(h0 - BlockShape.CELL - STEP, BlockShape.CELL) : y;
        for (int ny = highest; ny >= lowest; --ny) {
            final int h1 = ny * BlockShape.CELL;
            if (h1 > h0 || h0 - h1 > BlockShape.CELL + STEP) {
                continue;
            }
            if (view.clings(size, nx, ny, nz)) {
                if (view.clear(size, x, z, h0, h0 + size.height())
                        && view.clear(size, nx, nz, h1, h0 + size.height())) {
                    out.accept(
                            new Move(
                                    Move.Kind.CLIMB_ON,
                                    nx,
                                    ny,
                                    nz,
                                    h1,
                                    straightCost + climbCost(h0 - h1)));
                }
                return;
            }
        }
    }

    /**
     * What climbing up or sliding down a height costs.
     *
     * @param steps The height, in grid steps.
     * @return The cost, in milliseconds.
     */
    private int climbCost(int steps) {
        return millis(profile.climbMillis(Math.max(0, steps) * STEP_METERS));
    }

    /**
     * Make the climb down a wall off the edge of a standing place, if the floor below is further
     * than a safe drop: off the edge and down the face under the place to the first floor, at most
     * {@link #WALL_BLOCKS} down. The face must be solid and holdable the whole way.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param out Gets the move.
     */
    private void wallDown(int x, int y, int z, int h0, int dx, int dz, Consumer<Move> out) {
        final int nx = x + dx;
        final int nz = z + dz;
        if (!view.clear(size, nx, nz, h0, h0 + size.height())) {
            return;
        }
        // The face under the feet starts with the block the place stands on
        final int under = Math.floorDiv(h0 - 1, BlockShape.CELL);
        for (int ny = under; ny >= y - WALL_BLOCKS; --ny) {
            final NavCell face = view.cell(x, ny, z);
            if (face.kind() == BlockShape.Kind.OPEN || !face.holdable()) {
                return;
            }
            if (view.fits(size, nx, ny, nz)) {
                final int h1 = view.feet(nx, ny, nz);
                if (h0 - h1 <= safeDrop || !view.clear(size, nx, nz, h1, h0 + size.height())) {
                    return;
                }
                out.accept(
                        new Move(
                                Move.Kind.WALL_DOWN,
                                nx,
                                ny,
                                nz,
                                h1,
                                straightCost + climbCost(h0 - h1)));
                return;
            }
            if (!view.clear(
                    size, nx, nz, ny * BlockShape.CELL, ny * BlockShape.CELL + BlockShape.CELL)) {
                return;
            }
        }
    }

    /**
     * Make the walks and jumps up to a neighbor.
     *
     * @param x The start's x.
     * @param y The start's y.
     * @param z The start's z.
     * @param h0 The start's feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param straight Whether the direction is straight.
     * @param standing Whether the start is a standing place, so it may jump; a clinging body walks
     *     off but doesn't jump.
     * @param out Gets each move.
     * @return Whether a walk was made, so there is no edge to drop or jump from.
     */
    @SuppressWarnings("java:S107") // A place, a direction and what the start allows
    private boolean stepTo(
            int x,
            int y,
            int z,
            int h0,
            int dx,
            int dz,
            boolean straight,
            boolean standing,
            Consumer<Move> out) {
        final int nx = x + dx;
        final int nz = z + dz;
        final int highest = y + Math.ceilDiv(Math.max(jump, BlockShape.CELL), BlockShape.CELL);
        boolean walked = false;
        for (int ny = highest; ny >= y - 1; --ny) {
            if (!view.fits(size, nx, ny, nz)) {
                continue;
            }
            final int h1 = view.feet(nx, ny, nz);
            final int rise = h1 - h0;
            if (rise < -STEP) {
                continue;
            }
            final int top = Math.max(h0, h1) + size.height();
            if (rise <= STEP || climbsStairs(nx, ny, nz, h0, h1, dx, dz)) {
                if (view.clear(size, x, z, h0, top)
                        && view.clear(size, nx, nz, h1, top)
                        && (straight || sidesClear(x, z, dx, dz, Math.max(h0, h1)))) {
                    out.accept(
                            new Move(
                                    Move.Kind.WALK,
                                    nx,
                                    ny,
                                    nz,
                                    h1,
                                    walkCost(x, h0, z, nx, h1, nz, straight)));
                    walked = true;
                }
            } else if (standing && straight && rise <= jump && view.clear(size, x, z, h0, top)) {
                final double air = profile.airMillis(rise * STEP_METERS);
                out.accept(
                        new Move(
                                Move.Kind.JUMP_UP,
                                nx,
                                ny,
                                nz,
                                h1,
                                millis(Math.max(straightCost, air))));
            }
        }
        return walked;
    }

    /**
     * What a walk costs: on land the walking time; with the feet in water at either end, wading at
     * a fraction of the walking speed; under water at either end, swimming, or for one that doesn't
     * swim, wading along the bottom.
     *
     * @param x The start's x.
     * @param h0 The start's feet.
     * @param z The start's z.
     * @param nx The end's x.
     * @param h1 The end's feet.
     * @param nz The end's z.
     * @param straight Whether it is straight.
     * @return The cost.
     */
    @SuppressWarnings("java:S107") // Two ends and the direction
    private int walkCost(int x, int h0, int z, int nx, int h1, int nz, boolean straight) {
        final int land = straight ? straightCost : diagonalCost;
        final boolean under = view.under(size, x, h0, z) || view.under(size, nx, h1, nz);
        if (under && swims) {
            // Dearer than swimming, so a swimmer keeps off the bottom where it can
            return millis(
                    profile.swimMillis(straight ? 1 : Math.sqrt(2))
                            * BOTTOM_NUMERATOR
                            / BOTTOM_DENOMINATOR);
        }
        final boolean wet =
                under
                        || view.fluid(x, Math.floorDiv(h0, BlockShape.CELL), z)
                        || view.fluid(nx, Math.floorDiv(h1, BlockShape.CELL), nz);
        return wet ? land * PlayerSimulation.WADE_DIVISOR : land;
    }

    /**
     * Whether a walker gets up onto a neighbor's floor by steps no higher than {@link #STEP}, as on
     * stairs: the floor is on a shaped block that starts no higher than the walker's feet, and
     * rises at most a step at a time from the side walked onto.
     *
     * @param nx The neighbor's x.
     * @param ny The neighbor's y.
     * @param nz The neighbor's z.
     * @param h0 The walker's feet.
     * @param h1 The neighbor's floor.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @return True if it walks up.
     */
    private boolean climbsStairs(int nx, int ny, int nz, int h0, int h1, int dx, int dz) {
        // The block the floor is on: the cell below for a floor at its bottom, else its own
        final int supportY = h1 % BlockShape.CELL == 0 ? ny - 1 : ny;
        final NavCell support = view.cell(nx, supportY, nz);
        if (support.kind() != BlockShape.Kind.SHAPED) {
            return false;
        }
        if (supportY * BlockShape.CELL + support.nav().bottom() > h0) {
            return false;
        }
        final NavShape nav = support.nav();
        final boolean xOk = dx == 0 || nav.rise(dx > 0 ? NavShape.WEST : NavShape.EAST) <= STEP;
        final boolean zOk = dz == 0 || nav.rise(dz > 0 ? NavShape.NORTH : NavShape.SOUTH) <= STEP;
        return xOk && zOk;
    }

    /**
     * Whether the two columns beside a diagonal are clear for the body at a height.
     *
     * @param x The start's x.
     * @param z The start's z.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param feet The feet's height.
     * @return True if both are clear.
     */
    private boolean sidesClear(int x, int z, int dx, int dz, int feet) {
        final int top = feet + size.height();
        return view.clear(size, x + dx, z, feet, top) && view.clear(size, x, z + dz, feet, top);
    }

    /**
     * Make a jump across a gap, if there is one to make.
     *
     * @param x The start's x.
     * @param y The start's y.
     * @param z The start's z.
     * @param h0 The start's feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param out Gets the move.
     */
    private void gap(int x, int y, int z, int h0, int dx, int dz, Consumer<Move> out) {
        final int arc = h0 + jump + size.height();
        if (!view.clear(size, x, z, h0, arc) || !view.clear(size, x + dx, z + dz, h0, arc)) {
            return;
        }
        for (int k = 2; k <= profile.gap() + 1; ++k) {
            final int nx = x + k * dx;
            final int nz = z + k * dz;
            for (int ny = y; ny * BlockShape.CELL + BlockShape.CELL > h0 - safeDrop; --ny) {
                if (!view.fits(size, nx, ny, nz)) {
                    continue;
                }
                final int h1 = view.feet(nx, ny, nz);
                if (h1 > h0 || h1 < h0 - safeDrop || !view.clear(size, nx, nz, h1, arc)) {
                    continue;
                }
                final double air = profile.airMillis((h1 - h0) * STEP_METERS);
                out.accept(
                        new Move(
                                Move.Kind.GAP,
                                nx,
                                ny,
                                nz,
                                h1,
                                millis(Math.max(profile.walkMillis(k), air))));
                return;
            }
            if (!view.clear(size, nx, nz, h0, arc)) {
                return;
            }
        }
    }

    /**
     * Make a drop off an edge, if the first floor below is near enough.
     *
     * @param x The start's x.
     * @param y The start's y.
     * @param z The start's z.
     * @param h0 The start's feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param straight Whether the direction is straight.
     * @param out Gets the move.
     */
    private void drop(
            int x, int y, int z, int h0, int dx, int dz, boolean straight, Consumer<Move> out) {
        if (!straight && !sidesClear(x, z, dx, dz, h0)) {
            return;
        }
        final int nx = x + dx;
        final int nz = z + dz;
        final int lowest = Math.floorDiv(h0 - maxDrop, BlockShape.CELL) - 1;
        for (int ny = y; ny >= lowest; --ny) {
            if (view.fits(size, nx, ny, nz)) {
                final int h1 = view.feet(nx, ny, nz);
                final int fall = h0 - h1;
                if (fall <= STEP
                        || fall > maxDrop
                        || !view.clear(size, nx, nz, h1, h0 + size.height())) {
                    return;
                }
                final double meters = fall * STEP_METERS;
                final double hurt = Math.max(0, meters - profile.safeDrop()) * profile.hurtCost();
                final double walk = straight ? straightCost : diagonalCost;
                out.accept(
                        new Move(
                                Move.Kind.DROP,
                                nx,
                                ny,
                                nz,
                                h1,
                                millis(walk + MovementProfile.fallMillis(meters) + hurt)));
                return;
            }
            if (!view.clear(
                    size, nx, nz, ny * BlockShape.CELL, ny * BlockShape.CELL + BlockShape.CELL)) {
                return;
            }
        }
    }

    /**
     * Make the leaps out of a standing place one way: to each standing place in the columns up to
     * the leap's length away, from the leap's rise above the feet down to a safe drop below them,
     * that the leap reaches with its arc clear. A place in the next column that a walk or jump up
     * reaches is left to them.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param out Gets each move.
     */
    private void leap(int x, int y, int z, int h0, int dx, int dz, Consumer<Move> out) {
        final int top = Math.floorDiv(h0 + leapRise, BlockShape.CELL);
        final int bottom = Math.floorDiv(h0 - safeDrop, BlockShape.CELL) - 1;
        for (int k = 1; k <= leap; ++k) {
            final int nx = x + k * dx;
            final int nz = z + k * dz;
            for (int ny = top; ny >= bottom; --ny) {
                if (!view.fits(size, nx, ny, nz)) {
                    continue;
                }
                final int h1 = view.feet(nx, ny, nz);
                if (h1 > h0 + leapRise || h1 < h0 - safeDrop || k == 1 && h1 - h0 <= jump) {
                    continue;
                }
                final int frames = leapFrames(x, z, h0, dx, dz, k, h1);
                if (frames > 0) {
                    out.accept(
                            new Move(
                                    Move.Kind.LEAP,
                                    nx,
                                    ny,
                                    nz,
                                    h1,
                                    frames * Frames.FRAME_MILLIS,
                                    1,
                                    leapRise));
                }
            }
        }
    }

    /**
     * Whether a leap reaches a floor some columns out, and how long it takes: the jump comes down
     * to the floor's height after some frames, which must leave time to get across at no more than
     * the leap speed, taking off a little short of the middle of the cell and getting up to speed
     * first. The arc, stepped frame by frame as movement steps it, must clear every column it
     * passes over.
     *
     * @param x The start's x.
     * @param z The start's z.
     * @param h0 The start's feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param k How many columns out it lands.
     * @param h1 The floor it lands on.
     * @return The frames in the air, or 0 if it doesn't reach.
     */
    @SuppressWarnings("java:S107") // A start, a direction and a landing
    private int leapFrames(int x, int z, int h0, int dx, int dz, int k, int h1) {
        final long rise = (long) (h1 - h0) * Fixed.GRID;
        final int frames = Gait.airFrames(leapJump, rise);
        if (frames <= LEAP_RAMP_FRAMES) {
            return 0;
        }
        final double across = k + MovementProfile.LEAP_TAKEOFF;
        final double perFrame = across / (frames - LEAP_RAMP_FRAMES);
        if (perFrame > leapPerFrame) {
            return 0;
        }
        // Each column's lowest and highest feet while the box is over it, in units above the start
        final long[] low = new long[k + 1];
        final long[] high = new long[k + 1];
        Arrays.fill(low, Long.MAX_VALUE);
        Arrays.fill(high, Long.MIN_VALUE);
        long feet = 0;
        long speed = leapJump;
        mark(low, high, -MovementProfile.LEAP_TAKEOFF, 0);
        for (int frame = 1; frame <= frames; ++frame) {
            speed = Math.max(speed - PlayerSimulation.GRAVITY, -PlayerSimulation.TERMINAL_SPEED);
            feet += speed;
            final double along = Math.min(k, frame * perFrame - MovementProfile.LEAP_TAKEOFF);
            // It comes down on the floor, not through it
            mark(low, high, along, frame == frames ? rise : feet);
        }
        for (int j = 0; j <= k; ++j) {
            if (low[j] > high[j]) {
                continue;
            }
            final int from = h0 + (int) Math.floorDiv(low[j], Fixed.GRID);
            final int to = h0 + (int) Math.ceilDiv(high[j], Fixed.GRID) + size.height();
            if (!view.clear(size, x + j * dx, z + j * dz, from, to)) {
                return 0;
            }
        }
        return frames;
    }

    /**
     * Note the feet at a point along a straight move in the columns whose box the body may overlap
     * there: those within half a block and half the class's width of it.
     *
     * @param low Each column's lowest feet so far.
     * @param high Each column's highest feet so far.
     * @param along How far along the move the body's middle is, in blocks from the start's middle.
     * @param feet The feet, in units.
     */
    private void mark(long[] low, long[] high, double along, long feet) {
        final double reach = 0.5 + halfWidth;
        final int first = Math.max(0, (int) Math.ceil(along - reach));
        final int last = Math.min(low.length - 1, (int) Math.floor(along + reach));
        for (int j = first; j <= last; ++j) {
            low[j] = Math.min(low[j], feet);
            high[j] = Math.max(high[j], feet);
        }
    }

    /**
     * Make the glides off the edge of a standing place one way: walking off with the ability
     * button held, the body goes out at its glide speed and sinks no faster than its glide sink,
     * stepped frame by frame as movement steps it, along a line a block lower for every glide
     * ratio's worth of blocks out. It can stop going out over any column and sink straight down,
     * so it lands on each floor at most a block under the line, two or more columns out, until
     * the line runs into something, goes {@link #GLIDE_BLOCKS} out or sinks as far.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param dx The direction's x.
     * @param dz The direction's z.
     * @param out Gets each move.
     */
    private void glide(int x, int y, int z, int h0, int dx, int dz, Consumer<Move> out) {
        final int columns = GLIDE_BLOCKS + 1;
        final long[] low = new long[columns + 1];
        final long[] high = new long[columns + 1];
        // The feet over each column's middle, and the frame it gets there
        final long[] middle = new long[columns + 1];
        final int[] at = new int[columns + 1];
        Arrays.fill(low, Long.MAX_VALUE);
        Arrays.fill(high, Long.MIN_VALUE);
        Arrays.fill(at, -1);
        // It leaves the floor once its middle is past the edge
        double along = 0.5;
        long feet = 0;
        long speed = 0;
        final long deepest = -(long) GLIDE_BLOCKS * Fixed.ONE;
        int frame = 0;
        mark(low, high, along, 0);
        while (along < columns && feet > deepest) {
            ++frame;
            speed = Math.max(speed - PlayerSimulation.GRAVITY, -glideSink);
            feet += speed;
            final double next = along + glidePerFrame;
            mark(low, high, next, feet);
            final int column = (int) Math.floor(next + 0.5);
            if (column <= columns && at[column] < 0 && next >= column) {
                middle[column] = feet;
                at[column] = frame;
            }
            along = next;
        }
        // A body later off the edge than the line says is a little higher: allow for it above
        final int slack = (int) Math.ceil(halfWidth * BlockShape.CELL * BlockShape.CELL / glide) + 1;
        final int walkOff = straightCost / 2;
        for (int k = 1; k <= columns && at[k] >= 0; ++k) {
            final int cx = x + k * dx;
            final int cz = z + k * dz;
            final int line = h0 + (int) Math.floorDiv(middle[k], Fixed.GRID);
            final int from = h0 + (int) Math.floorDiv(low[k], Fixed.GRID);
            final int to = h0 + (int) Math.ceilDiv(high[k], Fixed.GRID) + size.height() + slack;
            if (k >= 2) {
                // The highest floor under the line within a block, sunk to straight down
                for (int ny = Math.floorDiv(line, BlockShape.CELL);
                        ny >= Math.floorDiv(line - BlockShape.CELL, BlockShape.CELL);
                        --ny) {
                    if (!view.fits(size, cx, ny, cz)) {
                        continue;
                    }
                    final int h1 = view.feet(cx, ny, cz);
                    if (h1 > line || h1 < line - BlockShape.CELL) {
                        continue;
                    }
                    if (view.clear(size, cx, cz, h1, to)) {
                        final double sink =
                                (double) (line - h1) / BlockShape.CELL
                                        / profile.specials().glideSink()
                                        * 1000;
                        out.accept(
                                new Move(
                                        Move.Kind.GLIDE,
                                        cx,
                                        ny,
                                        cz,
                                        h1,
                                        millis(
                                                walkOff
                                                        + at[k] * Frames.FRAME_MILLIS
                                                        + sink),
                                        1,
                                        glide));
                    }
                    break;
                }
            }
            if (!view.clear(size, cx, cz, from, to)
                    || view.fluid(cx, Math.floorDiv(from, BlockShape.CELL), cz)) {
                return;
            }
        }
    }

    /**
     * Make the blinks out of a standing place: to every standing place within the blink's reach,
     * straight up or down, or out in the 8 directions, whatever is in between.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param out Gets each move.
     */
    private void blink(int x, int y, int z, int h0, Consumer<Move> out) {
        blinkColumn(x, y, z, h0, 0, 0, out);
        for (int[] direction : DIRECTIONS) {
            final int dx = direction[0];
            final int dz = direction[1];
            for (int k = 1; k * k * (dx * dx + dz * dz) <= blink * blink; ++k) {
                blinkColumn(x, y, z, h0, k * dx, k * dz, out);
            }
        }
    }

    /**
     * Make the blinks into one column: to each standing place in it within the blink's reach.
     *
     * @param x The start's x.
     * @param y The start's y.
     * @param z The start's z.
     * @param h0 The start's feet.
     * @param ox How far out the column is along x.
     * @param oz How far out the column is along z.
     * @param out Gets each move.
     */
    @SuppressWarnings("java:S107") // A start, a column and where moves go
    private void blinkColumn(int x, int y, int z, int h0, int ox, int oz, Consumer<Move> out) {
        final int flat = ox * ox + oz * oz;
        for (int ny = y + blink; ny >= y - blink; --ny) {
            if (ox == 0 && oz == 0 && ny == y || !view.fits(size, x + ox, ny, z + oz)) {
                continue;
            }
            final int h1 = view.feet(x + ox, ny, z + oz);
            final double up = (double) (h1 - h0) / BlockShape.CELL;
            final double length = Math.sqrt(flat + up * up);
            if (length > blink) {
                continue;
            }
            out.accept(
                    new Move(
                            Move.Kind.BLINK,
                            x + ox,
                            ny,
                            z + oz,
                            h1,
                            blinkCost,
                            1,
                            (int) Math.ceil(length - 1e-9)));
        }
    }
}
