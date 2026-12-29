package com.ikalagaming.rpg.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.pack.PackException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Random;
import java.util.Set;

/** Tests distances, paths and sight. */
class SpaceTest {

    private static final int RADIUS = 300;

    /** A west and an east room with a door between them, and a yard to the south with a step. */
    private static final String HOUSE =
            """
            rooms:
              west: { box: [0, 0, 8, 8], floor: rules:boards, walls: rules:planks, ceiling: rules:beams }
              east: { box: [8, 0, 20, 8], floor: rules:boards, walls: rules:planks, ceiling: rules:beams }
            ground:
              from: [0, 8]
              legend: { ",": { terrain: rules:grass }, "^": { terrain: rules:grass, height: 0.5 } }
              rows: |
                ,,,,,,,,,,,,,,,,,,,,
                ,,,,,,,,,,,,,,,,,,,,
                ,,,,,,,,,^^^^,,,,,,,
                ,,,,,,,,,^^^^,,,,,,,
            in_walls:
              middle: { is: rules:door, at: [8, 4] }
              front: { is: rules:door, at: [4, 8] }
            """;

    @TempDir Path folder;
    private Walls walls;
    private GameMap map;

    @BeforeEach
    void load() throws PackException {
        final LoadedPacks packs =
                new TestPacks(folder).write("inn/maps/house.yml", HOUSE).load(TestPacks.INN);
        map = packs.maps().get("inn:house");
        walls = Walls.of(packs, map);
    }

    private Space space(boolean isOpen, Solid... things) {
        return new Space(
                walls,
                List.of(things),
                opening -> isOpen && opening.size().up() == 0,
                cell -> map.ground().get(cell),
                250,
                RADIUS);
    }

    private static Solid box(int x, int y, int width, int depth, int turn) {
        return Solid.of(new Size(width, depth, 0, 1000, 0), new Point(x, y), turn);
    }

    private static double length(Point from, List<Point> path) {
        double out = 0;
        Point at = from;
        for (Point next : path) {
            out += at.distance(next);
            at = next;
        }
        return out;
    }

    /** Distances to circles and turned boxes. */
    @Test
    void measuresDistances() {
        final Solid circle = Solid.of(new Size(0, 0, 500, 1000, 0), new Point(0, 0), 0);
        assertEquals(500, circle.distance(new Point(1000, 0)), 0.01);
        assertEquals(0, circle.distance(new Point(100, 100)), 0.01);
        assertEquals(500, circle.distance(new Point(-3000, 1000), new Point(3000, 1000)), 0.01);
        final Solid box = box(0, 0, 2000, 1000, 90_000);
        assertEquals(500, box.distance(new Point(1000, 0)), 0.01);
        assertEquals(500, box.distance(new Point(0, 1500)), 0.01);
        assertEquals(0, box.distance(new Point(-3000, 0), new Point(3000, 0)), 0.01);
        assertEquals(0, box.distance(new Point(0, 0)), 0.01);
        final Solid turned = box(0, 0, 1000, 1000, 45_000);
        assertEquals(1000 - 707.1, turned.distance(new Point(1000, 0)), 0.1);
    }

    /** The places to turn at never cut a corner. */
    @Test
    void goesAroundWithoutTouching() {
        for (Solid solid :
                List.of(
                        box(0, 0, 2000, 1000, 0),
                        box(0, 0, 2000, 1000, 33_000),
                        Solid.of(new Size(0, 0, 500, 1000, 0), new Point(0, 0), 0))) {
            final List<Point> around = solid.around(RADIUS + 1.0);
            for (int i = 0; i < around.size(); ++i) {
                final double distance =
                        solid.distance(around.get(i), around.get((i + 1) % around.size()));
                assertTrue(distance >= RADIUS - 1, () -> solid + " at " + distance);
                assertTrue(distance < RADIUS + 8);
            }
        }
    }

    /** A gap exactly as wide as the creature lets it through, and a narrower one doesn't. */
    @Test
    void fitsThroughGapsOfItsSize() {
        final Point from = new Point(4000, 1000);
        final Point to = new Point(4000, 7000);
        // From the walls' faces, at 0.1 and 7.9, to a gap in the middle
        final Space fits =
                space(false, box(1900, 4000, 3600, 500, 0), box(6100, 4000, 3600, 500, 0));
        assertEquals(1, PathFinder.find(fits, from, List.of(to)).size());
        final Space tooNarrow =
                space(false, box(1905, 4000, 3610, 500, 0), box(6095, 4000, 3610, 500, 0));
        assertEquals(List.of(), PathFinder.find(tooNarrow, from, List.of(to)));
    }

    /** The yard's step is too high, but one can walk around it. */
    @Test
    void walksAroundHighSteps() {
        final Space space = space(true);
        final Point from = new Point(8000, 11_000);
        final Point to = new Point(14_000, 11_000);
        final List<Point> path = PathFinder.find(space, from, List.of(to));
        assertTrue(length(from, path) > 6000);
        assertTrue(path.stream().anyMatch(point -> point.y() < 10_000));
        assertEquals(List.of(), PathFinder.find(space, from, List.of(new Point(11_000, 11_000))));
    }

    /** The nearest of several goals is the one walked to. */
    @Test
    void picksTheNearestGoal() {
        final Point near = new Point(3000, 6000);
        assertEquals(
                List.of(near),
                PathFinder.find(
                        space(false),
                        new Point(1000, 6000),
                        List.of(new Point(6000, 6000), near, new Point(-500, 0))));
    }

    /**
     * Paths through random furniture can really be walked, are found when a search on a fine grid
     * finds one, and are no longer than that one.
     */
    @Test
    void agreesWithSearchingEverywhere() {
        final Random random = new Random(5);
        int found = 0;
        int closed = 0;
        for (int round = 0; round < 150; ++round) {
            final Solid[] things = new Solid[9];
            for (int i = 0; i < things.length; ++i) {
                things[i] =
                        box(
                                1000 + random.nextInt(6000),
                                1500 + random.nextInt(5000),
                                500 + random.nextInt(3000),
                                300 + random.nextInt(700),
                                random.nextInt(360_000));
            }
            final Space space = space(false, things);
            final Point from = new Point(4000, 500);
            final Point to = new Point(4000, 7500);
            if (!space.isFree(from)) {
                continue;
            }
            final List<Point> path = PathFinder.find(space, from, List.of(to));
            // A hair bigger, for the gaps only just as wide as a creature that may be missed
            final double onGrid = search(space, from, to, -8);
            if (onGrid < Double.MAX_VALUE) {
                assertFalse(path.isEmpty(), "Missed a way in round " + round);
                assertTrue(length(from, path) <= onGrid + 1, "Went a longer way in round " + round);
            }
            if (path.isEmpty()) {
                ++closed;
                continue;
            }
            ++found;
            assertEquals(to, path.getLast());
            Point at = from;
            for (Point next : path) {
                for (int part = 0; part <= 100; ++part) {
                    final Point between =
                            new Point(
                                    at.x() + (next.x() - at.x()) * part / 100,
                                    at.y() + (next.y() - at.y()) * part / 100);
                    for (Solid thing : things) {
                        assertTrue(thing.distance(between) >= RADIUS - 4);
                    }
                }
                at = next;
            }
        }
        assertTrue(found > 5 && closed > 5, found + " found, " + closed + " closed");
    }

    /** The shortest way over a grid in eight directions, or the largest number if there is none. */
    private static double search(Space space, Point from, Point to, double slack) {
        final int step = 100;
        final PriorityQueue<double[]> queue =
                new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        final Set<Point> done = new HashSet<>();
        queue.add(new double[] {0, from.x(), from.y()});
        while (!queue.isEmpty()) {
            final double[] next = queue.remove();
            final Point at = new Point((int) next[1], (int) next[2]);
            if (!done.add(at)) {
                continue;
            }
            if (at.equals(to)) {
                return next[0];
            }
            for (int x = -step; x <= step; x += step) {
                for (int y = -step; y <= step; y += step) {
                    final Point other = at.plus(new Point(x, y));
                    if (!done.contains(other) && space.isClear(at, other, slack)) {
                        queue.add(
                                new double[] {next[0] + at.distance(other), other.x(), other.y()});
                    }
                }
            }
        }
        return Double.MAX_VALUE;
    }

    /** Free places are in the area, free, and the closest first. */
    @Test
    void findsFreePlaces() {
        final Space space = space(false, box(4000, 4000, 2000, 1000, 0));
        final Shape area = Shape.box(new Point(2000, 2000), new Point(6000, 6000));
        final Point near = new Point(4000, 4000);
        final List<Point> places = space.freeIn(area, near, 10);
        assertEquals(10, places.size());
        double before = 0;
        for (Point place : places) {
            assertTrue(space.isFree(place) && area.contains(place));
            assertTrue(place.distance(near) >= before);
            before = place.distance(near);
        }
    }

    /** Walls and closed doors hide things, open doors and looking over a wall don't. */
    @Test
    void wallsBlockSight() {
        final Sight closed = new Sight(walls, opening -> false);
        final Sight open = new Sight(walls, opening -> true);
        final Sight.Spot west = new Sight.Spot(new Point(6000, 4000), 1500);
        final Sight.Spot east = new Sight.Spot(new Point(10_000, 4000), 500);
        assertFalse(closed.isClear(west, east));
        assertTrue(open.isClear(west, east));
        assertFalse(open.isClear(west, new Sight.Spot(new Point(10_000, 7000), 500)));
        assertFalse(open.isClear(west, new Sight.Spot(new Point(8500, 4000), 2400)));
        assertTrue(
                closed.isClear(new Sight.Spot(west.at(), 2600), new Sight.Spot(east.at(), 2600)));
        assertTrue(closed.isClear(west, new Sight.Spot(new Point(1000, 7000), 0)));
    }

    /** Nothing leaks through where walls meet. */
    @Test
    void cornersDontLeak() {
        final Sight sight = new Sight(walls, opening -> false);
        final Queue<Point> places = new ArrayDeque<>();
        final List<Point> outside = new ArrayList<>();
        for (int i = -30; i <= 30; ++i) {
            places.add(new Point(7990 - Math.abs(i), 7990 + Math.min(0, i)));
            outside.add(new Point(8000 + i, 8010));
        }
        for (Point in : places) {
            for (Point out : outside) {
                assertFalse(
                        sight.isClear(new Sight.Spot(in, 1000), new Sight.Spot(out, 1000)),
                        () -> in + " sees " + out);
            }
        }
    }
}
