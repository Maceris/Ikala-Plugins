package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

/**
 * Tests what people think of characters, what they can be asked about, and what they say unasked.
 */
class VarietyTest extends GameFixture {

    /** How many steps of time are in a round of these packs, and a few more. */
    private static final int ROUND = 125;

    private static final String BARKS = "trip/barks/yard.yml";

    private ThingId smith;

    @BeforeEach
    void open() {
        packs.write(
                "rules/manners.yml",
                """
                attitudes: { cold: -100, plain: -9, warm: 10 }
                manners:
                  - { manner: rude, if: "attitude(speaker, listener) < 0 - 9" }
                  - { manner: plain }
                """);
        packs.write(
                "trip/dialogs/smith.yml",
                """
                cast: { smith: smith }
                start: [{ if: "attitude(smith, actor) <= 0 - 90", go: silent }, { go: hello }]
                lines:
                  hello: { replies: [ask, praise, annoy, more, leave] }
                  silent: {}
                  likes: { do: { attitude: { smith: 30 } }, go: hello }
                  hates: { do: { attitude: { smith: -70 } }, go: hello }
                replies:
                  ask: { use: topics, go: hello }
                  praise: { go: likes }
                  annoy: { go: hates }
                  more: { menu: [joke] }
                  joke: { go: hello }
                  leave: {}
                """);
        packs.write(
                "trip/topics.yml",
                "{ weather: {}, crumbs: { if: \"quest(crumbs!active) and has(other, creature)\" } }");
        play();
    }

    private void play() {
        start(1);
        state.move(entity(mira), at(12_000, 3000));
        smith = made("trip:smith", at(13_000, 3000));
        tick(1);
    }

    private void talk() {
        ann.ask(new ToServer.Order(mira, new Step.Talk(smith), false));
        until(() -> !ann.talks.isEmpty());
    }

    private void pick(String reply) {
        ann.ask(new ToServer.Answer(mira, ann.talks.getFirst().number(), reply));
        tick(2);
    }

    private List<String> facts() {
        return ann.said.getLast().facts();
    }

    /** What is in a menu is offered with the name of that, and the game finds some of it. */
    @Test
    void menusAndTopicsAreOffered() {
        talk();
        final List<ToClient.Offer> offers = ann.talks.getFirst().offers();
        assertEquals(
                List.of("ask/trip:weather", "praise", "annoy", "joke", "leave"),
                offers.stream().map(ToClient.Offer::reply).toList());
        assertEquals("ask", offers.getFirst().menu());
        assertEquals("more", offers.get(3).menu());
        pick("ask");
        assertEquals("hello", ann.said.getLast().name(), "A menu isn't an answer");
        assertEquals(1, ann.said.size());
        pick("ask/trip:crumbs");
        assertEquals(1, ann.said.size(), "Nobody knows of that yet");
        pick("ask/trip:weather");
        assertEquals(
                List.of("hello", "ask/trip:weather", "hello"),
                ann.said.stream().map(ToClient.Said::name).toList());
        assertTrue(ann.said.get(1).facts().contains("to:creature"));
        pick("joke");
        assertEquals("hello", ann.said.getLast().name());
    }

    /** It goes up and down between the ends, is told, and changes how someone speaks. */
    @Test
    void peopleChangeTheirMind() throws Exception {
        talk();
        assertTrue(facts().containsAll(List.of("attitude:plain", "manner:plain", "mood!calm")));
        pick("praise");
        assertTrue(ann.told.contains(MessageIds.ATTITUDE_BETTER));
        assertTrue(facts().contains("attitude:warm"));
        for (int i = 0; i < 3; ++i) {
            pick("praise");
        }
        ann.told.clear();
        pick("praise");
        assertFalse(ann.told.contains(MessageIds.ATTITUDE_BETTER), "It can't get any better");
        assertEquals(100, state.get(Parts.ATTITUDES, entity(smith)).of(mira));
        pick("annoy");
        pick("annoy");
        assertTrue(ann.told.contains(MessageIds.ATTITUDE_WORSE));
        assertTrue(facts().containsAll(List.of("attitude:cold", "manner:rude")));
        pick("annoy");
        pick("leave");

        final Path save = folder.resolve("save");
        game.save(save);
        load(save);
        tick(1);
        assertEquals(-100, state.get(Parts.ATTITUDES, entity(smith)).of(mira));
        ann.said.clear();
        ann.ask(new ToServer.Order(mira, new Step.Talk(smith), false));
        until(() -> !ann.said.isEmpty());
        assertEquals("silent", ann.said.getFirst().name());
    }

    private void bark(String text) {
        packs.write("trip/people/baker.yml", "{ tags: [creature], round: 0.3, height: 1.7 }");
        packs.write(BARKS, text);
        play();
    }

    private List<String> barked() {
        return ann.barked.stream().map(ToClient.Barked::bark).toList();
    }

    private void anger(ThingId who, boolean isAngry) {
        state.set(entity(who), new State("mood", isAngry ? "angry" : "calm"));
    }

    /** It is new to them only once, until it is over and happens again. */
    @Test
    void whatIsSeenIsRemarkedOnOnce() throws Exception {
        bark(
                """
                angry_goose:
                  on: { sees: mood!angry }
                  when: { patient: { is: rules:goose } }
                  by: { is: smith }
                """);
        tick(ROUND);
        assertEquals(List.of(), barked());
        anger(GOOSE, true);
        tick(ROUND);
        assertEquals(List.of("trip:yard/angry_goose"), barked());
        assertEquals(
                List.of(new ToClient.Part("patient", GOOSE), new ToClient.Part("speaker", smith)),
                ann.barked.getFirst().cast());
        final Path save = folder.resolve("save");
        game.save(save);
        load(save);
        tick(2 * ROUND);
        assertEquals(1, barked().size());
        anger(GOOSE, false);
        tick(ROUND);
        anger(GOOSE, true);
        tick(ROUND);
        assertEquals(2, barked().size());
    }

    /** One at a time, the most urgent first, and then not again for a while. */
    @Test
    void peopleTakeTurnsAndRest() {
        bark(
                """
                hums: { on: { each_round: mood!calm }, by: { is: smith }, rest: { room: 3 } }
                warns: { on: { each_round: mood!calm }, by: { is: smith }, urgency: 9, rest: { speaker: 4 } }
                sulks: { on: { each_round: mood!angry }, by: { is: smith } }
                chats: { on: { each_round: mood!calm }, by: { is: smith }, with: { other: baker }, urgency: 99 }
                """);
        final ThingId other = made("trip:smith", at(13_000, 5000));
        tick(4 * ROUND);
        assertEquals(
                List.of("trip:yard/warns", "trip:yard/warns", "trip:yard/hums"),
                barked().subList(0, 3));
        assertEquals(
                2,
                ann.barked.subList(0, 2).stream().map(ToClient.Barked::cast).distinct().count(),
                "Both of them warn");
        assertEquals(3, barked().size(), "The other one waits as well");
        assertTrue(ann.things.containsKey(other));
    }

    /** What doesn't matter much waits for conversations, and those who can't aren't asked. */
    @Test
    void conversationsAreLeftAlone() {
        bark(
                """
                hums: { on: { each_round: mood!calm }, by: { tag: creature }, urgency: 49 }
                """);
        talk();
        ann.barked.clear();
        tick(3 * ROUND);
        assertEquals(List.of(), barked());
        bark(
                """
                hums: { on: { each_round: mood!calm }, by: { tag: creature }, urgency: 50 }
                """);
        talk();
        ann.barked.clear();
        tick(3 * ROUND);
        assertEquals(3, barked().size());
        assertTrue(
                ann.barked.stream()
                        .noneMatch(
                                one ->
                                        one.cast().contains(new ToClient.Part("speaker", smith))
                                                || one.cast()
                                                        .contains(
                                                                new ToClient.Part(
                                                                        "speaker", mira))));
    }

    /** Whoever is behind a wall isn't heard, and nobody talks to themselves. */
    @Test
    void onlyThoseCloseHearIt() {
        bark("hums: { on: { each_round: mood!calm }, by: { is: smith } }");
        state.move(entity(mira), at(2000, 2000));
        tick(1);
        ann.barked.clear();
        tick(3 * ROUND);
        assertEquals(List.of(), barked());
    }
}
