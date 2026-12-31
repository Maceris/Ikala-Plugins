package com.ikalagaming.rpg.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Has someone who knows only some things of the small test packs say what they want. */
class KnownWorldTest {

    private static final ThingId COOK = id("cook");
    private static final ThingId GOOSE = id("goose");
    private static final ThingId MUG = id("mug");
    private static final ThingId TABLE = id("table");
    private static final State UNLIT = new State("fire", "unlit");
    private static final State BURNING = new State("fire", "burning");

    @TempDir private Path folder;
    private TestPacks files;
    private final List<ThingView> known = new ArrayList<>();
    private LoadedPacks packs;

    @BeforeEach
    void setUp() {
        files = new TestPacks(folder);
        files.write(
                "rules/actions/take.yml",
                """
                patient: { tag: solid }
                needs: [{ test: "patient.grit > 1000", say: refused }]
                do: { move: { patient: { held_by: actor } } }
                """);
        files.write(TestPacks.VERBS_FILE, "{ kick: [kick], grab: [grab], take: [take] }");
        see(COOK, "inn:cook", null, null);
        see(TABLE, "rules:table", null, null, UNLIT);
    }

    private static ThingId id(String name) {
        return new ThingId(TestPacks.ROOM, name);
    }

    private void see(ThingId id, String kind, Relation relation, ThingId holder, State... states) {
        known.add(
                new ThingView(
                        id,
                        kind,
                        new Position(TestPacks.ROOM, new Point(known.size() * 1000, 0), 0, 0),
                        relation,
                        holder,
                        List.of(states),
                        ThingView.IN_SIGHT,
                        true));
    }

    private KnownWorld world() throws PackException {
        packs = files.load(TestPacks.INN);
        return new KnownWorld(packs, COOK, List.of(COOK), known);
    }

    private Answer<ThingId> understand(String text) throws PackException {
        return understand(text, world());
    }

    private Answer<ThingId> understand(String text, KnownWorld world) {
        final Problems problems = new Problems();
        final PackLanguage english =
                PackLanguage.read(packs, PackLanguage.SOURCE, problems).orElseThrow();
        assertEquals(List.of(), problems.all());
        return english.understand(text, world, List.of());
    }

    private List<Step> steps(String text) throws PackException {
        return world().steps(assertInstanceOf(Answer.Understood.class, understand(text)));
    }

    private static Step act(String action, ThingId patient, ThingId instrument) {
        return new Step.Act("rules:" + action, patient, instrument);
    }

    /** What something is done with is taken first, once. */
    @Test
    void toolsAreFetched() throws PackException {
        see(MUG, "rules:mug", null, null, UNLIT);
        assertEquals(
                List.of(act("take", MUG, null), act("grab", TABLE, MUG)),
                steps("grab the table with the mug"));
        assertEquals(
                List.of(
                        act("take", MUG, null),
                        act("grab", TABLE, MUG),
                        act("take", MUG, null),
                        act("kick", MUG, null)),
                steps("grab the table with the mug then take the mug then kick the mug"),
                "It is on the table after that");
    }

    /** What others hold can't be taken, so something else is meant. */
    @Test
    void whatOthersHoldIsNotMeant() throws PackException {
        see(GOOSE, "rules:goose", null, null);
        see(MUG, "rules:mug", Relation.HELD_BY, GOOSE, UNLIT);
        final ThingId own = id("own");
        see(own, "rules:mug", Relation.ON, TABLE, BURNING);
        assertEquals(List.of(act("take", own, null)), steps("take the mug"));
        assertEquals(List.of(act("take", MUG, null)), steps("take the goose's mug"));
        assertEquals(List.of(act("kick", own, null)), steps("kick the fire"));
        assertEquals(List.of(act("kick", own, null)), steps("kick the wooden mug on the table"));
        assertEquals(List.of(act("kick", GOOSE, null)), steps("kick the creature"));
    }

    /** Whatever counts against something is told, and nothing else. */
    @Test
    void objectionsTellWhatCounts() throws PackException {
        see(GOOSE, "rules:goose", null, null);
        see(MUG, "rules:mug", Relation.HELD_BY, GOOSE, UNLIT);
        final KnownWorld world = world();
        final Map<String, ThingId> mug = Map.of("patient", MUG);
        assertEquals(1, world.against("rules:take", mug));
        assertEquals(
                List.of("another creature has " + MUG.id()), world.objections("rules:take", mug));
        final Map<String, ThingId> table = Map.of("patient", TABLE);
        assertEquals(0, world.against("rules:kick", table));
        assertEquals(List.of(), world.objections("rules:kick", table));
        assertTrue(
                world.objections("rules:grab", Map.of("patient", TABLE, "instrument", TABLE))
                        .contains(TABLE.id() + " would be used on itself"));
    }

    /** Someone who knows a whole map stands where they are put. */
    @Test
    void wholeMapsCanBeKnown() throws PackException {
        packs = files.load(TestPacks.INN);
        final Point at = new Point(1000, 2000);
        final KnownWorld world = KnownWorld.ofMap(packs, TestPacks.ROOM, at);
        assertEquals(at, world.view(world.self()).at().at());
        assertEquals(TestPacks.ROOM, world.self().map());
        assertTrue(world.known().contains(MUG));
        assertNull(world.view(id("nothing")));
    }

    /** Kinds of things without a name are called the same as what they build on, others aren't. */
    @Test
    void namesComeFromTheNearestKind() throws PackException {
        files.write("inn/blueprints/bench.yml", "{ parent: rules:table }");
        files.write("inn/blueprints/altar.yml", "{ parent: rules:table }");
        files.change("inn/lang/en/names.yml", "cook }", "cook }, altar: { name: altar }");
        known.clear();
        see(COOK, "inn:cook", null, null);
        see(id("bench"), "inn:bench", null, null, UNLIT);
        see(id("altar"), "inn:altar", null, null, UNLIT);
        assertEquals(List.of(act("kick", id("bench"), null)), steps("kick the table"));
        assertEquals(List.of(act("kick", id("altar"), null)), steps("kick the altar"));
    }

    /** A thing with a name of its own on a map can be called by that and by its kind's. */
    @Test
    void singleThingsHaveNames() throws PackException {
        see(id("front"), "rules:door", null, null);
        assertEquals(List.of(act("kick", id("front"), null)), steps("kick the front door"));
        assertEquals(List.of(act("kick", id("front"), null)), steps("kick the door"));
        assertTrue(understand("kick the front table") instanceof Answer.Unknown);
    }

    private static final ThingId ROOM = Places.area(TestPacks.ROOM, "room");
    private static final ThingId CORNER = Places.area(TestPacks.ROOM, "corner");

    /** What comes of a text for someone who knows the room and its corner. */
    private List<Deed> deeds(String text) throws PackException {
        final KnownWorld world = world().with(List.of(ROOM, CORNER));
        final Problems problems = new Problems();
        final PackLanguage english =
                PackLanguage.read(packs, PackLanguage.SOURCE, problems).orElseThrow();
        final Answer<ThingId> answer = english.understand(text, world, List.of());
        return world.deeds(assertInstanceOf(Answer.Understood.class, answer, answer::toString));
    }

    /** What the game itself does needs no rules. */
    @Test
    void theGameHasCommands() throws PackException {
        files.write(
                TestPacks.COMMANDS_FILE,
                """
                look_around: [look]
                look_at: [look at]
                look_in: [look in]
                inspect: [inspect]
                go_to: [go to]
                leave: [leave]
                follow: [follow]
                stop: [stop]
                carry_on: [continue]
                take_turns: [take turns]
                leave_turns: [leave turns]
                end_turn: [end turn]
                end_turns: [end all turns]
                keep_turn: [not done]
                roll_dice: [roll the dice]
                pause: [pause]
                inventory: [inventory]
                party: [party]
                play_as: [play as]
                help: [help]
                save: [save]
                quit: [quit]
                """);
        see(GOOSE, "rules:goose", null, null);
        assertEquals(List.of(new Deed.Command(GameCommand.LOOK_AROUND, null)), deeds("look"));
        assertEquals(
                List.of(new Deed.Command(GameCommand.LOOK_AT, GOOSE)), deeds("look at the goose"));
        assertEquals(List.of(new Deed.Do(new Step.Follow(GOOSE))), deeds("follow the goose"));
        assertEquals(List.of(new Deed.Do(new Step.GoTo(TABLE))), deeds("go to the table"));
        assertEquals(
                List.of(new Deed.Do(new Step.WalkInto(TestPacks.ROOM, "corner"))),
                deeds("go to the corner"));
        assertEquals(
                List.of(
                        new Deed.Do(act("kick", TABLE, null)),
                        new Deed.Command(GameCommand.LOOK_AT, TABLE)),
                deeds("kick the table then look at it"));
    }

    /** What is bought and sold are the wares and one's own things, with whoever trades. */
    @Test
    void tradingIsAboutWares() throws PackException {
        files.write(
                "rules/trade.yml",
                "{ with: \"not is(trader, mood!angry)\", asks: \"4\", gives: \"1\" }");
        files.write(
                TestPacks.COMMANDS_FILE,
                "{ trade: [trade with], buy: [buy], sell: [sell], deal: [deal], wares: [wares] }");
        see(GOOSE, "rules:goose", null, null);
        see(MUG, "rules:mug", Relation.CARRIED_BY, GOOSE, UNLIT);
        assertEquals(List.of(new Deed.Do(new Step.Trade(GOOSE))), deeds("trade with the goose"));
        assertTrue(
                world().choices(GOOSE).stream()
                        .anyMatch(choice -> GameCommand.TRADE.getId().equals(choice.action())));
        final KnownWorld trading =
                world().trading(new KnownWorld.Stock(GOOSE, Set.of(MUG), Set.of(TABLE)));
        assertEquals(
                List.of(new Deed.Command(GameCommand.BUY, MUG)),
                trading.deeds(
                        assertInstanceOf(
                                Answer.Understood.class, understand("buy the mug", trading))));
        assertEquals(
                List.of(new Deed.Command(GameCommand.SELL, TABLE)),
                trading.deeds(
                        assertInstanceOf(
                                Answer.Understood.class, understand("sell the table", trading))));
        assertEquals(0, trading.against("sell", Map.of("patient", TABLE, "instrument", GOOSE)));
        assertTrue(trading.against("sell", Map.of("patient", TABLE, "instrument", COOK)) > 0);
        assertTrue(trading.against("buy", Map.of("patient", TABLE)) > 0);
        assertTrue(world().against("buy", Map.of("patient", MUG)) > 0, "Nobody trades");
    }

    /** Places aren't things, whatever they are called. */
    @Test
    void placesAreNotThings() throws PackException {
        final KnownWorld world = world().with(List.of(ROOM, CORNER));
        assertTrue(world.against("rules:kick", Map.of("patient", CORNER)) > 2);
        assertTrue(world.isAt(COOK, "in", ROOM));
        assertTrue(world.isAt(COOK, "in", CORNER));
        assertTrue(world.isAt(TABLE, "near", COOK));
        assertTrue(world.known().contains(CORNER));
        assertTrue(world().known().stream().noneMatch(Places::isPlace));
    }

    /** Rooms are known once something in there was seen. */
    @Test
    void roomsAreFoundBySeeingThem() throws PackException {
        world();
        assertEquals(Set.of(), Places.seen(packs, TestPacks.ROOM, List.of()));
        assertEquals(Set.of(ROOM, CORNER), Places.seen(packs, TestPacks.ROOM, known));
    }

    /** Only one's own people are known by name, and one can name oneself. */
    @Test
    void namesAreForThoseWhoKnowThem() throws PackException {
        files.change("inn/lang/en/names.yml", "name: cook }", "name: cook, proper_name: Ada }");
        assertEquals(List.of(act("kick", COOK, null)), steps("kick Ada"));
        assertEquals(List.of(act("kick", COOK, null)), steps("kick me"));
        assertTrue(understand("kick the cook") instanceof Answer.Unclear);

        known.clear();
        see(COOK, "inn:cook", null, null);
        see(id("other"), "inn:cook", null, null);
        assertEquals(List.of(act("kick", COOK, null)), steps("kick Ada"));
        assertEquals(List.of(act("kick", id("other"), null)), steps("kick the cook"));
    }

    /** Others are known by name once one was introduced to them. */
    @Test
    void introducedPeopleAreKnownByName() throws PackException {
        files.change("rules/lang/en/names.yml", "name: goose,", "name: goose, proper_name: Greta,");
        see(GOOSE, "rules:goose", null, null);
        assertTrue(understand("kick Greta") instanceof Answer.Unclear);
        final KnownWorld now = world().introducedTo(List.of(GOOSE));
        final Answer<ThingId> answer = understand("kick Greta", now);
        assertEquals(
                List.of(act("kick", GOOSE, null)),
                now.steps(assertInstanceOf(Answer.Understood.class, answer)));
    }

    private static final String TOSS = "rules:toss";

    /** Something that is done to things, or to places, from up to 6 m away. */
    private void addTossing() {
        files.write(
                "rules/actions/toss.yml",
                """
                patient: {}
                instrument: { tag: solid }
                harms: true
                aim: { near: 2, far: 6 * instrument.toughness, lands: true, place: { say: missed } }
                check: rules:luck
                then: { good: { say: missed }, bad: { say: missed } }
                """);
        files.write(
                "rules/actions/open_up.yml",
                "{ patient: { tag: openable }, click: 40, do: { set_state: openness!open } }");
    }

    private static Choice choice(List<Choice> choices, String action, String role) {
        return choices.stream()
                .filter(one -> one.action().equals(action) && one.role().equals(role))
                .findFirst()
                .orElse(null);
    }

    /** All there is to do with something is offered, and only what makes sense. */
    @Test
    void whatCanBeDoneIsOffered() throws PackException {
        addTossing();
        see(GOOSE, "rules:goose", null, null);
        see(MUG, "rules:mug", Relation.HELD_BY, COOK, UNLIT);
        final ThingId door = id("door");
        see(door, "rules:door", null, null, new State("openness", "closed"));
        final KnownWorld world = world();

        final List<Choice> table = world.choices(TABLE);
        assertTrue(choice(table, "rules:kick", "patient").mayBeBare());
        assertNull(choice(table, TOSS, "patient"), "That is offered for what is tossed");
        assertNull(choice(table, TOSS, "instrument"), "It would have to be picked up first");
        assertNull(choice(table, "rules:open_up", "patient"), "It has no lid");
        assertNull(choice(table, "follow", "patient"), "It doesn't go anywhere");
        assertEquals("inspect", table.getLast().action());

        assertNull(choice(world.choices(GOOSE), "rules:kick", "patient"), "It isn't solid");
        final Choice toss = choice(world.choices(MUG), TOSS, "instrument");
        assertTrue(toss.needsTarget());
        assertTrue(toss.harms());
        assertNull(choice(world.choices(GOOSE), "play_as", "patient"));

        assertEquals("rules:open_up", world.obvious(door).orElseThrow().action());
        assertFalse(world.obvious(TABLE).orElseThrow().harms(), "One click does no harm");
        assertEquals(List.of(), world.choices(id("nothing")));
    }

    /** What can't be done now comes with a reason. */
    @Test
    void reasonsAreGiven() throws PackException {
        see(MUG, "rules:mug", Relation.HELD_BY, COOK, UNLIT);
        final ThingId fire = id("fire");
        see(fire, "rules:table", null, null, BURNING);
        final KnownWorld world = world();
        assertNull(world.whyNot("rules:grab", TABLE, MUG));
        final Choice.Reason why = world.whyNot("rules:grab", fire, MUG);
        assertEquals("rules:refused", why.message());
        assertEquals(fire, why.about().get(MessageIds.THING));
        assertEquals(
                MessageIds.ACTION_NEEDS_INSTRUMENT,
                world.whyNot("rules:grab", TABLE, null).message());
        assertEquals(MessageIds.ACTION_CANNOT, world.whyNot("rules:kick", COOK, null).message());
    }

    /** How far and how likely comes from the same formulas that the server uses. */
    @Test
    void chancesAreKnown() throws PackException {
        addTossing();
        see(MUG, "rules:mug", Relation.HELD_BY, COOK, UNLIT);
        final KnownWorld world = world();
        assertNull(world.range("rules:kick", null));
        final KnownWorld.Range range = world.range(TOSS, MUG);
        assertEquals(2000, range.near());
        assertEquals(6000, range.far());
        // Two dice show at least 7 in 21 of 36 cases
        assertEquals(new KnownWorld.Chance(58, 7), world.chance(TOSS, TABLE, MUG, 3000));
        assertEquals(new KnownWorld.Chance(58, 7), world.chance("rules:kick", TABLE, null, 0));
        assertNull(world.chance("rules:grab", TABLE, MUG, 0), "Nothing is rolled");
    }

    /** Everything that goes into a check can be told before anyone rolls. */
    @Test
    void checksAreTakenApart() throws PackException {
        files.write(
                "rules/actions/strain.yml",
                """
                patient: { tag: solid }
                said: { instrument: tool }
                check: rules:effort
                then: { good: {}, bad: { say: missed } }
                bar: 20
                """);
        see(MUG, "rules:mug", Relation.HELD_BY, COOK, UNLIT);
        final KnownWorld world = world();
        final KnownWorld.Trial trial = world.trial("rules:strain", TABLE, null, 0);
        assertEquals(2, trial.dice());
        assertEquals(20, trial.sides());
        assertEquals(KnownWorld.Keep.WORST, trial.keep());
        assertEquals(List.of("toughness", "luck"), List.copyOf(trial.adds().keySet()));
        assertEquals(2000, trial.adds().get("luck"));
        final KnownWorld.Trial helped = world.trial("rules:strain", TABLE, MUG, 0);
        assertEquals(KnownWorld.Keep.BEST, helped.keep());
        assertTrue(helped.chance().percent() > trial.chance().percent());
        assertEquals(KnownWorld.Keep.ALL, world.trial("rules:kick", TABLE, null, 0).keep(), "2d6");
        assertNull(world.trial("rules:grab", TABLE, MUG, 0), "Nothing is rolled");
    }

    /** What takes a skill is worked out from what the server says about it. */
    @Test
    void whatIsTriedHasATrial() throws PackException {
        packs = files.load(TestPacks.INN);
        final List<String> why = List.of("rules:missed");
        final KnownWorld.Trial plain =
                KnownWorld.trial(packs, new ToClient.Attempt("charm", 4, 14, List.of(), List.of()));
        assertEquals(new KnownWorld.Chance(55, 14), plain.chance());
        assertEquals(1, plain.dice());
        assertEquals(4000, plain.adds().get("skill"));
        final KnownWorld.Trial helped =
                KnownWorld.trial(packs, new ToClient.Attempt("charm", 4, 14, why, List.of()));
        assertEquals(80, helped.chance().percent());
        assertEquals(KnownWorld.Keep.BEST, helped.keep());
        final KnownWorld.Trial hurt =
                KnownWorld.trial(packs, new ToClient.Attempt("charm", 4, 14, List.of(), why));
        assertEquals(30, hurt.chance().percent());
        assertEquals(KnownWorld.Keep.WORST, hurt.keep());
        final KnownWorld.Trial both =
                KnownWorld.trial(packs, new ToClient.Attempt("charm", 4, 14, why, why));
        assertEquals(plain, both);
    }

    /** What is aimed at a place is fetched first, too. */
    @Test
    void placesAreAimedAt() throws PackException {
        addTossing();
        see(MUG, "rules:mug", null, null, UNLIT);
        final Point at = new Point(2500, 500);
        assertEquals(
                List.of(
                        new Deed.Do(act("take", MUG, null)),
                        new Deed.Do(new Step.ActAt(TOSS, TestPacks.ROOM, at, MUG, 0))),
                world().deedsAt(TOSS, at, MUG, 0));
    }
}
