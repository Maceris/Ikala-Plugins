package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Pulls walkers' paths straight: a run of walks becomes one walk wherever the body, moving in a
 * straight line, stays over places on one flat floor with room for it. Paths from the grid only
 * turn in eighths of a turn; this lets them cut across at any angle. See the Navigation design doc,
 * "Queries".
 *
 * <p>A body between places is checked through the places around it: with the box at least a block
 * wide, the boxes at the (up to) four grid positions around any point touch or overlap, so they
 * cover the box at that point, and if each of those places fits the body, so does the point. Tiny
 * bodies, half a block wide, leave gaps between those boxes, so they aren't smoothed.
 */
public final class PathSmoother {

    /** How far apart the straight line is checked, in blocks. */
    private static final double SAMPLE = 0.125;

    /** Keeps a body exactly at a grid position from counting the positions beside it. */
    private static final double EPSILON = 1e-6;

    /** Not made. */
    private PathSmoother() {}

    /**
     * Whether a class is smoothed.
     *
     * @param size The class.
     * @return True for classes at least a block wide.
     */
    static boolean smooths(@NonNull SizeClass size) {
        return size.width() >= BlockShape.CELL;
    }

    /**
     * A path with its runs of walks pulled straight.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param path The path.
     * @return The smoothed path, or the same one if nothing changed.
     */
    public static NavPath smooth(
            @NonNull NavView view, @NonNull MovementProfile profile, @NonNull NavPath path) {
        final List<Move> moves = path.moves();
        if (!smooths(profile.size()) || moves.size() < 3) {
            return path;
        }
        final List<Move> out = new ArrayList<>();
        out.add(moves.getFirst());
        long cost = 0;
        int at = 0;
        while (at < moves.size() - 1) {
            if (moves.get(at + 1).kind().leafToLeaf()) {
                at = flights(view, profile, moves, at, out);
                continue;
            }
            if (moves.get(at + 1).kind() != Move.Kind.WALK) {
                out.add(moves.get(at + 1));
                cost += moves.get(at + 1).cost();
                ++at;
                continue;
            }
            int end = at + 1;
            while (end + 1 < moves.size()
                    && moves.get(end + 1).kind() == Move.Kind.WALK
                    && straight(view, profile.size(), moves.get(at), moves.get(end + 1))) {
                ++end;
            }
            final Move from = moves.get(at);
            final Move to = moves.get(end);
            if (end == at + 1) {
                out.add(to);
                cost += to.cost();
            } else {
                // As much dearer than walking on land as the walks it stands for, which cost
                // more through water
                long steps = 0;
                long dry = 0;
                for (int i = at + 1; i <= end; ++i) {
                    final Move step = moves.get(i);
                    final Move before = moves.get(i - 1);
                    steps += step.cost();
                    dry +=
                            Math.max(
                                    1,
                                    Math.round(
                                            profile.walkMillis(
                                                    Math.hypot(
                                                            step.x() - before.x(),
                                                            step.z() - before.z()))));
                }
                final double land =
                        profile.walkMillis(Math.hypot(to.x() - from.x(), to.z() - from.z()));
                final int walked =
                        (int)
                                Math.max(
                                        1,
                                        steps == dry
                                                ? Math.round(land)
                                                : Math.round(land * steps / dry));
                out.add(new Move(Move.Kind.WALK, to.x(), to.y(), to.z(), to.feet(), walked));
                cost += walked;
            }
            at = end;
        }
        if (out.size() == moves.size()) {
            return path;
        }
        cost = 0;
        for (Move move : out) {
            cost += move.cost();
        }
        return new NavPath(out, path.reached(), cost, path.expanded(), path.onTheWay());
    }

    /**
     * Pull a run of flights straight: from a move's end, one flight to the furthest flight after it
     * in the run that the straight line reaches through open air.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param moves The path's moves.
     * @param at The move the run starts after.
     * @param out Gets the flight.
     * @return The index of the move the flight ends at.
     */
    private static int flights(
            NavView view, MovementProfile profile, List<Move> moves, int at, List<Move> out) {
        final int kind =
                moves.get(at + 1).kind() == Move.Kind.SWIM
                        ? NavView.WATER_LEAVES
                        : NavView.AIR_LEAVES;
        int end = at + 1;
        while (end + 1 < moves.size()
                && moves.get(end + 1).kind() == moves.get(at + 1).kind()
                && flight(view, profile.size(), kind, moves.get(at), moves.get(end + 1))) {
            ++end;
        }
        final Move from = moves.get(at);
        final Move to = moves.get(end);
        if (end == at + 1) {
            out.add(to);
        } else {
            final double dx = to.middleX() - from.middleX();
            final double dy = to.middleFeet() - from.middleFeet();
            final double dz = to.middleZ() - from.middleZ();
            final int flown =
                    (int)
                            Math.max(
                                    1,
                                    Math.round(
                                            kind == NavView.WATER_LEAVES
                                                    ? profile.swimMillis(
                                                            Math.sqrt(dx * dx + dy * dy + dz * dz))
                                                    : profile.flyMillis(
                                                            Math.sqrt(
                                                                    dx * dx + dy * dy + dz * dz))));
            out.add(to.withCost(flown));
        }
        return end;
    }

    /**
     * Whether a flier going in a straight line from the middle of one move's end to another's stays
     * in open air that fits it: at every point checked, the air cells at the grid positions around
     * the body's position. For a body at least a block wide, their boxes hold the body's box.
     *
     * @param view The world.
     * @param size The body's class.
     * @param leaves Which leaves it stays in: {@link NavView#AIR_LEAVES} or {@link
     *     NavView#WATER_LEAVES}.
     * @param from Where it starts.
     * @param to Where it ends.
     * @return True if the line is open.
     */
    static boolean flight(NavView view, SizeClass size, int leaves, Move from, Move to) {
        // Grid positions: a body at a cell's middle, its feet at the cell's bottom, is at the cell
        final double fx = from.middleX() - 0.5;
        final double fy = from.middleFeet();
        final double fz = from.middleZ() - 0.5;
        final double dx = to.middleX() - 0.5 - fx;
        final double dy = to.middleFeet() - fy;
        final double dz = to.middleZ() - 0.5 - fz;
        final int steps = (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / SAMPLE);
        for (int i = 0; i <= steps; ++i) {
            final double t = steps == 0 ? 0 : (double) i / steps;
            final double x = fx + dx * t;
            final double y = fy + dy * t;
            final double z = fz + dz * t;
            for (int cy = (int) Math.floor(y + EPSILON); cy <= (int) Math.ceil(y - EPSILON); ++cy) {
                for (int cz = (int) Math.floor(z + EPSILON);
                        cz <= (int) Math.ceil(z - EPSILON);
                        ++cz) {
                    for (int cx = (int) Math.floor(x + EPSILON);
                            cx <= (int) Math.ceil(x - EPSILON);
                            ++cx) {
                        if (view.leafSide(size, leaves, cx, cy, cz) == 0) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * Whether a body walking in a straight line from one place to another stays over places that
     * fit it, all on the first place's floor and none of them a door or harmful, which the search
     * decided about: at every point checked, the places at the grid positions around the body's
     * position.
     *
     * @param view The world.
     * @param size The body's class.
     * @param from Where it starts.
     * @param to Where it ends.
     * @return True if the line is walkable.
     */
    static boolean straight(NavView view, SizeClass size, Move from, Move to) {
        if (from.feet() != to.feet() || from.y() != to.y()) {
            return false;
        }
        final double dx = to.x() - from.x();
        final double dz = to.z() - from.z();
        final int steps = (int) Math.ceil(Math.hypot(dx, dz) / SAMPLE);
        for (int i = 0; i <= steps; ++i) {
            final double t = (double) i / steps;
            // The body's grid position, between whole ones
            final double x = from.x() + dx * t;
            final double z = from.z() + dz * t;
            for (int cx = (int) Math.floor(x + EPSILON); cx <= (int) Math.ceil(x - EPSILON); ++cx) {
                for (int cz = (int) Math.floor(z + EPSILON);
                        cz <= (int) Math.ceil(z - EPSILON);
                        ++cz) {
                    if (!view.fits(size, cx, from.y(), cz)
                            || view.feet(cx, from.y(), cz) != from.feet()
                            || (view.marks(size, cx, from.y(), cz) & NavView.KIND) != 0) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
