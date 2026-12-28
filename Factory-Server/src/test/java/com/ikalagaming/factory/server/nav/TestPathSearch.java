package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;

/** Tests for plain A* over places and moves. */
class TestPathSearch {

    /** The profile searched with. */
    private static final MovementProfile PLAYER = MovementProfile.PLAYER;

    /**
     * The cheapest cost from a place to another by Dijkstra's search, with no estimate at all.
     *
     * @param view The world.
     * @param profile Who moves.
     * @param start The packed start.
     * @param goal The packed goal.
     * @return The cost, or -1 if the goal can't be reached.
     */
    private static long dijkstra(NavView view, MovementProfile profile, long start, long goal) {
        final MoveGenerator generator = MoveGenerator.forSearch(view, profile);
        final Map<Long, Long> best = new HashMap<>();
        final PriorityQueue<long[]> open = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        best.put(start, 0L);
        open.add(new long[] {0, start});
        while (!open.isEmpty()) {
            final long[] entry = open.poll();
            if (entry[0] != best.get(entry[1])) {
                continue;
            }
            if (entry[1] == goal) {
                return entry[0];
            }
            final List<Move> moves = new ArrayList<>();
            generator.moves(
                    NavView.unpackX(entry[1]),
                    NavView.unpackY(entry[1]),
                    NavView.unpackZ(entry[1]),
                    moves::add);
            for (Move move : moves) {
                final long cost = entry[0] + move.cost();
                final Long known = best.get(move.place());
                if (known == null || cost < known) {
                    best.put(move.place(), cost);
                    open.add(new long[] {cost, move.place()});
                }
            }
        }
        return -1;
    }

    /** Coordinates pack and unpack, negative ones included. */
    @Test
    void testPacking() {
        for (int[] cell : new int[][] {{0, 0, 0}, {-1, -2, -3}, {1_000_000, -64, -1_000_000}}) {
            final long packed = NavView.pack(cell[0], cell[1], cell[2]);
            assertEquals(cell[0], NavView.unpackX(packed));
            assertEquals(cell[1], NavView.unpackY(packed));
            assertEquals(cell[2], NavView.unpackZ(packed));
        }
    }

    /** A path goes around a wall, each move following on from the last, at the cheapest cost. */
    @Test
    void testAroundAWall() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("ceilings.txt");
        for (int z = 0; z <= 12; ++z) {
            NavFixtures.set(world, 8, 1, z, NavFixtures.STONE);
            NavFixtures.set(world, 8, 2, z, NavFixtures.STONE);
        }
        final NavView view = NavFixtures.view(world);
        final long start = NavView.pack(4, 1, 5);
        final long goal = NavView.pack(12, 1, 5);
        final NavPath path = PathSearch.search(view, PLAYER, start, goal, PathSearch.DEFAULT_LIMIT);
        assertTrue(path.reached());
        assertEquals(start, path.moves().getFirst().place());
        assertEquals(goal, path.moves().getLast().place());
        assertTrue(path.moves().stream().anyMatch(move -> move.z() >= 13));
        long cost = 0;
        for (int i = 1; i < path.moves().size(); ++i) {
            final Move before = path.moves().get(i - 1);
            final Move move = path.moves().get(i);
            assertTrue(
                    Math.abs(move.x() - before.x()) <= 3 && Math.abs(move.z() - before.z()) <= 3);
            cost += move.cost();
        }
        assertEquals(cost, path.cost());
        assertEquals(dijkstra(view, PLAYER, start, goal), path.cost());
    }

    /**
     * A goal nothing reaches gives a path to the nearest reachable place, and so does running out
     * of nodes.
     */
    @Test
    void testUnreachableAndLimit() {
        final NavView view = NavFixtures.view(NavFixtures.world("moves.txt"));
        // The tower's top is three blocks above the platform
        final long start = NavView.pack(4, 2, 13);
        final NavPath tower =
                PathSearch.search(
                        view, PLAYER, start, NavView.pack(1, 5, 13), PathSearch.DEFAULT_LIMIT);
        assertFalse(tower.reached());
        assertFalse(tower.isEmpty());
        assertEquals(3, tower.moves().getLast().x());

        final NavPath limited =
                PathSearch.search(view, PLAYER, NavView.pack(15, 1, 15), NavView.pack(7, 1, 0), 5);
        assertFalse(limited.reached());
        assertTrue(limited.expanded() <= 6);

        // A start that isn't a place has no path at all
        assertTrue(
                PathSearch.search(view, PLAYER, NavView.pack(4, 1, 4), start, 100)
                        .moves()
                        .isEmpty());
    }

    /** On random pairs, A* finds a path exactly when Dijkstra does, at the same cost. */
    @Test
    void testMatchesDijkstra() {
        final NavView view = NavFixtures.view(NavFixtures.world("moves.txt"));
        final List<Long> places = new ArrayList<>();
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    if (view.fits(PLAYER.size(), x, y, z)) {
                        places.add(NavView.pack(x, y, z));
                    }
                }
            }
        }
        final Random random = new Random(5);
        for (int i = 0; i < 200; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            final NavPath path =
                    PathSearch.search(view, PLAYER, start, goal, PathSearch.DEFAULT_LIMIT);
            final long best = dijkstra(view, PLAYER, start, goal);
            assertEquals(best >= 0, path.reached(), i + ": " + path.moves().getLast());
            if (best >= 0) {
                assertEquals(best, path.cost(), String.valueOf(i));
            }
        }
    }

    /**
     * On random pairs over generated terrain, a flier's path costs what Dijkstra's does: going from
     * leaf to leaf by their middles, the estimate never says more than the way costs.
     */
    @Test
    void testFliersMatchDijkstra() {
        final Navigation over = TestHierarchy.navigation(TestHierarchy.generated(3, 5));
        final NavView view = over.view();
        final List<ChunkPos> middle = TestHierarchy.middle(5);
        final List<Long> places = new ArrayList<>(TestHierarchy.places(over, middle));
        places.addAll(TestFlying.leaves(over, middle));
        final Random random = new Random(11);
        for (int i = 0; i < 150; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            final NavPath path = PathSearch.search(view, TestFlying.BIRD, start, goal, 1_000_000);
            final long best = dijkstra(view, TestFlying.BIRD, start, goal);
            assertEquals(best >= 0, path.reached());
            if (best >= 0) {
                // Costs are whole milliseconds, so each move can be off by one
                assertTrue(path.cost() - best <= path.moves().size(), path.cost() + " for " + best);
            }
        }
    }
}
