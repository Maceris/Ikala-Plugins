package com.ikalagaming.rpg.state;

import com.ikalagaming.content.kvt.KvtFiles;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.NodeType;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.pack.Version;

import lombok.NonNull;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Saves of a playthrough. A save holds the packs it needs with their versions, and only what
 * differs from their maps, by the names of things. So a later version of a campaign can fix a typo
 * or move a chair nobody touched, and old saves get that too.
 *
 * <p>The format is a key value tree in its binary form:
 *
 * <ul>
 *   <li>{@code format}: {@link #FORMAT}
 *   <li>{@code packs}: the {@code id} and {@code version} of each, in the order they loaded
 *   <li>{@code maps}: the maps that are open
 *   <li>{@code made}: how many things were made in play
 *   <li>{@code things}: those that differ. Each has its {@code thing}, and {@code gone}, or any of:
 *       {@code made} with its blueprint if it was made in play; {@code map}, {@code at}, {@code up}
 *       and {@code turn} if it is somewhere else, together with {@code how}, {@code holder}, {@code
 *       offset} and {@code turned} if it is on something; {@code moved} if it is back in its place;
 *       the {@code states} that changed; and what is {@code lost} from its pools
 *   <li>{@code ground}: the cells that differ
 *   <li>{@code playthrough}: the ID all saves of one playthrough share, if whoever saved it has one
 * </ul>
 */
public final class SaveFile {

    /** The version of the format. A game loads saves up to its own. */
    public static final int FORMAT = 1;

    /** The ID of the playthrough. */
    public static final String KEY_PLAYTHROUGH = "playthrough";

    private static final String KEY_FORMAT = "format";
    private static final String KEY_PACKS = "packs";
    private static final String KEY_ID = "id";
    private static final String KEY_VERSION = "version";
    private static final String KEY_MAPS = "maps";
    private static final String KEY_MADE = "made";
    private static final String KEY_THINGS = "things";
    private static final String KEY_THING = "thing";
    private static final String KEY_GONE = "gone";
    private static final String KEY_MAP = "map";
    private static final String KEY_AT = "at";
    private static final String KEY_UP = "up";
    private static final String KEY_TURN = "turn";
    private static final String KEY_HOW = "how";
    private static final String KEY_HOLDER = "holder";
    private static final String KEY_OFFSET = "offset";
    private static final String KEY_TURNED = "turned";
    private static final String KEY_MOVED = "moved";
    private static final String KEY_STATES = "states";
    private static final String KEY_LOST = "lost";
    private static final String KEY_GROUND = "ground";
    private static final String KEY_TERRAIN = "terrain";
    private static final String KEY_HEIGHT = "height";

    /** What to call a save in messages when it isn't a file. */
    private static final String IN_MEMORY = "save";

    /**
     * A playthrough from a save.
     *
     * @param state The playthrough.
     * @param notes What the save changed that is no longer in its packs, as warnings.
     * @param root Everything the save holds, with whatever was added to it.
     */
    public record Loaded(
            @NonNull GameState state, @NonNull List<Problem> notes, @NonNull Node root) {
        /** Makes the notes unchangeable. */
        public Loaded {
            notes = List.copyOf(notes);
        }
    }

    /**
     * What can be told about a save without loading it.
     *
     * @param packs The IDs of its packs, in the order they loaded.
     */
    public record Summary(@NonNull List<String> packs) {
        /** Makes the list unchangeable. */
        public Summary {
            packs = List.copyOf(packs);
        }
    }

    /**
     * Read what a save is of, even if it can't be loaded.
     *
     * @param file The save.
     * @return What there is to tell.
     * @throws IOException If the file can't be read, or isn't a save.
     */
    public static Summary summary(@NonNull Path file) throws IOException {
        final Node root =
                KvtFiles.read(file).orElseThrow(() -> new NoSuchFileException(file.toString()));
        try {
            return new Summary(
                    root.<List<Node>>get(KEY_PACKS).stream()
                            .map(pack -> pack.<String>get(KEY_ID))
                            .toList());
        } catch (IllegalArgumentException | ClassCastException | NullPointerException e) {
            throw new IOException(file + " isn't a save", e);
        }
    }

    /**
     * Save a playthrough. The old save stays whole until the new one is.
     *
     * @param state The playthrough.
     * @param file Where to save it, in a folder that is made if need be.
     * @throws IOException If it can't be written.
     */
    public static void save(@NonNull GameState state, @NonNull Path file) throws IOException {
        save(write(state), file);
    }

    /**
     * Save a playthrough with more in it than its state. The old save stays whole until the new one
     * is.
     *
     * @param root What {@link #write} gave, and whatever was added to it.
     * @param file Where to save it, in a folder that is made if need be.
     * @throws IOException If it can't be written.
     */
    public static void save(@NonNull Node root, @NonNull Path file) throws IOException {
        KvtFiles.write(root, file);
    }

    /**
     * Load a playthrough, with the packs it was made with.
     *
     * @param file The save.
     * @param library The packs there are.
     * @return The playthrough.
     * @throws IOException If the file can't be read.
     * @throws PackException If it isn't a save, or its packs are missing, broken or of versions
     *     that can't load it.
     */
    public static Loaded load(@NonNull Path file, @NonNull PackLibrary library)
            throws IOException, PackException {
        final String name = file.getFileName().toString();
        final Node root;
        try {
            root = KvtFiles.read(file).orElseThrow(() -> new NoSuchFileException(file.toString()));
        } catch (KvtFiles.DamagedException e) {
            throw broken(name, ProblemKind.SAVE_UNREADABLE);
        }
        try {
            final LoadedPacks packs = LoadedPacks.load(packsOf(root, name, library));
            return read(root, packs, name);
        } catch (IllegalArgumentException | ClassCastException | NullPointerException e) {
            // A tree that isn't laid out like a save
            final PackException out = broken(name, ProblemKind.SAVE_UNREADABLE);
            out.initCause(e);
            throw out;
        }
    }

    /**
     * A save that can't be loaded.
     *
     * @param name What it is called.
     * @param kind What is wrong with it.
     * @param args The values for the message.
     * @return What to throw.
     */
    private static PackException broken(
            @NonNull String name, @NonNull ProblemKind kind, Object... args) {
        final Problems problems = new Problems();
        problems.add(name, "", kind, args);
        return new PackException(problems.all());
    }

    /**
     * The packs a save needs.
     *
     * @param root The save.
     * @param name What it is called.
     * @param library The packs there are.
     * @return The packs.
     * @throws PackException If some are missing, or can't load this save.
     */
    static PackSet packsOf(@NonNull Node root, @NonNull String name, @NonNull PackLibrary library)
            throws PackException {
        if (root.<Integer>get(KEY_FORMAT) > FORMAT) {
            throw broken(name, ProblemKind.SAVE_NEWER);
        }
        final Problems problems = new Problems();
        final List<String> ids = new ArrayList<>();
        for (Node saved : root.<List<Node>>get(KEY_PACKS)) {
            final String id = saved.get(KEY_ID);
            final Version version = Version.parse(saved.get(KEY_VERSION));
            ids.add(id);
            final PackManifest pack = library.pack(id).orElse(null);
            if (pack == null) {
                problems.add(name, "", ProblemKind.PACK_MISSING, id + " " + version);
            } else if (!pack.loadsSavesOf(version)) {
                problems.add(name, "", ProblemKind.SAVE_PACK_VERSION, id, version, pack.version());
            }
        }
        if (!problems.all().isEmpty()) {
            throw new PackException(problems.all());
        }
        return PackSet.resolve(library, ids);
    }

    /**
     * What a save of a playthrough holds.
     *
     * @param state The playthrough.
     * @return The save.
     */
    public static Node write(@NonNull GameState state) {
        final Node root = new Node();
        root.add(KEY_FORMAT, FORMAT);
        root.add(KEY_MADE, state.made());
        final List<Node> packs = new ArrayList<>();
        for (PackManifest pack : state.getPacks().packs().packs()) {
            final Node node = new Node();
            node.add(KEY_ID, pack.id());
            node.add(KEY_VERSION, pack.version().toString());
            packs.add(node);
        }
        root.add(KEY_PACKS, NodeType.NODE_ARRAY, packs);
        if (!state.openMaps().isEmpty()) {
            root.add(KEY_MAPS, NodeType.STRING_ARRAY, List.copyOf(state.openMaps()));
        }
        addAll(root, KEY_THINGS, writeThings(state));
        final List<Node> ground = new ArrayList<>();
        for (String map : state.openMaps()) {
            state.changedGround(map)
                    .forEach(
                            (cell, changed) -> {
                                final Node node = new Node();
                                node.add(KEY_MAP, map);
                                addPoint(node, KEY_AT, new Point(cell.x(), cell.y()));
                                node.add(KEY_TERRAIN, changed.terrain());
                                node.add(KEY_HEIGHT, changed.height());
                                ground.add(node);
                            });
        }
        addAll(root, KEY_GROUND, ground);
        return root;
    }

    /**
     * Add a list, unless there is nothing in it.
     *
     * @param node Where to add it.
     * @param key What to call it.
     * @param values The list.
     */
    private static void addAll(
            @NonNull Node node, @NonNull String key, @NonNull List<Node> values) {
        if (!values.isEmpty()) {
            node.add(key, NodeType.NODE_ARRAY, values);
        }
    }

    /**
     * Add an x and a y.
     *
     * @param node Where to add them.
     * @param key What to call them.
     * @param point The x and y.
     */
    private static void addPoint(@NonNull Node node, @NonNull String key, @NonNull Point point) {
        node.add(key, NodeType.INTEGER_ARRAY, List.of(point.x(), point.y()));
    }

    /**
     * What a save says about the things that aren't as their maps say.
     *
     * @param state The playthrough.
     * @return An entry for each, sorted by name.
     */
    private static List<Node> writeThings(@NonNull GameState state) {
        final SortedMap<String, Node> out = new TreeMap<>();
        for (String mapId : state.openMaps()) {
            for (String id : state.getPacks().maps().get(mapId).things().keySet()) {
                final ThingId thing = new ThingId(mapId, id);
                if (state.find(thing).isEmpty()) {
                    final Node node = new Node();
                    node.add(KEY_THING, thing.toString());
                    node.add(KEY_GONE, true);
                    out.put(thing.toString(), node);
                }
            }
        }
        for (long entity : state.things()) {
            final Kind kind = state.get(GameState.KIND, entity);
            final Node node = new Node();
            final MapThing start =
                    kind.id().isMade()
                            ? null
                            : state.getPacks()
                                    .maps()
                                    .get(kind.id().map())
                                    .things()
                                    .get(kind.id().id());
            if (start == null) {
                node.add(KEY_MADE, kind.blueprint());
            }
            if (start == null || !isAtStart(state, entity, start)) {
                writePlace(state, entity, node);
            } else if (state.get(GameState.MOVED, entity) != null) {
                node.add(KEY_MOVED, true);
            }
            writeStates(state, entity, start, node);
            final Lost lost = state.get(GameState.LOST, entity);
            if (!lost.pools().isEmpty()) {
                final Node pools = new Node();
                lost.pools().forEach(pools::add);
                node.add(KEY_LOST, pools);
            }
            if (!node.getKeys().isEmpty()) {
                node.add(KEY_THING, kind.id().toString());
                out.put(kind.id().toString(), node);
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * Whether a thing is where its map says it starts.
     *
     * @param state The playthrough.
     * @param entity The thing's entity.
     * @param start How it starts.
     * @return True if it is.
     */
    private static boolean isAtStart(
            @NonNull GameState state, long entity, @NonNull MapThing start) {
        final ThingId id = state.get(GameState.KIND, entity).id();
        final Held held = state.get(GameState.HELD, entity);
        if (held == null) {
            final GameMap map = state.getPacks().maps().get(id.map());
            return start.place().relation() == null
                    && GameState.startPosition(map, start)
                            .equals(state.get(GameState.POSITION, entity));
        }
        return held.relation() == start.place().relation()
                && held.offset().equals(start.place().at())
                && held.turn() == start.place().turn()
                && new ThingId(id.map(), start.place().holder())
                        .equals(state.get(GameState.KIND, held.holder()).id());
    }

    /**
     * Write where a thing is. On something, that is also written as a place on the map, in case a
     * later version of the campaign doesn't have that something.
     *
     * @param state The playthrough.
     * @param entity The thing's entity.
     * @param node Where to write it.
     */
    private static void writePlace(@NonNull GameState state, long entity, @NonNull Node node) {
        final Position position = state.whereIs(entity);
        node.add(KEY_MAP, position.map());
        addPoint(node, KEY_AT, position.at());
        node.add(KEY_UP, position.up());
        node.add(KEY_TURN, position.turn());
        final Held held = state.get(GameState.HELD, entity);
        if (held != null) {
            node.add(KEY_HOW, held.relation().getKey());
            node.add(KEY_HOLDER, state.get(GameState.KIND, held.holder()).id().toString());
            addPoint(node, KEY_OFFSET, held.offset());
            node.add(KEY_TURNED, held.turn());
        }
    }

    /**
     * Write the states a thing didn't start in.
     *
     * @param state The playthrough.
     * @param entity The thing's entity.
     * @param start How it starts on its map, or null if it was made in play.
     * @param node Where to write them.
     */
    private static void writeStates(
            @NonNull GameState state, long entity, MapThing start, @NonNull Node node) {
        final States usual =
                start == null
                        ? state.startStates(state.blueprint(entity))
                        : state.startStates(start);
        final List<String> changed =
                state.get(GameState.STATES, entity).values().stream()
                        .filter(value -> !value.equals(usual.of(value.group())))
                        .map(State::toString)
                        .toList();
        if (!changed.isEmpty()) {
            node.add(KEY_STATES, NodeType.STRING_ARRAY, changed);
        }
    }

    /**
     * Make a playthrough from what a save holds.
     *
     * @param root The save.
     * @param packs Its packs.
     * @return The playthrough.
     */
    public static Loaded read(@NonNull Node root, @NonNull LoadedPacks packs) {
        return read(root, packs, IN_MEMORY);
    }

    /**
     * Make a playthrough from what a save holds.
     *
     * @param root The save.
     * @param packs Its packs.
     * @param name What to call the save in messages.
     * @return The playthrough.
     */
    private static Loaded read(
            @NonNull Node root, @NonNull LoadedPacks packs, @NonNull String name) {
        final GameState state = new GameState(packs);
        final Problems notes = new Problems();
        for (String map : SaveFile.<String>list(root, KEY_MAPS)) {
            if (packs.maps().containsKey(map)) {
                state.open(map);
            } else {
                notes.add(name, "", ProblemKind.SAVE_MAP_GONE, map);
            }
        }
        final Map<Node, Long> found = new LinkedHashMap<>();
        final List<Long> gone = new ArrayList<>();
        // Everything has to exist before anything can be put on it
        for (Node node : SaveFile.<Node>list(root, KEY_THINGS)) {
            final ThingId id = ThingId.parse(node.get(KEY_THING));
            final OptionalLong entity =
                    node.hasChild(KEY_MADE) ? remake(state, id, node) : state.find(id);
            if (entity.isEmpty()) {
                if (!node.hasChild(KEY_GONE)) {
                    notes.add(name, "", ProblemKind.SAVE_THING_GONE, id);
                }
            } else if (node.hasChild(KEY_GONE)) {
                gone.add(entity.getAsLong());
            } else {
                found.put(node, entity.getAsLong());
            }
        }
        // First everything to a place of its own, so nothing is on itself for a moment
        found.forEach((node, entity) -> readPosition(state, entity, node));
        found.forEach(
                (node, entity) -> {
                    readHolder(state, entity, node, name, notes);
                    readStates(state, entity, node, name, notes);
                    readLost(state, entity, node, name, notes);
                });
        gone.forEach(state::remove);
        for (Node node : SaveFile.<Node>list(root, KEY_GROUND)) {
            readGround(state, node, name, notes);
        }
        state.setMade(root.<Long>get(KEY_MADE));
        return new Loaded(state, notes.all(), root);
    }

    /**
     * A list that may be missing.
     *
     * @param node What it is in.
     * @param key What it is called.
     * @return The list, empty if it is missing.
     * @param <T> What it holds.
     */
    private static <T> List<T> list(@NonNull Node node, @NonNull String key) {
        return node.hasChild(key) ? node.get(key) : List.of();
    }

    /**
     * Read an x and a y.
     *
     * @param node What they are in.
     * @param key What they are called.
     * @return The x and y.
     */
    private static Point point(@NonNull Node node, @NonNull String key) {
        final List<Integer> values = node.get(key);
        return new Point(values.get(0), values.get(1));
    }

    /**
     * Where a save says a thing is on a map.
     *
     * @param node What it says about the thing.
     * @return The position.
     */
    private static Position position(@NonNull Node node) {
        return new Position(
                node.get(KEY_MAP),
                point(node, KEY_AT),
                node.<Integer>get(KEY_UP),
                node.<Integer>get(KEY_TURN));
    }

    /**
     * Make a thing again that was made in play.
     *
     * @param state The playthrough.
     * @param id What it is called.
     * @param node What the save says about it.
     * @return Its entity, or empty if there is no such kind of thing or map any more.
     */
    private static OptionalLong remake(
            @NonNull GameState state, @NonNull ThingId id, @NonNull Node node) {
        try {
            return OptionalLong.of(state.remake(id, node.get(KEY_MADE), position(node)));
        } catch (IllegalArgumentException e) {
            return OptionalLong.empty();
        }
    }

    /**
     * Put a thing that moved on the map.
     *
     * @param state The playthrough.
     * @param entity Its entity.
     * @param node What the save says about it.
     */
    private static void readPosition(@NonNull GameState state, long entity, @NonNull Node node) {
        if (node.hasChild(KEY_AT)
                && state.getPacks().maps().containsKey(node.<String>get(KEY_MAP))) {
            state.move(entity, position(node));
        } else if (node.hasChild(KEY_MOVED)) {
            state.setMoved(entity);
        }
    }

    /**
     * Put a thing on what it was on.
     *
     * @param state The playthrough.
     * @param entity Its entity.
     * @param node What the save says about it.
     * @param name What to call the save in messages.
     * @param notes Told if what it was on is gone.
     */
    private static void readHolder(
            @NonNull GameState state,
            long entity,
            @NonNull Node node,
            @NonNull String name,
            @NonNull Problems notes) {
        if (!node.hasChild(KEY_HOLDER)) {
            return;
        }
        final ThingId holder = ThingId.parse(node.get(KEY_HOLDER));
        final Relation relation = Relation.of(node.get(KEY_HOW)).orElseThrow();
        final OptionalLong found = state.find(holder);
        if (found.isEmpty() || !state.canHold(relation, found.getAsLong())) {
            notes.add(name, "", ProblemKind.SAVE_HOLDER_GONE, node.get(KEY_THING), holder);
            final Position at = state.get(GameState.POSITION, entity);
            if (at != null) {
                state.move(entity, new Position(at.map(), at.at(), 0, at.turn()));
            }
            // Otherwise the map that was on is gone too, so it stays on what it starts on
            return;
        }
        state.put(
                entity,
                new Held(
                        relation,
                        found.getAsLong(),
                        point(node, KEY_OFFSET),
                        node.<Integer>get(KEY_TURNED)));
    }

    /**
     * Change the states of a thing that aren't as it started.
     *
     * @param state The playthrough.
     * @param entity Its entity.
     * @param node What the save says about it.
     * @param name What to call the save in messages.
     * @param notes Told about states it can no longer be in.
     */
    private static void readStates(
            @NonNull GameState state,
            long entity,
            @NonNull Node node,
            @NonNull String name,
            @NonNull Problems notes) {
        for (String text : SaveFile.<String>list(node, KEY_STATES)) {
            try {
                state.set(entity, State.parse(text).orElseThrow(IllegalArgumentException::new));
            } catch (IllegalArgumentException e) {
                notes.add(name, "", ProblemKind.SAVE_STATE_GONE, node.get(KEY_THING), text);
            }
        }
    }

    /**
     * Take what a thing had lost off its pools.
     *
     * @param state The playthrough.
     * @param entity Its entity.
     * @param node What the save says about it.
     * @param name What to call the save in messages.
     * @param notes Told about pools that no longer exist.
     */
    private static void readLost(
            @NonNull GameState state,
            long entity,
            @NonNull Node node,
            @NonNull String name,
            @NonNull Problems notes) {
        if (!node.hasChild(KEY_LOST)) {
            return;
        }
        final Node pools = node.get(KEY_LOST);
        for (String pool : pools.getKeys()) {
            if (state.getPacks().rules().isPool(pool)) {
                state.lose(entity, pool, pools.<Integer>get(pool));
            } else {
                notes.add(name, "", ProblemKind.SAVE_POOL_GONE, node.get(KEY_THING), pool);
            }
        }
    }

    /**
     * Change a cell of ground.
     *
     * @param state The playthrough.
     * @param node What the save says about it.
     * @param name What to call the save in messages.
     * @param notes Told if there is no longer such ground.
     */
    private static void readGround(
            @NonNull GameState state,
            @NonNull Node node,
            @NonNull String name,
            @NonNull Problems notes) {
        final String map = node.get(KEY_MAP);
        final Point at = point(node, KEY_AT);
        try {
            state.setGround(
                    map,
                    new Cell(at.x(), at.y()),
                    new Ground(node.get(KEY_TERRAIN), node.<Integer>get(KEY_HEIGHT)));
        } catch (IllegalArgumentException e) {
            notes.add(
                    name,
                    "",
                    ProblemKind.SAVE_THING_GONE,
                    map + " [" + at.x() + ", " + at.y() + "]");
        }
    }

    private SaveFile() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
