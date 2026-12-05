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
 *   <li><b>Drop</b> off an edge in any of the 8 directions to the first floor below, as long as
 *       the fall is at most the profile's highest drop.
 * </ul>
 */
public final class MoveGenerator {

    /** The highest ledge walking climbs, in grid steps, as the movement code steps. */
    public static final int STEP =
            (int) (PlayerSimulation.STEP_HEIGHT * BlockShape.CELL / Fixed.ONE);

    /** The 8 directions, straight ones first, as x and z. */
    private static final int[][] DIRECTIONS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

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

    /**
     * A generator.
     *
     * @param view The world.
     * @param profile How the body moves.
     */
    public MoveGenerator(@NonNull NavView view, @NonNull MovementProfile profile) {
        this.view = view;
        this.profile = profile;
        size = profile.size();
        jump = (int) Math.floor(profile.jumpHeight() * BlockShape.CELL);
        safeDrop = (int) Math.floor(profile.safeDrop() * BlockShape.CELL);
        maxDrop = (int) Math.floor(profile.maxDrop() * BlockShape.CELL);
        straightCost = millis(profile.walkMillis(1));
        diagonalCost = millis(profile.walkMillis(Math.sqrt(2)));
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
        if (!view.fits(size, x, y, z)) {
            return;
        }
        final int h0 = view.feet(x, y, z);
        for (int d = 0; d < DIRECTIONS.length; ++d) {
            final int dx = DIRECTIONS[d][0];
            final int dz = DIRECTIONS[d][1];
            final boolean straight = d < STRAIGHT;
            final boolean walked = stepTo(x, y, z, h0, dx, dz, straight, out);
            if (walked) {
                continue;
            }
            // Nothing to walk to: off the edge, or across, or both
            if (!view.clear(size, x + dx, z + dz, h0, h0 + size.height())) {
                continue;
            }
            if (straight) {
                gap(x, y, z, h0, dx, dz, out);
            }
            drop(x, y, z, h0, dx, dz, straight, out);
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
     * @param out Gets each move.
     * @return Whether a walk was made, so there is no edge to drop or jump from.
     */
    private boolean stepTo(
            int x, int y, int z, int h0, int dx, int dz, boolean straight, Consumer<Move> out) {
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
            } else if (straight && rise <= jump && view.clear(size, x, z, h0, top)) {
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
     * Whether a walker gets up onto a neighbor's floor by steps no higher than {@link #STEP}, as
     * on stairs: the floor is on a shaped block that starts no higher than the walker's feet, and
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
                final double hurt =
                        Math.max(0, meters - profile.safeDrop()) * profile.hurtCost();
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
