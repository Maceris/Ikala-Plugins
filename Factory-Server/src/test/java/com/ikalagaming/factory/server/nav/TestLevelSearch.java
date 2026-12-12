package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Tests for the search over levels, against plain A* as the oracle. */
@Slf4j
class TestLevelSearch {

    /** The profile searched with. */
    private static final MovementProfile PLAYER = MovementProfile.PLAYER;

    /** Chunks along x and z: four by four of them get nav chunks, 64 blocks across. */
    private static final int SIDE = 6;

    /** How many long trips each world checks. */
    private static final int TRIPS = 40;

    /** The most pieces a trip may take. */
    private static final int MAX_PIECES = 60;

    /** How much dearer than the cheapest path the paths may be on average. */
    private static final double MEAN_RATIO = 1.03;

    /** What a trip found. */
    record Trip(boolean reached, long cost, int pieces) {}

    /**
     * Follow a trip piece by piece, each from where the last ended.
     *
     * @param hierarchy The groups.
     * @param view The world.
     * @param start The packed start.
     * @param goal The packed goal.
     * @param near How many box widths from the goal a group is searched as itself.
     * @return What it found.
     */
    static Trip trip(Hierarchy hierarchy, NavView view, long start, long goal, double near) {
        return trip(hierarchy, view, PLAYER, start, goal, near);
    }

    /**
     * Follow a trip piece by piece, each from where the last ended, for a profile.
     *
     * @param hierarchy The groups.
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start.
     * @param goal The packed goal.
     * @param near How many box widths from the goal a group is searched as itself.
     * @return What it found.
     */
    static Trip trip(
            Hierarchy hierarchy,
            NavView view,
            MovementProfile profile,
            long start,
            long goal,
            double near) {
        long at = start;
        long cost = 0;
        for (int pieces = 1; pieces <= MAX_PIECES; ++pieces) {
            final NavPath piece =
                    LevelSearch.next(
                            hierarchy, view, profile, at, goal, near, PathSearch.DEFAULT_LIMIT);
            cost += piece.cost();
            if (piece.reached()) {
                return new Trip(true, cost, pieces);
            }
            if (!piece.onTheWay()) {
                return new Trip(false, cost, pieces);
            }
            final long end = piece.moves().getLast().place();
            assertNotEquals(at, end, "a piece went nowhere");
            at = end;
        }
        return new Trip(false, cost, MAX_PIECES);
    }

    /**
     * Long trips over seeded terrain, searched coarse and fine: each finds the goal exactly when
     * plain A* does, never cheaper than A*'s path, and not much dearer on average.
     */
    @Test
    void testMatchesPlainSearch() {
        for (double near : new double[] {LevelSearch.NEAR, 0.5}) {
            double ratios = 0;
            double worst = 1;
            int found = 0;
            int pieces = 0;
            int missed = 0;
            for (long seed = 1; seed <= 3; ++seed) {
                final Navigation navigation =
                        TestHierarchy.navigation(TestHierarchy.generated(seed, SIDE));
                final List<Long> places =
                        TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
                final Hierarchy hierarchy = navigation.hierarchy(PLAYER);
                final Random random = new Random(seed);
                int trips = 0;
                while (trips < TRIPS) {
                    final long start = places.get(random.nextInt(places.size()));
                    final long goal = places.get(random.nextInt(places.size()));
                    if (LevelSearch.distance(start, goal) < LevelSearch.SHORT_TRIP) {
                        continue;
                    }
                    ++trips;
                    final NavPath best =
                            PathSearch.search(navigation.view(), PLAYER, start, goal, 1_000_000);
                    final Trip trip = trip(hierarchy, navigation.view(), start, goal, near);
                    assertEquals(
                            best.reached(), trip.reached(), seed + ": " + start + " to " + goal);
                    if (!best.reached()) {
                        ++missed;
                        continue;
                    }
                    assertTrue(trip.cost() >= best.cost(), trip.cost() + " < " + best.cost());
                    final double ratio = (double) trip.cost() / best.cost();
                    ratios += ratio;
                    worst = Math.max(worst, ratio);
                    ++found;
                    pieces += trip.pieces();
                }
            }
            log.debug(
                    String.format(
                            Locale.ROOT,
                            "near %.1f: %d found, %d unreachable, mean ratio %.4f, worst %.4f,"
                                    + " %.1f pieces a trip",
                            near,
                            found,
                            missed,
                            ratios / found,
                            worst,
                            (double) pieces / found));
            assertTrue(found > 0 && missed > 0);
            assertTrue(ratios / found <= MEAN_RATIO, String.valueOf(ratios / found));
        }
    }

    /**
     * Trips to the cheapest of several goals, some of them often out of reach: plain A* to the set
     * costs what the cheapest of plain A* to each does, and the search over levels ends at a goal
     * exactly when one can be reached, never cheaper than that and not much dearer on average.
     */
    @Test
    void testSeveralGoals() {
        double ratios = 0;
        int found = 0;
        int missed = 0;
        for (long seed = 1; seed <= 2; ++seed) {
            final Navigation navigation =
                    TestHierarchy.navigation(TestHierarchy.generated(seed, SIDE));
            final NavView view = navigation.view();
            final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
            final Hierarchy hierarchy = navigation.hierarchy(PLAYER);
            final Random random = new Random(seed + 20);
            for (int trip = 0; trip < TRIPS; ++trip) {
                final long start = places.get(random.nextInt(places.size()));
                final long[] goals = new long[1 + random.nextInt(4)];
                long best = Long.MAX_VALUE;
                for (int i = 0; i < goals.length; ++i) {
                    goals[i] = places.get(random.nextInt(places.size()));
                    final NavPath one = PathSearch.search(view, PLAYER, start, goals[i], 1_000_000);
                    if (one.reached()) {
                        best = Math.min(best, one.cost());
                    }
                }
                final NavPath any = PathSearch.search(view, PLAYER, start, goals, 1_000_000);
                assertEquals(best != Long.MAX_VALUE, any.reached());
                if (!any.reached()) {
                    ++missed;
                    continue;
                }
                assertEquals(best, any.cost());
                long at = start;
                long cost = 0;
                boolean reached = false;
                for (int pieces = 0; pieces < MAX_PIECES; ++pieces) {
                    final NavPath piece =
                            LevelSearch.next(
                                    hierarchy,
                                    view,
                                    PLAYER,
                                    at,
                                    goals,
                                    LevelSearch.NEAR,
                                    PathSearch.DEFAULT_LIMIT);
                    cost += piece.cost();
                    if (piece.reached() || !piece.onTheWay()) {
                        reached = piece.reached();
                        at = piece.moves().isEmpty() ? at : piece.moves().getLast().place();
                        break;
                    }
                    at = piece.moves().getLast().place();
                }
                assertTrue(reached, "missed every goal from " + start);
                final long end = at;
                assertTrue(java.util.Arrays.stream(goals).anyMatch(goal -> goal == end));
                assertTrue(cost >= best, cost + " < " + best);
                ratios += (double) cost / best;
                ++found;
            }
        }
        log.debug(
                String.format(
                        Locale.ROOT,
                        "several goals: %d found, %d unreachable, mean ratio %.4f",
                        found,
                        missed,
                        ratios / found));
        assertTrue(found > 0 && missed > 0);
        assertTrue(ratios / found <= MEAN_RATIO, String.valueOf(ratios / found));
    }

    /** A short trip to a goal that can't be reached doesn't search everything reachable. */
    @Test
    void testShortTripsNowhere() {
        final Navigation navigation = TestHierarchy.navigation(TestHierarchy.generated(1, SIDE));
        final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
        final Hierarchy hierarchy = navigation.hierarchy(PLAYER);
        final Random random = new Random(3);
        int checked = 0;
        for (int i = 0; i < 20_000 && checked < 5; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            if (LevelSearch.distance(start, goal) >= LevelSearch.SHORT_TRIP
                    || hierarchy.reachable(Reach.of(PLAYER), start, goal, Hierarchy.DEFAULT_LIMIT)
                            != Hierarchy.Answer.NO) {
                continue;
            }
            final NavPath plain =
                    PathSearch.search(navigation.view(), PLAYER, start, goal, 1_000_000);
            final NavPath piece =
                    LevelSearch.next(
                            hierarchy,
                            navigation.view(),
                            PLAYER,
                            start,
                            goal,
                            LevelSearch.NEAR,
                            PathSearch.DEFAULT_LIMIT);
            assertFalse(plain.reached(), "plain A* reached it");
            assertFalse(piece.reached(), "the level search reached it");
            assertTrue(
                    piece.expanded() * 2 < plain.expanded(),
                    piece.expanded() + " vs " + plain.expanded());
            ++checked;
        }
        assertTrue(checked > 0);
    }

    /** However many levels there are, the same goals are found, and chains exist for them. */
    @Test
    void testLevelsDontChangeAnswers() {
        final Navigation navigation = TestHierarchy.navigation(TestHierarchy.generated(2, SIDE));
        final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
        final Random random = new Random(11);
        final Reach reach = Reach.of(PLAYER);
        final Hierarchy[] byTop = new Hierarchy[Hierarchy.DEFAULT_TOP + 1];
        for (int top = GroupRef.CHUNK_LEVEL; top <= Hierarchy.DEFAULT_TOP; ++top) {
            byTop[top] =
                    new Hierarchy(
                            PLAYER.size(),
                            reach,
                            reach,
                            top,
                            pos -> navigation.chunk(pos).orElse(null),
                            box -> true);
        }
        for (int i = 0; i < 100; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            final Hierarchy.Answer answer =
                    byTop[GroupRef.CHUNK_LEVEL].reachable(
                            reach, start, goal, Hierarchy.DEFAULT_LIMIT);
            for (int top = GroupRef.CHUNK_LEVEL; top <= Hierarchy.DEFAULT_TOP; ++top) {
                assertEquals(
                        answer, byTop[top].reachable(reach, start, goal, Hierarchy.DEFAULT_LIMIT));
                final boolean chained =
                        LevelSearch.chain(
                                        byTop[top],
                                        PLAYER,
                                        start,
                                        goal,
                                        0.5,
                                        LevelSearch.CHAIN_LIMIT)
                                .reached();
                assertEquals(answer == Hierarchy.Answer.YES, chained, "top " + top + ", " + i);
            }
        }
        // The upper levels were built and used
        assertTrue(byTop[Hierarchy.DEFAULT_TOP].upperCount() > 0);
        assertTrue(byTop[Hierarchy.DEFAULT_TOP].groups(new ChunkPos(1, 1, 1)).isPresent());
    }
}
