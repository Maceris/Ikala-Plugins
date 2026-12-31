package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests who notices whom, and what comes of it: a goose minds anyone being in the east room. */
class WatchesTest extends GameFixture {

    private static final String SNEAK = "rules:tremble";
    private static final String STOP = "rules:calm";

    /** Where the goose starts, which looks down the map from there. */
    private static final Point HOME = new Point(14_000, 6000);

    @BeforeEach
    void open() {
        packs.write(
                "rules/hiding.yml",
                """
                state: nerve!shaky
                seen: nerve!steady
                start: tremble
                stop: calm
                check: luck
                unseen: lucky
                reach: 5
                angle: 90
                """);
        packs.write(
                "trip/watches/geese.yml",
                """
                east: { by: rules:goose, map: house, area: east, if: "not is(actor, mood!angry)", go: bites }
                """);
        dice(100);
    }

    /** Have the dice need that much for someone not to be noticed, and start over. */
    private void dice(int against) {
        packs.write(
                "rules/checks/luck.yml",
                "{ total: 2d6, against: "
                        + against
                        + ", degrees: { lucky: total >= against, unlucky: otherwise } }");
        start(1);
        state.set(entity(DOOR), State.parse("openness!open").orElseThrow());
    }

    private void put(int x, int y) {
        state.move(entity(mira), at(x, y));
        tick(1);
    }

    private void hide() {
        ann.ask(new ToServer.Order(mira, new Step.Act(SNEAK, mira, null), false));
        tick(2);
        assertTrue(isHidden());
    }

    private boolean isHidden() {
        return is(mira, "nerve!shaky");
    }

    private boolean is(ThingId who, String written) {
        final State wanted = State.parse(written).orElseThrow();
        return wanted.equals(state.get(GameState.STATES, entity(who)).of(wanted.group()));
    }

    private boolean isMinded() {
        return !ann.said.isEmpty();
    }

    private long times(String message) {
        return ann.told.stream().filter(message::equals).count();
    }

    /** She is heard behind its back, and it comes, says so and goes back. */
    @Test
    void whoeverIsThereIsWalkedUpTo() {
        put(10_000, 5000);
        until(this::isMinded);
        assertEquals("bites", ann.said.getFirst().name());
        assertTrue(state.whereIs(entity(GOOSE)).at().distance(ann.at(mira)) <= 1500);
        assertEquals(
                state.whereIs(entity(GOOSE)).at().turnTo(ann.at(mira)),
                state.whereIs(entity(GOOSE)).turn());
        // It is angry at her, or rather she at it, so it doesn't mind her any more
        ann.ask(new ToServer.EndTalk(mira));
        until(() -> HOME.equals(state.whereIs(entity(GOOSE)).at()));
        tick(1);
        assertEquals(0, state.whereIs(entity(GOOSE)).turn());
        assertEquals(1, ann.said.stream().filter(said -> "bites".equals(said.name())).count());
    }

    /** Beyond its reach, behind a wall and outside the area, she is nobody's business. */
    @Test
    void notEveryoneIsNoticed() {
        put(8800, 5000);
        tick(2 * ROUND);
        assertFalse(isMinded(), "Too far away");
        put(7000, 6000);
        tick(2 * ROUND);
        assertFalse(isMinded(), "Not there at all");
        assertEquals(HOME, state.whereIs(entity(GOOSE)).at());
    }

    /** Someone who hides is only noticed in front, however bad their luck is. */
    @Test
    void hidingWorksBehindItsBack() {
        hide();
        put(14_000, 4500);
        tick(3 * ROUND);
        assertFalse(isMinded());
        assertEquals(0, times(MessageIds.HIDING_SEEN));
        put(14_000, 7500);
        until(this::isMinded);
        assertEquals(1, times(MessageIds.HIDING_SEEN));
        assertFalse(isHidden(), "There is no point any more");
    }

    /** Otherwise the dice are thrown once a round for as long as she is there. */
    @Test
    void luckIsTriedOnceARound() {
        dice(0);
        hide();
        put(14_000, 7500);
        tick(3 * ROUND - 10);
        assertEquals(3, times(MessageIds.HIDING_KEPT));
        assertFalse(isMinded());
        assertTrue(isHidden());
    }

    /** During turns that is once a turn, however long the player thinks. */
    @Test
    void thinkingIsntNoticed() {
        dice(0);
        hide();
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        put(14_000, 7500);
        tick(5 * ROUND);
        assertEquals(1, times(MessageIds.HIDING_KEPT));
        ann.ask(new ToServer.EndTurn(mira, true));
        until(() -> ann.member(mira).round() == 2 && !ann.member(mira).ended());
        tick(5 * ROUND);
        assertEquals(2, times(MessageIds.HIDING_KEPT));
    }

    /** Walking goes on, only slower. */
    @Test
    void hidingIsNoReasonToStop() {
        ann.walk(mira, 1000, 7000);
        tick(5);
        ann.ask(new ToServer.Order(mira, new Step.Act(SNEAK, mira, null), false));
        tick(2);
        assertTrue(isHidden());
        assertEquals(1, ann.plans.get(mira).steps().size());
        until(() -> new Point(1000, 7000).equals(ann.at(mira)));
        ann.walk(mira, 3000, 7000);
        ann.ask(new ToServer.Order(mira, new Step.Act(STOP, mira, null), false));
        until(() -> new Point(3000, 7000).equals(ann.at(mira)));
        assertFalse(isHidden());
    }

    /** Whoever starts to talk is there for all to see. */
    @Test
    void talkingEndsHiding() {
        hide();
        ann.ask(new ToServer.Order(mira, new Step.Talk(GOOSE), false));
        put(14_000, 5300);
        until(this::isMinded);
        assertEquals("honk", ann.said.getFirst().name());
        assertFalse(isHidden());
        // As long as she talks to it, it can't mind
        tick(ROUND);
        assertEquals(1, ann.said.size());
        ann.ask(new ToServer.EndTalk(mira));
        until(() -> ann.said.size() > 1);
        assertEquals("bites", ann.said.get(1).name());
    }

    /** Someone who can't do anything doesn't notice anything either. */
    @Test
    void theHelplessMindNothing() {
        state.set(entity(GOOSE), State.parse("nerve!frozen").orElseThrow());
        put(14_000, 7300);
        tick(20);
        assertFalse(isMinded());
        assertEquals(List.of(), ann.talks.stream().map(ToClient.Talk::with).toList());
    }
}
