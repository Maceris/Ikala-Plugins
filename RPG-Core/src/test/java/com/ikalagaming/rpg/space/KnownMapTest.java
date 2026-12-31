package com.ikalagaming.rpg.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.rules.Hiding;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Tests what a player can tell about a map from what they know of it. */
class KnownMapTest {

    private static final String HALL = "inn:hall";
    private static final ThingId COOK = new ThingId(HALL, "cook");
    private static final ThingId TABLE = new ThingId(HALL, "table");
    private static final ThingId MUG = new ThingId(HALL, "mug");

    @TempDir private Path folder;
    private LoadedPacks packs;
    private final List<ThingView> known = new ArrayList<>();
    private ThingView cook;

    @BeforeEach
    void load() throws PackException {
        packs =
                new TestPacks(folder)
                        .write(
                                "inn/maps/hall.yml",
                                """
                                rooms:
                                  west: { box: [0, 0, 8, 8], floor: rules:boards, walls: rules:planks, ceiling: rules:beams }
                                  east: { box: [8, 0, 16, 8], floor: rules:boards, walls: rules:planks, ceiling: rules:beams }
                                in_walls:
                                  middle: { is: rules:door, at: [8, 4] }
                                """)
                        .load(TestPacks.INN);
        cook = view(COOK, "inn:cook", 1000, 4000, null, null);
        known.add(cook);
    }

    private static ThingView view(
            ThingId id, String kind, int x, int y, Relation how, ThingId holder, State... states) {
        return new ThingView(
                id,
                kind,
                new Position(HALL, new Point(x, y), 0, 0),
                how,
                holder,
                List.of(states),
                ThingView.IN_SIGHT,
                true);
    }

    private KnownMap map() {
        return new KnownMap(
                packs, HALL, Walls.of(packs, packs.maps().get(HALL)), List.copyOf(known));
    }

    private void door(String state) {
        known.add(
                view(
                        new ThingId(HALL, "middle"),
                        "rules:door",
                        8000,
                        4000,
                        null,
                        null,
                        new State("openness", state)));
    }

    /** What someone sees ends at walls and closed doors, and goes on through open ones. */
    @Test
    void whatSomeoneSeesEndsAtWalls() {
        final Hiding hiding =
                new Hiding(
                        new State("mood", "sly"),
                        new State("mood", "plain"),
                        "rules:hide",
                        "rules:stop",
                        "rules:luck",
                        "good",
                        12_000,
                        88_000);
        // To the right, at the door
        cook =
                new ThingView(
                        COOK,
                        "inn:cook",
                        new Position(HALL, new Point(1000, 4000), 0, 270_000),
                        null,
                        null,
                        List.of(),
                        ThingView.IN_SIGHT,
                        true);
        known.set(0, cook);
        door("closed");
        final List<Point> closed = map().front(cook, hiding);
        assertTrue(closed.stream().allMatch(at -> at.x() <= 8050), closed::toString);
        assertTrue(closed.stream().allMatch(at -> at.y() >= -50 && at.y() <= 8050));
        assertTrue(closed.getFirst().y() < closed.getLast().y(), "Clockwise");
        known.removeLast();
        door("open");
        final List<Point> open = map().front(cook, hiding);
        assertEquals(closed.size(), open.size());
        assertEquals(new Point(13_000, 4000), open.get(open.size() / 2));
        assertEquals(closed.getFirst(), open.getFirst());
    }

    /** The way leads around what is known to stand there, and through doors known to be open. */
    @Test
    void waysGoAroundWhatIsKnown() {
        final Point to = new Point(7000, 4000);
        assertEquals(List.of(to), map().pathTo(cook, to));
        final ThingView table = view(TABLE, "rules:table", 4000, 4000, null, null);
        known.add(table);
        final List<Point> around = map().pathTo(cook, to);
        assertTrue(around.size() > 1);
        assertTrue(KnownMap.length(cook.at().at(), around) > 6000);

        final Point beyond = new Point(12_000, 4000);
        door("closed");
        assertEquals(List.of(), map().pathTo(cook, beyond));
        assertFalse(map().sees(cook, to, beyond));
        known.removeLast();
        door("open");
        assertEquals(beyond, map().pathTo(cook, beyond).getLast());
        assertTrue(map().sees(cook, to, beyond));
    }

    /** What is on something is touched by going there. */
    @Test
    void thingsAreTouchedFromBeside() {
        final ThingView table = view(TABLE, "rules:table", 5000, 4000, null, null);
        known.add(table);
        known.add(view(MUG, "rules:mug", 5000, 4000, Relation.ON, TABLE));
        final KnownMap map = map();
        assertEquals(table, map.root(MUG));
        assertNull(map.root(new ThingId(HALL, "nothing")));
        final Point end = map.pathTo(cook, table).getLast();
        assertTrue(map.isInReach(cook, end, table, Layout.REACH));
        assertFalse(map.isInReach(cook, cook.at().at(), table, Layout.REACH));
        assertEquals(2700, map.distance(cook, cook.at().at(), table));
    }

    /** Ways can be followed for only as long as it takes. */
    @Test
    void waysCanBeCutShort() {
        final Point from = new Point(0, 0);
        final List<Point> path = List.of(new Point(3000, 0), new Point(3000, 4000));
        assertEquals(7000, KnownMap.length(from, path));
        final List<Point> part = KnownMap.until(from, path, at -> at.y() >= 1000);
        assertEquals(new Point(3000, 0), part.getFirst());
        assertEquals(1000, part.getLast().y(), 100);
        assertEquals(path, KnownMap.until(from, path, at -> false));
    }
}
