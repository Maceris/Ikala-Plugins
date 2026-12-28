package com.ikalagaming.rpg.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.ecs.ComponentType;
import com.ikalagaming.ecs.Snapshot;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.MapLink;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.pack.PackException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Tests changing what is on maps. */
class GameStateTest {

    private static final State BURNING = new State("fire", "burning");

    @TempDir private Path folder;
    private GameState state;

    @BeforeEach
    void setUp() throws PackException {
        state = new GameState(new TestPacks(folder).load("road"));
    }

    private long find(String id) {
        return state.find(new ThingId(TestPacks.ROOM, id)).orElseThrow();
    }

    private State stateOf(String id, String group) {
        return state.get(GameState.STATES, find(id)).of(group);
    }

    /** Maps open when something on them is asked for, and things start as files say. */
    @Test
    void thingsStartAsTheMapSays() {
        assertTrue(state.openMaps().isEmpty());
        assertEquals(BURNING, stateOf("mug", "fire"));
        assertEquals(Set.of(TestPacks.ROOM), Set.copyOf(state.openMaps()));
        assertEquals(new State("fire", "unlit"), stateOf("small_mug", "fire"));
        assertEquals(new State("mood", "calm"), stateOf("cook", "mood"));
        assertEquals(
                new Position(TestPacks.ROOM, new Point(6350, 1205), 0, 0),
                state.whereIs(find("goose")));
        assertEquals(7, state.things().size());
    }

    /** What is on something moves and turns with it. */
    @Test
    void thingsMoveWithWhatTheyAreOn() {
        // The table is turned a quarter, so right on it is down on the map
        assertEquals(
                new Position(TestPacks.ROOM, new Point(3750, 3500), 800, 90_000),
                state.whereIs(find("mug")));
        state.move(find("table"), new Position(TestPacks.ROOM, new Point(1000, 1000), 0, 0));
        assertEquals(
                new Position(TestPacks.ROOM, new Point(1500, 1250), 800, 0),
                state.whereIs(find("mug")));
        assertEquals(new Point(1500, 1250), state.whereIs(find("small_mug")).at());
        state.move(find("table"), new Position(TestPacks.LANE, Point.ZERO, 0, 0));
        assertEquals(TestPacks.LANE, state.whereIs(find("small_mug")).map());
    }

    /** Nothing can be on itself, however far down, or on what can't hold it. */
    @Test
    void nothingCanBeOnItself() {
        final Held inSmall = new Held(Relation.IN, find("small_mug"), Point.ZERO, 0);
        assertThrows(IllegalArgumentException.class, () -> state.put(find("mug"), inSmall));
        assertThrows(IllegalArgumentException.class, () -> state.put(find("small_mug"), inSmall));
        final Held onGoose = new Held(Relation.ON, find("goose"), Point.ZERO, 0);
        assertThrows(IllegalArgumentException.class, () -> state.put(find("mug"), onGoose));
        state.put(find("mug"), new Held(Relation.HELD_BY, find("goose"), Point.ZERO, 0));
        assertEquals(new Point(6350, 1205), state.whereIs(find("small_mug")).at());
    }

    /** What holds a thing is known all the way up, nearest first. */
    @Test
    void whatHoldsThingsIsKnownAllTheWayUp() {
        final long table = find("table");
        final long mug = find("mug");
        final long small = find("small_mug");
        assertEquals(List.of(), state.holding(table));
        assertEquals(List.of(mug, table), state.holding(small).stream().map(Held::holder).toList());
        assertTrue(state.isOn(small, table));
        assertFalse(state.isOn(table, small));
        assertFalse(state.isOn(table, table));
        assertTrue(state.isUndisturbed(small));
        state.move(table, new Position(TestPacks.ROOM, new Point(1000, 1000), 0, 0));
        assertFalse(state.isUndisturbed(small));
        assertFalse(state.holding(small).getFirst().isCarried());
        state.put(mug, new Held(Relation.HELD_BY, find("goose"), Point.ZERO, 0));
        assertTrue(state.holding(small).getLast().isCarried());
    }

    /** What was on something that is gone lands on the floor there. */
    @Test
    void thingsDropWhenWhatTheyAreOnGoes() {
        final Position before = state.whereIs(find("mug"));
        final long table = find("table");
        state.remove(table);
        assertTrue(state.find(new ThingId(TestPacks.ROOM, "table")).isEmpty());
        assertEquals(
                new Position(before.map(), before.at(), 0, before.turn()),
                state.whereIs(find("mug")));
        assertEquals(1, state.on(find("mug")).size());
        assertThrows(IllegalArgumentException.class, () -> state.remove(table));
    }

    /** Things can only be in states they have. */
    @Test
    void onlyKnownStatesCanBeSet() {
        state.set(find("table"), BURNING);
        assertEquals(BURNING, stateOf("table", "fire"));
        final long goose = find("goose");
        assertThrows(IllegalArgumentException.class, () -> state.set(goose, BURNING));
        final State purple = new State("mood", "purple");
        assertThrows(IllegalArgumentException.class, () -> state.set(goose, purple));
    }

    /** Things made in play get names no file can have, and never the same one twice. */
    @Test
    void madeThingsGetTheirOwnNames() {
        final Position at = new Position(TestPacks.ROOM, Point.ZERO, 0, 0);
        final long first = state.make("rules:ash", at);
        final ThingId id = state.get(GameState.KIND, first).id();
        assertEquals("inn:room/ash#1", id.toString());
        assertTrue(id.isMade());
        assertEquals(id, ThingId.parse(id.toString()));
        state.remove(first);
        assertEquals("ash#2", state.get(GameState.KIND, state.make("rules:ash", at)).id().id());
        assertThrows(IllegalArgumentException.class, () -> state.make("rules:door", at));
        assertThrows(IllegalArgumentException.class, () -> state.make("rules:furniture", at));
    }

    /** Openings stay in their walls. */
    @Test
    void openingsStayInTheirWalls() {
        final Position at = new Position(TestPacks.ROOM, Point.ZERO, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> state.move(find("front"), at));
    }

    /** A link through a door works while the door is open. */
    @Test
    void linksNeedOpenDoors() {
        final LoadedPacks packs = state.getPacks();
        final MapLink link = packs.maps().get(TestPacks.ROOM).links().get("road:way_out");
        assertEquals(new MapLink("road:way_out", "room", "front", "road:lane", "verge"), link);
        assertFalse(state.isOpen(TestPacks.ROOM, link));
        state.set(find("front"), GameState.OPEN);
        assertTrue(state.isOpen(TestPacks.ROOM, link));
        assertFalse(
                state.isOpen(
                        TestPacks.ROOM, packs.maps().get(TestPacks.ROOM).anchors().get("street")));
    }

    /** Ground changes where there is some, and back. */
    @Test
    void groundChanges() {
        final Cell cell = new Cell(-2, 0);
        final Ground original = new Ground("rules:grass", 0);
        assertEquals(original, state.ground(TestPacks.LANE, cell));
        state.setGround(TestPacks.LANE, cell, new Ground("rules:boards", 0));
        assertEquals("rules:boards", state.ground(TestPacks.LANE, cell).terrain());
        state.setGround(TestPacks.LANE, cell, original);
        assertTrue(state.changedGround(TestPacks.LANE).isEmpty());
        final Cell gap = new Cell(-1, 1);
        assertThrows(
                IllegalArgumentException.class,
                () -> state.setGround(TestPacks.LANE, gap, original));
        assertEquals(500, state.ground(TestPacks.LANE, new Cell(1, 1)).height());
    }

    /** What others keep beside the state goes with the thing, and can't be the state itself. */
    @Test
    void othersCanKeepThingsToo() {
        final ComponentType<Cell> type = ComponentType.simulated("test:cell", Cell.class);
        final long goose = find("goose");
        state.attach(type, goose, new Cell(1, 2));
        state.share(type, new Cell(3, 4));
        final Snapshot before = state.snapshot();
        assertEquals(List.of(goose), state.having(type));
        state.remove(goose);
        assertEquals(List.of(), state.having(type));
        state.restore(before);
        assertEquals(new Cell(1, 2), state.get(type, goose));
        assertEquals(new Cell(3, 4), state.shared(type));
        state.detach(type, goose);
        assertEquals(List.of(), state.having(type));
        final Position at = new Position(TestPacks.LANE, Point.ZERO, 0, 0);
        assertThrows(
                IllegalArgumentException.class, () -> state.attach(GameState.POSITION, goose, at));
    }

    /** Going back to a snapshot undoes everything, names of things included. */
    @Test
    void snapshotsPutEverythingBack() {
        final long table = find("table");
        final Snapshot before = state.snapshot();
        state.remove(table);
        state.set(find("mug"), new State("fire", "burnt_out"));
        state.make("rules:ash", new Position(TestPacks.LANE, Point.ZERO, 0, 0));
        state.restore(before);
        assertEquals(table, find("table"));
        assertEquals(BURNING, stateOf("mug", "fire"));
        assertEquals(1, state.openMaps().size());
        assertEquals(before, state.snapshot());
    }
}
