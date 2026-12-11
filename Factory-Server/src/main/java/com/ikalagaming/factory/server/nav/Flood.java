package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Reachability-only queries, such as "is there water I can reach within 32 blocks": a breadth-first
 * flood over the level 0 graph with a plain queue, keeping no path, inside a box around the start,
 * that stops at the first place wanted or after a set number of places. Places are taken in order
 * of how many moves away they are, not what the moves cost. See the Navigation design doc,
 * "Queries".
 */
public final class Flood {

    /** How many places a flood looks at before giving up, unless told otherwise. */
    public static final int DEFAULT_LIMIT = 20_000;

    /** Not made. */
    private Flood() {}

    /**
     * The place fewest moves away that is wanted, within a box around the start.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param wanted Whether a packed place is one being looked for.
     * @param radius How far the box reaches from the start along each axis, in blocks.
     * @param limit The most places to look at.
     * @return The place found, or empty if none was within the box and the limit.
     */
    public static OptionalLong nearest(
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            @NonNull LongPredicate wanted,
            int radius,
            int limit) {
        final int sx = NavView.unpackX(start);
        final int sy = NavView.unpackY(start);
        final int sz = NavView.unpackZ(start);
        if (!view.holds(
                profile.size(),
                profile.climbing() != MovementProfile.Climbing.NONE,
                NavView.leaves(profile),
                sx,
                sy,
                sz)) {
            return OptionalLong.empty();
        }
        final MoveGenerator moves = MoveGenerator.forSearch(view, profile);
        final Set<Long> seen = new HashSet<>();
        final ArrayDeque<Long> queue = new ArrayDeque<>();
        final List<Move> out = new ArrayList<>();
        seen.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            final long place = queue.poll();
            if (wanted.test(place)) {
                return OptionalLong.of(place);
            }
            if (seen.size() >= limit) {
                // Places already queued can still be the one wanted
                continue;
            }
            out.clear();
            moves.moves(
                    NavView.unpackX(place),
                    NavView.unpackY(place),
                    NavView.unpackZ(place),
                    out::add);
            for (Move move : out) {
                if (Math.abs(move.x() - sx) > radius
                        || Math.abs(move.y() - sy) > radius
                        || Math.abs(move.z() - sz) > radius) {
                    continue;
                }
                if (seen.add(move.place())) {
                    queue.add(move.place());
                }
            }
        }
        return OptionalLong.empty();
    }
}
