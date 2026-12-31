package com.ikalagaming.rpg.message;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/** Tests that messages survive being bytes, and that bytes from anyone can't do harm. */
class RecordTreesTest {

    private static final ThingId GOOSE = new ThingId("inn:room", "goose#1");

    static Stream<ToServer> toServer() {
        return Stream.of(
                new ToServer.Order(GOOSE, new Step.WalkTo("inn:room", new Point(-5, 2350)), true),
                new ToServer.Order(GOOSE, new Step.WalkInto("inn:room", "corner"), true),
                new ToServer.Order(GOOSE, new Step.GoTo(GOOSE), false),
                new ToServer.Order(GOOSE, new Step.Follow(GOOSE), false),
                new ToServer.Order(GOOSE, new Step.Talk(GOOSE), false),
                new ToServer.Order(GOOSE, new Step.Trade(GOOSE), false),
                new ToServer.Order(GOOSE, new Step.Act("a:b", GOOSE, GOOSE), false),
                new ToServer.Order(
                        GOOSE,
                        new Step.ActAt("a:b", "inn:room", new Point(1, 2), GOOSE, 90_000),
                        false),
                new ToServer.Order(GOOSE, new Step.Leave("inn:room", "road:way_out"), false),
                new ToServer.Stop(GOOSE),
                new ToServer.CarryOn(GOOSE),
                new ToServer.TakeTurns(GOOSE, true),
                new ToServer.EndTurns(GOOSE),
                new ToServer.EndTurn(GOOSE, true),
                new ToServer.Roll(GOOSE),
                new ToServer.Answer(GOOSE, 3, "honk"),
                new ToServer.EndTalk(GOOSE),
                new ToServer.Deal(GOOSE, List.of(GOOSE), 5, List.of(), 0),
                new ToServer.Pause(false),
                new ToServer.KeepPausing(true),
                new ToServer.Give(GOOSE, "second"),
                new ToServer.Check(7));
    }

    static Stream<ToClient> toClient() {
        final ThingView view =
                new ThingView(
                        GOOSE,
                        "rules:goose",
                        new Position("inn:room", new Point(1, 2), 3, 4),
                        Relation.HELD_BY,
                        GOOSE,
                        List.of(new State("mood", "angry")),
                        1L << 40,
                        true,
                        List.of(new ThingView.Missing("grit", 1500)));
        return Stream.of(
                new ToClient.Welcome("first", "second"),
                new ToClient.Seen(
                        List.of(
                                view,
                                new ThingView(
                                        GOOSE, "x", view.at(), null, null, List.of(), -1, false))),
                new ToClient.Forgotten(List.of(GOOSE)),
                new ToClient.Lost(GOOSE, 1500, "kick"),
                new ToClient.Situation(
                        true,
                        false,
                        List.of(
                                new ToClient.Member(
                                        GOOSE,
                                        "first",
                                        ToClient.Mode.TURN,
                                        3,
                                        2,
                                        900,
                                        1,
                                        true,
                                        true,
                                        250))),
                new ToClient.Plan(
                        GOOSE,
                        List.of(new Step.GoTo(GOOSE), new Step.Act("a:b", GOOSE, null)),
                        true),
                new ToClient.Said(
                        GOOSE,
                        GOOSE,
                        "a:geese",
                        "honk",
                        3,
                        List.of(new ToClient.Part("goose", GOOSE)),
                        List.of(ToClient.Said.AGAIN),
                        7),
                new ToClient.Barked(
                        "a:geese/honk",
                        List.of(new ToClient.Part("speaker", GOOSE)),
                        List.of("by:a:goose"),
                        7),
                new ToClient.Talking(
                        List.of(
                                new ToClient.Talk(
                                        GOOSE,
                                        GOOSE,
                                        "a:geese",
                                        3,
                                        List.of(
                                                new ToClient.Offer(
                                                        "honk",
                                                        "sounds",
                                                        null,
                                                        5,
                                                        new ToClient.Attempt(
                                                                "charm",
                                                                -1,
                                                                12,
                                                                List.of("a:shiny"),
                                                                List.of())),
                                                new ToClient.Offer(
                                                        "hiss", null, "a:too_shy", 0, null)),
                                        "honk"))),
                new ToClient.Trades(
                        List.of(
                                new ToClient.Trade(
                                        GOOSE,
                                        GOOSE,
                                        "friendly",
                                        20,
                                        List.of(new ToClient.Ware(GOOSE, 4)),
                                        List.of()))),
                new ToClient.Introduced(List.of(GOOSE)),
                new ToClient.Quests(
                        List.of(
                                new ToClient.QuestState("a:crumbs", "accepted", List.of(), null),
                                new ToClient.QuestState(
                                        "a:pond", "completed", List.of("accepted"), GOOSE))),
                new ToClient.Checked(7),
                new ToClient.Told(
                        "walk.blocked", List.of(new ToClient.Value("who", GOOSE.toString())), 7));
    }

    /**
     * What players ask for comes back the same.
     *
     * @param message The message.
     */
    @ParameterizedTest
    @MethodSource("toServer")
    void requestsSurvive(ToServer message) {
        assertEquals(
                message,
                RecordTrees.fromBytes(
                        ToServer.class, RecordTrees.toBytes(ToServer.class, message)));
    }

    /**
     * What players are told comes back the same.
     *
     * @param message The message.
     */
    @ParameterizedTest
    @MethodSource("toClient")
    void answersSurvive(ToClient message) {
        assertEquals(
                message,
                RecordTrees.fromBytes(
                        ToClient.class, RecordTrees.toBytes(ToClient.class, message)));
    }

    /** Every message there is has been tried above. */
    @Test
    void everyMessageIsTested() {
        assertEquals(
                List.of(ToServer.class.getPermittedSubclasses()),
                toServer().<Class<?>>map(Object::getClass).distinct().toList());
        assertEquals(
                List.of(ToClient.class.getPermittedSubclasses()),
                toClient().<Class<?>>map(Object::getClass).distinct().toList());
        assertEquals(
                List.of(Step.class.getPermittedSubclasses()),
                toServer()
                        .filter(ToServer.Order.class::isInstance)
                        .<Class<?>>map(order -> ((ToServer.Order) order).step().getClass())
                        .distinct()
                        .toList());
    }

    /** Bytes that are cut short, changed or something else are refused, never half read. */
    @Test
    void otherBytesAreRefused() {
        final byte[] whole =
                RecordTrees.toBytes(ToServer.class, new ToServer.Give(GOOSE, "second"));
        for (int length = 0; length < whole.length; ++length) {
            final byte[] part = Arrays.copyOf(whole, length);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> RecordTrees.fromBytes(ToServer.class, part));
        }
        assertThrows(
                IllegalArgumentException.class, () -> RecordTrees.fromBytes(ToClient.class, whole));
        final Node node = RecordTrees.toNode(ToServer.class, new ToServer.Pause(true));
        final Node wrong = new Node();
        wrong.add("#type", node.<String>get("#type"));
        wrong.add("on", "yes");
        assertThrows(
                IllegalArgumentException.class, () -> RecordTrees.fromNode(ToServer.class, wrong));
    }
}
