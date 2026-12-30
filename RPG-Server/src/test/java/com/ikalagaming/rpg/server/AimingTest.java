package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests doing things from a distance, by tossing stones up to 4 m far. */
class AimingTest extends GameFixture {

    private static final String TOSS = "rules:toss";
    private static final State GLOWING = new State("glow", "glowing");

    private ThingId stone;

    @BeforeEach
    void pickUpAStone() {
        state.move(entity(mira), at(1000, 6000));
        stone = made("rules:rubble", at(1000, 7000));
        state.put(entity(stone), new Held(Relation.HELD_BY, entity(mira), Point.ZERO, 0));
        tick(1);
    }

    private void toss(ThingId patient) {
        ann.ask(new ToServer.Order(mira, new Step.Act(TOSS, patient, stone), false));
    }

    private void toss(int x, int y) {
        ann.ask(
                new ToServer.Order(
                        mira,
                        new Step.ActAt(TOSS, TestPacks.HOUSE, new Point(x, y), stone, 0),
                        false));
    }

    private boolean isDone() {
        return ann.plans.get(mira).steps().isEmpty();
    }

    /** What is close enough is hit from where one is, and what was tossed lies next to it. */
    @Test
    void closeThingsAreHitFromAfar() {
        toss(TABLE);
        until(() -> ann.told.contains("rules:tossed"));
        assertEquals(new Point(1000, 6000), ann.at(mira));
        assertEquals(List.of(new ToClient.Lost(TABLE, 2000, "warmth")), ann.lost);
        assertTrue(state.holding(entity(stone)).isEmpty());
        assertTrue(ann.at(stone).distance(ann.at(TABLE)) < 1500, () -> "At " + ann.at(stone));
        assertEquals(2000, ann.things.get(TABLE).missing().getFirst().amount());
    }

    /** One gets as close as it takes to do it well, and no closer. */
    @Test
    void farThingsAreApproached() {
        state.move(entity(GOOSE), at(6800, 1000));
        tick(1);
        toss(GOOSE);
        until(() -> ann.told.contains("rules:tossed"));
        final double away = ann.at(mira).distance(new Point(6800, 1000));
        assertTrue(away > 2000 && away < 2800, () -> "From " + away);
    }

    /** Nothing goes through walls, so one walks around them. */
    @Test
    void wallsAreInTheWay() {
        state.set(entity(DOOR), GameState.OPEN);
        state.move(entity(mira), at(7000, 1000));
        tick(2);
        toss(9500, 1000);
        until(() -> ann.told.contains("rules:lands"));
        assertTrue(ann.at(mira).x() > 7000 || ann.at(mira).y() > 1000);
        assertTrue(ann.at(stone).distance(new Point(9500, 1000)) < 500);
    }

    /** Something can be done to a place, and then what was used is what it is done to. */
    @Test
    void placesCanBeAimedAt() {
        toss(3000, 7000);
        until(() -> ann.told.contains("rules:lands"));
        assertEquals(new Point(3000, 7000), ann.at(stone));
        assertEquals(new Point(1000, 6000), ann.at(mira));
        assertTrue(ann.things.get(stone).states().contains(GLOWING));
        assertTrue(isDone());
    }

    /** What can't be aimed, isn't held or is nowhere is refused with a reason. */
    @Test
    void nonsenseIsRefused() {
        ann.ask(
                new ToServer.Order(
                        mira,
                        new Step.ActAt(
                                "rules:store", TestPacks.HOUSE, new Point(3000, 7000), stone, 0),
                        false));
        tick(1);
        assertTrue(ann.told.remove(MessageIds.ACTION_CANNOT));
        ann.ask(
                new ToServer.Order(
                        mira,
                        new Step.ActAt(TOSS, TestPacks.FIELD, new Point(1000, 1000), stone, 0),
                        false));
        tick(1);
        assertTrue(ann.told.remove(MessageIds.WALK_OTHER_MAP));
        toss(3_000_000, 7000);
        tick(1);
        assertTrue(ann.told.remove(MessageIds.WALK_NO_WAY));
        state.move(entity(stone), at(3000, 6000));
        tick(1);
        toss(3000, 7000);
        until(() -> ann.told.contains(MessageIds.ACTION_NOT_HELD));
        assertTrue(isDone());
        assertFalse(ann.told.contains("rules:lands"));
    }

    /** Only those who can see it learn that something was hurt. */
    @Test
    void whatIsNotSeenIsNotTold() {
        final ThingId ben = game.enter(PERSON, "ben");
        final TestPlayer other = new TestPlayer(game, "ben");
        state.move(entity(ben), at(18_000, 6000));
        tick(1);
        toss(TABLE);
        until(() -> ann.told.contains("rules:tossed"));
        assertEquals(1, ann.lost.size());
        assertEquals(List.of(), other.lost);
        assertFalse(other.told.contains("rules:tossed"));
    }

    /** Going into a room means going well inside, and not stopping in its doorway. */
    @Test
    void roomsAreEnteredProperly() {
        state.set(entity(DOOR), GameState.OPEN);
        tick(1);
        ann.ask(new ToServer.Order(mira, new Step.WalkInto(TestPacks.HOUSE, "east"), false));
        until(this::isDone);
        assertTrue(ann.at(mira).x() >= 8500, () -> "At " + ann.at(mira));
    }
}
