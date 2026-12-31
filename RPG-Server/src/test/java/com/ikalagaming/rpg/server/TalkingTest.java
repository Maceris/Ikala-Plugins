package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import com.ikalagaming.rpg.talk.TalkFacts;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
        assertFalse(ann.said.getFirst().facts().contains(TalkFacts.AGAIN));
        assertTrue(ann.said.getFirst().facts().contains(TalkFacts.FIRST));
        assertTrue(
                ann.said.getLast().facts().containsAll(List.of(TalkFacts.AGAIN, TalkFacts.LATER)));
    }

    @Test
    void lockedRepliesSayWhyAndCantBePicked() {
        talk();
        pick("ask");
        assertTrue(
                offers().contains(new ToClient.Offer("show", null, "trip:empty", 0, null)),
                () -> "" + offers());
        final int before = ann.said.size();
        pick("show");
        assertEquals(before, ann.said.size());
        assertEquals("accepted", quest());
        giveMug();
        assertEquals("achieved", quest());
        assertTrue(offers().contains(new ToClient.Offer("show", null, null, 0, null)));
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

    private ToClient.Attempt attempt(String reply) {
        return offers().stream()
                .filter(one -> one.reply().equals(reply))
                .findFirst()
                .orElseThrow()
                .attempt();
    }

    private void roll() {
        ann.ask(new ToServer.Roll(mira));
        tick(2);
    }

    /** Whoever tries something reads how hard that is and why, and the dice wait for the player. */
    @Test
    void whatIsTriedWaitsForTheDice() throws Exception {
        talk();
        pick("annoy");
        // The goose is as hard to charm as it is charming, with 10 and its bonus of 1
        assertEquals(
                new ToClient.Attempt("charm", 1, 11, List.of(), List.of("trip:empty")),
                attempt("coax"));
        pick("ask");
        assertEquals(List.of("trip:empty"), attempt("coax").helps());
        final int before = ann.said.size();
        pick("coax");
        assertTrue(ann.member(mira).rolling());
        assertEquals("coax", ann.talks.getFirst().rolling());
        pick(null);
        assertFalse(ann.member(mira).rolling());
        assertNull(ann.talks.getFirst().rolling());
        roll();
        assertEquals(before, ann.said.size(), "There was nothing left to roll for");
        pick("coax");
        pick("boast");
        assertEquals("coax", ann.talks.getFirst().rolling(), "It has to be taken back first");
        pick(null);
        pick("boast");
        assertEquals("boast", ann.talks.getFirst().rolling());

        final Path save = folder.resolve("save");
        game.save(save);
        load(save);
        tick(2);
        assertTrue(ann.member(mira).rolling());
        ann.said.clear();
        roll();
        assertEquals(List.of("boast", "content"), said());
        assertTrue(ann.told.contains(MessageIds.TALK_ROLLED));
        assertFalse(ann.member(mira).rolling());
        assertEquals(List.of(), ann.talks);
    }

    /** One try is all there is for the whole party, unless it failed and the pack allows more. */
    @Test
    void whatWasTriedIsOver() {
        final ThingId gorm = game.enter(PERSON, "ann");
        state.move(entity(gorm), at(14_000, 7000));
        talk();
        pick("annoy");
        pick("plead");
        roll();
        assertEquals("honk", said().getLast(), "Nobody rolls that high");
        assertTrue(replies().contains("plead"));
        pick("boast");
        roll();
        assertEquals("content", said().getLast(), "Nobody rolls that low");

        ann.talks = List.of();
        ann.ask(new ToServer.Order(gorm, new Step.Talk(GOOSE), false));
        until(() -> !ann.talks.isEmpty());
        ann.ask(new ToServer.Answer(gorm, ann.talks.getFirst().number(), "annoy"));
        tick(2);
        assertTrue(replies().containsAll(List.of("plead", "coax")), () -> "" + replies());
        assertFalse(replies().contains("boast"));
    }

    /** Both ways it can go lead somewhere, and the dice say which. */
    @Test
    void theDiceDecide() {
        final Set<String> seen = new HashSet<>();
        for (long seed = 1; seed < 20 && seen.size() < 2; ++seed) {
            start(seed);
            comeCloser();
            talk();
            pick("annoy");
            pick("coax");
            roll();
            final String last = said().getLast();
            assertEquals("content".equals(last), ann.talks.isEmpty());
            seen.add(last);
        }
        assertEquals(Set.of("content", "honk"), seen);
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
        assertTrue(ann.said.getFirst().facts().contains(TalkFacts.AGAIN));
    }
}
