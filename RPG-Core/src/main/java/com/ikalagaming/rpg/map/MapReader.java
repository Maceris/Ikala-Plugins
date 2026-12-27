package com.ikalagaming.rpg.map;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Reads maps. As with definitions, whatever is wrong is noted and left out, and reading goes on.
 */
@RequiredArgsConstructor
public final class MapReader {

    /** The folder maps are in. */
    public static final String MAPS_FOLDER = "maps";

    /** The file with the links a pack adds to other packs' maps. */
    public static final String LINKS_FILE = "links.yml";

    private static final String KEY_ROOMS = "rooms";
    private static final String KEY_FENCES = "fences";
    private static final String KEY_GROUND = "ground";
    private static final String KEY_IN_WALLS = "in_walls";
    private static final String KEY_AREAS = "areas";
    private static final String KEY_THINGS = "things";
    private static final String KEY_LINKS = "links";
    private static final String KEY_ANCHORS = "anchors";
    private static final String KEY_BOX = "box";
    private static final String KEY_OUTLINE = "outline";
    private static final String KEY_FLOOR = "floor";
    private static final String KEY_WALLS = "walls";
    private static final String KEY_CEILING = "ceiling";
    private static final String KEY_LINE = "line";
    private static final String KEY_FROM = "from";
    private static final String KEY_LEGEND = "legend";
    private static final String KEY_ROWS = "rows";
    private static final String KEY_TERRAIN = "terrain";
    private static final String KEY_HEIGHT = "height";
    private static final String KEY_IS = "is";
    private static final String KEY_AT = "at";
    private static final String KEY_TURN = "turn";
    private static final String KEY_UP = "up";
    private static final String KEY_OFFSET = "offset";
    private static final String KEY_STATE = "state";
    private static final String KEY_AREA = "area";
    private static final String KEY_THROUGH = "through";
    private static final String KEY_TO = "to";
    private static final String KEY_ARRIVE = "arrive";
    private static final String KEY_ANCHOR = "anchor";

    /** Characters in ground rows for cells without ground, unless the legend says otherwise. */
    private static final String NO_GROUND = " .";

    /** What an ID on a map must look like. No dots or slashes, which paths use. */
    private static final Pattern LOCAL_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    /** The box or outline of a room or area. */
    private static final Field BOX =
            Field.numbers(KEY_BOX, 4, "Two opposite corners: x, y, x, y, in meters");

    /** The box or outline of a room or area. */
    private static final Field OUTLINE =
            Field.list(KEY_OUTLINE, point("corner", "A corner"), "Its corners, in order");

    /** What a map holds. */
    private static final Schema MAP =
            Schema.of(
                    "a map",
                    entries(
                            KEY_ROOMS,
                            "a room",
                            "What is built",
                            BOX,
                            OUTLINE,
                            Field.text(KEY_FLOOR, null, "Its kind of terrain"),
                            Field.text(KEY_WALLS, null, "Its kind of wall"),
                            Field.text(KEY_CEILING, null, "Its kind of ceiling")),
                    entries(
                            KEY_FENCES,
                            "a fence",
                            "Walls that aren't around rooms",
                            Field.list(KEY_LINE, point("point", "A point"), "Where it goes")
                                    .asRequired(),
                            Field.text(KEY_WALLS, null, "Its kind of wall").asRequired()),
                    Field.object(
                            KEY_GROUND,
                            Schema.of(
                                    "the ground",
                                    point(KEY_FROM, "Its top left corner").asRequired(),
                                    entries(
                                            KEY_LEGEND,
                                            "a legend entry",
                                            "What each character means",
                                            Field.text(KEY_TERRAIN, null, "The kind of terrain")
                                                    .asRequired(),
                                            number(KEY_HEIGHT, "How high it is, in meters")),
                                    Field.text(KEY_ROWS, null, "A character for each cell")
                                            .asRequired()),
                            "The ground, in cells of a square meter"),
                    entries(
                            KEY_IN_WALLS,
                            "an opening",
                            "Doors, windows and other openings",
                            Field.text(KEY_IS, null, "Its blueprint").asRequired(),
                            point(KEY_AT, "A point on a wall").asRequired(),
                            Field.textList(KEY_STATE, null, "The states it is in")),
                    entries(KEY_AREAS, "an area", "Parts of the map with a name", BOX, OUTLINE),
                    entries(KEY_THINGS, "a thing", "What is on the map", thingFields()),
                    entries(
                            KEY_LINKS,
                            "a link",
                            "Ways to other maps",
                            Field.text(KEY_AREA, null, "The area it leaves from").asRequired(),
                            Field.text(KEY_THROUGH, null, "The opening it goes through"),
                            Field.text(KEY_TO, null, "The map it leads to").asRequired(),
                            Field.text(KEY_ARRIVE, null, "Where one arrives").asRequired()),
                    entries(
                            KEY_ANCHORS,
                            "an anchor",
                            "Where an expansion can add a way to another map",
                            Field.text(KEY_AREA, null, "The area it leaves from").asRequired(),
                            Field.text(KEY_THROUGH, null, "The opening it goes through")));

    /** A link a pack adds to another's map. */
    private static final Schema ADDED_LINK =
            Schema.of(
                    "an added link",
                    Field.text(KEY_ANCHOR, null, "The anchor it uses"),
                    Field.text(KEY_AREA, null, "The area it leaves from, without an anchor"),
                    Field.text(KEY_THROUGH, null, "The opening it goes through"),
                    Field.text(KEY_TO, null, "The map it leads to").asRequired(),
                    Field.text(KEY_ARRIVE, null, "Where one arrives").asRequired());

    /** The packs. */
    private final PackSet packs;

    /** What there is to build maps of. */
    private final Definitions definitions;

    /** Read the definitions, and checks what maps say about them. */
    private final DefinitionReader reader;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /**
     * Objects by ID.
     *
     * @param key The field.
     * @param name What one is, for messages.
     * @param description What they are.
     * @param fields What each holds.
     * @return The field.
     */
    private static Field entries(
            @NonNull String key,
            @NonNull String name,
            @NonNull String description,
            @NonNull Field... fields) {
        return Field.map(
                key, Field.object("entry", Schema.of(name, fields), description), description);
    }

    /**
     * A place on the map, in meters.
     *
     * @param key The field.
     * @param description What it is.
     * @return The field.
     */
    private static Field point(@NonNull String key, @NonNull String description) {
        return Field.numbers(key, 2, description + ": x and y, in meters");
    }

    /**
     * Any number, 0 unless given.
     *
     * @param key The field.
     * @param description What it is.
     * @return The field.
     */
    private static Field number(@NonNull String key, @NonNull String description) {
        return Field.number(key, 0, -Double.MAX_VALUE, Double.MAX_VALUE, description);
    }

    /**
     * What a thing says about itself.
     *
     * @return The fields.
     */
    private static Field[] thingFields() {
        final List<Field> out = new ArrayList<>();
        out.add(Field.text(KEY_IS, null, "Its blueprint").asRequired());
        out.add(point(KEY_AT, "Its middle"));
        for (Relation relation : Relation.values()) {
            out.add(Field.text(relation.getKey(), null, "The thing it is " + relation.getKey()));
        }
        out.add(point(KEY_OFFSET, "How far it is from the middle of what it is on"));
        out.add(number(KEY_TURN, "How far it is turned clockwise, in degrees"));
        out.add(number(KEY_UP, "How high its underside is above the floor, in meters"));
        out.add(Field.textList(KEY_STATE, null, "The states it is in"));
        return out.toArray(Field[]::new);
    }

    /**
     * Read every map, and the links packs add to them.
     *
     * @return The maps by ID.
     */
    public SortedMap<String, GameMap> read() {
        final SortedMap<String, PackFile> files = PackFiles.list(packs, MAPS_FOLDER, problems);
        final SortedMap<String, GameMap> maps = new TreeMap<>();
        files.forEach(
                (id, file) ->
                        PackYaml.read(file, MAP, problems)
                                .ifPresent(
                                        values -> maps.put(id, new OneMap(file).read(id, values))));
        for (GameMap map : List.copyOf(maps.values())) {
            map.links()
                    .forEach(
                            (id, link) ->
                                    checkTarget(
                                            map.file(), KEY_LINKS + "." + id, link, files, maps));
        }
        for (PackManifest pack : packs.packs()) {
            readAddedLinks(pack, files, maps);
        }
        return maps;
    }

    /**
     * Check that a link leads somewhere.
     *
     * @param file The file it is in.
     * @param field The link's field.
     * @param link The link.
     * @param files The file of each map.
     * @param maps The maps that could be read.
     * @return True if it does, or might if its map could be read.
     */
    private boolean checkTarget(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull MapLink link,
            @NonNull SortedMap<String, PackFile> files,
            @NonNull SortedMap<String, GameMap> maps) {
        if (!reader.getReferences()
                .check(file, field + "." + KEY_TO, link.to(), files.keySet(), MAPS_FOLDER)) {
            return false;
        }
        final GameMap target = maps.get(link.to());
        return target == null
                || isNamed(
                        file,
                        field + "." + KEY_ARRIVE,
                        link.arrive(),
                        target.areas().keySet(),
                        ProblemKind.AREA_UNKNOWN);
    }

    /**
     * Check that something is on a map.
     *
     * @param file The file that names it.
     * @param field The field it is in.
     * @param id Its ID on the map.
     * @param known The IDs there are.
     * @param kind What is wrong if it isn't one of those.
     * @return True if it is.
     */
    private boolean isNamed(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String id,
            @NonNull Collection<String> known,
            @NonNull ProblemKind kind) {
        if (known.contains(id)) {
            return true;
        }
        problems.add(file, field, kind, id, References.suggestion(id, known));
        return false;
    }

    /**
     * Read the links a pack adds to maps, its own or those of packs it needs.
     *
     * @param pack The pack.
     * @param files The file of each map.
     * @param maps The maps, which get the links.
     */
    private void readAddedLinks(
            @NonNull PackManifest pack,
            @NonNull SortedMap<String, PackFile> files,
            @NonNull SortedMap<String, GameMap> maps) {
        final Path path = pack.folder().resolve(LINKS_FILE);
        if (!Files.isRegularFile(path)) {
            return;
        }
        final PackFile file = pack.file(path);
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        root.forEach(
                (mapId, raw) -> {
                    if (!reader.getReferences()
                            .check(file, mapId, mapId, files.keySet(), MAPS_FOLDER)) {
                        return;
                    }
                    final GameMap map = maps.get(mapId);
                    if (map == null) {
                        return;
                    }
                    if (!(raw instanceof Map<?, ?> links)) {
                        problems.add(file, mapId, ProblemKind.LINKS_NOT_FIELDS);
                        return;
                    }
                    final Map<String, MapLink> more = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> entry : links.entrySet()) {
                        final MapLink link =
                                addedLink(
                                        file,
                                        String.valueOf(entry.getKey()),
                                        entry.getValue(),
                                        map);
                        final String field = mapId + "." + entry.getKey();
                        if (link != null && checkTarget(file, field, link, files, maps)) {
                            more.put(link.id(), link);
                        }
                    }
                    maps.put(mapId, map.with(more));
                });
    }

    /**
     * Read a link a pack adds.
     *
     * @param file The file it is in.
     * @param name What it is called there.
     * @param raw What it says.
     * @param map The map it is on.
     * @return The link, or null if it isn't good.
     */
    private MapLink addedLink(
            @NonNull PackFile file, @NonNull String name, Object raw, @NonNull GameMap map) {
        final String field = map.id() + "." + name;
        if (!(raw instanceof Map<?, ?>)) {
            problems.add(file, field, ProblemKind.LINKS_NOT_FIELDS);
            return null;
        }
        if (!isLocalId(file, field, name)) {
            return null;
        }
        @SuppressWarnings("unchecked")
        final Schema.Values values =
                PackYaml.values(file, field + ".", (Map<String, Object>) raw, ADDED_LINK, problems);
        if (!values.errors().isEmpty()) {
            return null;
        }
        final String anchor = values.text(KEY_ANCHOR);
        String area = values.text(KEY_AREA);
        String through = values.text(KEY_THROUGH);
        if ((anchor == null) == (area == null)) {
            problems.add(file, field, ProblemKind.LINK_AREA_OR_ANCHOR);
            return null;
        }
        if (anchor != null) {
            if (!isNamed(
                    file,
                    field + "." + KEY_ANCHOR,
                    anchor,
                    map.anchors().keySet(),
                    ProblemKind.ANCHOR_UNKNOWN)) {
                return null;
            }
            area = map.anchors().get(anchor).area();
            through = through == null ? map.anchors().get(anchor).through() : through;
        }
        // The pack goes in front, so two packs can use the same name
        final MapLink link =
                new MapLink(
                        file.pack() + ":" + name,
                        area,
                        through,
                        values.text(KEY_TO),
                        values.text(KEY_ARRIVE));
        return checkSource(file, field, link, map.areas().keySet(), map.things()) ? link : null;
    }

    /**
     * Check where a link leaves from.
     *
     * @param file The file it is in.
     * @param field The link's field.
     * @param link The link.
     * @param areas The areas on its map.
     * @param things The things on its map.
     * @return True if it is good.
     */
    private boolean checkSource(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull MapLink link,
            @NonNull Collection<String> areas,
            @NonNull Map<String, MapThing> things) {
        boolean good =
                isNamed(file, field + "." + KEY_AREA, link.area(), areas, ProblemKind.AREA_UNKNOWN);
        if (link.through() != null) {
            final List<String> openings =
                    things.values().stream()
                            .filter(
                                    thing ->
                                            definitions
                                                    .blueprints()
                                                    .get(thing.blueprint())
                                                    .size()
                                                    .isOpening())
                            .map(MapThing::id)
                            .toList();
            good &=
                    isNamed(
                            file,
                            field + "." + KEY_THROUGH,
                            link.through(),
                            openings,
                            ProblemKind.OPENING_UNKNOWN);
        }
        return good;
    }

    /**
     * Check what something on a map is called.
     *
     * @param file The file.
     * @param field Its field.
     * @param id Its ID on the map.
     * @return True if the ID is good.
     */
    private boolean isLocalId(@NonNull PackFile file, @NonNull String field, @NonNull String id) {
        if (LOCAL_ID.matcher(id).matches()) {
            return true;
        }
        problems.add(file, field, ProblemKind.LOCAL_ID_BAD, id);
        return false;
    }

    /** Reads one map. */
    @RequiredArgsConstructor
    private final class OneMap {

        /** The map's file. */
        private final PackFile file;

        private final Map<String, Room> rooms = new LinkedHashMap<>();
        private final Map<String, Fence> fences = new LinkedHashMap<>();
        private final SortedMap<Cell, Ground> ground = new TreeMap<>();
        private final Map<String, Shape> areas = new LinkedHashMap<>();
        private final Map<String, MapThing> things = new LinkedHashMap<>();

        /** Things that were left out, so what is on them isn't blamed for it. */
        private final Set<String> broken = new HashSet<>();

        /**
         * Read the map.
         *
         * @param id Its ID.
         * @param values What its file says.
         * @return The map, with everything on it that is good.
         */
        GameMap read(@NonNull String id, @NonNull Schema.Values values) {
            each(values, KEY_ROOMS, this::readRoom);
            each(values, KEY_FENCES, this::readFence);
            if (values.get(KEY_GROUND) instanceof Map<?, ?> given) {
                readGround(plain(given));
            }
            if (rooms.isEmpty() && ground.isEmpty()) {
                problems.add(file, "", ProblemKind.MAP_EMPTY);
            }
            each(
                    values,
                    KEY_AREAS,
                    (name, area) -> {
                        final String field = KEY_AREAS + "." + name;
                        if (areas.containsKey(name)) {
                            problems.add(file, field, ProblemKind.AREA_TWICE, name);
                            return;
                        }
                        final Shape shape = shape(field, area);
                        if (shape != null) {
                            areas.put(name, shape);
                        }
                    });
            each(values, KEY_IN_WALLS, (name, thing) -> readThing(KEY_IN_WALLS, name, thing));
            each(values, KEY_THINGS, (name, thing) -> readThing(KEY_THINGS, name, thing));
            checkHolders();
            final Map<String, MapLink> links = new LinkedHashMap<>();
            each(values, KEY_LINKS, (name, link) -> readLink(KEY_LINKS, name, link, links));
            final Map<String, MapLink> anchors = new LinkedHashMap<>();
            each(values, KEY_ANCHORS, (name, link) -> readLink(KEY_ANCHORS, name, link, anchors));
            return new GameMap(id, file, rooms, fences, ground, areas, things, links, anchors);
        }

        /**
         * Do something with each entry of a field.
         *
         * @param values What the file says.
         * @param key The field.
         * @param action Told each entry's name and what it says.
         */
        private void each(
                @NonNull Schema.Values values,
                @NonNull String key,
                @NonNull java.util.function.BiConsumer<String, Map<String, Object>> action) {
            if (values.get(key) instanceof Map<?, ?> entries) {
                entries.forEach(
                        (name, entry) -> {
                            final String id = String.valueOf(name);
                            if (entry instanceof Map<?, ?> map
                                    && isLocalId(file, key + "." + id, id)) {
                                action.accept(id, plain(map));
                            }
                        });
            }
        }

        /**
         * An object with text for its keys, which those read through a schema all have.
         *
         * @param map The object.
         * @return The same object.
         */
        @SuppressWarnings("unchecked")
        private Map<String, Object> plain(@NonNull Map<?, ?> map) {
            return (Map<String, Object>) map;
        }

        /**
         * Read some numbers as thousandths.
         *
         * @param field The field they are in, for messages.
         * @param value The numbers, or null.
         * @return The thousandths, or null if they weren't given or aren't good.
         */
        private int[] thousandths(@NonNull String field, Object value) {
            if (!(value instanceof List<?> numbers)) {
                return null;
            }
            final int[] out = new int[numbers.size()];
            for (int i = 0; i < out.length; ++i) {
                try {
                    out[i] = Units.thousandths(((Number) numbers.get(i)).doubleValue());
                } catch (IllegalArgumentException e) {
                    problems.add(file, field, ProblemKind.FIELD_BAD, e.getMessage());
                    return null;
                }
            }
            return out;
        }

        /**
         * Read a single number as thousandths.
         *
         * @param field The field it is in, for messages.
         * @param value The number, or null for 0.
         * @return The thousandths, 0 if it isn't good.
         */
        private int number(@NonNull String field, Object value) {
            final int[] out = value == null ? null : thousandths(field, List.of(value));
            return out == null ? 0 : out[0];
        }

        /**
         * Read a place.
         *
         * @param field The field it is in, for messages.
         * @param value The x and y, or null.
         * @return The place, or null if it wasn't given or isn't good.
         */
        private Point point(@NonNull String field, Object value) {
            final int[] out = thousandths(field, value);
            return out == null ? null : new Point(out[0], out[1]);
        }

        /**
         * Read several places.
         *
         * @param field The field they are in, for messages.
         * @param value A list of places.
         * @return The places that are good.
         */
        private List<Point> points(@NonNull String field, @NonNull List<?> value) {
            final List<Point> out = new ArrayList<>();
            for (int i = 0; i < value.size(); ++i) {
                final Point point = point(field + "[" + i + "]", value.get(i));
                if (point != null) {
                    out.add(point);
                }
            }
            return out;
        }

        /**
         * Read the box or outline of a room or an area.
         *
         * @param field Its field, for messages.
         * @param values What it says.
         * @return The shape, or null if it isn't good.
         */
        private Shape shape(@NonNull String field, @NonNull Map<String, Object> values) {
            if (values.containsKey(KEY_BOX) == values.containsKey(KEY_OUTLINE)) {
                problems.add(file, field, ProblemKind.SHAPE_BOX_OR_OUTLINE);
                return null;
            }
            final Shape out;
            if (values.containsKey(KEY_BOX)) {
                final int[] box = thousandths(field + "." + KEY_BOX, values.get(KEY_BOX));
                if (box == null) {
                    return null;
                }
                if (box[0] == box[2] || box[1] == box[3]) {
                    problems.add(file, field + "." + KEY_BOX, ProblemKind.SHAPE_FLAT);
                    return null;
                }
                out = Shape.box(new Point(box[0], box[1]), new Point(box[2], box[3]));
            } else {
                final String outline = field + "." + KEY_OUTLINE;
                out = new Shape(points(outline, (List<?>) values.get(KEY_OUTLINE)));
                if (!out.isProper()) {
                    problems.add(file, outline, ProblemKind.SHAPE_CROSSES);
                    return null;
                }
            }
            return out;
        }

        /**
         * An ID if there is such a thing.
         *
         * @param field The field, for messages.
         * @param id The ID, or null.
         * @param known The IDs there are.
         * @param folder The folder they are in, for messages.
         * @return The ID, or null if there isn't.
         */
        private String known(
                @NonNull String field,
                Object id,
                @NonNull Collection<String> known,
                @NonNull String folder) {
            return reader.getReferences().check(file, field, (String) id, known, folder)
                    ? (String) id
                    : null;
        }

        private void readRoom(@NonNull String id, @NonNull Map<String, Object> values) {
            final String field = KEY_ROOMS + "." + id;
            final Shape shape = shape(field, values);
            if (shape == null) {
                return;
            }
            rooms.put(
                    id,
                    new Room(
                            id,
                            shape,
                            known(
                                    field + "." + KEY_FLOOR,
                                    values.get(KEY_FLOOR),
                                    definitions.terrain().keySet(),
                                    DefinitionReader.TERRAIN_FOLDER),
                            known(
                                    field + "." + KEY_WALLS,
                                    values.get(KEY_WALLS),
                                    definitions.walls().keySet(),
                                    DefinitionReader.WALLS_FOLDER),
                            known(
                                    field + "." + KEY_CEILING,
                                    values.get(KEY_CEILING),
                                    definitions.ceilings().keySet(),
                                    DefinitionReader.CEILINGS_FOLDER)));
            areas.put(id, shape);
        }

        private void readFence(@NonNull String id, @NonNull Map<String, Object> values) {
            final String field = KEY_FENCES + "." + id;
            final String walls =
                    known(
                            field + "." + KEY_WALLS,
                            values.get(KEY_WALLS),
                            definitions.walls().keySet(),
                            DefinitionReader.WALLS_FOLDER);
            if (rooms.containsKey(id)) {
                problems.add(file, field, ProblemKind.AREA_TWICE, id);
                return;
            }
            if (!(values.get(KEY_LINE) instanceof List<?> given)) {
                return;
            }
            final List<Point> line = points(field + "." + KEY_LINE, given);
            boolean good = line.size() > 1;
            for (int i = 0; i + 1 < line.size(); ++i) {
                good &= !line.get(i).equals(line.get(i + 1));
            }
            if (!good) {
                problems.add(file, field + "." + KEY_LINE, ProblemKind.FENCE_SHORT);
            } else if (walls != null) {
                fences.put(id, new Fence(id, line, walls));
            }
        }

        private void readGround(@NonNull Map<String, Object> values) {
            final String prefix = KEY_GROUND + ".";
            final Point from = point(prefix + KEY_FROM, values.get(KEY_FROM));
            if (from == null || !(values.get(KEY_ROWS) instanceof String rows)) {
                return;
            }
            if (from.x() % Units.THOUSAND != 0 || from.y() % Units.THOUSAND != 0) {
                problems.add(file, prefix + KEY_FROM, ProblemKind.GROUND_NOT_WHOLE);
                return;
            }
            final Map<Character, Ground> legend = new HashMap<>();
            final Set<Character> bad = new HashSet<>();
            if (values.get(KEY_LEGEND) instanceof Map<?, ?> given) {
                given.forEach(
                        (key, entry) ->
                                readLegend(
                                        String.valueOf(key),
                                        plain((Map<?, ?>) entry),
                                        legend,
                                        bad));
            }
            final Cell corner = Cell.at(from);
            final List<String> lines = Arrays.asList(rows.split("\\R"));
            for (int y = 0; y < lines.size(); ++y) {
                for (int x = 0; x < lines.get(y).length(); ++x) {
                    final char letter = lines.get(y).charAt(x);
                    final Ground cell = legend.get(letter);
                    if (cell != null) {
                        ground.put(new Cell(corner.x() + x, corner.y() + y), cell);
                    } else if (NO_GROUND.indexOf(letter) < 0 && bad.add(letter)) {
                        problems.add(
                                file,
                                prefix + KEY_ROWS,
                                ProblemKind.GROUND_UNKNOWN,
                                letter,
                                y + 1,
                                x + 1);
                    }
                }
            }
        }

        private void readLegend(
                @NonNull String key,
                @NonNull Map<String, Object> values,
                @NonNull Map<Character, Ground> legend,
                @NonNull Set<Character> bad) {
            final String field = KEY_GROUND + "." + KEY_LEGEND + "." + key;
            if (key.length() != 1) {
                problems.add(file, field, ProblemKind.LEGEND_ONE_CHARACTER);
                return;
            }
            final String terrain =
                    known(
                            field + "." + KEY_TERRAIN,
                            values.get(KEY_TERRAIN),
                            definitions.terrain().keySet(),
                            DefinitionReader.TERRAIN_FOLDER);
            final int height = number(field + "." + KEY_HEIGHT, values.get(KEY_HEIGHT));
            if (height % Ground.STEP != 0) {
                problems.add(file, field + "." + KEY_HEIGHT, ProblemKind.GROUND_HEIGHT);
            }
            if (terrain == null) {
                bad.add(key.charAt(0));
            } else {
                legend.put(key.charAt(0), new Ground(terrain, height));
            }
        }

        private void readThing(
                @NonNull String kind, @NonNull String id, @NonNull Map<String, Object> values) {
            final String field = kind + "." + id;
            if (things.containsKey(id)) {
                problems.add(file, field, ProblemKind.THING_TWICE, id);
                return;
            }
            broken.add(id);
            final String is =
                    known(
                            field + "." + KEY_IS,
                            values.get(KEY_IS),
                            reader.blueprintIds(),
                            DefinitionReader.BLUEPRINTS_FOLDER);
            final Place place = place(field, KEY_IN_WALLS.equals(kind), values);
            final Blueprint blueprint = is == null ? null : definitions.blueprints().get(is);
            if (blueprint == null || place == null) {
                // Either was noted already, here or in the blueprint's own file
                return;
            }
            if (blueprint.isAbstract()) {
                problems.add(file, field + "." + KEY_IS, ProblemKind.THING_ABSTRACT, is);
                return;
            }
            if (blueprint.size().isOpening() != KEY_IN_WALLS.equals(kind)) {
                problems.add(
                        file,
                        field,
                        KEY_IN_WALLS.equals(kind)
                                ? ProblemKind.OPENING_NEEDS_WIDTH
                                : ProblemKind.OPENING_NOT_IN_WALL,
                        is);
                return;
            }
            final List<State> states =
                    reader.states(
                            file,
                            field + "." + KEY_STATE,
                            values.get(KEY_STATE) instanceof List<?> given
                                    ? given.stream().map(String::valueOf).toList()
                                    : List.of(),
                            blueprint,
                            definitions);
            things.put(id, new MapThing(id, is, place, states));
            broken.remove(id);
        }

        /**
         * Read where a thing is.
         *
         * @param field The thing's field.
         * @param inWall Whether it is an opening.
         * @param values What it says.
         * @return The place, or null if it isn't good.
         */
        private Place place(
                @NonNull String field, boolean inWall, @NonNull Map<String, Object> values) {
            final List<Relation> relations =
                    Arrays.stream(Relation.values())
                            .filter(relation -> values.containsKey(relation.getKey()))
                            .toList();
            final int ways = relations.size() + (values.containsKey(KEY_AT) ? 1 : 0);
            if (ways != 1) {
                if (!inWall) {
                    problems.add(file, field, ProblemKind.PLACE_ONE_WAY, ways);
                }
                return null;
            }
            final int turn = Units.withinTurn(number(field + "." + KEY_TURN, values.get(KEY_TURN)));
            final int up = number(field + "." + KEY_UP, values.get(KEY_UP));
            if (up < 0) {
                problems.add(file, field + "." + KEY_UP, ProblemKind.PLACE_BELOW);
                return null;
            }
            if (relations.isEmpty()) {
                if (values.containsKey(KEY_OFFSET)) {
                    problems.add(file, field + "." + KEY_OFFSET, ProblemKind.PLACE_OFFSET);
                }
                final Point at = point(field + "." + KEY_AT, values.get(KEY_AT));
                return at == null ? null : new Place(at, up, turn, null, null);
            }
            if (values.containsKey(KEY_UP)) {
                problems.add(file, field + "." + KEY_UP, ProblemKind.PLACE_UP);
                return null;
            }
            final Point offset =
                    values.containsKey(KEY_OFFSET)
                            ? point(field + "." + KEY_OFFSET, values.get(KEY_OFFSET))
                            : Point.ZERO;
            final Relation relation = relations.getFirst();
            return offset == null
                    ? null
                    : new Place(offset, 0, turn, relation, (String) values.get(relation.getKey()));
        }

        /** Leave out things on something that isn't there, or that can't hold them. */
        private void checkHolders() {
            boolean changed = true;
            while (changed) {
                changed = false;
                for (MapThing thing : List.copyOf(things.values())) {
                    if (thing.place().relation() != null && !isHeld(thing)) {
                        things.remove(thing.id());
                        broken.add(thing.id());
                        changed = true;
                    }
                }
            }
        }

        /**
         * Whether what a thing is on can hold it.
         *
         * @param thing The thing.
         * @return True if it can. If not, that was noted.
         */
        private boolean isHeld(@NonNull MapThing thing) {
            final Relation relation = thing.place().relation();
            final String field = KEY_THINGS + "." + thing.id() + "." + relation.getKey();
            final String holderId = thing.place().holder();
            if (broken.contains(holderId)) {
                return false;
            }
            if (!isNamed(file, field, holderId, things.keySet(), ProblemKind.THING_UNKNOWN)) {
                return false;
            }
            final Blueprint holder = definitions.blueprints().get(things.get(holderId).blueprint());
            if (!holder.has(relation.getHolderTag())) {
                problems.add(
                        file,
                        field,
                        ProblemKind.HOLDER_CANNOT,
                        holderId,
                        holder.id(),
                        relation.getHolderTag());
                return false;
            }
            final Set<String> seen = new HashSet<>();
            String next = thing.id();
            while (next != null && things.containsKey(next)) {
                if (!seen.add(next)) {
                    problems.add(file, field, ProblemKind.HOLDER_LOOP, thing.id());
                    return false;
                }
                next = things.get(next).place().holder();
            }
            return true;
        }

        private void readLink(
                @NonNull String kind,
                @NonNull String id,
                @NonNull Map<String, Object> values,
                @NonNull Map<String, MapLink> out) {
            final boolean whole =
                    values.containsKey(KEY_AREA)
                            && (KEY_ANCHORS.equals(kind)
                                    || values.containsKey(KEY_TO)
                                            && values.containsKey(KEY_ARRIVE));
            if (!whole) {
                return;
            }
            final MapLink link =
                    new MapLink(
                            id,
                            (String) values.get(KEY_AREA),
                            (String) values.get(KEY_THROUGH),
                            (String) values.get(KEY_TO),
                            (String) values.get(KEY_ARRIVE));
            if (checkSource(file, kind + "." + id, link, areas.keySet(), things)) {
                out.put(id, link);
            }
        }
    }
}
