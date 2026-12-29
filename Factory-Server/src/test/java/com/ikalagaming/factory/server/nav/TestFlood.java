package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.MovementProfile;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Random;

/** Tests for reachability-only floods. */
class TestFlood {

    /** The profile searched with. */
    private static final MovementProfile PLAYER = MovementProfile.PLAYER;

    /** Chunks along x and z in the generated world. */
    private static final int SIDE = 6;

    /** How far the floods reach. */
    private static final int RADIUS = 32;

    /**
     * Looking for one place finds it exactly when plain A* reaches it by a path that stays in the
     * box, which it always does when the flood finds it.
     */
    @Test
    void testFindsWhatCanBeReached() {
        final Navigation navigation = TestHierarchy.navigation(TestHierarchy.generated(3, SIDE));
        final NavView view = navigation.view();
        final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
        final Hierarchy hierarchy = navigation.hierarchy(PLAYER);
        final Random random = new Random(5);
        int found = 0;
        int missed = 0;
        for (int i = 0; i < 200; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            if (LevelSearch.distance(start, goal) > RADIUS) {
                continue;
            }
            final OptionalLong hit =
                    Flood.nearest(
                            view,
                            PLAYER,
                            start,
                            place -> place == goal,
                            RADIUS,
                            Flood.DEFAULT_LIMIT);
            final boolean canReach =
                    hierarchy.reachable(Reach.of(PLAYER), start, goal, Hierarchy.DEFAULT_LIMIT)
                            == Hierarchy.Answer.YES;
            if (hit.isPresent()) {
                assertEquals(goal, hit.getAsLong());
                assertTrue(canReach);
                ++found;
            } else {
                // Out of reach, or only by leaving the box
                assertTrue(moves(view, start, goal).isEmpty(), "missed " + start + " to " + goal);
                ++missed;
            }
        }
        assertTrue(found > 0 && missed > 0, found + " found, " + missed + " missed");
    }

    /** Of several wanted places, the one fewer moves away is found first. */
    @Test
    void testFewestMoves() {
        final Navigation navigation = TestHierarchy.navigation(TestHierarchy.generated(3, SIDE));
        final NavView view = navigation.view();
        final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
        final Random random = new Random(6);
        int checked = 0;
        for (int i = 0; i < 100; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long a = places.get(random.nextInt(places.size()));
            final long b = places.get(random.nextInt(places.size()));
            final OptionalLong toA = moves(view, start, a);
            final OptionalLong toB = moves(view, start, b);
            if (toA.isEmpty() || toB.isEmpty() || toA.getAsLong() == toB.getAsLong()) {
                continue;
            }
            final OptionalLong hit =
                    Flood.nearest(
                            view,
                            PLAYER,
                            start,
                            place -> place == a || place == b,
                            RADIUS,
                            Flood.DEFAULT_LIMIT);
            assertEquals(toA.getAsLong() < toB.getAsLong() ? a : b, hit.orElseThrow());
            ++checked;
        }
        assertTrue(checked > 10, String.valueOf(checked));
    }

    /** A flood stops at its limit and never looks outside its box. */
    @Test
    void testLimits() {
        final Navigation navigation = TestHierarchy.navigation(TestHierarchy.generated(3, SIDE));
        final NavView view = navigation.view();
        final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
        final long start = places.get(places.size() / 2);
        final int[] looked = new int[1];
        final int[] widest = new int[1];
        final OptionalLong none =
                Flood.nearest(
                        view,
                        PLAYER,
                        start,
                        place -> {
                            ++looked[0];
                            widest[0] = Math.max(widest[0], LevelSearch.distance(start, place));
                            return false;
                        },
                        8,
                        Flood.DEFAULT_LIMIT);
        assertTrue(none.isEmpty());
        assertTrue(widest[0] <= 8 && widest[0] > 0, String.valueOf(widest[0]));
        looked[0] = 0;
        Flood.nearest(view, PLAYER, start, place -> ++looked[0] < 0, RADIUS, 100);
        // Places already queued at the limit are still looked at, at most one round of moves more
        assertTrue(looked[0] >= 100 && looked[0] < 100 * 2, String.valueOf(looked[0]));
    }

    /**
     * How many moves the fewest-moves path between two places takes, staying in the flood's box.
     *
     * @param view The world.
     * @param start The packed start.
     * @param goal The packed goal.
     * @return The count, or empty if there is no such path.
     */
    private static OptionalLong moves(NavView view, long start, long goal) {
        final Map<Long, Integer> depth = new HashMap<>();
        final ArrayDeque<Long> queue = new ArrayDeque<>();
        final MoveGenerator generator = new MoveGenerator(view, PLAYER);
        depth.put(start, 0);
        queue.add(start);
        while (!queue.isEmpty()) {
            final long place = queue.poll();
            if (place == goal) {
                return OptionalLong.of(depth.get(place));
            }
            generator.moves(
                    NavView.unpackX(place),
                    NavView.unpackY(place),
                    NavView.unpackZ(place),
                    move -> {
                        if (LevelSearch.distance(start, move.place()) <= RADIUS
                                && depth.putIfAbsent(move.place(), depth.get(place) + 1) == null) {
                            queue.add(move.place());
                        }
                    });
        }
        return OptionalLong.empty();
    }
}
