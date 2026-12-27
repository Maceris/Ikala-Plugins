package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.function.BooleanSupplier;

/** Tests moving things around, with a ruleset that counts bulk instead of weight. */
class CarryingTest {

    private static final String GRAB = "rules:grab";
    private static final String LEAVE = "rules:leave";
    private static final String STORE = "rules:store";
    private static final String HAND = "rules:hand";
    private static final ThingId TABLE = new ThingId(TestPacks.HOUSE, "table");
    private static final ThingId MUG = new ThingId(TestPacks.HOUSE, "mug");
    private static final ThingId CRATE = new ThingId(TestPacks.HOUSE, "crate");
    private static final ThingId HIDDEN = new ThingId(TestPacks.HOUSE, "hidden_mug");
    private static final ThingId DOOR = new ThingId(TestPacks.HOUSE, "middle");

    @TempDir Path folder;
    private Game game;
    private GameState state;
    private TestPlayer ann;
    private ThingId mira;
    private ThingId tom;

    @BeforeEach
    void start() {
        game = Game.start(new TestPacks(folder).load(), "ann", 1);
        state = game.getState();
        mira = game.enter("rules:person", "ann");
        tom = game.enter("rules:person", "ann");
        ann = new TestPlayer(game, "ann");
        state.move(entity(mira), at(4000, 5500));
        state.move(entity(tom), at(1000, 7000));
        game.tick();
    }

    private static Position at(int x, int y) {
        return new Position(TestPacks.HOUSE, new Point(x, y), 0, 0);
    }

    private long entity(ThingId id) {
        return state.find(id).orElseThrow();
    }

    private ThingId made(String blueprint, Position position) {
        final long made = state.make(blueprint, position);
        game.tick();
        return state.get(GameState.KIND, made).id();
    }

    private void until(BooleanSupplier isSo) {
        for (int i = 0; i < 1000 && !isSo.getAsBoolean(); ++i) {
            game.tick();
        }
        assertTrue(isSo.getAsBoolean(), () -> "It never happened. Told " + ann.told);
    }

    private void act(String action, ThingId patient, ThingId instrument) {
        ann.told.clear();
        ann.ask(new ToServer.Order(mira, new Step.Act(action, patient, instrument), false));
        game.tick();
        until(() -> ann.plans.get(mira).steps().isEmpty());
        game.tick();
    }

    private ThingId holder(ThingId thing) {
        final Held held = state.get(GameState.HELD, entity(thing));
        return held == null ? null : state.get(GameState.KIND, held.holder()).id();
    }

    /** What someone takes goes where they go, and lies next to them once they put it down. */
    @Test
    void takenThingsComeAlong() {
        act(GRAB, TABLE, null);
        assertEquals(mira, holder(TABLE));
        assertEquals(TABLE, holder(MUG), "It is still on the table");
        ann.walk(mira, 2000, 2000);
        until(() -> new Point(2000, 2000).equals(ann.at(mira)));
        assertEquals(new Point(2000, 2000), state.whereIs(entity(MUG)).at());
        act(LEAVE, TABLE, null);
        assertNull(holder(TABLE));
        final Position now = state.whereIs(entity(TABLE));
        assertEquals(0, now.up());
        assertTrue(now.at().distance(new Point(2000, 2000)) >= 800, now::toString);
        ann.walk(mira, 4000, 6000);
        until(() -> new Point(4000, 6000).equals(ann.at(mira)));
        act(LEAVE, TABLE, null);
        assertTrue(ann.told.contains(MessageIds.ACTION_ALREADY));
    }

    /** A need counts everything on and in things too, and the first that isn't met is told. */
    @Test
    void needsAreChecked() {
        state.move(entity(mira), at(17_000, 3500));
        game.tick();
        // The crate, one mug on it and one in it
        act(GRAB, CRATE, null);
        assertEquals(mira, holder(CRATE));
        final ThingId mug = made("rules:mug", at(17_000, 4000));
        act(GRAB, mug, null);
        assertTrue(ann.told.contains("rules:full"));
        assertNull(holder(mug));
    }

    /** Moving things takes none of a round's actions if the ruleset says so. */
    @Test
    void takingIsFreeInTurns() {
        ann.ask(new ToServer.TakeTurns(mira, true));
        game.tick();
        act(GRAB, MUG, null);
        act(LEAVE, MUG, null);
        act(GRAB, MUG, null);
        assertEquals(mira, holder(MUG));
        assertEquals(3, ann.member(mira).actionsLeft());
    }

    /** One sees what is in something from right next to it, and remembers it from then on. */
    @Test
    void containersCanBeLookedInto() {
        state.move(entity(mira), at(14_000, 3000));
        game.tick();
        assertTrue(ann.things.containsKey(CRATE));
        assertFalse(ann.things.containsKey(HIDDEN));
        ann.goTo(mira, CRATE);
        until(() -> ann.things.containsKey(HIDDEN));
        assertEquals(CRATE, ann.things.get(HIDDEN).holder());
        ann.walk(mira, 14_000, 3000);
        until(() -> new Point(14_000, 3000).equals(ann.at(mira)));
        assertFalse(ann.things.get(HIDDEN).inSight());
        act(GRAB, HIDDEN, null);
        assertEquals(mira, holder(HIDDEN));
    }

    /** What was taken out while nobody looked is only missed by looking again. */
    @Test
    void containersCanSurprise() {
        state.move(entity(mira), at(17_000, 3000));
        game.tick();
        ann.goTo(mira, CRATE);
        until(() -> ann.things.containsKey(HIDDEN));
        ann.walk(mira, 12_000, 3000);
        until(() -> new Point(12_000, 3000).equals(ann.at(mira)));
        state.move(entity(HIDDEN), new Position(TestPacks.FIELD, new Point(1000, 1000), 0, 0));
        game.tick();
        assertTrue(ann.things.containsKey(HIDDEN));
        act(GRAB, HIDDEN, null);
        assertTrue(ann.told.contains(MessageIds.THING_GONE));
        assertFalse(ann.things.containsKey(HIDDEN));
    }

    /** A lid hides what is under it, also from whoever carries it. */
    @Test
    void lidsHideThings() {
        final ThingId chest = made("rules:chest", at(4000, 6500));
        final ThingId mug = made("rules:mug", at(6000, 6000));
        state.put(entity(mug), new Held(Relation.IN, entity(chest), Point.ZERO, 0));
        game.tick();
        assertFalse(ann.things.containsKey(mug));
        act(GRAB, chest, null);
        assertFalse(ann.things.containsKey(mug));
        act("rules:unlid", chest, null);
        assertTrue(ann.things.containsKey(mug));
    }

    /** People only give what they have, and nobody else can take it. */
    @Test
    void thingsChangeHands() {
        act(HAND, tom, null);
        assertTrue(ann.told.contains(MessageIds.ACTION_NEEDS_INSTRUMENT));
        act(HAND, tom, MUG);
        assertTrue(ann.told.contains(MessageIds.ACTION_NOT_HELD));
        act(GRAB, MUG, null);
        act(HAND, tom, MUG);
        assertEquals(tom, holder(MUG));
        act(GRAB, MUG, null);
        assertTrue(ann.told.contains(MessageIds.ACTION_CARRIED));
    }

    /** Things can't be where nothing can be. */
    @Test
    void someThingsCantBeMoved() {
        act(GRAB, DOOR, null);
        assertTrue(ann.told.contains(MessageIds.ACTION_CANNOT), "A door stays in its wall");
        act(GRAB, MUG, null);
        act(GRAB, MUG, null);
        assertTrue(ann.told.contains(MessageIds.ACTION_ALREADY));
        act(STORE, TABLE, MUG);
        assertTrue(ann.told.contains(MessageIds.ACTION_CANNOT), "Nothing goes into a table");
        final ThingId other = made("rules:mug", at(4000, 6000));
        act(STORE, MUG, other);
        assertTrue(ann.told.contains(MessageIds.ACTION_NOT_HELD));
        act(GRAB, other, null);
        act(STORE, MUG, other);
        assertEquals(MUG, holder(other));
        act(STORE, other, MUG);
        assertTrue(ann.told.contains(MessageIds.ACTION_CANNOT), "It would be in itself");
    }

    /** Something big needs a place, and isn't put through a wall or into another thing. */
    @Test
    void bigThingsNeedRoom() {
        final ThingId boulder = made("rules:boulder", at(4000, 6500));
        act(GRAB, boulder, null);
        state.move(entity(mira), at(500, 2000));
        game.tick();
        act(LEAVE, boulder, null);
        assertNull(holder(boulder));
        assertTrue(state.whereIs(entity(boulder)).at().x() >= 600, "The wall is at 0");
        act(GRAB, boulder, null);
        state.move(entity(mira), at(3000, 1500));
        for (int x = -1; x <= 1; ++x) {
            for (int y = -1; y <= 1; ++y) {
                if (x != 0 || y != 0) {
                    made("rules:boulder", at(3000 + 1000 * x, 1500 + 1000 * y));
                }
            }
        }
        act(LEAVE, boulder, null);
        assertTrue(ann.told.contains(MessageIds.ACTION_NO_ROOM));
        assertEquals(mira, holder(boulder));
    }

    /** Someone something big falls on can walk out from under it, but not back through it. */
    @Test
    void nobodyIsStuckUnderThings() {
        made("rules:boulder", state.whereIs(entity(mira)));
        ann.walk(mira, 2500, 6500);
        until(() -> new Point(2500, 6500).equals(ann.at(mira)));
        ann.walk(mira, 4000, 5500);
        until(() -> ann.plans.get(mira).steps().isEmpty());
        assertTrue(ann.at(mira).distance(new Point(4000, 5500)) >= 799);
    }
}
