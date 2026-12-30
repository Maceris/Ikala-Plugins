package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Some things wait for the player to roll the dice, and nothing else does. */
class RollingTest extends GameFixture {

    private static final String TUG = "rules:tug";

    @BeforeEach
    void enter() {
        state.move(entity(mira), at(4000, 3000));
        tick(1);
    }

    private void tug() {
        ann.ask(new ToServer.Order(mira, new Step.Act(TUG, TABLE, null), false));
    }

    private void roll() {
        ann.ask(new ToServer.Roll(mira));
    }

    private boolean isRolling() {
        return ann.member(mira).rolling();
    }

    private long tries() {
        return ann.told.stream()
                .filter(told -> "rules:well".equals(told) || "rules:badly".equals(told))
                .count();
    }

    /** The world goes on while the character waits. */
    @Test
    void itWaitsForThePlayer() {
        tug();
        until(this::isRolling);
        game.order(GOOSE, new Step.WalkTo(TestPacks.HOUSE, at(16_000, 6000).at()), false);
        tick(3 * ROUND);
        assertTrue(isRolling());
        assertEquals(0, tries());
        assertEquals(at(16_000, 6000).at(), state.whereIs(entity(GOOSE)).at());
        roll();
        tick(1);
        assertEquals(1, tries());
        assertFalse(isRolling());
    }

    /** Someone who tries again is asked again, as soon as they can. */
    @Test
    void everyTryIsAsked() {
        tug();
        int rolled = 0;
        while (ann.things.containsKey(TABLE)) {
            until(this::isRolling);
            assertEquals(rolled, tries());
            roll();
            tick(1);
            assertEquals(++rolled, tries());
        }
        assertTrue(ann.plans.get(mira).steps().isEmpty());
    }

    /** A roll that nobody asked for isn't kept for later. */
    @Test
    void rollsAreNotSaved() {
        roll();
        tick(1);
        tug();
        until(this::isRolling);
        tick(5);
        assertEquals(0, tries());
        ann.ask(new ToServer.Stop(mira));
        tick(1);
        assertFalse(isRolling());
        roll();
        tick(5);
        tug();
        until(this::isRolling);
        assertEquals(0, tries());
    }

    /** Thinking about it costs nothing, and rolling costs what the action does. */
    @Test
    void turnsPayForTheRoll() {
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        final int before = ann.member(mira).actionsLeft();
        tug();
        until(this::isRolling);
        assertEquals(before, ann.member(mira).actionsLeft());
        ann.ask(new ToServer.EndTurn(mira, true));
        tick(1);
        assertFalse(isRolling());
        assertEquals(0, tries());
        until(() -> ann.mode(mira) == ToClient.Mode.TURN);
        ann.ask(new ToServer.CarryOn(mira));
        until(this::isRolling);
        roll();
        tick(1);
        assertEquals(1, tries());
        assertTrue(ann.member(mira).actionsLeft() < before);
    }

    /** Nobody waits for the dice of someone who isn't there, or whom nobody plays. */
    @Test
    void othersRollThemselves() {
        final TestPlayer ben = new TestPlayer(game, "ben");
        state.move(entity(GOOSE), at(4000, 5000));
        tick(1);
        final long before = state.shared(Parts.ROLLS).state();
        game.order(GOOSE, new Step.Act(TUG, TABLE, null), false);
        tick(1);
        final long after = state.shared(Parts.ROLLS).state();
        assertTrue(before != after, "Nobody plays the goose");
        game.order(GOOSE, new Step.WalkTo(TestPacks.HOUSE, at(4000, 5000).at()), false);
        tug();
        until(this::isRolling);
        tick(1);
        assertTrue(ben.member(mira).rolling(), "Others see whom they wait for");
        game.leave("ann");
        tick(3);
        assertTrue(after != state.shared(Parts.ROLLS).state());
        assertFalse(ben.member(mira).rolling());
    }

    /** One ends one's turn alone, and can take that back while someone else has theirs. */
    @Test
    void turnsEndOneByOne() {
        final ThingId tom = game.enter(PERSON, "ann");
        state.move(entity(tom), at(3000, 3000));
        tick(1);
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        assertEquals(ann.member(mira).encounter(), ann.member(tom).encounter());
        assertTrue(ann.member(mira).encounter() > 0);
        ann.ask(new ToServer.EndTurn(mira, true));
        tick(1);
        assertTrue(ann.member(mira).ended());
        assertFalse(ann.member(tom).ended());
        ann.ask(new ToServer.EndTurn(mira, false));
        tick(1);
        assertFalse(ann.member(mira).ended());
        ann.ask(new ToServer.EndTurn(mira, true));
        ann.ask(new ToServer.EndTurn(tom, true));
        tick(1);
        assertEquals(ToClient.Mode.WORLD_TURN, ann.mode(mira));
        ann.ask(new ToServer.EndTurn(mira, false));
        tick(1);
        assertEquals(ToClient.Mode.WORLD_TURN, ann.mode(mira), "It is too late");
    }
}
