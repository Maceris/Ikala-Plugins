package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToClient.Mode;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.SaveFile;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Tests a game with two players, who only know what they are told. */
class GameTest {

    private static final String PERSON = "rules:person";
    private static final ThingId GOOSE = new ThingId(TestPacks.HOUSE, "goose");
    private static final ThingId MUG = new ThingId(TestPacks.HOUSE, "mug");
    private static final ThingId TABLE = new ThingId(TestPacks.HOUSE, "table");
    private static final ThingId EAST_MUG = new ThingId(TestPacks.HOUSE, "east_mug");
    private static final ThingId HIDDEN_MUG = new ThingId(TestPacks.HOUSE, "hidden_mug");

    /** How many steps of time a round has. */
    private static final int ROUND = 6 * Game.STEPS_PER_SECOND;

    @TempDir Path folder;
    private TestPacks packs;
    private Game game;
    private TestPlayer ann;
    private TestPlayer ben;

    /** Ann's character, in the west room. */
    private ThingId mira;

    /** Ben's character, who starts in the west room too. */
    private ThingId tom;

    @BeforeEach
    void start() {
        packs = new TestPacks(folder.resolve("packs"));
        game = Game.start(packs.load(), "ann");
        mira = game.enter(PERSON, "ann");
        tom = game.enter(PERSON, "ben");
        ann = new TestPlayer(game, "ann");
        ben = new TestPlayer(game, "ben");
    }

    private void tick(int times) {
        for (int i = 0; i < times; ++i) {
            game.tick();
        }
    }

    /** Let time pass until something is so, but not forever. */
    private void until(BooleanSupplier isSo) {
        for (int i = 0; i < 20 * ROUND; ++i) {
            game.tick();
            if (isSo.getAsBoolean()) {
                return;
            }
        }
        assertTrue(isSo.getAsBoolean(), "It never happened");
    }

    private long entity(ThingId id) {
        return game.getState().find(id).orElseThrow();
    }

    private Point at(ThingId id) {
        return game.getState().whereIs(entity(id)).at();
    }

    private void place(ThingId id, int x, int y) {
        game.getState().move(entity(id), new Position(TestPacks.HOUSE, new Point(x, y), 0, 0));
    }

    private void open(String door, boolean isOpen) {
        game.getState()
                .set(
                        entity(new ThingId(TestPacks.HOUSE, door)),
                        new State(GameState.OPENNESS, isOpen ? "open" : "closed"));
    }

    /** Put Tom in the east room, with the door between closed. */
    private void separate() {
        place(tom, 12_000, 2000);
        tick(1);
    }

    /** Walking takes as long as the rules say, and goes around the table. */
    @Test
    void walksAtTheRulesSpeed() {
        place(mira, 1000, 6500);
        ann.walk(mira, 4000, 6500);
        tick(1);
        // 9 meters in 6 seconds is 75 thousandths of a meter in each of 20 steps a second
        assertEquals(new Point(1075, 6500), ann.at(mira));
        tick(39);
        assertEquals(new Point(4000, 6500), ann.at(mira));
        assertEquals(List.of(), ann.plans.get(mira).steps());

        ann.walk(mira, 4000, 1500);
        final Point table = at(TABLE);
        until(() -> new Point(4000, 1500).equals(ann.at(mira)));
        assertEquals(table, at(TABLE));
        assertFalse(ann.told.contains(MessageIds.WALK_BLOCKED));
    }

    /** A new order replaces the old ones, unless it is for afterwards. */
    @Test
    void ordersQueueUp() {
        place(mira, 1000, 6500);
        ann.walk(mira, 3000, 6500);
        ann.walk(mira, 3000, 7000, true);
        tick(1);
        assertEquals(2, ann.plans.get(mira).steps().size());
        until(() -> ann.plans.get(mira).steps().isEmpty());
        assertEquals(new Point(3000, 7000), at(mira));
        ann.walk(mira, 1000, 6500);
        ann.walk(mira, 2000, 7000);
        tick(1);
        assertEquals(1, ann.plans.get(mira).steps().size());
        ann.ask(new ToServer.Stop(mira));
        tick(1);
        final Point stopped = at(mira);
        tick(10);
        assertEquals(stopped, at(mira));
    }

    /** One can't be told to do things forever. */
    @Test
    void queuesHaveAnEnd() {
        for (int i = 0; i < 60; ++i) {
            ann.walk(mira, 1000, 6500, true);
        }
        tick(1);
        assertTrue(ann.told.contains(MessageIds.ORDER_TOO_MANY));
    }

    /** Closed doors, missing floors and high steps can't be walked through. */
    @Test
    void someWaysAreClosed() {
        ann.walk(mira, 12_000, 4000);
        tick(2);
        assertTrue(ann.told.contains(MessageIds.WALK_NO_WAY));
        ann.told.clear();
        open("front", true);
        ann.walk(mira, 11_000, 11_000);
        tick(2);
        assertTrue(ann.told.contains(MessageIds.WALK_NO_WAY));
        ann.told.clear();
        ann.walk(mira, 11_000, 30_000);
        ann.walk(mira, Integer.MAX_VALUE, Integer.MIN_VALUE);
        tick(2);
        assertTrue(ann.told.contains(MessageIds.WALK_NO_WAY));
        open("middle", true);
        ann.walk(mira, 12_000, 4000);
        until(() -> new Point(12_000, 4000).equals(at(mira)));
    }

    /** A door that closes in front of someone stops them. */
    @Test
    void doorsCanCloseOnTheWay() {
        open("middle", true);
        ann.walk(mira, 12_000, 4000);
        tick(20);
        open("middle", false);
        until(() -> ann.told.contains(MessageIds.WALK_NO_WAY));
        assertTrue(at(mira).x() < 8000);
    }

    /** Pointing at something that is in the way goes next to it. */
    @Test
    void walksNextToWhatIsTaken() {
        ann.walk(mira, 4000, 4000);
        until(() -> !ann.plans.isEmpty() && ann.plans.get(mira).steps().isEmpty());
        assertTrue(at(mira).distance(at(TABLE)) < 1100);
        assertFalse(ann.told.contains(MessageIds.WALK_NO_WAY));
    }

    /** Someone who doesn't move is waited for, but not forever. */
    @Test
    void peopleGetInTheWay() {
        open("middle", true);
        place(tom, 8000, 4000);
        ann.walk(mira, 12_000, 4000);
        until(() -> ann.told.contains(MessageIds.WALK_BLOCKED));
        ann.told.clear();
        ann.walk(mira, 12_000, 4000);
        tick(20);
        ben.walk(tom, 10_000, 6000);
        until(() -> new Point(12_000, 4000).equals(at(mira)));
        assertFalse(ann.told.contains(MessageIds.WALK_BLOCKED));
    }

    /** One walks up to what something is on, and to creatures wherever they go. */
    @Test
    void walksUpToThings() {
        ann.goTo(mira, MUG);
        until(() -> !ann.plans.isEmpty() && ann.plans.get(mira).steps().isEmpty());
        assertTrue(at(mira).distance(at(TABLE)) < 2000);
        ben.walk(tom, 1000, 7000);
        tick(5);
        ann.goTo(mira, tom);
        until(() -> ann.plans.get(mira).steps().isEmpty());
        assertTrue(at(mira).distance(at(tom)) < 1200);
    }

    /** Nobody can find out about a thing by asking for it. */
    @Test
    void unknownThingsAreAllTheSame() {
        tick(1);
        for (ThingId id :
                List.of(
                        GOOSE,
                        HIDDEN_MUG,
                        new ThingId(TestPacks.HOUSE, "nothing"),
                        new ThingId("no:map", "nothing"))) {
            ann.all.clear();
            ann.goTo(mira, id);
            tick(1);
            assertEquals(
                    List.of(
                            new ToClient.Told(
                                    MessageIds.THING_UNKNOWN,
                                    List.of(
                                            new ToClient.Value(MessageIds.WHO, mira.toString()),
                                            new ToClient.Value(MessageIds.THING, id.toString())),
                                    ((ToClient.Told) ann.all.getFirst()).roll())),
                    ann.all);
        }
    }

    /** What was seen is remembered where it was, until someone sees that it isn't there. */
    @Test
    void remembersWhatWasSeen() {
        open("middle", true);
        place(mira, 7000, 4000);
        tick(1);
        assertTrue(ann.things.get(GOOSE).inSight());
        open("middle", false);
        tick(1);
        final ThingView remembered = ann.things.get(GOOSE);
        assertFalse(remembered.inSight());
        place(GOOSE, 15_000, 1000);
        tick(5);
        assertEquals(remembered, ann.things.get(GOOSE));
        // From here the place it was at is in sight, but not where it is now
        place(mira, 7000, 3700);
        open("middle", true);
        tick(1);
        assertFalse(ann.things.containsKey(GOOSE), () -> ann.things.get(GOOSE).toString());
    }

    /** Someone who walks out of sight is thought to be where they were last seen. */
    @Test
    void remembersWhereSomeoneWent() {
        open("middle", true);
        place(mira, 7000, 4000);
        place(tom, 9000, 4000);
        tick(1);
        ben.walk(tom, 9000, 7000);
        until(() -> !ann.things.get(tom).inSight());
        final Point last = ann.at(tom);
        tick(10);
        assertEquals(last, ann.at(tom));
        // Walking there, she sees him again
        ann.goTo(mira, tom);
        until(() -> ann.plans.get(mira).steps().isEmpty());
        assertTrue(ann.things.get(tom).inSight());
        assertFalse(ann.told.contains(MessageIds.THING_GONE));
    }

    /** What is put away or broken in front of someone is gone at once. */
    @Test
    void noticesWhatDisappears() {
        tick(1);
        assertTrue(ann.things.containsKey(MUG));
        assertEquals(TABLE, ann.things.get(MUG).holder());
        game.getState().remove(entity(MUG));
        tick(1);
        assertFalse(ann.things.containsKey(MUG));
    }

    /** Followers come along, through doors and to other maps. */
    @Test
    void followersFollow() {
        open("middle", true);
        open("front", true);
        ben.ask(new ToServer.Order(tom, new Step.Follow(mira), false));
        ann.walk(mira, 12_000, 4000);
        until(() -> new Point(12_000, 4000).equals(at(mira)));
        tick(40);
        assertTrue(at(tom).distance(at(mira)) < 1800);
        ann.ask(new ToServer.Order(mira, new Step.Leave(TestPacks.HOUSE, "way_out"), false));
        until(
                () ->
                        List.of(mira, tom).stream()
                                .allMatch(
                                        who ->
                                                TestPacks.FIELD.equals(
                                                        game.getState()
                                                                .whereIs(entity(who))
                                                                .map())));
        tick(1);
        assertEquals(new Step.Follow(mira), ben.plans.get(tom).steps().getFirst());
        assertTrue(ben.things.get(mira).inSight());
        // What was on the other map is still remembered, but can't be walked to
        ben.goTo(tom, TABLE);
        tick(1);
        assertTrue(ben.told.contains(MessageIds.WALK_OTHER_MAP));
    }

    /** Players only order their own characters, and can pass them on. */
    @Test
    void charactersCanBePassedOn() {
        ben.walk(mira, 1000, 6500);
        ben.ask(new ToServer.Give(mira, "ben"));
        tick(1);
        assertEquals(
                List.of(MessageIds.ORDER_NOT_YOURS, MessageIds.ORDER_NOT_YOURS),
                ben.told.stream().filter(MessageIds.ORDER_NOT_YOURS::equals).toList());
        ann.ask(new ToServer.Give(mira, "nobody"));
        ann.ask(new ToServer.Give(tom, "ann"));
        tick(1);
        assertTrue(ann.told.contains(MessageIds.GIVE_NOBODY));
        assertEquals("ann", ben.member(tom).player());
        assertTrue(ben.things.isEmpty(), "Ben has nobody left to see with");
        ann.walk(tom, 1000, 6500);
        tick(5);
        ann.ask(new ToServer.Give(tom, "ben"));
        tick(1);
        assertEquals(1, ben.plans.get(tom).steps().size());
        assertFalse(ben.things.isEmpty());
    }

    /** Someone who comes back has the same characters, and whoever left can't do anything. */
    @Test
    void playersComeAndGo() {
        game.leave("ben");
        final Point before = at(tom);
        ben.walk(tom, 1000, 6500);
        tick(5);
        assertEquals(before, at(tom));
        assertTrue(ann.told.contains(MessageIds.PLAYER_LEFT));
        ben.join(game);
        ben.walk(tom, 1000, 6500);
        tick(5);
        assertNotEquals(before, at(tom));
    }

    /** Bytes that aren't a message do nothing. */
    @Test
    void nonsenseIsIgnored() {
        game.receive("ben", new byte[] {1, 2, 3});
        game.receive("ben", new byte[0]);
        game.receive("nobody", new byte[] {1});
        tick(1);
        assertEquals(Mode.REAL_TIME, ben.mode(tom));
    }

    /** Pausing stops everything for everyone, and orders wait. */
    @Test
    void anyoneCanPause() {
        place(mira, 1000, 6500);
        ben.ask(new ToServer.Pause(true));
        ann.walk(mira, 4000, 6500);
        tick(10);
        assertTrue(ann.situation.paused());
        assertTrue(ann.told.contains(MessageIds.PAUSE_ON));
        assertEquals(new Point(1000, 6500), at(mira));
        assertEquals(1, ann.plans.get(mira).steps().size());
        ann.ask(new ToServer.Pause(false));
        tick(1);
        assertEquals(new Point(1075, 6500), at(mira));
    }

    /** The host can keep pausing to themselves, and nobody else can. */
    @Test
    void hostsCanKeepPausing() {
        ben.ask(new ToServer.KeepPausing(true));
        tick(1);
        assertFalse(ben.situation.hostPauses());
        ann.ask(new ToServer.KeepPausing(true));
        ben.ask(new ToServer.Pause(true));
        tick(1);
        assertFalse(ben.situation.paused());
        assertEquals(2, ben.told.stream().filter(MessageIds.HOST_ONLY::equals).count());
        ann.ask(new ToServer.Pause(true));
        ben.ask(new ToServer.Pause(false));
        tick(1);
        assertTrue(ben.situation.paused());
        ann.ask(new ToServer.KeepPausing(false));
        ben.ask(new ToServer.Pause(false));
        tick(1);
        assertFalse(ann.situation.paused());
    }

    /** One player takes turns while the other goes on in real time, on the same map. */
    @Test
    void turnsCoverOnlyTheEncounter() {
        separate();
        ann.ask(new ToServer.TakeTurns(mira, true));
        ben.walk(tom, 12_000, 6000);
        tick(20);
        assertEquals(Mode.TURN, ann.mode(mira));
        assertEquals(Mode.REAL_TIME, ann.mode(tom));
        assertEquals(new Point(12_000, 3500), at(tom));
        assertFalse(ben.told.contains(MessageIds.TURNS_STARTED));
    }

    /** In a turn one walks as far as the rules allow, and then has to be told to carry on. */
    @Test
    void walkingIsLimitedInTurns() {
        separate();
        place(mira, 1000, 1000);
        ann.ask(new ToServer.TakeTurns(mira, true));
        for (int i = 0; i < 2; ++i) {
            ann.walk(mira, 7000, 1000, true);
            ann.walk(mira, 1000, 1000, true);
        }
        until(() -> ann.told.contains(MessageIds.WALK_OUT_OF_MOVE));
        assertEquals(new Point(4000, 1000), at(mira));
        assertEquals(0, ann.member(mira).moveLeft());
        assertTrue(ann.plans.get(mira).held());
        tick(2 * ROUND);
        assertEquals(new Point(4000, 1000), at(mira), "Turns wait for the player");

        ann.ask(new ToServer.EndTurn(mira));
        tick(1);
        assertEquals(Mode.WORLD_TURN, ann.mode(mira));
        until(() -> ann.mode(mira) == Mode.TURN);
        assertEquals(2, ann.member(mira).round());
        assertEquals(9000, ann.member(mira).moveLeft());
        tick(10);
        assertEquals(new Point(4000, 1000), at(mira));
        ann.ask(new ToServer.CarryOn(mira));
        tick(10);
        assertEquals(new Point(3250, 1000), at(mira));
        assertEquals(8250, ann.member(mira).moveLeft());
    }

    /** Going into turns stops everyone, and what they were doing can be carried on with. */
    @Test
    void turnsStopEveryone() {
        ann.walk(mira, 7000, 1000);
        ben.walk(tom, 1000, 7000);
        tick(5);
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        final Point stopped = at(tom);
        tick(20);
        assertEquals(stopped, at(tom));
        assertEquals(Mode.TURN, ben.mode(tom));
        assertTrue(ben.plans.get(tom).held());
        ben.ask(new ToServer.CarryOn(tom));
        tick(5);
        assertNotEquals(stopped, at(tom));
    }

    /** The world has a round's worth of time once everyone has ended their turn, and not before. */
    @Test
    void theWorldHasItsTurn() {
        place(tom, 12_000, 2000);
        place(mira, 13_000, 2000);
        place(GOOSE, 15_000, 2000);
        tick(1);
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        game.order(GOOSE, new Step.WalkTo(TestPacks.HOUSE, new Point(15_000, 5000)), false);
        game.order(GOOSE, new Step.WalkTo(TestPacks.HOUSE, new Point(15_000, 2000)), true);
        game.order(GOOSE, new Step.WalkTo(TestPacks.HOUSE, new Point(15_000, 5000)), true);
        game.order(GOOSE, new Step.WalkTo(TestPacks.HOUSE, new Point(15_000, 2000)), true);
        tick(50);
        assertEquals(new Point(15_000, 2000), at(GOOSE));
        ann.ask(new ToServer.EndTurn(mira));
        tick(50);
        assertEquals(new Point(15_000, 2000), at(GOOSE));
        assertTrue(ben.member(mira).ended());
        assertEquals(Mode.TURN, ben.mode(tom));
        ben.ask(new ToServer.EndTurn(tom));
        until(() -> ann.member(mira).round() == 2);
        // Three times 3 meters is exactly the 9 meters of a round
        assertEquals(new Point(15_000, 5000), at(GOOSE));
        tick(50);
        assertEquals(new Point(15_000, 5000), at(GOOSE));
    }

    /** Someone who walks up to an encounter waits and joins it with the next round. */
    @Test
    void walkingUpJoins() {
        open("middle", true);
        separate();
        ann.ask(new ToServer.TakeTurns(mira, true));
        ben.walk(tom, 4500, 1000);
        until(() -> ben.mode(tom) == Mode.JOINING);
        final Point waiting = at(tom);
        assertTrue(waiting.distance(at(mira)) <= 4000);
        tick(30);
        assertEquals(waiting, at(tom));
        ann.ask(new ToServer.EndTurn(mira));
        until(() -> ben.mode(tom) == Mode.TURN);
        assertEquals(2, ben.member(tom).round());
        assertEquals(9000, ben.member(tom).moveLeft());
        ben.ask(new ToServer.CarryOn(tom));
        until(() -> new Point(4500, 1000).equals(at(tom)));
    }

    /** Someone who is far away when a round ends is back in real time. */
    @Test
    void walkingAwayLeaves() {
        open("middle", true);
        place(mira, 2000, 6500);
        place(tom, 5000, 6500);
        tick(1);
        ann.ask(new ToServer.TakeTurns(mira, true));
        ben.walk(tom, 11_000, 4000);
        until(() -> new Point(11_000, 4000).equals(at(tom)));
        assertEquals(Mode.TURN, ben.mode(tom));
        ann.ask(new ToServer.EndTurn(mira));
        ben.ask(new ToServer.EndTurn(tom));
        until(() -> ben.mode(tom) == Mode.REAL_TIME);
        assertEquals(Mode.TURN, ann.mode(mira));
        assertTrue(ben.told.contains(MessageIds.TURNS_OVER));
    }

    /** Both keep taking turns apart if both want to, and are together again when they meet. */
    @Test
    void encountersSplitAndMerge() {
        open("middle", true);
        place(mira, 5000, 6500);
        place(tom, 7000, 6500);
        tick(1);
        ann.ask(new ToServer.TakeTurns(mira, true));
        ben.ask(new ToServer.TakeTurns(tom, true));
        ben.walk(tom, 12_000, 4000);
        until(() -> new Point(12_000, 4000).equals(at(tom)));
        ann.ask(new ToServer.EndTurn(mira));
        ben.ask(new ToServer.EndTurn(tom));
        until(() -> ann.member(mira).round() == 2);
        assertEquals(1, ben.member(tom).round(), "Tom's own encounter has just begun");

        // Now only Ben's goes on, so they have different rounds
        ben.ask(new ToServer.EndTurn(tom));
        until(() -> ben.member(tom).round() == 2);
        ben.ask(new ToServer.EndTurn(tom));
        until(() -> ben.member(tom).round() == 3);
        ben.walk(tom, 7000, 6000);
        until(() -> ben.plans.get(tom).steps().isEmpty());
        ben.ask(new ToServer.EndTurn(tom));
        until(() -> ben.mode(tom) == Mode.JOINING);
        ann.ask(new ToServer.EndTurn(mira));
        until(() -> ben.mode(tom) == Mode.TURN);
        assertEquals(3, ann.member(mira).round());
        assertEquals(3, ben.member(tom).round());
        ann.ask(new ToServer.EndTurn(mira));
        tick(5);
        assertEquals(Mode.TURN, ann.mode(mira), "They share a turn again");
    }

    /** Turns that nobody used can just be stopped, but others wait for the world. */
    @Test
    void stoppingTurnsIsNoWayOut() {
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        ann.ask(new ToServer.TakeTurns(mira, false));
        tick(1);
        assertEquals(Mode.REAL_TIME, ann.mode(mira));
        assertEquals(Mode.REAL_TIME, ann.mode(tom));

        ann.ask(new ToServer.TakeTurns(mira, true));
        ann.walk(mira, 1000, 6500);
        tick(10);
        ben.ask(new ToServer.TakeTurns(tom, false));
        tick(1);
        assertEquals(Mode.TURN, ann.mode(mira), "Ben never asked for turns");
        ann.ask(new ToServer.TakeTurns(mira, false));
        tick(1);
        assertEquals(Mode.WORLD_TURN, ann.mode(mira));
        until(() -> ann.mode(mira) == Mode.REAL_TIME);
        assertEquals(Mode.REAL_TIME, ann.mode(tom));
    }

    /** A player who left keeps nobody waiting once the host has their characters. */
    @Test
    void absentPlayersDontBlockTurns() {
        ann.ask(new ToServer.TakeTurns(mira, true));
        tick(1);
        game.leave("ben");
        ann.ask(new ToServer.EndTurn(mira));
        tick(10);
        assertEquals(Mode.TURN, ann.mode(mira));
        ann.ask(new ToServer.Give(tom, "ann"));
        ann.ask(new ToServer.EndTurn(tom));
        until(() -> ann.member(mira).round() == 2);
    }

    /**
     * Neither player is ever told anything about the other room while the door is closed. Rooms
     * make this easy to check without trusting the game's own idea of what can be seen.
     */
    @Test
    void playersOnlyHearWhatTheyCouldKnow() {
        separate();
        ben.all.clear();
        // Joining again sends everything he knows again
        ben.join(game);
        final ThingId late = game.enter(PERSON, "cat");
        final TestPlayer cat = new TestPlayer(game, "cat");
        ann.walk(mira, 7500, 1000);
        ben.walk(tom, 8500, 1000);
        ann.ask(new ToServer.TakeTurns(mira, true));
        cat.walk(late, 1000, 7000);
        for (int i = 0; i < 300; ++i) {
            game.tick();
            if (i % 50 == 0) {
                ann.ask(new ToServer.CarryOn(mira));
                ann.ask(new ToServer.EndTurn(mira));
                cat.ask(new ToServer.CarryOn(late));
                cat.ask(new ToServer.EndTurn(late));
                game.order(
                        GOOSE,
                        new Step.WalkTo(TestPacks.HOUSE, new Point(9000 + i * 20, 5000)),
                        false);
            }
        }
        assertTrue(cat.things.containsKey(MUG));
        assertFalse(cat.things.containsKey(EAST_MUG));
        assertTrue(ben.things.containsKey(EAST_MUG));
        assertFalse(ben.things.containsKey(HIDDEN_MUG));
        for (ToClient message : ben.all) {
            if (message instanceof ToClient.Seen(List<ThingView> things)) {
                for (ThingView view : things) {
                    // He was in the west room at the very start, and may remember that
                    assertTrue(!view.inSight() || view.at().at().x() >= 8000, view::toString);
                }
            }
        }
        for (ToClient message : cat.all) {
            if (message instanceof ToClient.Seen(List<ThingView> things)) {
                for (ThingView view : things) {
                    assertTrue(view.at().at().x() <= 8000, view::toString);
                }
            }
            if (message instanceof ToClient.Plan plan) {
                assertEquals(late, plan.who(), "What others are up to is their own business");
            }
        }
    }

    /** What a game does while it is watched, for comparing two. */
    private static String describe(Game game) {
        return SaveFile.write(game.getState()).toString();
    }

    /** Go through a bit of everything. */
    private static void play(Game game, TestPlayer ann, TestPlayer ben, ThingId mira, ThingId tom) {
        ann.walk(mira, 7000, 6500);
        ben.ask(new ToServer.Order(tom, new Step.Follow(mira), false));
        for (int i = 0; i < 400; ++i) {
            if (i == 30) {
                ann.ask(new ToServer.TakeTurns(mira, true));
                ann.ask(new ToServer.CarryOn(mira));
            }
            if (i == 100 || i == 200) {
                ann.ask(new ToServer.EndTurn(mira));
                ben.ask(new ToServer.EndTurn(tom));
                ann.walk(mira, 1000 + i * 10, 1000);
            }
            if (i == 250) {
                ann.ask(new ToServer.TakeTurns(mira, false));
            }
            game.tick();
        }
    }

    /** The same requests at the same steps always lead to the same, also after loading. */
    @Test
    void theSameAlwaysHappens() throws IOException, PackException {
        open("middle", true);
        game.order(GOOSE, new Step.WalkTo(TestPacks.HOUSE, new Point(2000, 6000)), false);
        ann.walk(mira, 7000, 1000);
        ann.ask(new ToServer.TakeTurns(mira, true));
        ann.ask(new ToServer.CarryOn(mira));
        tick(25);
        final Path save = folder.resolve("saves/middle.save");
        game.save(save);
        final Game loaded = Game.load(save, packs.library());
        final TestPlayer otherAnn = new TestPlayer(loaded, "ann");
        final TestPlayer otherBen = new TestPlayer(loaded, "ben");
        assertEquals(ann.situation, otherAnn.situation);
        assertEquals(ann.things, otherAnn.things);
        assertEquals(ann.plans, otherAnn.plans);

        play(game, ann, ben, mira, tom);
        play(loaded, otherAnn, otherBen, mira, tom);
        assertEquals(describe(game), describe(loaded));
        assertEquals(ann.situation, otherAnn.situation);
        assertEquals(ann.things, otherAnn.things);
        assertEquals(ben.things, otherBen.things);
        assertEquals(ben.plans, otherBen.plans);
        assertEquals(
                SavedGame.of(game.getState(), new Surroundings(game.getState())),
                SavedGame.of(loaded.getState(), new Surroundings(loaded.getState())));
    }

    /** A save of only the maps, without a game in it, can't be played. */
    @Test
    void savesNeedAGame() throws IOException {
        final Path save = folder.resolve("saves/maps.save");
        SaveFile.save(game.getState(), save);
        assertThrows(PackException.class, () -> Game.load(save, packs.library()));
        Files.writeString(save, "nonsense");
        assertThrows(PackException.class, () -> Game.load(save, packs.library()));
    }

    /** Only creatures can join or be told to do things. */
    @Test
    void thingsDontTakeOrders() {
        assertThrows(IllegalArgumentException.class, () -> game.recruit(TABLE, "ann"));
        assertThrows(
                IllegalArgumentException.class,
                () -> game.recruit(new ThingId(TestPacks.HOUSE, "nobody"), "ann"));
        game.recruit(GOOSE, "ben");
        tick(1);
        assertTrue(ben.things.get(EAST_MUG).inSight());
    }

    /** Areas are walked into, up to the first free place. */
    @Test
    void areasAreWalkedInto() {
        ann.walk(mira, 6000, 6000);
        until(() -> new Point(6000, 6000).equals(at(mira)));
        ann.ask(new ToServer.Order(mira, new Step.WalkInto(TestPacks.HOUSE, "start"), false));
        until(() -> at(mira).x() <= 3000 && at(mira).y() <= 3000);
        ann.ask(new ToServer.Order(mira, new Step.WalkInto(TestPacks.HOUSE, "nowhere"), false));
        tick(1);
        assertTrue(ann.told.contains(MessageIds.WALK_NO_WAY));
    }

    /** A check is answered once what was asked before it shows. */
    @Test
    void checksAreAnswered() {
        ann.ask(new ToServer.Pause(true));
        ann.ask(new ToServer.Check(5));
        assertEquals(0, ann.checked);
        tick(1);
        assertEquals(5, ann.checked);
        assertEquals(0, ben.checked);
    }
}
