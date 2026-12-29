package com.ikalagaming.rpg.look;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Reads the looks in packs and checks what they refer to. */
final class LookReader {

    private static final String THINGS = Looks.FOLDER + "/things";
    private static final String TERRAIN = Looks.FOLDER + "/terrain";
    private static final String MATERIALS = Looks.FOLDER + "/materials";
    private static final String WALLS = Looks.FOLDER + "/walls";
    private static final String CEILINGS = Looks.FOLDER + "/ceilings";
    private static final String PAINTS = Looks.FOLDER + "/paints";
    private static final String MODELS = Looks.ART_FOLDER + "/models";
    private static final String TEXTURES = Looks.ART_FOLDER + "/textures";
    private static final String DRAWINGS = Looks.ART_FOLDER + "/drawings";

    /** The ending of models and textures. */
    private static final String BUILT = ".ika";

    /** The ending of drawings. */
    private static final String DRAWN = ".png";

    private static final String KEY_MODEL = "model";
    private static final String KEY_DRAWING = "drawing";
    private static final String KEY_HEIGHT = "height";
    private static final String KEY_TOP = "top";
    private static final String KEY_MIDDLE = "middle";
    private static final String KEY_PAINTS = "paints";
    private static final String KEY_PAINT = "paint";
    private static final String KEY_LIGHT = "light";
    private static final String KEY_STATES = "states";
    private static final String KEY_AT = "at";
    private static final String KEY_COLOR = "color";
    private static final String KEY_CANDELA = "candela";
    private static final String KEY_REACH = "reach";
    private static final String KEY_TEXTURE = "texture";
    private static final String KEY_ROUGHNESS = "roughness";
    private static final String KEY_GLOW = "glow";
    private static final String KEY_SIZE = "size";
    private static final String KEY_CUT = "cut";
    private static final String KEY_TRIM = "trim";
    private static final String KEY_TRIM_HEIGHT = "trim_height";
    private static final String KEY_BEAMS = "beams";
    private static final String KEY_EVERY = "every";

    private static final String WHITE = "#ffffff";

    /** The middle of a model in one cell, in meters. */
    private static final double USUAL_MIDDLE = 0.5;

    /** The least a length or an amount of light may be. */
    private static final double LEAST = 0.001;

    /** The brightest a light or a paint may be. */
    private static final double BRIGHTEST = 1_000_000;

    /** The longest a length may be, in meters. */
    private static final double LONGEST = 100;

    /** A light. */
    private static final Schema LIGHT =
            Schema.of(
                    "a light",
                    Field.numbers(KEY_AT, 3, "Where it is: right, forward and up, in meters"),
                    Field.color(KEY_COLOR, WHITE, "Its color"),
                    Field.number(KEY_CANDELA, 1, 0, BRIGHTEST, "How bright it is"),
                    Field.number(KEY_REACH, 10, LEAST, LONGEST, "How far it reaches, in meters"));

    private static final Field MODEL_FIELD =
            Field.text(KEY_MODEL, null, "The model, from " + MODELS);
    private static final Field DRAWING_FIELD =
            Field.text(KEY_DRAWING, null, "The drawing, from " + DRAWINGS);
    private static final Field PAINTS_FIELD =
            Field.map(
                    KEY_PAINTS,
                    Field.text(KEY_PAINT, null, "A paint, or " + ThingLook.NOTHING),
                    "The paints of the model's slots");
    private static final Field LIGHT_FIELD = Field.object(KEY_LIGHT, LIGHT, "The light it gives");

    /** What a state changes. */
    private static final Schema CHANGE =
            Schema.of("a state's look", MODEL_FIELD, DRAWING_FIELD, PAINTS_FIELD, LIGHT_FIELD);

    /** A kind of thing. */
    private static final Schema THING =
            Schema.of(
                    "a look",
                    MODEL_FIELD,
                    DRAWING_FIELD,
                    Field.number(
                            KEY_HEIGHT, 0, 0, LONGEST, "How high a drawing is, if not the thing"),
                    Field.number(
                            KEY_TOP,
                            0,
                            0,
                            LONGEST,
                            "How high up things on it are drawn, if not on top"),
                    Field.numbers(
                            KEY_MIDDLE, 2, "The middle of the model, if not that of one cell"),
                    PAINTS_FIELD,
                    LIGHT_FIELD,
                    Field.map(
                            KEY_STATES,
                            Field.object("state", CHANGE, "What is different"),
                            "What is different in some states"));

    /** Something with a paint and nothing else. */
    private static final Schema COVER =
            Schema.of("a look", Field.text(KEY_PAINT, null, "Its paint").asRequired());

    /** A kind of wall. */
    private static final Schema WALL =
            Schema.of(
                    "a wall's look",
                    Field.text(KEY_PAINT, null, "The paint on its sides").asRequired(),
                    Field.text(KEY_CUT, null, "The paint where it is cut open, if another"),
                    Field.text(KEY_TRIM, null, "The paint of the board along its foot"),
                    Field.number(
                            KEY_TRIM_HEIGHT, 0.12, LEAST, LONGEST, "How high that is, in meters"));

    /** A kind of ceiling. */
    private static final Schema CEILING =
            Schema.of(
                    "a ceiling's look",
                    Field.text(KEY_PAINT, null, "Its paint").asRequired(),
                    Field.text(KEY_BEAMS, null, "The paint of its beams"),
                    Field.number(
                            KEY_EVERY, 2.4, 0.5, LONGEST, "From one beam to the next, in meters"));

    /** A paint. */
    private static final Schema PAINT =
            Schema.of(
                    "a paint",
                    Field.text(KEY_TEXTURE, null, "The texture, from " + TEXTURES),
                    Field.color(KEY_COLOR, WHITE, "Its color, which a texture is multiplied by"),
                    Field.number(KEY_ROUGHNESS, 0.95, 0, 1, "How rough it is"),
                    Field.number(
                            KEY_GLOW,
                            0,
                            0,
                            BRIGHTEST,
                            "How it shines, in candela per square meter"),
                    Field.number(
                            KEY_SIZE, 2, LEAST, LONGEST, "How many meters its texture covers"));

    private final LoadedPacks packs;
    private final Problems problems;
    private final References references;

    private final SortedMap<String, PackFile> models;
    private final SortedMap<String, PackFile> textures;
    private final SortedMap<String, PackFile> drawings;
    private final SortedMap<String, PackFile> paintFiles;

    LookReader(@NonNull LoadedPacks packs, @NonNull Problems problems) {
        this.packs = packs;
        this.problems = problems;
        references = new References(packs.packs(), problems);
        models = PackFiles.list(packs.packs(), MODELS, BUILT, problems);
        textures = PackFiles.list(packs.packs(), TEXTURES, BUILT, problems);
        drawings = PackFiles.list(packs.packs(), DRAWINGS, DRAWN, problems);
        paintFiles = PackFiles.list(packs.packs(), PAINTS, problems);
    }

    Looks read() {
        final Definitions definitions = packs.definitions();
        final SortedMap<String, Paint> paints = new TreeMap<>();
        paintFiles.forEach(
                (id, file) ->
                        PackYaml.read(file, PAINT, problems)
                                .ifPresent(values -> paints.put(id, paint(id, file, values))));

        final SortedMap<String, ThingLook> things = new TreeMap<>();
        looks(THINGS, definitions.blueprints().keySet(), THING)
                .forEach(
                        (id, look) -> {
                            final ThingLook read = thing(look, definitions.blueprints().get(id));
                            if (read != null) {
                                things.put(id, read);
                            }
                        });

        final SortedMap<String, WallLook> walls = new TreeMap<>();
        looks(WALLS, definitions.walls().keySet(), WALL)
                .forEach(
                        (id, look) -> {
                            final String paint = paintIn(look, KEY_PAINT);
                            final String cut = paintIn(look, KEY_CUT);
                            final String trim = paintIn(look, KEY_TRIM);
                            if (paint != null) {
                                walls.put(
                                        id,
                                        new WallLook(
                                                paint,
                                                cut == null ? paint : cut,
                                                trim,
                                                look.values().number(KEY_TRIM_HEIGHT)));
                            }
                        });

        final SortedMap<String, CeilingLook> ceilings = new TreeMap<>();
        looks(CEILINGS, definitions.ceilings().keySet(), CEILING)
                .forEach(
                        (id, look) -> {
                            final String paint = paintIn(look, KEY_PAINT);
                            final String beams = paintIn(look, KEY_BEAMS);
                            if (paint != null) {
                                ceilings.put(
                                        id,
                                        new CeilingLook(
                                                paint, beams, look.values().number(KEY_EVERY)));
                            }
                        });
        return new Looks(
                things,
                covers(looks(TERRAIN, definitions.terrain().keySet(), COVER)),
                covers(materials()),
                walls,
                ceilings,
                paints);
    }

    /**
     * A file and what it says.
     *
     * @param file The file.
     * @param values What it says.
     */
    private record Look(@NonNull PackFile file, @NonNull Schema.Values values) {}

    /**
     * Read the looks of one kind.
     *
     * @param folder Their folder.
     * @param known The IDs of what can have such a look.
     * @param schema What a file may hold.
     * @return The looks by ID. Those for nothing are noted and left out.
     */
    private SortedMap<String, Look> looks(
            @NonNull String folder, @NonNull Collection<String> known, @NonNull Schema schema) {
        final SortedMap<String, Look> out = new TreeMap<>();
        PackFiles.list(packs.packs(), folder, problems)
                .forEach(
                        (id, file) -> {
                            if (isFor(file, id, known)) {
                                PackYaml.read(file, schema, problems)
                                        .ifPresent(values -> out.put(id, new Look(file, values)));
                            }
                        });
        return out;
    }

    private boolean isFor(
            @NonNull PackFile file, @NonNull String id, @NonNull Collection<String> known) {
        if (!known.contains(id)) {
            problems.add(file, "", ProblemKind.LOOK_UNUSED, id, References.suggestion(id, known));
            return false;
        }
        return true;
    }

    /** The looks of materials, whose names have no pack. */
    private SortedMap<String, Look> materials() {
        final Collection<String> known = new TreeSet<>(packs.definitions().materials().getNames());
        final SortedMap<String, Look> out = new TreeMap<>();
        PackFiles.list(packs.packs(), MATERIALS, problems)
                .forEach(
                        (id, file) -> {
                            final String name = PackIds.nameOf(id);
                            if (isFor(file, name, known)) {
                                // As for everything else, whoever comes later is right
                                PackYaml.read(file, COVER, problems)
                                        .ifPresent(values -> out.put(name, new Look(file, values)));
                            }
                        });
        return out;
    }

    private SortedMap<String, String> covers(@NonNull SortedMap<String, Look> looks) {
        final SortedMap<String, String> out = new TreeMap<>();
        looks.forEach(
                (id, look) -> {
                    final String paint = paintIn(look, KEY_PAINT);
                    if (paint != null) {
                        out.put(id, paint);
                    }
                });
        return out;
    }

    private String paintIn(@NonNull Look look, @NonNull String key) {
        final String id = look.values().text(key);
        return references.check(look.file(), key, id, paintFiles.keySet(), PAINTS) ? id : null;
    }

    private Paint paint(@NonNull String id, @NonNull PackFile file, @NonNull Schema.Values values) {
        return new Paint(
                id,
                art(file, KEY_TEXTURE, values.text(KEY_TEXTURE), textures, TEXTURES),
                values.text(KEY_COLOR),
                values.number(KEY_ROUGHNESS),
                values.number(KEY_GLOW),
                values.number(KEY_SIZE));
    }

    private PackFile art(
            @NonNull PackFile file,
            @NonNull String field,
            String id,
            @NonNull SortedMap<String, PackFile> known,
            @NonNull String folder) {
        return references.check(file, field, id, known.keySet(), folder) ? known.get(id) : null;
    }

    private ThingLook thing(@NonNull Look look, @NonNull Blueprint blueprint) {
        final PackFile file = look.file();
        final Schema.Values values = look.values();
        final boolean hasModel = values.text(KEY_MODEL) != null;
        if (hasModel == (values.text(KEY_DRAWING) != null)) {
            problems.add(file, "", ProblemKind.LOOK_ONE_OF);
            return null;
        }
        final PackFile model = art(file, KEY_MODEL, values.text(KEY_MODEL), models, MODELS);
        final PackFile drawing =
                art(file, KEY_DRAWING, values.text(KEY_DRAWING), drawings, DRAWINGS);
        final List<ThingLook.Change> changes = new ArrayList<>();
        object(values, KEY_STATES)
                .forEach(
                        (text, raw) -> {
                            final ThingLook.Change change =
                                    change(file, text, objectOf(raw), blueprint);
                            if (change != null) {
                                changes.add(change);
                            }
                        });
        final double own = values.number(KEY_HEIGHT);
        final double top = values.number(KEY_TOP);
        return model == null && drawing == null
                ? null
                : new ThingLook(
                        file.pack(),
                        model,
                        drawing,
                        own > 0 || blueprint.size() == null
                                ? own
                                : blueprint.size().height() / (double) Units.THOUSAND,
                        top > 0 ? top : null,
                        middle(values, 0),
                        middle(values, 1),
                        paints(file, "", values),
                        light(values),
                        changes);
    }

    private ThingLook.Change change(
            @NonNull PackFile file,
            @NonNull String text,
            @NonNull Map<String, Object> raw,
            @NonNull Blueprint blueprint) {
        final String field = KEY_STATES + "." + text;
        final State state = State.parse(text).orElse(null);
        if (state == null) {
            problems.add(file, field, ProblemKind.STATE_NOT_WRITTEN, text);
            return null;
        }
        final Definitions definitions = packs.definitions();
        final StateGroup group = definitions.states().get(state.group());
        if (!definitions.has(state)) {
            problems.add(
                    file,
                    field,
                    ProblemKind.STATE_UNKNOWN,
                    state,
                    (group == null ? definitions.states().values().stream() : Stream.of(group))
                            .flatMap(
                                    found ->
                                            found.states().stream()
                                                    .map(value -> new State(found.name(), value)))
                            .map(State::toString)
                            .collect(Collectors.joining(", ")));
            return null;
        }
        if (!group.isFor(blueprint) && !blueprint.isAbstract()) {
            problems.add(
                    file,
                    field,
                    ProblemKind.STATE_NOT_FOR,
                    blueprint.id(),
                    state,
                    String.join(", ", group.tags()));
            return null;
        }
        final Schema.Values values = CHANGE.read(raw);
        final String prefix = field + ".";
        if (values.text(KEY_MODEL) != null && values.text(KEY_DRAWING) != null) {
            problems.add(file, field, ProblemKind.LOOK_ONE_OF);
            return null;
        }
        return new ThingLook.Change(
                state,
                art(file, prefix + KEY_MODEL, values.text(KEY_MODEL), models, MODELS),
                art(file, prefix + KEY_DRAWING, values.text(KEY_DRAWING), drawings, DRAWINGS),
                paints(file, prefix, values),
                light(values));
    }

    private SortedMap<String, String> paints(
            @NonNull PackFile file, @NonNull String prefix, @NonNull Schema.Values values) {
        final SortedMap<String, String> out = new TreeMap<>();
        object(values, KEY_PAINTS)
                .forEach(
                        (slot, given) -> {
                            final String id = String.valueOf(given);
                            if (ThingLook.NOTHING.equals(id)
                                    || references.check(
                                            file,
                                            prefix + KEY_PAINTS + "." + slot,
                                            id,
                                            paintFiles.keySet(),
                                            PAINTS)) {
                                out.put(slot, id);
                            }
                        });
        return out;
    }

    private static double middle(@NonNull Schema.Values values, int axis) {
        return values.get(KEY_MIDDLE) instanceof List<?> given
                ? ((Number) given.get(axis)).doubleValue()
                : USUAL_MIDDLE;
    }

    private static Glow light(@NonNull Schema.Values values) {
        if (values.get(KEY_LIGHT) == null) {
            return null;
        }
        final Schema.Values light = LIGHT.read(object(values, KEY_LIGHT));
        final List<?> at =
                light.get(KEY_AT) instanceof List<?> given ? given : List.of(0.0, 0.0, 0.0);
        return new Glow(
                ((Number) at.get(0)).doubleValue(),
                ((Number) at.get(1)).doubleValue(),
                ((Number) at.get(2)).doubleValue(),
                light.text(KEY_COLOR),
                light.number(KEY_CANDELA),
                light.number(KEY_REACH));
    }

    private static Map<String, Object> object(@NonNull Schema.Values values, @NonNull String key) {
        return objectOf(values.get(key));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectOf(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }
}
