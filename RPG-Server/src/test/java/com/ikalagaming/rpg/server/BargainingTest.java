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

import java.nio.file.Path;
import java.util.List;

/** Has characters trade with someone. Mugs cost 4 and bring 2, and Mira has 10. */
class BargainingTest extends GameFixture {

    private ThingId trader;
    private ThingId mug;

    @BeforeEach
    void open() {
        packs.write(
                "rules/stats.yml",
                "{ bulk: 1, room: 3, purse: 10, worth: 4, stubborn: 0, strength: 2, charisma: 1,"
                        + " grit: { pool: true, usual: 6 * self.longest } }");
        packs.write(
                "rules/hands.yml",
                "{ room: 1, takes: self.bulk, weighs: self.bulk, most: self.room }");
        packs.write(
                "rules/info.yml",
                "{ items: \"has(self, container)\", health: { pool: grit, say: lost },"
                        + " money: { number: purse, units: { bit: 1 } } }");
        packs.write(
                "rules/trade.yml",
                "{ with: \"trader.purse > 10 and not is(trader, mood!angry)\", asks: self.worth,"
                        + " gives: self.worth / 2 }");
        packs.write(
                "trip/people/trader.yml",
                "{ tags: [creature], round: 0.3, height: 1.7, properties: { purse: 20 } }");
        start(1);
        state.move(entity(mira), at(12_000, 3000));
        trader = made("trip:trader", at(13_000, 3000));
        mug = give(trader, Relation.CARRIED_BY);
        tick(1);
    }

    private ThingId give(ThingId who, Relation relation) {
        final ThingId out = made("rules:mug", state.whereIs(entity(who)));
        state.put(entity(out), new Held(relation, entity(who), Point.ZERO, 0));
        return out;
    }

    private void trade() {
        ann.ask(new ToServer.Order(mira, new Step.Trade(trader), false));
        until(() -> !ann.trades.isEmpty());
    }

    private void deal(List<ThingId> gives, int pays, List<ThingId> gets, int earns) {
        ann.told.clear();
        ann.ask(new ToServer.Deal(mira, gives, pays, gets, earns));
        tick(2);
    }

    private int money(ThingId who) {
        return Purse.of(state, entity(who)).amount();
    }

    private ThingId holder(ThingId thing) {
        final long holder = state.get(GameState.HELD, entity(thing)).holder();
        return state.isOn(entity(thing), entity(mira))
                ? mira
                : holder == entity(trader) ? trader : null;
    }

    @Test
    void thingsAreSwappedForMoney() {
        give(trader, Relation.HELD_BY);
        final ThingId own = give(mira, Relation.HELD_BY);
        assertFalse(ann.things.containsKey(mug), "It is put away");
        trade();
        assertEquals(
                List.of(
                        new ToClient.Trade(
                                mira,
                                trader,
                                null,
                                20,
                                List.of(new ToClient.Ware(mug, 4)),
                                List.of(new ToClient.Ware(own, 2)))),
                ann.trades);
        assertTrue(ann.things.containsKey(mug));
        deal(List.of(), 4, List.of(mug), 0);
        assertEquals(mira, holder(mug));
        assertEquals(6, money(mira));
        assertEquals(24, money(trader));
        assertEquals(List.of(MessageIds.TRADE_PAID, MessageIds.TRADE_GOT), ann.told);
        deal(List.of(own), 0, List.of(), 2);
        assertEquals(trader, holder(own));
        assertEquals(8, money(mira));
        assertEquals(List.of(MessageIds.TRADE_GAVE, MessageIds.TRADE_EARNED), ann.told);
        assertEquals(List.of(new ToClient.Ware(own, 4)), ann.trades.getFirst().wares());
    }

    @Test
    void badDealsAreRefused() {
        final ThingId own = give(mira, Relation.HELD_BY);
        trade();
        deal(List.of(), 3, List.of(mug), 0);
        assertEquals(List.of(MessageIds.TRADE_TOO_LITTLE), ann.told);
        deal(List.of(own), 0, List.of(mug), 0);
        assertEquals(List.of(MessageIds.TRADE_TOO_LITTLE), ann.told);
        deal(List.of(), 11, List.of(mug), 0);
        assertEquals(List.of(MessageIds.TRADE_TOO_POOR), ann.told);
        deal(List.of(own), 0, List.of(), 21);
        assertEquals(List.of(MessageIds.TRADE_THEY_POOR), ann.told);
        deal(List.of(own), 0, List.of(), 3);
        assertEquals(List.of(MessageIds.TRADE_TOO_LITTLE), ann.told);
        deal(List.of(own, own), 0, List.of(mug), 0);
        assertEquals(List.of(MessageIds.TRADE_CANNOT), ann.told);
        deal(List.of(mug), 0, List.of(), 0);
        assertEquals(List.of(MessageIds.TRADE_CANNOT), ann.told, "It isn't hers");
        deal(List.of(), -5, List.of(), -5);
        assertEquals(List.of(MessageIds.TRADE_CANNOT), ann.told);
        deal(List.of(), 0, List.of(), 0);
        assertEquals(List.of(MessageIds.TRADE_EMPTY), ann.told);
        give(mira, Relation.CARRIED_BY);
        give(mira, Relation.CARRIED_BY);
        deal(List.of(), 4, List.of(mug), 0);
        assertEquals(List.of(MessageIds.TRADE_TOO_HEAVY), ann.told);
        deal(List.of(own), 2, List.of(mug), 0);
        assertEquals(mira, holder(mug), "One for the other makes nothing heavier");
        assertEquals(8, money(mira));
    }

    /** It goes on until something else is done, or one of them can't. */
    @Test
    void tradingEnds() throws Exception {
        deal(List.of(), 4, List.of(mug), 0);
        assertEquals(List.of(MessageIds.TRADE_NOBODY), ann.told);
        trade();
        ann.ask(new ToServer.Stop(mira));
        tick(2);
        assertEquals(List.of(), ann.trades);
        assertFalse(ann.told.contains(MessageIds.TRADE_OVER));
        assertFalse(ann.things.containsKey(mug));
        trade();
        final Path save = folder.resolve("save");
        game.save(save);
        load(save);
        until(() -> !ann.trades.isEmpty());
        state.set(entity(trader), State.parse("mood!angry").orElseThrow());
        tick(2);
        assertEquals(List.of(), ann.trades);
        assertTrue(ann.told.contains(MessageIds.TRADE_OVER));
        ann.ask(new ToServer.Order(mira, new Step.Trade(trader), false));
        until(() -> ann.told.contains(MessageIds.TRADE_NOTHING));
    }

    /** What was agreed on is done once time goes on. */
    @Test
    void dealsWaitForTime() {
        trade();
        ann.ask(new ToServer.Pause(true));
        deal(List.of(), 4, List.of(mug), 0);
        assertEquals(trader, holder(mug));
        ann.ask(new ToServer.Pause(false));
        tick(2);
        assertEquals(mira, holder(mug));
    }
}
