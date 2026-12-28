package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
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
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Tests doing things to things, with a ruleset that has three actions a round, 2d6 and no such
 * thing as hit points.
 */
class BreakingTest {

    private static final String SHOVE = "rules:shove";
    private static final String HEAVE = "rules:heave";
    private static final ThingId TABLE = new ThingId(TestPacks.HOUSE, "table");
    private static final ThingId MUG = new ThingId(TestPacks.HOUSE, "mug");
    private static final ThingId DOOR = new ThingId(TestPacks.HOUSE, "middle");
    private static final ThingId GOOSE = new ThingId(TestPacks.HOUSE, "goose");

    /** How many steps of time a round has. */
    private static final int ROUND = 6 * Game.STEPS_PER_SECOND;

    @TempDir Path folder;
    private TestPacks packs;
    private Game game;
    private TestPlayer ann;
    private ThingId mira;

    @BeforeEach
    void write() {
        packs = new TestPacks(folder.resolve("packs"));
        start(1);
    }

    private void start(long seed) {
        game = Game.start(packs.load(), "ann", seed);
        mira = game.enter("rules:person", "ann");
        ann = new TestPlayer(game, "ann");
        game.getState().move(entity(mira), at(4000, 5200));
        game.tick();
    }

    private static Position at(int x, int y) {
        return new Position(TestPacks.HOUSE, new Point(x, y), 0, 0);
    }

    private long entity(ThingId id) {
        return game.getState().find(id).orElseThrow();
    }

    private boolean isThere(ThingId id) {
        return game.getState().find(id).isPresent();
    }

    private void act(String action, ThingId patient, ThingId instrument) {
        ann.ask(new ToServer.Order(mira, new Step.Act(action, patient, instrument), false));
    }

    private void tick(int times) {
        for (int i = 0; i < times; ++i) {
            game.tick();
        }
    }

    private void until(BooleanSupplier isSo) {
        for (int i = 0; i < 40 * ROUND && !isSo.getAsBoolean(); ++i) {
            game.tick();
        }
        assertTrue(isSo.getAsBoolean(), () -> "It never happened. Told " + ann.told);
    }

    private long tries() {
        return ann.told.stream()
                .filter(message -> List.of("rules:well", "rules:badly").contains(message))
                .count();
    }

    private List<Position> rubble() {
        final List<Position> out = new ArrayList<>();
        for (long thing : game.getState().things()) {
            if ("rules:rubble".equals(game.getState().blueprint(thing).id())) {
                out.add(game.getState().whereIs(thing));
            }
        }
        return out;
    }

    /**
     * A thing takes a while to break, then its pieces lie where it was, and so does what it held.
     */
    @Test
    void thingsBreakIntoPieces() {
        game.getState().set(entity(TABLE), new State("paint", "red"));
        act(SHOVE, TABLE, null);
        tick(1);
        assertEquals(1, tries());
        until(() -> !isThere(TABLE));
        assertEquals(List.of(at(3500, 4000), at(4500, 4000)), rubble());
        assertEquals(at(4000, 4000), game.getState().whereIs(entity(MUG)));
        assertFalse(ann.things.containsKey(TABLE));
        assertTrue(ann.plans.get(mira).steps().isEmpty());
        // The table's 12 take six goes that work
        assertEquals(6, ann.told.stream().filter("rules:well"::equals).count());
        assertTrue(ann.told.contains("rules:ruined"));
        for (ThingView view : ann.things.values()) {
            if ("rules:rubble".equals(view.blueprint())) {
                assertTrue(view.states().contains(new State("paint", "red")));
            }
        }
    }

    /** In real time one can do as much in a round as in a turn, and no more. */
    @Test
    void roundsLimitWhatOneDoes() {
        act(SHOVE, TABLE, null);
        tick(ROUND);
        assertEquals(3, tries());
        // Asking again and again doesn't make it faster
        for (int i = 0; i < ROUND; ++i) {
            act(SHOVE, TABLE, null);
            tick(1);
        }
        assertEquals(6, tries());
    }

    /** Turns give the same rolls and the same result as real time does. */
    @Test
    void turnsGoTheSameWay() {
        for (long seed = 1; seed <= 5; ++seed) {
            start(seed);
            act(SHOVE, TABLE, null);
            until(() -> !isThere(TABLE));
            final List<ToClient.Told> real = told();
            final List<Position> pieces = rubble();

            start(seed);
            ann.ask(new ToServer.TakeTurns(mira, true));
            act(SHOVE, TABLE, null);
            until(
                    () -> {
                        if (ann.told.removeIf(MessageIds.ACTION_OUT_OF_ACTIONS::equals)) {
                            assertEquals(0, ann.member(mira).actionsLeft());
                            ann.ask(new ToServer.EndTurn(mira));
                        } else if (ann.mode(mira) == Mode.TURN && ann.plans.get(mira).held()) {
                            ann.ask(new ToServer.CarryOn(mira));
                        }
                        return !isThere(TABLE);
                    });
            assertEquals(real, told());
            assertEquals(pieces, rubble());
        }
    }

    /**
     * What the rules had said.
     *
     * @return The messages of the pack, with their rolls.
     */
    private List<ToClient.Told> told() {
        final List<ToClient.Told> out = new ArrayList<>();
        for (ToClient message : ann.all) {
            if (message instanceof ToClient.Told told && told.message().startsWith("rules:")) {
                // When something is said decides how, and turns take longer
                out.add(new ToClient.Told(told.message(), told.values(), 0));
            }
        }
        return out;
    }

    /** Going in and out of turns doesn't give anyone more to do. */
    @Test
    void turnsDontGiveMoreActions() {
        act(SHOVE, TABLE, null);
        tick(1);
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        assertEquals(2, ann.member(mira).actionsLeft());
        ann.ask(new ToServer.TakeTurns(mira, false));
        ann.ask(new ToServer.CarryOn(mira));
        tick(10);
        assertEquals(Mode.REAL_TIME, ann.mode(mira));
        assertEquals(1, tries());
        tick(ROUND / 3);
        assertEquals(2, tries());
    }

    /** A creature that isn't in the party does as much in the world's turn as in any round. */
    @Test
    void theWorldActsInItsTurn() {
        game.getState().move(entity(GOOSE), at(4000, 2800));
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        game.order(GOOSE, new Step.Act(SHOVE, TABLE, null), false);
        tick(ROUND);
        assertEquals(0, tries());
        ann.ask(new ToServer.EndTurn(mira));
        until(() -> ann.member(mira).round() == 2);
        // Those who see it are told
        assertEquals(3, tries());
    }

    /** A game goes on after loading as it would have, down to the rolls. */
    @Test
    void savesKeepTheDice() throws IOException, PackException {
        act(SHOVE, TABLE, null);
        tick(ROUND + 7);
        final Path file = folder.resolve("a.save");
        game.save(file);
        ann.all.clear();
        until(() -> !isThere(TABLE));
        final List<ToClient.Told> expected = told();
        final long time = expected.size();
        game = Game.load(file, packs.library());
        ann.all.clear();
        ann.join(game);
        until(() -> !isThere(TABLE));
        assertEquals(expected, told());
        assertTrue(time > 0);
    }

    /** A broken door stays in its wall, open, with its pieces on the side it was broken from. */
    @Test
    void openingsLeaveAHole() {
        game.getState().move(entity(mira), at(7000, 4000));
        tick(1);
        act(SHOVE, DOOR, null);
        until(() -> ann.told.contains("rules:well") && ann.plans.get(mira).steps().isEmpty());
        assertEquals(
                GameState.OPEN,
                game.getState().get(GameState.STATES, entity(DOOR)).of(GameState.OPENNESS));
        assertEquals(1, rubble().size());
        assertTrue(rubble().getFirst().at().x() < 8000 - 100);
        ann.walk(mira, 9000, 4000);
        until(() -> new Point(9000, 4000).equals(ann.at(mira)));
    }

    /** What one holds makes a difference, but only while one holds it. */
    @Test
    void toolsMatter() {
        final ThingId boulder = made("rules:boulder", at(2000, 5200));
        act(SHOVE, boulder, null);
        until(() -> ann.told.contains("rules:too_stubborn"));
        assertTrue(ann.plans.get(mira).steps().isEmpty(), "There is no point in going on");

        final ThingId stone = made("rules:boulder", at(4000, 7000));
        act(SHOVE, boulder, stone);
        until(() -> ann.told.contains(MessageIds.ACTION_NOT_HELD));
        game.getState().put(entity(stone), new Held(Relation.HELD_BY, entity(mira), Point.ZERO, 0));
        tick(1);
        act(SHOVE, boulder, stone);
        until(
                () ->
                        !new State("shape", "whole")
                                .equals(
                                        game.getState()
                                                .get(GameState.STATES, entity(boulder))
                                                .of("shape")));
        final ToClient.Told told =
                told().stream()
                        .filter(one -> "rules:well".equals(one.message()))
                        .reduce((first, second) -> second)
                        .orElseThrow();
        assertTrue(
                told.values()
                        .contains(new ToClient.Value(MessageIds.INSTRUMENT, stone.toString())));
        assertNotNull(value(told, MessageIds.TOTAL));
        assertEquals("5", value(told, MessageIds.AGAINST));
    }

    /** Something big is only in the way while it stands somewhere, not while someone carries it. */
    @Test
    void carriedThingsAreNotInTheWay() {
        final ThingId stone = made("rules:boulder", at(4000, 7000));
        game.getState().put(entity(stone), new Held(Relation.HELD_BY, entity(mira), Point.ZERO, 0));
        ann.walk(mira, 2000, 5200);
        until(() -> new Point(2000, 5200).equals(ann.at(mira)));
        act(SHOVE, TABLE, stone);
        until(() -> tries() > 0);
    }

    private static String value(ToClient.Told told, String name) {
        return told.values().stream()
                .filter(value -> value.name().equals(name))
                .map(ToClient.Value::value)
                .findFirst()
                .orElse(null);
    }

    private ThingId made(String blueprint, Position position) {
        final long made = game.getState().make(blueprint, position);
        tick(1);
        return game.getState().get(GameState.KIND, made).id();
    }

    /** What makes no sense is refused with a reason. */
    @Test
    void nonsenseIsRefused() {
        act("rules:dance", TABLE, null);
        tick(1);
        assertTrue(ann.told.contains(MessageIds.ACTION_UNKNOWN));
        act(SHOVE, MUG, null);
        tick(1);
        assertTrue(ann.told.contains(MessageIds.ACTION_CANNOT), "It isn't made of anything");
        act(SHOVE, GOOSE, null);
        tick(1);
        assertTrue(ann.told.contains(MessageIds.THING_UNKNOWN));
        game.getState().move(entity(GOOSE), at(4500, 6000));
        final ThingId stone = made("rules:boulder", at(4000, 7000));
        game.getState()
                .put(entity(stone), new Held(Relation.HELD_BY, entity(GOOSE), Point.ZERO, 0));
        tick(1);
        act(SHOVE, stone, null);
        until(() -> ann.told.contains(MessageIds.ACTION_CARRIED));
        assertEquals(0, tries());
    }

    /** Something without an end is done once, and rules that go round in circles are stopped. */
    @Test
    void someThingsAreDoneOnce() {
        act(HEAVE, TABLE, null);
        tick(1);
        assertTrue(ann.plans.get(mira).steps().isEmpty());
        assertEquals(
                new State("paint", "red"),
                game.getState().get(GameState.STATES, entity(TABLE)).of("paint"));
    }
}
