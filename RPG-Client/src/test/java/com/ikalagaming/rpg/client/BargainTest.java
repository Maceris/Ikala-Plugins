package com.ikalagaming.rpg.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.BiPredicate;

/** Lays things out for a trade. */
class BargainTest {

    private static final ThingId ANN = thing("ann");
    private static final ThingId BEN = thing("ben");
    private static final ThingId SACK = thing("sack");
    private static final ThingId MUG = thing("mug");
    private static final ThingId ROPE = thing("rope");
    private static final ThingId LAMP = thing("lamp");
    private static final BiPredicate<ThingId, ThingId> MUG_IN_SACK =
            (one, other) -> MUG.equals(one) && SACK.equals(other);

    private final Bargain start = Bargain.of(trade(20, List.of(ware(ROPE, 50), ware(LAMP, 9))));

    private static ThingId thing(String name) {
        return new ThingId("trip:yard", name);
    }

    private static ToClient.Ware ware(ThingId thing, int price) {
        return new ToClient.Ware(thing, price);
    }

    private static ToClient.Trade trade(int money, List<ToClient.Ware> wares) {
        return new ToClient.Trade(
                ANN, BEN, null, money, wares, List.of(ware(SACK, 12), ware(MUG, 2)));
    }

    private Bargain toggle(Bargain bargain, ThingId... things) {
        Bargain out = bargain;
        for (ThingId thing : things) {
            out = out.toggle(thing, MUG_IN_SACK);
        }
        return out;
    }

    @Test
    void moneyMakesUpForTheRest() {
        final Bargain buying = toggle(start, SACK, ROPE);
        assertEquals(12, buying.offeredValue());
        assertEquals(50, buying.wantedValue());
        assertEquals(MessageIds.TRADE_TOO_LITTLE, buying.obstacle(100));
        assertEquals(38, buying.settled().pays());
        assertNull(buying.settled().obstacle(38));
        assertEquals(MessageIds.TRADE_TOO_POOR, buying.settled().obstacle(37));
        assertEquals(30, buying.balanced(30).pays());
        assertEquals(MessageIds.TRADE_TOO_LITTLE, buying.balanced(30).obstacle(30));
        assertEquals(
                new ToServer.Deal(ANN, List.of(SACK), 38, List.of(ROPE), 0),
                buying.settled().deal());
    }

    @Test
    void theOtherHasOnlySoMuch() {
        final Bargain selling = toggle(Bargain.of(trade(5, List.of())), SACK);
        assertEquals(12, selling.settled().earns());
        assertEquals(MessageIds.TRADE_THEY_POOR, selling.settled().obstacle(0));
        assertEquals(5, selling.balanced(0).earns());
        assertNull(selling.balanced(0).obstacle(0), "Whoever wants to can lose by it");
    }

    @Test
    void whatIsInSomethingGoesAlong() {
        assertEquals(List.of(SACK), toggle(start, MUG, SACK).offered());
        assertEquals(List.of(MUG), toggle(start, SACK, MUG).offered());
        assertEquals(List.of(), toggle(start, MUG, MUG).offered());
        assertSame(start, start.toggle(ANN, MUG_IN_SACK));
        assertEquals(MessageIds.TRADE_EMPTY, start.obstacle(100));
    }

    /** After a deal, nothing of it is laid out anymore. */
    @Test
    void whatIsGoneTakesTheMoneyAlong() {
        final Bargain laid = toggle(start, SACK, ROPE).withMoney(38, 0);
        assertEquals(laid, laid.update(trade(20, List.of(ware(ROPE, 50), ware(LAMP, 9)))));
        final Bargain after = laid.update(trade(58, List.of(ware(LAMP, 9))));
        assertEquals(List.of(), after.wanted());
        assertEquals(List.of(SACK), after.offered());
        assertEquals(0, after.pays());
        assertEquals(58, after.money());
    }

    @Test
    void oneThingIsTradedByItself() {
        final Bargain one = toggle(start, SACK).withMoney(3, 0).only(LAMP);
        assertEquals(new ToServer.Deal(ANN, List.of(), 9, List.of(LAMP), 0), one.deal());
    }
}
