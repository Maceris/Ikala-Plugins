package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.NavShape;
import com.ikalagaming.factory.world.SizeClass;

import lombok.NonNull;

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

    /** The six faces of a cube, as x, y and z steps out of it. */
    private static final int[][] FACES = {
        {-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}
    };

    /** The faces a take-off leaves a standing place by: up and the four sides. */
    private static final int[][] TAKE_OFF_FACES = {
        {0, 1, 0}, {-1, 0, 0}, {1, 0, 0}, {0, 0, -1}, {0, 0, 1}
    };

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
     * Make every move out of a place, whatever the profile's rules for doors and harm.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param out Gets each move.
     */
    private void allMoves(int x, int y, int z, Consumer<Move> out) {
        final boolean standing = view.fits(size, x, y, z);
        if (!standing && flies && view.flies(size, x, y, z)) {
            fly(x, y, z, out);
            return;
        }
        if (!standing && !(climbs && view.clings(size, x, y, z))) {
            return;
        }
        final int h0 = view.heldFeet(x, y, z);
        for (int d = 0; d < DIRECTIONS.length; ++d) {
            final int dx = DIRECTIONS[d][0];
            final int dz = DIRECTIONS[d][1];
            final boolean straight = d < STRAIGHT;
            final boolean walked = stepTo(x, y, z, h0, dx, dz, straight, standing, out);
            if (walked) {
                continue;
            }
            // Nothing to walk to: off the edge, or across, or both
            if (!view.clear(size, x + dx, z + dz, h0, h0 + size.height())) {
                continue;
            }
            if (straight && standing) {
                gap(x, y, z, h0, dx, dz, out);
            }
            drop(x, y, z, h0, dx, dz, straight, out);
        }
        if (climbs) {
            climb(x, y, z, h0, standing, out);
        }
        if (flies && standing) {
            takeOff(x, y, z, h0, out);
        }
        if (clings && standing) {
            for (int d = 0; d < STRAIGHT; ++d) {
                wallUp(x, y, z, h0, DIRECTIONS[d][0], DIRECTIONS[d][1], out);
                wallDown(x, y, z, h0, DIRECTIONS[d][0], DIRECTIONS[d][1], out);
            }
        }
    }

    /**
     * Make the moves out of an air leaf: to each air leaf and standing place across its faces, by
     * the straight line between their middles.
     *
     * @param x The leaf's lowest x.
     * @param y Its lowest y.
     * @param z Its lowest z.
     * @param out Gets each move.
     */
    private void fly(int x, int y, int z, Consumer<Move> out) {
        final int side = view.airSide(size, x, y, z);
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
                    final long leaf = view.airLeaf(size, nx, ny, nz);
                    final long place;
                    final Move.Kind kind;
                    if (leaf >= 0) {
                        place = leaf;
                        kind = Move.Kind.FLY;
                    } else if (view.fits(size, nx, ny, nz)) {
                        place = NavView.pack(nx, ny, nz);
                        kind = Move.Kind.LAND;
                    } else {
                        continue;
                    }
                    if (contains(made, count, place)) {
                        continue;
                    }
                    made[count++] = place;
                    out.accept(toward(kind, place, mx, my, mz));
                }
            }
        }
    }

    /**
     * Make the take-offs from a standing place: into the air leaf above it or beside it.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param h0 The feet.
     * @param out Gets each move.
     */
    private void takeOff(int x, int y, int z, int h0, Consumer<Move> out) {
        final double mx = x + 0.5;
        final double my = (double) h0 / BlockShape.CELL;
        final double mz = z + 0.5;
        for (int[] face : TAKE_OFF_FACES) {
            final int nx = x + face[0];
            final int ny = y + face[1];
            final int nz = z + face[2];
            final long leaf = view.airLeaf(size, nx, ny, nz);
            if (leaf < 0) {
                continue;
            }
            // The box rises or moves across from the feet without touching anything
            final boolean clear =
                    face[1] > 0
                            ? view.clear(size, x, z, h0, ny * BlockShape.CELL + size.height())
                            : view.clear(size, nx, nz, h0, h0 + size.height());
            if (clear) {
                out.accept(toward(Move.Kind.TAKE_OFF, leaf, mx, my, mz));
            }
        }
    }

    /**
     * A flying move to a place, costed by the straight line from a point to the place's middle: an
     * air leaf's middle, or a standing place's feet in the middle of its cell.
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
        final boolean landing = kind == Move.Kind.LAND;
        final Move to =
                new Move(
                        kind,
                        px,
                        py,
                        pz,
                        landing ? view.feet(px, py, pz) : py * BlockShape.CELL,
                        0,
                        landing ? 1 : view.airSide(size, px, py, pz));
        final double dx = to.middleX() - fromX;
        final double dy = to.middleFeet() - fromY;
        final double dz = to.middleZ() - fromZ;
        return to.withCost(millis(profile.flyMillis(Math.sqrt(dx * dx + dy * dy + dz * dz))));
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
                                    straight ? straightCost : diagonalCost));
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
}
