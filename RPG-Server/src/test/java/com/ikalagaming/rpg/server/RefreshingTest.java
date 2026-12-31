package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Changes conversations while the game goes on. */
class RefreshingTest extends GameFixture {

    private static final String SMITH = "trip/dialogs/smith.yml";

    private ThingId smith;

    @BeforeEach
    void talk() {
        packs.write(
                SMITH,
                """
                cast: { smith: smith }
                start: [{ go: hello }]
                lines: { hello: { replies: [see, leave] }, seen: { go: hello } }
                replies:
                  see: { do: [{ remember: was_bitten }, { set_quest: crumbs!accepted }], go: seen }
                  leave: {}
                """);
        start(1);
        state.move(entity(mira), at(12_000, 3000));
        smith = made("trip:smith", at(13_000, 3000));
        tick(1);
        ann.ask(new ToServer.Order(mira, new Step.Talk(smith), false));
        until(() -> !ann.talks.isEmpty());
    }

    private void change(String dialog) {
        packs.write(SMITH, dialog);
        game.refresh(packs.load().talks());
        tick(1);
    }

    private List<String> offered() {
        return ann.talks.getFirst().offers().stream().map(ToClient.Offer::reply).toList();
    }

    /** Someone who waits for an answer sees what there is to answer now. */
    @Test
    void linesStayWithOtherReplies() {
        final int number = ann.talks.getFirst().number();
        change(
                """
                cast: { smith: smith }
                start: [{ go: hello }]
                lines: { hello: { replies: [nod, leave] }, nice: {} }
                replies: { nod: { go: nice }, leave: {} }
                """);
        assertEquals(List.of("nod", "leave"), offered());
        assertEquals(number, ann.talks.getFirst().number(), "Nothing was said");
        ann.ask(new ToServer.Answer(mira, number, "nod"));
        tick(2);
        assertEquals("nice", ann.said.getLast().name());
    }

    @Test
    void linesThatAreGoneEndIt() {
        change(
                """
                cast: { smith: smith }
                start: [{ go: hi }]
                lines: { hi: { replies: [leave] } }
                replies: { leave: {} }
                """);
        assertTrue(ann.talks.isEmpty());
        assertTrue(ann.told.contains(MessageIds.TALK_OVER), () -> "" + ann.told);
        ann.ask(new ToServer.Order(mira, new Step.Talk(smith), false));
        until(() -> !ann.talks.isEmpty());
        assertEquals("hi", ann.said.getLast().name());
    }

    /** What there is no more can't be remembered, and what there still is stays. */
    @Test
    void forgetsWhatIsGone() {
        ann.ask(new ToServer.Answer(mira, ann.talks.getFirst().number(), "see"));
        tick(2);
        final Memory before = state.get(Parts.MEMORY, entity(mira));
        assertTrue(before.facts().contains("trip:was_bitten"));
        assertTrue(state.shared(Parts.STORY).quests().containsKey("trip:crumbs"));
        packs.write("trip/memory.yml", "{ saw_crumbs: { of: party } }");
        packs.write(
                "trip/dialogs/goose.yml",
                "{ cast: { goose: rules:goose }, start: [{ go: honk }], lines: { honk: {} } }");
        change(
                """
                cast: { smith: smith }
                start: [{ go: hello }]
                lines: { hello: { replies: [leave] } }
                replies: { leave: {} }
                """);
        final Memory now = state.get(Parts.MEMORY, entity(mira));
        assertFalse(now.facts().contains("trip:was_bitten"));
        assertEquals(before.heard(), now.heard());
        assertEquals("accepted", state.shared(Parts.STORY).quests().get("trip:crumbs").state());
    }
}
