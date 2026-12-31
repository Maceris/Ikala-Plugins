package com.ikalagaming.rpg.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeBinarySerialization;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.ProblemKind;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/** Tests that playthroughs survive being saved, and campaigns being updated. */
class SaveFileTest {

    private static final State BURNING = new State("fire", "burning");

    @TempDir private Path folder;
    private TestPacks packs;
    private GameState state;
    private Path file;

    @BeforeEach
    void setUp() throws PackException {
        packs = new TestPacks(folder.resolve("packs"));
        state = new GameState(packs.load("road"));
        file = folder.resolve("saves/first.save");
    }

    private static ThingId inRoom(String id) {
        return new ThingId(TestPacks.ROOM, id);
    }

    private long find(String id) {
        return state.find(inRoom(id)).orElseThrow();
    }

    /** Save and load, which has to leave nothing to say. */
    private GameState reload() throws IOException, PackException {
        SaveFile.save(state, file);
        final SaveFile.Loaded loaded = SaveFile.load(file, packs.library());
        assertEquals(List.of(), loaded.notes());
        return loaded.state();
    }

    private List<ProblemKind> notesAfterLoading() throws IOException, PackException {
        final SaveFile.Loaded loaded = SaveFile.load(file, packs.library());
        state = loaded.state();
        return loaded.notes().stream().map(Problem::kind).toList();
    }

    private List<ProblemKind> whyNotLoaded() {
        return assertThrows(PackException.class, () -> SaveFile.load(file, packs.library()))
                .getProblems()
                .stream()
                .map(Problem::kind)
                .toList();
    }

    /** What was moved stays so, even back in its place, and so does what is on it. */
    @Test
    void movedThingsAreRemembered() throws IOException, PackException {
        final long goose = find("goose");
        final Position start = state.whereIs(goose);
        assertTrue(state.isUndisturbed(goose) && state.isUndisturbed(find("small_mug")));
        state.move(goose, new Position(TestPacks.LANE, Point.ZERO, 0, 0));
        state.move(goose, start);
        state.move(find("table"), state.whereIs(find("table")));

        state = reload();
        assertEquals(start, state.whereIs(find("goose")));
        assertFalse(state.isUndisturbed(find("goose")));
        assertFalse(state.isUndisturbed(find("small_mug")), "It is in a mug on the table");
        assertTrue(state.isUndisturbed(find("cook")));
        // Only what changed is in the save, and a state is no move
        state.set(find("front"), GameState.OPEN);
        assertTrue(state.isUndisturbed(find("front")));
    }

    /** Everything that can change comes back, and saving it again gives the same save. */
    @Test
    void changesComeBack() throws IOException, PackException {
        state.set(find("table"), BURNING);
        state.set(find("front"), GameState.OPEN);
        state.put(find("mug"), new Held(Relation.HELD_BY, find("goose"), new Point(1, 2), 5));
        state.move(find("goose"), new Position(TestPacks.LANE, new Point(-500, 250), 100, 7));
        state.remove(find("cook"));
        final long made =
                state.make("rules:mug", new Position(TestPacks.LANE, Point.ZERO, 0, 90_000));
        final ThingId madeId = state.get(GameState.KIND, made).id();
        state.set(made, BURNING);
        state.put(find("small_mug"), new Held(Relation.IN, made, Point.ZERO, 0));
        state.setGround(TestPacks.LANE, new Cell(0, 0), new Ground("rules:boards", 250));

        final GameState after = reload();
        for (long entity : state.things()) {
            final ThingId id = state.get(GameState.KIND, entity).id();
            final long other = after.find(id).orElseThrow();
            assertEquals(state.get(GameState.KIND, entity), after.get(GameState.KIND, other));
            assertEquals(state.get(GameState.STATES, entity), after.get(GameState.STATES, other));
            assertEquals(state.whereIs(entity), after.whereIs(other));
        }
        assertEquals(state.things().size(), after.things().size());
        assertTrue(after.find(inRoom("cook")).isEmpty());
        final Held held = after.get(GameState.HELD, after.find(inRoom("mug")).orElseThrow());
        assertEquals(after.find(inRoom("goose")).orElseThrow(), held.holder());
        assertEquals(new Point(1, 2), held.offset());
        assertTrue(after.find(madeId).isPresent());
        assertEquals(new Ground("rules:boards", 250), after.ground(TestPacks.LANE, new Cell(0, 0)));
        assertEquals(SaveFile.write(state).toString(), SaveFile.write(after).toString());
        // The next thing made isn't called the same as the last
        final long next = after.make("rules:mug", new Position(TestPacks.LANE, Point.ZERO, 0, 0));
        assertEquals("mug#2", after.get(GameState.KIND, next).id().id());
    }

    /** Things that swap places, each on what was on it, come back. */
    @Test
    void swappedThingsComeBack() throws IOException, PackException {
        final Position mug = state.whereIs(find("mug"));
        state.move(find("small_mug"), mug);
        state.put(find("mug"), new Held(Relation.IN, find("small_mug"), Point.ZERO, 0));
        final GameState after = reload();
        final Held held = after.get(GameState.HELD, after.find(inRoom("mug")).orElseThrow());
        assertEquals(after.find(inRoom("small_mug")).orElseThrow(), held.holder());
    }

    /** Only what differs is saved, and changing something back takes it out again. */
    @Test
    void onlyDifferencesAreSaved() {
        find("table");
        assertFalse(SaveFile.write(state).hasChild("things"));
        state.set(find("table"), BURNING);
        final List<Node> things = SaveFile.write(state).get("things");
        assertEquals(1, things.size());
        assertEquals(List.of("states", "thing"), things.getFirst().getKeys());
        state.set(find("table"), new State("fire", "unlit"));
        assertFalse(SaveFile.write(state).hasChild("things"));
    }

    /** An updated campaign's changes reach old saves, except for what play changed. */
    @Test
    void updatesReachOldSaves() throws IOException, PackException {
        state.set(find("table"), BURNING);
        state.move(find("goose"), new Position(TestPacks.ROOM, new Point(1, 1), 0, 0));
        SaveFile.save(state, file);
        packs.change("inn/pack.yml", "0.1.0", "0.1.1")
                .change(TestPacks.ROOM_FILE, "at: [4, 3]", "at: [5, 3]")
                .change(TestPacks.ROOM_FILE, "at: [6.35, 1.205]", "at: [6, 1]");
        assertEquals(List.of(), notesAfterLoading());
        assertEquals(new Point(5000, 3000), state.whereIs(find("table")).at());
        assertEquals(BURNING, state.get(GameState.STATES, find("table")).of("fire"));
        assertEquals(new Point(1, 1), state.whereIs(find("goose")).at());
    }

    /** A pool keeps what was lost of it, unless an update took the pool away. */
    @Test
    void lostPoolsComeBack() throws IOException, PackException {
        state.lose(find("table"), "grit", 2500);
        assertEquals(2500, reload().get(GameState.LOST, find("table")).of("grit"));
        SaveFile.save(state, file);
        packs.write("rules/stats.yml", "{ toughness: 1, purse: 0, grit: 5 }")
                .remove(TestPacks.RULES_FILE);
        assertEquals(List.of(ProblemKind.SAVE_POOL_GONE), notesAfterLoading());
    }

    /** What an update took away is reported, and what was on it stays where it was. */
    @Test
    void missingThingsAreReported() throws IOException, PackException {
        state.set(find("cook"), new State("mood", "angry"));
        state.put(find("goose"), new Held(Relation.ON, find("table"), new Point(100, 0), 0));
        state.set(find("mug"), new State("fire", "burnt_out"));
        final Position goose = state.whereIs(find("goose"));
        state.setGround(TestPacks.LANE, new Cell(1, 1), new Ground("rules:grass", 0));
        state.make("rules:ash", new Position(TestPacks.LANE, Point.ZERO, 0, 0));
        SaveFile.save(state, file);
        packs.change(TestPacks.ROOM_FILE, "  cook: { is: inn:cook, at: [1, 5] }\n", "")
                .change(TestPacks.ROOM_FILE, "table: { is: rules:table", "bench: { is: rules:table")
                .change(TestPacks.ROOM_FILE, "on: table", "on: bench")
                .change("rules/states.yml", "[unlit, burning, burnt_out]", "[unlit, burning]")
                .change("road/maps/lane.yml", ",.^^", ",.^")
                .write("rules/materials/wood.yml", "tags: [solid, flammable]")
                .remove(TestPacks.RULES_FILE)
                .write("rules/blueprints/ash.yml", "{ width: 1, height: 1 }");
        assertEquals(
                List.of(
                        // The cook and the ash, the goose, the mug, then the ground
                        ProblemKind.SAVE_THING_GONE,
                        ProblemKind.SAVE_THING_GONE,
                        ProblemKind.SAVE_HOLDER_GONE,
                        ProblemKind.SAVE_STATE_GONE,
                        ProblemKind.SAVE_THING_GONE),
                notesAfterLoading());
        assertEquals(goose.at(), state.whereIs(find("goose")).at());
        assertEquals(0, state.whereIs(find("goose")).up());
    }

    /** A map an update took away is reported. */
    @Test
    void missingMapsAreReported() throws IOException, PackException {
        state.move(find("goose"), new Position(TestPacks.LANE, Point.ZERO, 0, 0));
        SaveFile.save(state, file);
        packs.write("road/links.yml", "");
        Files.delete(folder.resolve("packs/road/maps/lane.yml"));
        assertEquals(List.of(ProblemKind.SAVE_MAP_GONE), notesAfterLoading());
        assertEquals(new Point(6350, 1205), state.whereIs(find("goose")).at());
    }

    /** What starts on something goes back there if what it was on is gone, along with its map. */
    @Test
    void lostPlacesDoNotLoseTheSave() throws IOException, PackException {
        final Position start = state.whereIs(find("mug"));
        final long other =
                state.make("rules:table", new Position(TestPacks.LANE, Point.ZERO, 0, 0));
        state.put(find("mug"), new Held(Relation.ON, other, Point.ZERO, 0));
        SaveFile.save(state, file);
        packs.write("road/links.yml", "");
        Files.delete(folder.resolve("packs/road/maps/lane.yml"));
        assertEquals(
                List.of(
                        ProblemKind.SAVE_MAP_GONE,
                        ProblemKind.SAVE_THING_GONE,
                        ProblemKind.SAVE_HOLDER_GONE),
                notesAfterLoading());
        assertEquals(start, state.whereIs(find("mug")));
    }

    /** A save says which packs are missing or too different. */
    @Test
    void packsHaveToFit() throws IOException, PackException {
        SaveFile.save(state, file);
        packs.change("inn/pack.yml", "0.1.0", "0.1.5");
        packs.change("rules/pack.yml", "1.2.3", "1.3.0");
        assertEquals(List.of(ProblemKind.SAVE_PACK_VERSION), whyNotLoaded());
        packs.write(
                "rules/pack.yml",
                "{ id: rules, kind: ruleset, version: 1.3.0, saves-from: \">=1.2\" }");
        packs.change("inn/pack.yml", ">=1 <2", ">=1.3 <2");
        assertEquals(List.of(), notesAfterLoading());
        Files.delete(folder.resolve("packs/road/pack.yml"));
        Files.delete(folder.resolve("packs/inn/pack.yml"));
        assertEquals(List.of(ProblemKind.PACK_MISSING, ProblemKind.PACK_MISSING), whyNotLoaded());
    }

    /** Files that aren't saves, or are from later games, are refused with a reason. */
    @Test
    void otherFilesAreRefused() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "This is a shopping list.");
        assertEquals(List.of(ProblemKind.SAVE_UNREADABLE), whyNotLoaded());
        final Node other = new Node();
        other.add("format", "one");
        write(other);
        assertEquals(List.of(ProblemKind.SAVE_UNREADABLE), whyNotLoaded());
        final Node newer = new Node();
        newer.add("format", SaveFile.FORMAT + 1);
        write(newer);
        assertEquals(List.of(ProblemKind.SAVE_NEWER), whyNotLoaded());
        // Any part of a save cut short
        SaveFile.save(state, file);
        final byte[] whole = Files.readAllBytes(file);
        for (int length = 0; length < whole.length; length += 7) {
            Files.write(file, Arrays.copyOf(whole, length));
            assertEquals(List.of(ProblemKind.SAVE_UNREADABLE), whyNotLoaded(), "at " + length);
        }
    }

    private void write(Node node) throws IOException {
        try (OutputStream stream = Files.newOutputStream(file)) {
            assertTrue(TreeBinarySerialization.write(node, stream));
        }
    }

    /** Saving again replaces the save and leaves nothing else behind. */
    @Test
    void savingLeavesOneFile() throws IOException, PackException {
        reload();
        state.set(find("table"), BURNING);
        final GameState after = reload();
        assertEquals(
                BURNING,
                after.get(GameState.STATES, after.find(inRoom("table")).orElseThrow()).of("fire"));
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertEquals(List.of(file), files.toList());
        }
    }
}
