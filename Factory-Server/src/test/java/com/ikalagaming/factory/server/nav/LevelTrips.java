package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.MovementProfile;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;

/**
 * Long trips searched over the levels, each checked against plain A* over places, which uses
 * neither groups nor levels: the levels find the goal exactly when plain A* does, never cheaper,
 * and answer whether it can be reached the same way.
 */
final class LevelTrips {

    /** The most places a plain search looks at, enough for all of any test world. */
    static final int PLAIN_LIMIT = 1_000_000;

    /** The most pieces a trip may take. */
    private static final int MAX_PIECES = 60;

    /** How many box widths from the goal a group is searched as itself. */
    private final double near;

    /** How many trips reached their goal. */
    private int found;

    /** How many trips had no way to their goal. */
    private int missed;

    /** The pieces the trips that reached their goal took. */
    private int pieces;

    /** The sum of those trips' costs, each over the cheapest. */
    private double ratios;

    /** The highest of those. */
    private double worst = 1;

    /** How many moves of each kind the plain paths make. */
    private final Map<Move.Kind, Integer> moves = new EnumMap<>(Move.Kind.class);

    /** Trips searched as the game searches them. */
    LevelTrips() {
        this(LevelSearch.NEAR);
    }

    /**
     * Trips searched coarser or finer.
     *
     * @param near How many box widths from the goal a group is searched as itself.
     */
    LevelTrips(double near) {
        this.near = near;
    }

    /**
     * Check trips between random places, all too long to be searched plainly.
     *
     * @param navigation The navigation.
     * @param profile Who goes.
     * @param random Picks the places.
     * @param count How many trips.
     * @param starts Where trips start.
     * @param goals Where they go: each list of places in turn.
     */
    @SafeVarargs
    final void check(
            Navigation navigation,
            MovementProfile profile,
            Random random,
            int count,
            List<Long> starts,
            List<Long>... goals) {
        int trips = 0;
        while (trips < count) {
            final long start = starts.get(random.nextInt(starts.size()));
            final List<Long> ends = goals[trips % goals.length];
            final long goal = ends.get(random.nextInt(ends.size()));
            if (LevelSearch.distance(start, goal) >= LevelSearch.SHORT_TRIP) {
                ++trips;
                check(navigation, profile, start, goal);
            }
        }
    }

    /**
     * Check one trip.
     *
     * @param navigation The navigation.
     * @param profile Who goes.
     * @param start The packed start.
     * @param goal The packed goal.
     */
    private void check(Navigation navigation, MovementProfile profile, long start, long goal) {
        final String what = profile.name() + ": " + start + " to " + goal;
        final NavPath best =
                PathSearch.search(navigation.view(), profile, start, goal, PLAIN_LIMIT);
        assertEquals(
                best.reached() ? Hierarchy.Answer.YES : Hierarchy.Answer.NO,
                navigation.reachable(profile, start, goal),
                what);
        long at = start;
        long cost = 0;
        int taken = 0;
        NavPath piece;
        do {
            piece =
                    LevelSearch.next(
                            navigation.hierarchy(profile),
                            navigation.view(),
                            profile,
                            at,
                            goal,
                            near,
                            PathSearch.DEFAULT_LIMIT);
            cost += piece.cost();
            ++taken;
            if (!piece.reached() && piece.onTheWay()) {
                final long end = piece.moves().getLast().place();
                assertNotEquals(at, end, "a piece went nowhere, " + what);
                at = end;
            }
        } while (!piece.reached() && piece.onTheWay() && taken < MAX_PIECES);
        assertEquals(best.reached(), piece.reached(), what);
        if (!best.reached()) {
            ++missed;
            return;
        }
        assertTrue(cost >= best.cost(), what + ": " + cost + " < " + best.cost());
        ++found;
        pieces += taken;
        final double ratio = (double) cost / best.cost();
        ratios += ratio;
        worst = Math.max(worst, ratio);
        best.moves().forEach(move -> moves.merge(move.kind(), 1, Integer::sum));
    }

    /**
     * How many trips reached their goal.
     *
     * @return The count.
     */
    int found() {
        return found;
    }

    /**
     * How many trips had no way to their goal.
     *
     * @return The count.
     */
    int missed() {
        return missed;
    }

    /**
     * How much dearer than the cheapest path the trips were on average.
     *
     * @return The mean cost over the cheapest.
     */
    double meanRatio() {
        return ratios / found;
    }

    /**
     * How much dearer than the cheapest path the worst trip was.
     *
     * @return Its cost over the cheapest.
     */
    double worstRatio() {
        return worst;
    }

    /**
     * How many pieces a trip that reached its goal took on average.
     *
     * @return The mean.
     */
    double meanPieces() {
        return (double) pieces / found;
    }

    /**
     * How many moves the plain paths make of the kinds wanted.
     *
     * @param wanted Whether a kind is wanted.
     * @return The count.
     */
    int moves(Predicate<Move.Kind> wanted) {
        return moves.entrySet().stream()
                .filter(entry -> wanted.test(entry.getKey()))
                .mapToInt(Map.Entry::getValue)
                .sum();
    }
}
