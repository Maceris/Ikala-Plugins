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
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

/** Talks to people, and has quests and memories come of it. */
class TalkingTest extends GameFixture {

    private static final String QUEST = "trip:crumbs";
    private static final String SMITH = "trip:smith";

    /** Everything happens in the east room, right next to the goose. */
    @BeforeEach
    void comeCloser() {
        state.move(entity(mira), at(13_000, 5000));
        tick(1);
    }

    private void talk() {
        ann.ask(new ToServer.Order(mira, new Step.Talk(GOOSE), false));
        until(() -> !ann.talks.isEmpty());
    }

    private void pick(String reply) {
        ann.ask(new ToServer.Answer(mira, ann.talks.getFirst().number(), reply));
        tick(2);
    }

    private List<String> said() {
        return ann.said.stream().map(ToClient.Said::name).toList();
    }

    private List<ToClient.Offer> offers() {
        return ann.talks.getFirst().offers();
    }

    private List<String> replies() {
        return offers().stream().map(ToClient.Offer::reply).toList();
    }

    private String quest() {
        return ann.quests.isEmpty() ? null : ann.quests.getFirst().state();
    }

    private void giveMug() {
        state.put(entity(MUG), new Held(Relation.HELD_BY, entity(mira), Point.ZERO, 0));
        tick(1);
    }

    @Test
    void oneWalksThereAndTalks() {
        state.move(entity(mira), at(10_000, 2000));
        talk();
        assertEquals(List.of("honk"), said());
        assertEquals(List.of("ask", "annoy", "leave"), replies());
        assertTrue(ann.at(mira).distance(ann.at(GOOSE)) < 2000);
        assertEquals(List.of(new Step.Talk(GOOSE)), ann.plans.get(mira).steps());
    }

    @Test
    void theConversationGoesOnByItselfAndEnds() {
        talk();
        pick("ask");
        assertEquals(List.of("honk", "ask", "wants_crumbs", "honk"), said());
        assertEquals("accepted", quest());
        assertEquals(List.of("annoy", "show", "leave"), replies());
        pick("leave");
        assertEquals(List.of(), ann.talks);
        assertEquals(List.of(), ann.plans.get(mira).steps());
        assertFalse(ann.told.contains(MessageIds.TALK_OVER), "It ended as it should");
    }

    @Test
    void whatWasHeardBeforeIsToldFromWhatIsNew() {
        talk();
        pick("ask");
        assertEquals(List.of(), ann.said.getFirst().facts());
        assertEquals(List.of(ToClient.Said.AGAIN), ann.said.getLast().facts());
    }

    @Test
    void lockedRepliesSayWhyAndCantBePicked() {
        talk();
        pick("ask");
        assertTrue(
                offers().contains(new ToClient.Offer("show", "trip:empty")), () -> "" + offers());
        final int before = ann.said.size();
        pick("show");
        assertEquals(before, ann.said.size());
        assertEquals("accepted", quest());
        giveMug();
        assertEquals("achieved", quest());
        assertTrue(offers().contains(new ToClient.Offer("show", null)));
        pick("show");
        assertEquals("completed", quest());
        assertEquals("content", said().getLast());
        assertEquals(List.of(), ann.talks);
    }

    @Test
    void repliesThatArentOfferedDoNothing() {
        talk();
        pick("ask_smith");
        pick("nonsense");
        ann.ask(new ToServer.Answer(mira, 7, "ask"));
        tick(2);
        assertEquals(List.of("honk"), said());
    }

    @Test
    void anAchievedQuestGoesBackToItsLastStep() {
        talk();
        pick("ask");
        giveMug();
        assertEquals("achieved", quest());
        state.move(entity(MUG), at(12_000, 5000));
        tick(2);
        assertEquals("accepted", quest());
    }

    @Test
    void othersCanJoinInIfTheyAreThere() {
        final ThingId smith = made(SMITH, at(15_000, 5000));
        talk();
        pick("ask");
        assertTrue(replies().contains("ask_smith"));
        pick("ask_smith");
        assertEquals("asked_twice", quest());
        final ToClient.Said rumble =
                ann.said.stream()
                        .filter(one -> "rumbles".equals(one.name()))
                        .findFirst()
                        .orElseThrow();
        assertTrue(rumble.cast().contains(new ToClient.Part("smith", smith)));
        assertFalse(replies().contains("ask_smith"), "It is remembered");
    }

    /** Whoever hears of a quest knows those it names, and the others are introduced by lines. */
    @Test
    void peopleAreIntroduced() throws Exception {
        final ThingId smith = made(SMITH, at(15_000, 5000));
        final ThingId other = made(SMITH, at(16_000, 7000));
        talk();
        assertEquals(List.of(), ann.introduced);
        pick("ask");
        assertEquals(List.of(GOOSE), ann.introduced);
        final int named = ann.all.indexOf(new ToClient.Introduced(List.of(GOOSE)));
        assertTrue(named < ann.all.lastIndexOf(ann.said.getLast()), "The next line has the name");
        pick("ask_smith");
        assertEquals(List.of(GOOSE, smith), ann.introduced);
        assertFalse(ann.introduced.contains(other), "It is only that one");

        final Path save = folder.resolve("save");
        game.save(save);
        load(save);
        tick(2);
        assertEquals(List.of(GOOSE, smith), ann.introduced);
    }

    @Test
    void whatIsOfferedOnceIsGoneAfterwardsAndStatesChange() {
        talk();
        pick("annoy");
        assertFalse(replies().contains("annoy"));
        assertTrue(ann.things.get(mira).states().contains(new State("mood", "angry")));
        pick("leave");
        talk();
        assertFalse(replies().contains("annoy"));
    }

    @Test
    void someoneWhoTalksIsBusy() {
        final ThingId gorm = game.enter(PERSON, "ben");
        final TestPlayer ben = new TestPlayer(game, "ben");
        state.move(entity(gorm), at(14_000, 7000));
        talk();
        tick(1);
        assertEquals(ann.talks, ben.talks, "Everyone close hears and sees it");
        ben.ask(new ToServer.Answer(mira, 1, "ask"));
        tick(2);
        assertEquals(List.of("honk"), said(), "Only one of them answers");
        ben.ask(new ToServer.Order(gorm, new Step.Talk(GOOSE), false));
        until(() -> ben.told.contains(MessageIds.TALK_BUSY));
        pick("leave");
        ben.ask(new ToServer.Order(gorm, new Step.Talk(GOOSE), false));
        until(() -> !ben.talks.isEmpty());
        assertEquals(gorm, ben.talks.getFirst().who());
    }

    @Test
    void whoeverComesCloserHearsTheLastLine() {
        final ThingId gorm = game.enter(PERSON, "ben");
        final TestPlayer ben = new TestPlayer(game, "ben");
        talk();
        assertEquals(List.of(), ben.said, "There is a wall between them");
        state.move(entity(gorm), at(14_000, 7000));
        tick(2);
        assertEquals(1, ben.said.size());
        assertEquals("honk", ben.said.getFirst().name());
        assertEquals(1, ben.talks.size());
    }

    @Test
    void walkingAwayBreaksItOff() {
        talk();
        ann.walk(mira, 9000, 1000);
        until(() -> ann.talks.isEmpty());
        assertTrue(ann.told.contains(MessageIds.TALK_OVER));
    }

    @Test
    void itCanBeEndedAtAnyTime() {
        talk();
        ann.ask(new ToServer.EndTalk(mira));
        tick(2);
        assertEquals(List.of(), ann.talks);
        assertEquals(List.of(), ann.plans.get(mira).steps());
    }

    @Test
    void thingsHaveNothingToSay() {
        ann.ask(
                new ToServer.Order(
                        mira, new Step.Talk(new ThingId(TestPacks.HOUSE, "east_mug")), false));
        until(() -> ann.told.contains(MessageIds.TALK_NOTHING));
        assertEquals(List.of(), ann.talks);
    }

    @Test
    void aGameInTheMiddleOfItGoesOnLater() throws Exception {
        talk();
        pick("ask");
        final List<ToClient.Offer> before = offers();
        final Path save = folder.resolve("save");
        game.save(save);
        load(save);
        tick(2);
        assertEquals("accepted", quest());
        assertEquals(before, offers());
        assertEquals("honk", said().getLast());
        giveMug();
        pick("show");
        assertEquals("completed", quest());
        ann.said.clear();
        ann.ask(new ToServer.Order(mira, new Step.Talk(GOOSE), false));
        until(() -> !ann.said.isEmpty());
        assertEquals("content", ann.said.getFirst().name());
        assertEquals(List.of(ToClient.Said.AGAIN), ann.said.getFirst().facts());
    }
}
