package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Has characters do things about what only another one of their player's knows of. */
class TellingEachOtherTest extends GameFixture {

    /** Another one of Ann's, in the east room with the goose. */
    private ThingId tom;

    @BeforeEach
    void enter() {
        tom = game.enter(PERSON, "ann");
        state.move(entity(tom), at(12_000, 2000));
        // Out of the way of what can be seen through the door
        state.move(entity(mira), at(1000, 7000));
        tick(1);
        assertTrue(ann.things.containsKey(GOOSE));
        assertFalse(knows(mira, GOOSE));
        ann.told.clear();
    }

    private boolean knows(ThingId who, ThingId thing) {
        return state.get(Parts.KNOWLEDGE, entity(who)).view(thing) != null;
    }

    private void open(ThingId thing) {
        state.set(entity(thing), new State(GameState.OPENNESS, "open"));
        tick(1);
    }

    private void untilDone() {
        until(() -> ann.plans.get(mira).steps().isEmpty());
    }

    private int distance(ThingId thing) {
        return (int) state.whereIs(entity(mira)).at().distance(state.whereIs(entity(thing)).at());
    }

    @Test
    void goesWhereAnotherSeesSomething() {
        open(DOOR);
        assertFalse(knows(mira, GOOSE));
        ann.goTo(mira, GOOSE);
        tick(1);
        untilDone();
        assertEquals(List.of(), ann.told);
        assertTrue(distance(GOOSE) < 1500, () -> "" + distance(GOOSE));
    }

    /** What the player sees counts, not what the character remembers. */
    @Test
    void goesWhereItIsNow() {
        open(DOOR);
        state.move(entity(mira), at(10_000, 4000));
        tick(1);
        assertTrue(knows(mira, GOOSE));
        state.move(entity(mira), at(1000, 7000));
        tick(1);
        state.move(entity(GOOSE), at(18_000, 6500));
        tick(1);
        ann.goTo(mira, GOOSE);
        tick(1);
        // Even while she is on her way
        state.move(entity(GOOSE), at(9000, 1000));
        tick(1);
        untilDone();
        assertEquals(List.of(), ann.told);
        assertTrue(distance(GOOSE) < 1500, () -> "" + distance(GOOSE));
    }

    @Test
    void followsWhomAnotherSees() {
        open(DOOR);
        assertFalse(knows(mira, GOOSE));
        ann.ask(new ToServer.Order(mira, new Step.Follow(GOOSE), false));
        until(() -> distance(GOOSE) < 2500);
        assertEquals(List.of(), ann.told);
    }

    /** She has to look into the crate for herself first. */
    @Test
    void findsWhatAnotherSawInSomething() {
        open(DOOR);
        state.move(entity(tom), at(17_000, 2000));
        tick(1);
        assertTrue(ann.things.containsKey(HIDDEN_MUG));
        state.move(entity(mira), at(1000, 7000));
        state.move(entity(tom), at(12_000, 6000));
        tick(1);
        ann.goTo(mira, HIDDEN_MUG);
        tick(1);
        untilDone();
        assertEquals(List.of(), ann.told);
        assertTrue(state.get(Parts.KNOWLEDGE, entity(mira)).view(HIDDEN_MUG).inSight());
    }

    /** If nobody sees that it went, whoever goes there finds out. */
    @Test
    void findsOutThatItIsGone() {
        open(DOOR);
        state.move(entity(mira), at(1000, 7000));
        state.move(entity(tom), at(1000, 6000));
        tick(1);
        state.move(entity(GOOSE), new Position(TestPacks.FIELD, new Point(1000, 1000), 0, 0));
        tick(1);
        ann.goTo(mira, GOOSE);
        tick(1);
        untilDone();
        assertEquals(List.of(MessageIds.THING_GONE), ann.told);
    }

    /** What others have seen is only theirs to tell. */
    @Test
    void otherPlayersTellNothing() {
        final ThingId bo = game.enter(PERSON, "ben");
        final TestPlayer ben = new TestPlayer(game, "ben");
        tick(1);
        ben.told.clear();
        assertFalse(ben.things.containsKey(GOOSE));
        ben.goTo(bo, GOOSE);
        tick(1);
        assertEquals(List.of(MessageIds.THING_UNKNOWN), ben.told);
        assertFalse(knows(bo, GOOSE));
        // Being told doesn't happen by itself either
        assertFalse(knows(mira, GOOSE));
    }
}
