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
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Has things and money change hands, fights start and scripts run because of what is said. */
class TradingTest extends GameFixture {

    private static final String MUG_KIND = "rules:mug";

    private ThingId trader;

    /** Mira has 10 bits and stands next to the trader, who has 20. */
    @BeforeEach
    void open() {
        packs.write(
                "rules/stats.yml",
                "{ bulk: 1, room: 5, purse: 10, stubborn: 0, strength: 2, charisma: 1,"
                        + " grit: { pool: true, usual: 6 * self.longest } }");
        packs.write(
                "rules/hands.yml",
                "{ room: 1, takes: self.bulk, weighs: self.bulk, most: self.room }");
        packs.write(
                "rules/info.yml",
                "{ items: \"has(self, container)\", health: { pool: grit, say: lost }, money: { number: purse, units: { bit: 1 } } }");
        packs.write(
                "rules/turns.yml",
                "{ round: 6, move: 9, climb: 0.25, near: 4, actions: 3, helpless: [nerve!frozen],"
                        + " attack: hit }");
        packs.write(
                "rules/actions/hit.yml",
                "{ patient: { tag: creature }, do: { apply: { hit: 2 } } }");
        packs.write(
                "rules/rules/hitting.yml",
                """
                hurts: { on: hit, do: { lower: { grit: hit } } }
                drops:
                  on: { lowered: grit }
                  when: { patient: { tag: creature }, test: patient.grit <= 0 }
                  over: ["rules:shoving/falls_apart", "rules:shoving/bends"]
                  do: { set_state: nerve!frozen }
                """);
        packs.write(
                "trip/people/trader.yml",
                "{ tags: [creature], round: 0.3, height: 1.7, properties: { purse: 20 } }");
        packs.write(
                "trip/scripts/trader.iks",
                """
                exit;
                walks:
                await(game.goTo("trader", "crate"));
                await(game.seconds(1));
                game.setState("trader", "mood!angry");
                await(game.goTo("trader", "actor"));
                exit;
                loops:
                goto loops;
                breaks:
                game.nonsense();
                exit;
                """);
        packs.write(
                "trip/dialogs/trader.yml",
                """
                cast: { trader: trader }
                start: [{ go: hello }]
                lines:
                  hello:
                    replies:
                      - buy
                      - buy_all
                      - buy_house
                      - sell
                      - sell_house
                      - beg
                      - bet
                      - rich
                      - wait
                      - wait_long
                      - wait_badly
                      - send
                      - insult
                      - leave
                  sold: { do: { give: { actor: rules:mug } }, go: hello }
                  sold_all: { do: { give: { actor: { rules:mug: 9 } } }, go: hello }
                  lost: { do: { pay: { from: actor, to: trader, amount: 8 } }, go: hello }
                  back: { replies: [leave] }
                replies:
                  buy: { price: 4, go: sold }
                  buy_all: { price: 1, go: sold_all }
                  buy_house: { price: 100, go: hello }
                  sell:
                    do:
                      - { move: { rules:mug: { held_by: trader } } }
                      - { pay: { from: trader, to: actor, amount: 3 } }
                    go: hello
                  sell_house: { do: { pay: { from: trader, to: actor, amount: 21 } }, go: hello }
                  beg: { once: true, do: { pay: { to: actor, amount: 7 } }, go: hello }
                  bet: { check: charm, difficulty: 11, then: { good: sold, bad: lost } }
                  rich: { if: "can_pay(actor, 17)", go: hello }
                  wait: { do: { run: "trader.iks#walks" }, go: back }
                  wait_long: { do: { run: "trader.iks#loops" }, go: back }
                  wait_badly: { do: { run: "trader.iks#breaks" }, go: back }
                  send: { do: { run: "trader.iks#walks" } }
                  insult: { do: { fight: [trader] } }
                  leave: {}
                """);
        start(1);
        state.move(entity(mira), at(12_000, 3000));
        trader = made("trip:trader", at(13_000, 3000));
        talk();
    }

    private void talk() {
        ann.ask(new ToServer.Order(mira, new Step.Talk(trader), false));
        until(() -> !ann.talks.isEmpty());
    }

    private void pick(String reply) {
        ann.ask(new ToServer.Answer(mira, ann.talks.getFirst().number(), reply));
        tick(2);
    }

    private ToClient.Offer offer(String reply) {
        return ann.talks.getFirst().offers().stream()
                .filter(one -> one.reply().equals(reply))
                .findFirst()
                .orElse(null);
    }

    private int money(ThingId who) {
        return Purse.of(state, entity(who)).amount();
    }

    private long mugs(ThingId who) {
        return state.on(entity(who)).stream()
                .filter(one -> MUG_KIND.equals(state.blueprint(one).id()))
                .count();
    }

    private List<ToClient.Told> toldOf(String message) {
        return ann.all.stream()
                .filter(ToClient.Told.class::isInstance)
                .map(ToClient.Told.class::cast)
                .filter(one -> one.message().equals(message))
                .toList();
    }

    @Test
    void thingsCostWhatTheySay() {
        assertEquals(new ToClient.Offer("buy", null, null, 4, null), offer("buy"));
        pick("buy");
        assertEquals(6, money(mira));
        assertEquals(6, ann.member(mira).money());
        assertEquals(24, money(trader));
        assertEquals(1, mugs(mira));
        assertEquals(
                List.of(
                        new ToClient.Value(MessageIds.WHO, mira.toString()),
                        new ToClient.Value(MessageIds.MONEY, "4")),
                toldOf(MessageIds.TRADE_PAID).getFirst().values());
        assertEquals(
                List.of(
                        new ToClient.Value(MessageIds.WHO, mira.toString()),
                        new ToClient.Value(MessageIds.THINGS, "1 rules:mug")),
                toldOf(MessageIds.TRADE_GOT).getFirst().values());
        assertEquals(
                Relation.HELD_BY,
                state.get(GameState.HELD, state.on(entity(mira)).getFirst()).relation());
        pick("buy");
        assertEquals(2, mugs(mira));
        final Set<Relation> relations = new HashSet<>();
        state.on(entity(mira))
                .forEach(one -> relations.add(state.get(GameState.HELD, one).relation()));
        assertEquals(
                Set.of(Relation.HELD_BY, Relation.CARRIED_BY), relations, "It has only one hand");
        assertEquals(MessageIds.TRADE_TOO_POOR, offer("buy").locked());
        pick("buy");
        assertEquals(2, money(mira));
        assertEquals(2, mugs(mira));
    }

    /** What comes of lines further on counts as well, before anything is paid. */
    @Test
    void whatCannotHappenIsLocked() {
        assertEquals(MessageIds.TRADE_TOO_POOR, offer("buy_house").locked());
        assertEquals(MessageIds.TRADE_TOO_HEAVY, offer("buy_all").locked());
        assertEquals(MessageIds.TRADE_CANNOT, offer("sell").locked(), "There is no mug");
        assertEquals(MessageIds.TRADE_CANNOT, offer("sell_house").locked());
        pick("buy_all");
        pick("sell_house");
        assertEquals(10, money(mira));
        assertEquals(0, mugs(mira));
    }

    @Test
    void thingsAreHandedOver() {
        assertNull(offer("rich"));
        state.put(entity(MUG), new Held(Relation.HELD_BY, entity(mira), Point.ZERO, 0));
        tick(1);
        assertNull(offer("sell").locked());
        pick("sell");
        assertEquals(entity(trader), state.get(GameState.HELD, entity(MUG)).holder());
        assertEquals(13, money(mira));
        assertEquals(17, money(trader));
        assertEquals(1, toldOf(MessageIds.TRADE_EARNED).size());
        pick("beg");
        assertEquals(20, money(mira));
        assertEquals(17, money(trader), "It came from nowhere");
        assertEquals(0, offer("rich").price());
    }

    /** Everything the dice could lead to has to be possible before they are thrown. */
    @Test
    void betsHaveToBeCovered() {
        assertNull(offer("bet").locked());
        pick("buy");
        assertEquals(MessageIds.TRADE_TOO_POOR, offer("bet").locked());
        pick("beg");
        assertNull(offer("bet").locked());
        pick("bet");
        ann.ask(new ToServer.Roll(mira));
        tick(2);
        assertTrue(money(mira) == 5 && mugs(mira) == 1 || money(mira) == 13 && mugs(mira) == 2);
    }

    @Test
    void moneyIsSaved() throws Exception {
        pick("buy");
        reload();
        assertEquals(6, money(mira));
        assertEquals(24, money(trader));
        assertEquals(6, ann.member(mira).money());
    }

    private void reload() throws Exception {
        final Path save = folder.resolve("save");
        game.save(save);
        load(save);
        tick(1);
    }

    private boolean isIn(ThingId who, String now) {
        final State wanted = State.parse(now).orElseThrow();
        return wanted.equals(state.get(GameState.STATES, entity(who)).of(wanted.group()));
    }

    /** They keep at it until one can't go on, and nobody talks to them until then. */
    @Test
    void insultsLeadToFights() throws Exception {
        pick("insult");
        assertEquals(List.of(), ann.talks);
        assertFalse(ann.told.contains(MessageIds.TALK_OVER));
        assertEquals(ToClient.Mode.TURN, ann.mode(mira));
        ann.ask(new ToServer.Order(mira, new Step.Talk(trader), false));
        until(() -> ann.told.contains(MessageIds.TALK_NOT_NOW));
        reload();
        ann.ask(new ToServer.EndTurn(mira, true));
        until(() -> !ann.lost.isEmpty());
        assertEquals(mira, ann.lost.getFirst().thing());
        ann.ask(new ToServer.TakeTurns(mira, false));
        until(() -> isIn(mira, "nerve!frozen"));
        tick(2);
        assertNull(state.get(Parts.FOE, entity(trader)));
        final int blows = ann.lost.size();
        tick(2 * ROUND);
        assertEquals(blows, ann.lost.size());
    }

    /** The conversation waits however far the script leads the other, and then goes on. */
    @Test
    void scriptsRunInBetween() throws Exception {
        pick("wait");
        assertEquals(List.of(), ann.talks.getFirst().offers());
        until(() -> ann.at(trader).distance(ann.at(mira)) > 4000);
        assertEquals(1, ann.talks.size());
        pick("leave");
        assertEquals(1, ann.talks.size(), "There is nothing to answer yet");
        reload();
        assertEquals(1, ann.talks.size());
        until(() -> isIn(trader, "mood!angry"));
        until(() -> !ann.talks.getFirst().offers().isEmpty());
        assertEquals("back", ann.said.getLast().name());
        assertTrue(ann.at(trader).distance(ann.at(mira)) < 2000);
        pick("leave");
        assertEquals(List.of(), ann.talks);
    }

    @Test
    void scriptsCanGoOnAfterwards() {
        pick("send");
        assertEquals(List.of(), ann.talks);
        ann.ask(new ToServer.Order(mira, new Step.Talk(trader), false));
        until(() -> ann.told.contains(MessageIds.TALK_BUSY));
        until(() -> isIn(trader, "mood!angry"));
        until(() -> state.shared(Parts.SCRIPTS).all().isEmpty());
        talk();
    }

    /** One that never stops doesn't stop the game, and one with a mistake just ends. */
    @Test
    void badScriptsDoNoHarm() {
        pick("wait_badly");
        assertEquals("back", ann.said.getLast().name());
        pick("leave");
        talk();
        pick("wait_long");
        tick(20);
        assertEquals("wait_long", ann.said.getLast().name());
        ann.ask(new ToServer.EndTalk(mira));
        tick(2);
        assertEquals(List.of(), ann.talks);
    }

    /** Quests know what they were before, for the journal. */
    @Test
    void questsKeepTheirPast() {
        ann.ask(new ToServer.EndTalk(mira));
        state.move(entity(mira), at(13_000, 6000));
        tick(2);
        ann.ask(new ToServer.Order(mira, new Step.Talk(GOOSE), false));
        until(() -> !ann.talks.isEmpty());
        pick("ask");
        assertEquals(List.of(), ann.quests.getFirst().before());
        state.put(entity(MUG), new Held(Relation.HELD_BY, entity(mira), Point.ZERO, 0));
        tick(1);
        assertEquals(List.of(), ann.quests.getFirst().before());
        pick("show");
        assertEquals("completed", ann.quests.getFirst().state());
        assertEquals("accepted", ann.quests.getFirst().before().getFirst());
    }
}
