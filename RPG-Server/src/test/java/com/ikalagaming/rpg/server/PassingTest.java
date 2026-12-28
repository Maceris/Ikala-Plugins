package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient.Mode;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;

/** Tests what happens as rounds pass, what takes a while, and what states do to creatures. */
class PassingTest {

    private static final State GLOWING = new State("glow", "glowing");
    private static final State DULL = new State("glow", "dull");
    private static final State SHAKY = new State("nerve", "shaky");
    private static final State FROZEN = new State("nerve", "frozen");
    private static final String POLISH = "rules:polish";
    private static final ThingId TABLE = new ThingId(TestPacks.HOUSE, "table");
    private static final ThingId MUG = new ThingId(TestPacks.HOUSE, "mug");
    private static final ThingId DOOR = new ThingId(TestPacks.HOUSE, "middle");

    /** How many steps of time a round has. */
    private static final int ROUND = 6 * Game.STEPS_PER_SECOND;

    @TempDir Path folder;
    private TestPacks packs;
    private Game game;
    private GameState state;
    private TestPlayer ann;
    private ThingId mira;

    @BeforeEach
    void start() {
        packs = new TestPacks(folder.resolve("packs"));
        game = Game.start(packs.load(), "ann", 1);
        state = game.getState();
        mira = game.enter("rules:person", "ann");
        ann = new TestPlayer(game, "ann");
        state.move(entity(mira), at(4000, 5200));
        tick(1);
    }

    private static Position at(int x, int y) {
        return new Position(TestPacks.HOUSE, new Point(x, y), 0, 0);
    }

    private long entity(ThingId id) {
        return state.find(id).orElseThrow();
    }

    private int lost(ThingId thing) {
        return state.get(GameState.LOST, entity(thing)).of("grit");
    }

    private boolean isIn(ThingId thing, State wanted) {
        return wanted.equals(state.get(GameState.STATES, entity(thing)).of(wanted.group()));
    }

    private void tick(int times) {
        for (int i = 0; i < times; ++i) {
            game.tick();
        }
    }

    private void act(String action, ThingId patient) {
        ann.ask(new ToServer.Order(mira, new Step.Act(action, patient, null), false));
        tick(1);
    }

    /** Something happens each whole round after a state began, until it is over. */
    @Test
    void roundsAreCounted() {
        tick(17);
        state.set(entity(TABLE), GLOWING);
        tick(ROUND - 1);
        assertEquals(0, lost(TABLE));
        tick(1);
        assertEquals(1000, lost(TABLE));
        assertEquals(2000, lost(MUG), "It is on the table");
        assertEquals(0, lost(mira));
        tick(ROUND);
        assertEquals(2000, lost(TABLE));
        tick(ROUND);
        assertTrue(isIn(TABLE, DULL));
        assertTrue(ann.told.contains("rules:fades"));
        tick(3 * ROUND);
        assertEquals(2000, lost(TABLE));
        // It counts from the start again
        state.set(entity(TABLE), GLOWING);
        tick(2 * ROUND);
        assertTrue(isIn(TABLE, GLOWING));
        assertEquals(4000, lost(TABLE));
    }

    /** Whoever holds something is its holder, wherever they go. */
    @Test
    void holdersFeelIt() {
        final long stone = state.make("rules:boulder", at(3000, 7000));
        state.put(stone, new Held(Relation.HELD_BY, entity(mira), Point.ZERO, 0));
        state.set(stone, GLOWING);
        ann.walk(mira, 2000, 6000);
        tick(ROUND);
        assertEquals(2000, lost(mira));
        assertEquals(0, lost(MUG));
    }

    /** What lies flat on the floor is felt by whoever stands on it or walks into it. */
    @Test
    void puddlesAreFelt() {
        final long bog = state.make("rules:bog", at(2000, 6500));
        state.set(bog, GLOWING);
        ann.walk(mira, 2000, 6500);
        for (int i = 0; i < ROUND && lost(mira) == 0; ++i) {
            tick(1);
        }
        assertEquals(1000, lost(mira));
        assertTrue(state.whereIs(entity(mira)).at().distance(new Point(2000, 6500)) > 1000);
        tick(ROUND);
        assertEquals(4000, lost(mira), "Only once for walking in, and 3 for being there");
        // Not through a wall
        final long other = state.make("rules:bog", at(8000, 1000));
        state.set(other, GLOWING);
        state.move(entity(mira), at(7600, 1000));
        final int before = lost(mira);
        state.move(other, at(8350, 1000));
        tick(ROUND);
        assertEquals(before, lost(mira));
    }

    /** During turns, rounds pass with the world's turn. */
    @Test
    void roundsFollowTheEncounter() {
        state.set(entity(TABLE), GLOWING);
        tick(ROUND / 2);
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(3 * ROUND);
        assertEquals(0, lost(TABLE));
        ann.ask(new ToServer.EndTurn(mira));
        tick(ROUND);
        assertEquals(Mode.TURN, ann.mode(mira));
        assertEquals(1000, lost(TABLE));
    }

    /** What takes several rounds comes to nothing if one stops in between. */
    @Test
    void someThingsTakeAWhile() {
        act(POLISH, TABLE);
        assertEquals(1, Collections.frequency(ann.told, "rules:starts"));
        // Three actions a round, so the fourth is a round later
        tick(ROUND - 5);
        assertTrue(isIn(TABLE, DULL));
        tick(10);
        assertTrue(isIn(TABLE, GLOWING));
        assertTrue(ann.told.contains("rules:glows"));
        assertTrue(ann.plans.get(mira).steps().isEmpty());

        state.set(entity(TABLE), DULL);
        act(POLISH, TABLE);
        tick(ROUND / 2);
        ann.ask(new ToServer.Stop(mira));
        tick(1);
        act(POLISH, TABLE);
        tick(ROUND - 10);
        assertTrue(isIn(TABLE, DULL));
        assertEquals(3, Collections.frequency(ann.told, "rules:starts"));
    }

    /**
     * What takes both several rounds and some of the way one can walk gets done, in or out of
     * turns.
     */
    @Test
    void someThingsTakeRoundsAndTheWay() {
        act("rules:buff", TABLE);
        tick(ROUND / 2 - 5);
        assertTrue(isIn(TABLE, DULL));
        tick(ROUND / 2 + 10);
        assertTrue(isIn(TABLE, GLOWING));
        assertTrue(ann.plans.get(mira).steps().isEmpty());

        state.set(entity(TABLE), DULL);
        ann.ask(new ToServer.TakeTurns(mira, true));
        act("rules:buff", TABLE);
        tick(5);
        assertTrue(isIn(TABLE, GLOWING));
    }

    /** Some things are for oneself, some for others, and most for others only. */
    @Test
    void someThingsAreForOneself() {
        final ThingId tom = game.enter("rules:person", "ann");
        tick(1);
        act("rules:tremble", mira);
        assertTrue(isIn(mira, SHAKY));
        act("rules:tremble", tom);
        tick(ROUND);
        assertFalse(isIn(tom, SHAKY));
        assertTrue(ann.told.contains(MessageIds.ACTION_CANNOT));
        assertFalse(ann.told.contains(MessageIds.THING_UNKNOWN));
        act("rules:grab", mira);
        assertTrue(ann.told.contains(MessageIds.THING_UNKNOWN));
        // This takes as long as walking half as far as one can in a round
        act("rules:calm", mira);
        tick(ROUND / 2 - 2);
        assertTrue(isIn(mira, SHAKY));
        tick(1);
        assertFalse(isIn(mira, SHAKY));
    }

    /** A state can slow a creature down, as much in turns as in real time. */
    @Test
    void someStatesSlowCreatures() {
        state.move(entity(mira), at(500, 7000));
        state.set(entity(mira), SHAKY);
        ann.walk(mira, 7500, 7000);
        tick(ROUND);
        assertEquals(500 + 3600, state.whereIs(entity(mira)).at().x(), 30);
        state.move(entity(mira), at(500, 7000));
        ann.ask(new ToServer.TakeTurns(mira, true));
        ann.walk(mira, 7500, 7000);
        tick(2 * ROUND);
        assertEquals(500 + 3600, state.whereIs(entity(mira)).at().x(), 30);
        assertEquals(0, ann.member(mira).moveLeft());
        act("rules:calm", mira);
        assertTrue(ann.told.contains(MessageIds.WALK_OUT_OF_MOVE));
        assertTrue(isIn(mira, SHAKY));
    }

    /** A creature that can't do anything notices nothing either, until it can again. */
    @Test
    void someStatesStopCreatures() {
        final ThingId tom = game.enter("rules:person", "ben");
        state.move(entity(tom), at(1000, 7000));
        tick(1);
        ann.walk(mira, 7000, 7000);
        tick(5);
        state.set(entity(mira), FROZEN);
        final Point there = state.whereIs(entity(mira)).at();
        state.move(entity(tom), at(6000, 7000));
        state.lose(entity(mira), "grit", 5000);
        act("rules:calm", mira);
        assertTrue(ann.told.contains(MessageIds.ACTION_HELPLESS));
        tick(ROUND);
        assertEquals(there, state.whereIs(entity(mira)).at());
        assertEquals(new Point(1000, 7000), ann.at(tom), "As far as Mira knows");
        tick(ROUND);
        assertFalse(isIn(mira, FROZEN));
        assertEquals(0, lost(mira), "Never more than full");
        assertEquals(new Point(6000, 7000), ann.at(tom));
    }

    /** A door doesn't close on anyone. */
    @Test
    void doorsNeedToBeClear() {
        state.set(entity(DOOR), GameState.OPEN);
        state.move(entity(mira), at(8000, 4000));
        tick(1);
        act("rules:shut", DOOR);
        tick(5);
        assertTrue(ann.told.contains(MessageIds.ACTION_BLOCKED));
        assertTrue(isIn(DOOR, GameState.OPEN));
        state.move(entity(mira), at(7300, 4000));
        tick(1);
        act("rules:shut", DOOR);
        tick(5);
        assertFalse(isIn(DOOR, GameState.OPEN));
    }

    /** A save keeps how far into a round things are, and how far along someone is. */
    @Test
    void savesKeepTheTime() throws IOException, PackException {
        state.set(entity(TABLE), GLOWING);
        tick(ROUND - 10);
        final long stone = state.make("rules:boulder", at(4000, 6500));
        final ThingId boulder = state.get(GameState.KIND, stone).id();
        tick(1);
        act(POLISH, boulder);
        tick(ROUND - 20);
        final Path file = folder.resolve("a.save");
        final int before = lost(TABLE);
        game.save(file);
        game = Game.load(file, packs.library());
        state = game.getState();
        ann.join(game);
        assertEquals(1000, before);
        tick(25);
        assertTrue(isIn(boulder, GLOWING));
        tick(ROUND - 25);
        assertEquals(2000, lost(TABLE));
    }
}
