package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Checking a path against the world as it is now, and mending it where it broke: a short search
 * from where the creature stands to a later point on its own path, rather than a new path from
 * scratch. See the Navigation design doc, "Following a Path".
 */
public final class PathRepair {

    /** How far from the creature a mending search looks for its path again, in blocks. */
    public static final int MEND_RADIUS = 16;

    /** The most places a mending search expands. */
    public static final int MEND_LIMIT = 4000;

    /** Not made. */
    private PathRepair() {}

    /**
     * The first move of a path that can't be made any more, from a given move on.
     *
     * @param view The world as it is now.
     * @param profile How the body moves.
     * @param moves The path's moves.
     * @param from The first move to check; the one before it is where that move starts.
     * @return The index of the move, or -1 if every move checked can still be made.
     */
    public static int firstBroken(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            @NonNull List<Move> moves,
            int from) {
        final MoveGenerator generator = MoveGenerator.forSearch(view, profile);
        final List<Move> out = new ArrayList<>();
        for (int i = Math.max(1, from); i < moves.size(); ++i) {
            if (!valid(view, profile, generator, moves.get(i - 1), moves.get(i), out)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether a move can still be made: the generator still makes it from where it starts, or for a
     * walk the smoother pulled straight, the line is still walkable.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param generator Makes moves in that world.
     * @param from Where the move starts.
     * @param move The move.
     * @param out Scratch space for the moves made.
     * @return True if it can.
     */
    private static boolean valid(
            NavView view,
            MovementProfile profile,
            MoveGenerator generator,
            Move from,
            Move move,
            List<Move> out) {
        final boolean climbs = profile.climbing() != MovementProfile.Climbing.NONE;
        final int leaves = NavView.leaves(profile);
        if (!view.holds(profile.size(), climbs, leaves, from.x(), from.y(), from.z())) {
            return false;
        }
        if (move.kind().intoLeaf()) {
            // A flight or swim may end at a goal's cell inside a leaf: check the move to the leaf
            final long leaf = view.leaf(profile.size(), leaves, move.x(), move.y(), move.z());
            if (leaf < 0) {
                return false;
            }
            if (leaf != move.place()) {
                final int y = NavView.unpackY(leaf);
                return valid(
                        view,
                        profile,
                        generator,
                        from,
                        new Move(
                                move.kind(),
                                NavView.unpackX(leaf),
                                y,
                                NavView.unpackZ(leaf),
                                y * BlockShape.CELL,
                                move.cost(),
                                view.leafSide(
                                        profile.size(), leaves, move.x(), move.y(), move.z())),
                        out);
            }
        }
        if (!view.holds(profile.size(), climbs, leaves, move.x(), move.y(), move.z())) {
            return false;
        }
        final int across = Math.max(Math.abs(move.x() - from.x()), Math.abs(move.z() - from.z()));
        if (move.kind() == Move.Kind.WALK && across > 1) {
            return PathSmoother.straight(view, profile.size(), from, move);
        }
        out.clear();
        generator.moves(from.x(), from.y(), from.z(), out::add);
        for (Move made : out) {
            if (made.kind() == move.kind()
                    && made.place() == move.place()
                    && made.feet() == move.feet()) {
                return true;
            }
        }
        // A flight or swim pulled straight past the leaves between
        return move.kind().leafToLeaf()
                && PathSmoother.flight(view, profile.size(), leaves, from, move);
    }

    /**
     * Mend a path: search from where the creature stands to the nearest point of the path from a
     * given move on, within {@link #MEND_RADIUS} blocks, and follow the path on from there.
     *
     * @param view The world as it is now.
     * @param profile How the body moves.
     * @param at The packed place the creature is at.
     * @param path The path.
     * @param from The first move whose end may be rejoined, such as the broken one.
     * @param penalty What entering a place adds.
     * @return The mended path, or an empty one if no point of the path could be reached nearby.
     */
    public static NavPath mend(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long at,
            @NonNull NavPath path,
            int from,
            PathSearch.@NonNull Penalty penalty) {
        final List<Move> moves = path.moves();
        final int ax = NavView.unpackX(at);
        final int ay = NavView.unpackY(at);
        final int az = NavView.unpackZ(at);
        final List<Long> rejoin = new ArrayList<>();
        for (int i = Math.max(1, from); i < moves.size(); ++i) {
            final Move move = moves.get(i);
            if (near(ax, ay, az, move.x(), move.y(), move.z())) {
                rejoin.add(move.place());
            }
        }
        if (rejoin.isEmpty()) {
            return NavPath.none();
        }
        final long[] goals = rejoin.stream().mapToLong(Long::longValue).toArray();
        final NavPath patch =
                PathSearch.search(
                        view,
                        profile,
                        at,
                        goals,
                        MEND_LIMIT,
                        place ->
                                near(
                                        ax,
                                        ay,
                                        az,
                                        NavView.unpackX(place),
                                        NavView.unpackY(place),
                                        NavView.unpackZ(place)),
                        penalty);
        if (!patch.reached()) {
            return NavPath.none();
        }
        // Rejoin after the last time the path passes the place reached
        final long joined = patch.moves().getLast().place();
        int j = moves.size() - 1;
        while (j >= from && moves.get(j).place() != joined) {
            --j;
        }
        final List<Move> mended = new ArrayList<>(patch.moves());
        long cost = patch.cost();
        for (int i = j + 1; i < moves.size(); ++i) {
            mended.add(moves.get(i));
            cost += moves.get(i).cost();
        }
        return new NavPath(mended, path.reached(), cost, patch.expanded(), path.onTheWay());
    }

    /**
     * Whether a place is within {@link #MEND_RADIUS} blocks of another along every axis.
     *
     * @param ax The first's x.
     * @param ay The first's y.
     * @param az The first's z.
     * @param bx The second's x.
     * @param by The second's y.
     * @param bz The second's z.
     * @return True if it is.
     */
    private static boolean near(int ax, int ay, int az, int bx, int by, int bz) {
        return Math.abs(ax - bx) <= MEND_RADIUS
                && Math.abs(ay - by) <= MEND_RADIUS
                && Math.abs(az - bz) <= MEND_RADIUS;
    }
}
