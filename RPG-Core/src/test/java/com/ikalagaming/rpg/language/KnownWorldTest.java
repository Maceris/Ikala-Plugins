package com.ikalagaming.rpg.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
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
        final KnownWorld world = world();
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
}
