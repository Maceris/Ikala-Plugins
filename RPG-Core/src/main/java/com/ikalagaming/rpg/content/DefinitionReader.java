package com.ikalagaming.rpg.content;

import com.ikalagaming.content.ContentLoader;
import com.ikalagaming.content.Material;
import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.RegistryConstants;
import com.ikalagaming.content.Tag;
import com.ikalagaming.content.TagFile;
import com.ikalagaming.content.TagRegistry;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.Getter;
import lombok.NonNull;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Reads what packs say things can be. Whatever is wrong is noted and left out, and reading goes on,
 * so one run finds as many problems as it can.
 */
public final class DefinitionReader {

    /** The file with a pack's states. */
    public static final String STATES_FILE = "states.yml";

    /** The folder with kinds of ground and floor. */
    public static final String TERRAIN_FOLDER = "terrain";

    /** The folder with kinds of ceiling. */
    public static final String CEILINGS_FOLDER = "ceilings";

    /** The folder with kinds of wall. */
    public static final String WALLS_FOLDER = "walls";

    /** The folder with kinds of things. */
    public static final String BLUEPRINTS_FOLDER = "blueprints";

    /** The folder with people, who are blueprints too. */
    public static final String PEOPLE_FOLDER = "people";

    /** The file that says how time and moving work. */
    public static final String TURNS_FILE = "turns.yml";

    /** The field with the stats a material or a blueprint says itself. */
    public static final String KEY_PROPERTIES = ContentLoader.KEY_PROPERTIES;

    private static final String KEY_FOR = "for";
    private static final String KEY_MOVE = "move";
    private static final String KEY_CLIMB = "climb";
    private static final String KEY_NEAR = "near";
    private static final String KEY_ACTIONS = "actions";
    private static final String KEY_SLOWED = "slowed";
    private static final String KEY_HELPLESS = "helpless";
    private static final String KEY_STATES = "states";
    private static final String KEY_MATERIAL = "material";
    private static final String KEY_HEIGHT = "height";
    private static final String KEY_THICK = "thick";
    private static final String KEY_PARENT = "parent";
    private static final String KEY_ABSTRACT = "abstract";
    private static final String KEY_TAGS = "tags";
    private static final String KEY_SIZE = "size";
    private static final String KEY_ROUND = "round";
    private static final String KEY_WIDTH = "width";
    private static final String KEY_UP = "up";
    private static final String KEY_BLOCKS = "blocks";
    private static final String KEY_STATE = "state";

    /** The most actions a ruleset can give a creature in a round. */
    private static final int MOST_ACTIONS = 100;

    /** The biggest anything can be, in meters. */
    private static final double BIGGEST = 1000;

    /** A group of states. */
    private static final Schema STATE_GROUP =
            Schema.of(
                    "a group of states",
                    Field.union(
                                    KEY_FOR,
                                    "The tags of the things that have these states",
                                    Field.text("tag", null, "One tag"),
                                    Field.textList("tags", null, "Several"))
                            .asRequired(),
                    Field.textList(KEY_STATES, null, "The states, the usual one first")
                            .asRequired());

    /** A kind of ground, floor or ceiling. */
    private static final Schema SURFACE =
            Schema.of("this", Field.text(KEY_MATERIAL, null, "What it is made of"));

    /** A kind of wall. */
    private static final Schema WALL =
            Schema.of(
                    "a kind of wall",
                    Field.text(KEY_MATERIAL, null, "What it is made of"),
                    length(KEY_HEIGHT, "How high it is, in meters").asRequired(),
                    length(KEY_THICK, "How thick it is, in meters").asRequired());

    /** A kind of thing. */
    private static final Schema BLUEPRINT =
            Schema.of(
                    "a blueprint",
                    Field.text(KEY_PARENT, null, "The blueprint it builds on"),
                    Field.flag(KEY_ABSTRACT, false, "Whether it is only for others to build on"),
                    Field.textList(KEY_TAGS, null, "Its tags, with its parent's and material's"),
                    Field.text(KEY_MATERIAL, null, "What it is made of"),
                    Field.numbers(KEY_SIZE, 3, "Its width, depth and height, in meters"),
                    length(KEY_ROUND, "How far it goes from its middle, if it is round"),
                    length(KEY_WIDTH, "How wide an opening in a wall is"),
                    length(KEY_HEIGHT, "How high it is"),
                    length(KEY_UP, "How far above the floor an opening starts"),
                    Field.flag(KEY_BLOCKS, false, "Whether creatures have to walk around it"),
                    Field.textList(KEY_STATE, null, "The states it starts in"),
                    Field.map(
                            KEY_PROPERTIES,
                            Field.union(
                                    "property",
                                    "A stat",
                                    Field.number(
                                            "number",
                                            0,
                                            -Units.BIGGEST_NUMBER,
                                            Units.BIGGEST_NUMBER,
                                            "A number"),
                                    Field.text("dice", null, "Dice, like 1d6")),
                            "Its stats that aren't its material's"));

    /** What a turns file may hold. */
    private static final Schema TURNS =
            Schema.of(
                    "turns",
                    length(KEY_ROUND, "How long a round is, in seconds").asRequired(),
                    length(KEY_MOVE, "How far a creature may walk in a turn, in meters")
                            .asRequired(),
                    length(KEY_CLIMB, "The highest step a creature can take, in meters")
                            .asRequired(),
                    length(KEY_NEAR, "How close to someone taking turns the world waits, in meters")
                            .asRequired(),
                    Field.integer(
                            KEY_ACTIONS, 1, 1, MOST_ACTIONS, "How much a creature does a round"),
                    Field.map(
                            KEY_SLOWED,
                            Field.number("share", 1, 0.001, 1, "How much of the way it gets"),
                            "The states that slow a creature down"),
                    Field.textList(
                            KEY_HELPLESS,
                            null,
                            "The states in which a creature can't do anything"));

    /** The packs. */
    private final PackSet packs;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** Checks IDs. */
    @Getter private final References references;

    /** The tags read so far. */
    private final TagRegistry tags = new TagRegistry();

    /** The materials read so far. */
    private final MaterialRegistry materials = new MaterialRegistry(tags);

    /** The materials there are files for, even ones that couldn't be read. */
    private final Set<String> materialNames = new TreeSet<>();

    /** The files of materials. */
    private final SortedMap<String, PackFile> materialFiles = new TreeMap<>();

    /** The states read so far. */
    private final SortedMap<String, StateGroup> states = new TreeMap<>();

    /** The files of blueprints and people. */
    private final SortedMap<String, PackFile> blueprintFiles = new TreeMap<>();

    /**
     * Reads some packs.
     *
     * @param packs The packs, in the order they load.
     * @param problems Told about whatever is wrong.
     */
    public DefinitionReader(@NonNull PackSet packs, @NonNull Problems problems) {
        this.packs = packs;
        this.problems = problems;
        references = new References(packs, problems);
    }

    /**
     * A length in meters that is more than nothing.
     *
     * @param key The key.
     * @param description What it is.
     * @return The field, which has no value unless one is given.
     */
    private static Field length(@NonNull String key, @NonNull String description) {
        return Field.number(key, 0, 0, BIGGEST, description);
    }

    /**
     * Read the tags and states, which everything else is described with.
     *
     * @return False if anything is wrong with them. Then nothing else should be read, or all that
     *     uses them would be blamed for it.
     */
    public boolean readWords() {
        final int before = problems.errors().size();
        packs.packs().forEach(this::readTags);
        if (problems.errors().size() == before) {
            packs.packs().forEach(this::readStates);
        }
        return problems.errors().size() == before;
    }

    /**
     * Read everything else, after {@link #readWords()}.
     *
     * @return The definitions that are good.
     */
    public Definitions read() {
        final SortedMap<String, PackFile> productFiles = readMaterials();
        final SortedMap<String, Surface> terrain = readSurfaces(TERRAIN_FOLDER);
        final SortedMap<String, Surface> ceilings = readSurfaces(CEILINGS_FOLDER);
        final SortedMap<String, WallKind> walls = readWalls();
        final SortedMap<String, Blueprint> blueprints = readBlueprints();
        checkProducts(productFiles, blueprints);
        return new Definitions(
                tags, materials, states, terrain, ceilings, walls, blueprints, readTurns());
    }

    /**
     * Read how time and moving work. A pack that says so replaces what the ones before it said.
     *
     * @return The rules, or null if no pack has any.
     */
    private TurnRules readTurns() {
        TurnRules out = null;
        for (PackManifest pack : packs.packs()) {
            final Path path = pack.folder().resolve(TURNS_FILE);
            if (Files.isRegularFile(path)) {
                final PackFile file = pack.file(path);
                // One that can't be read still counts, so only its own problems are noted
                final Schema.Values values =
                        PackYaml.read(file, TURNS, problems).orElseGet(() -> TURNS.read(Map.of()));
                final SortedMap<String, Integer> slowed = new TreeMap<>();
                if (values.get(KEY_SLOWED) instanceof Map<?, ?> given) {
                    given.forEach(
                            (text, share) -> {
                                final State state = state(file, KEY_SLOWED, String.valueOf(text));
                                if (state != null && share instanceof Number number) {
                                    slowed.put(
                                            state.toString(),
                                            (int) Math.rint(number.doubleValue() * Units.THOUSAND));
                                }
                            });
                }
                final List<State> helpless = new ArrayList<>();
                if (values.get(KEY_HELPLESS) instanceof List<?> given) {
                    for (Object text : given) {
                        final State state = state(file, KEY_HELPLESS, String.valueOf(text));
                        if (state != null) {
                            helpless.add(state);
                        }
                    }
                }
                out =
                        new TurnRules(
                                neededLength(file, values, KEY_ROUND),
                                neededLength(file, values, KEY_MOVE),
                                neededLength(file, values, KEY_CLIMB),
                                neededLength(file, values, KEY_NEAR),
                                (int) values.number(KEY_ACTIONS),
                                slowed,
                                helpless);
            }
        }
        return out;
    }

    /**
     * Every blueprint there is a file for, even ones that couldn't be read.
     *
     * @return The IDs.
     */
    public Collection<String> blueprintIds() {
        return blueprintFiles.keySet();
    }

    /**
     * The file of a blueprint.
     *
     * @param id The blueprint's ID.
     * @return Its file.
     */
    public PackFile blueprintFile(@NonNull String id) {
        return blueprintFiles.get(id);
    }

    /**
     * The file of a material.
     *
     * @param name The material's name.
     * @return Its file.
     */
    public PackFile materialFile(@NonNull String name) {
        return materialFiles.get(name);
    }

    /**
     * Read a state a file names.
     *
     * @param file The file.
     * @param field The field it is in.
     * @param text The state as written.
     * @return The state, or null if there is none, which is noted.
     */
    public State state(@NonNull PackFile file, @NonNull String field, @NonNull String text) {
        final State state = State.parse(text).orElse(null);
        if (state == null) {
            problems.add(file, field, ProblemKind.STATE_NOT_WRITTEN, text);
            return null;
        }
        return checkState(file, field, state, states) ? state : null;
    }

    /**
     * Declare a pack's tags.
     *
     * @param pack The pack.
     */
    private void readTags(@NonNull PackManifest pack) {
        final Path path = pack.folder().resolve(TagFile.FILE_NAME);
        if (!Files.isRegularFile(path)) {
            return;
        }
        final PackFile file = pack.file(path);
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        for (TagFile.Declaration tag :
                TagFile.declarations(
                        root, message -> problems.add(file, "", ProblemKind.TAG_BAD, message))) {
            final Tag existing = tags.containsKey(tag.name()) ? tags.find(tag.name()).get() : null;
            final String above =
                    existing == null || existing.parent() == null ? null : existing.parent().name();
            if (existing != null && tag.parent() != null && !tag.parent().equals(above)) {
                problems.add(
                        file,
                        tag.name(),
                        ProblemKind.TAG_PARENT_DIFFERS,
                        tag.name(),
                        above == null ? "-" : above,
                        tag.parent());
                continue;
            }
            tags.declareTag(tag.name(), tag.parent());
        }
    }

    /**
     * Keep only the tags somebody declared.
     *
     * @param file The file that names them.
     * @param field The field they are in.
     * @param names The tags.
     * @return The good ones.
     */
    public List<String> knownTags(
            @NonNull PackFile file, @NonNull String field, @NonNull List<String> names) {
        final List<String> out = new ArrayList<>();
        for (String name : names) {
            if (tags.containsKey(name)) {
                out.add(name);
            } else {
                problems.add(
                        file,
                        field,
                        ProblemKind.TAG_UNKNOWN,
                        name,
                        References.suggestion(name, tags.getNames()));
            }
        }
        return out;
    }

    /**
     * The material a file names.
     *
     * @param file The file.
     * @param name The material, or null.
     * @return The name if there is such a material, otherwise null.
     */
    private String knownMaterial(@NonNull PackFile file, String name) {
        if (name == null || materialNames.contains(name)) {
            return name != null && materials.containsKey(name) ? name : null;
        }
        problems.add(
                file,
                KEY_MATERIAL,
                ProblemKind.MATERIAL_UNKNOWN,
                name,
                References.suggestion(name, materialNames));
        return null;
    }

    /**
     * Read the materials.
     *
     * @return Each material's file.
     */
    private SortedMap<String, PackFile> readMaterials() {
        final SortedMap<String, PackFile> files = materialFiles;
        PackFiles.list(packs, ContentLoader.MATERIALS_FOLDER, problems)
                .forEach(
                        (id, file) -> {
                            final String name = id.substring(id.indexOf(':') + 1);
                            final PackFile other = files.put(name, file);
                            if (other != null) {
                                problems.add(
                                        file, "", ProblemKind.MATERIAL_TWICE, name, other.name());
                            }
                        });
        materialNames.addAll(files.keySet());
        final SortedMap<String, Schema.Values> values = new TreeMap<>();
        files.forEach(
                (name, file) ->
                        PackYaml.read(file, ContentLoader.MATERIAL, problems)
                                .ifPresent(read -> values.put(name, knownParts(file, read))));
        ContentLoader.addMaterials(values, materials);
        return files;
    }

    /**
     * A material without the tags and the parent that don't exist, once they are noted, so that the
     * rest of it can still be used.
     *
     * @param file The material's file.
     * @param values What it says.
     * @return What is left.
     */
    private Schema.Values knownParts(@NonNull PackFile file, @NonNull Schema.Values values) {
        final Map<String, Object> kept = new LinkedHashMap<>(values.given());
        kept.computeIfPresent(
                ContentLoader.KEY_TAGS,
                (key, given) -> knownTags(file, key, values.texts(ContentLoader.KEY_TAGS)));
        final String parent = values.text(ContentLoader.KEY_PARENT);
        if (parent != null && !materialNames.contains(parent)) {
            problems.add(
                    file,
                    ContentLoader.KEY_PARENT,
                    ProblemKind.MATERIAL_UNKNOWN,
                    parent,
                    References.suggestion(parent, materialNames));
            kept.remove(ContentLoader.KEY_PARENT);
        }
        return ContentLoader.MATERIAL.read(kept);
    }

    /**
     * Check that what materials turn into exists.
     *
     * @param files Each material's file.
     * @param blueprints The blueprints that are good.
     */
    private void checkProducts(
            @NonNull SortedMap<String, PackFile> files,
            @NonNull SortedMap<String, Blueprint> blueprints) {
        for (String name : new TreeSet<>(materials.getNames())) {
            final Material material = materials.find(name).orElseThrow();
            material.products()
                    .forEach(
                            (event, product) -> {
                                final Material parent = material.parent();
                                if (parent == null
                                        || !product.equals(parent.products().get(event))) {
                                    final String field = ContentLoader.KEY_PRODUCTS + "." + event;
                                    references.check(
                                            files.get(material.name()),
                                            field,
                                            product,
                                            blueprintFiles.keySet(),
                                            BLUEPRINTS_FOLDER);
                                    if (blueprints.containsKey(product)
                                            && !blueprints.get(product).canBeMade()) {
                                        problems.add(
                                                files.get(material.name()),
                                                field,
                                                ProblemKind.PRODUCT_NOT_MADE,
                                                product);
                                    }
                                }
                            });
        }
    }

    /**
     * Read a pack's states.
     *
     * @param pack The pack.
     */
    private void readStates(@NonNull PackManifest pack) {
        final Path path = pack.folder().resolve(STATES_FILE);
        if (!Files.isRegularFile(path)) {
            return;
        }
        final PackFile file = pack.file(path);
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        root.forEach(
                (name, raw) -> {
                    if (!(raw instanceof Map<?, ?>)) {
                        problems.add(file, name, ProblemKind.STATES_NOT_FIELDS);
                        return;
                    }
                    if (states.containsKey(name)) {
                        problems.add(file, name, ProblemKind.STATES_TWICE, name);
                        return;
                    }
                    @SuppressWarnings("unchecked")
                    final Schema.Values values =
                            PackYaml.values(
                                    file,
                                    name + ".",
                                    (Map<String, Object>) raw,
                                    STATE_GROUP,
                                    problems);
                    readGroup(file, name, values);
                });
    }

    /**
     * Read one group of states.
     *
     * @param file The file it is in.
     * @param name The group's name.
     * @param values What it says.
     */
    private void readGroup(
            @NonNull PackFile file, @NonNull String name, @NonNull Schema.Values values) {
        final Object given = values.get(KEY_FOR);
        final List<String> wanted = new ArrayList<>();
        if (given instanceof List<?> list) {
            list.forEach(tag -> wanted.add(String.valueOf(tag)));
        } else if (given != null) {
            wanted.add(String.valueOf(given));
        }
        final List<String> known = values.texts(KEY_STATES);
        final boolean plain =
                known.stream()
                        .allMatch(state -> state.matches(RegistryConstants.RESOURCE_NAME_FORMAT));
        if (known.size() < 2 || known.size() != new TreeSet<>(known).size() || !plain) {
            problems.add(file, name + "." + KEY_STATES, ProblemKind.STATES_BAD);
            return;
        }
        states.put(
                name, new StateGroup(name, knownTags(file, name + "." + KEY_FOR, wanted), known));
    }

    /**
     * Read kinds of ground or ceiling.
     *
     * @param folder Their folder.
     * @return The kinds by ID.
     */
    private SortedMap<String, Surface> readSurfaces(@NonNull String folder) {
        final SortedMap<String, Surface> out = new TreeMap<>();
        PackFiles.list(packs, folder, problems)
                .forEach(
                        (id, file) -> {
                            final String material =
                                    PackYaml.read(file, SURFACE, problems)
                                            .map(values -> values.text(KEY_MATERIAL))
                                            .orElse(null);
                            out.put(id, new Surface(id, knownMaterial(file, material)));
                        });
        return out;
    }

    /**
     * Read kinds of wall.
     *
     * @return The kinds by ID.
     */
    private SortedMap<String, WallKind> readWalls() {
        final SortedMap<String, WallKind> out = new TreeMap<>();
        PackFiles.list(packs, WALLS_FOLDER, problems)
                .forEach(
                        (id, file) -> {
                            // One that can't be read still stands, so its rooms can be checked
                            final Schema.Values values =
                                    PackYaml.read(file, WALL, problems)
                                            .orElseGet(() -> WALL.read(Map.of()));
                            out.put(
                                    id,
                                    new WallKind(
                                            id,
                                            knownMaterial(file, values.text(KEY_MATERIAL)),
                                            neededLength(file, values, KEY_HEIGHT),
                                            neededLength(file, values, KEY_THICK)));
                        });
        return out;
    }

    /**
     * A length a file can't do without. One that is missing was already noted.
     *
     * @param file The file.
     * @param values What it says.
     * @param key Which length.
     * @return The length, or 0 if it isn't good.
     */
    private int neededLength(
            @NonNull PackFile file, @NonNull Schema.Values values, @NonNull String key) {
        return values.given().containsKey(key) ? length(file, key, values.get(key)) : 0;
    }

    /**
     * A length more than nothing.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param value What the file says, in meters, or null.
     * @return The length in thousandths, or 0 if it wasn't given or isn't good.
     */
    private int length(@NonNull PackFile file, @NonNull String field, Object value) {
        if (!(value instanceof Number number)) {
            return 0;
        }
        try {
            final int out = Units.thousandths(number.doubleValue());
            if (out <= 0) {
                problems.add(file, field, ProblemKind.LENGTH_NOTHING);
            }
            return Math.max(0, out);
        } catch (IllegalArgumentException e) {
            problems.add(file, field, ProblemKind.FIELD_BAD, e.getMessage());
            return 0;
        }
    }

    /**
     * Read blueprints and people.
     *
     * @return The blueprints by ID.
     */
    private SortedMap<String, Blueprint> readBlueprints() {
        blueprintFiles.putAll(PackFiles.list(packs, BLUEPRINTS_FOLDER, problems));
        PackFiles.list(packs, PEOPLE_FOLDER, problems)
                .forEach(
                        (id, file) -> {
                            final PackFile other = blueprintFiles.putIfAbsent(id, file);
                            if (other != null) {
                                problems.add(
                                        file, "", ProblemKind.BLUEPRINT_TWICE, id, other.name());
                            }
                        });
        final SortedMap<String, Schema.Values> values = new TreeMap<>();
        blueprintFiles.forEach(
                (id, file) ->
                        PackYaml.read(file, BLUEPRINT, problems)
                                .ifPresent(read -> values.put(id, read)));
        final Set<String> broken = new TreeSet<>();
        final Map<String, Unfinished> unfinished = new LinkedHashMap<>();
        final SortedMap<String, Blueprint> out = new TreeMap<>();
        for (String id : ContentLoader.parentsFirst(values, given -> given.text(KEY_PARENT))) {
            final PackFile file = blueprintFiles.get(id);
            final String parent = values.get(id).text(KEY_PARENT);
            if (parent != null) {
                if (!references.check(
                        file, KEY_PARENT, parent, blueprintFiles.keySet(), BLUEPRINTS_FOLDER)) {
                    continue;
                }
                if (!unfinished.containsKey(parent)) {
                    // If its parent could be read, it comes first, unless they go round in a circle
                    if (values.containsKey(parent) && leadsBack(id, values)) {
                        problems.add(file, KEY_PARENT, ProblemKind.BLUEPRINT_LOOP, id);
                    }
                    continue;
                }
            }
            final Unfinished built = build(file, values.get(id), unfinished.get(parent));
            unfinished.put(id, built);
            if (!values.get(id).errors().isEmpty() || (parent != null && broken.contains(parent))) {
                // What is missing would only be missed again, here and in those that build on it
                broken.add(id);
                continue;
            }
            finish(id, parent, file, built).ifPresent(blueprint -> out.put(id, blueprint));
        }
        return out;
    }

    /**
     * Whether following parents from a blueprint comes back to it.
     *
     * @param id The blueprint.
     * @param values Every blueprint's values.
     * @return True if it does.
     */
    private static boolean leadsBack(
            @NonNull String id, @NonNull Map<String, Schema.Values> values) {
        final Set<String> seen = new LinkedHashSet<>();
        String next = id;
        while (next != null && values.containsKey(next) && seen.add(next)) {
            next = values.get(next).text(KEY_PARENT);
        }
        return id.equals(next);
    }

    /**
     * What a blueprint says together with what those it builds on say.
     *
     * @param values The values, those of the nearest blueprint first.
     * @param tags The tags they give, not counting any material's.
     * @param states The states they start in, by group.
     */
    private record Unfinished(
            @NonNull Map<String, Object> values,
            @NonNull SortedSet<String> tags,
            @NonNull SortedMap<String, State> states) {}

    /**
     * Put what a blueprint says over what the one it builds on says.
     *
     * @param file The blueprint's file.
     * @param own What it says.
     * @param parent What the one it builds on says, or null.
     * @return Both together.
     */
    private Unfinished build(
            @NonNull PackFile file, @NonNull Schema.Values own, Unfinished parent) {
        final Map<String, Object> values = new LinkedHashMap<>();
        final SortedSet<String> allTags =
                new TreeSet<>(knownTags(file, KEY_TAGS, own.texts(KEY_TAGS)));
        final SortedMap<String, State> allStates = new TreeMap<>();
        if (parent != null) {
            values.putAll(parent.values());
            values.remove(KEY_ABSTRACT);
            allTags.addAll(parent.tags());
            allStates.putAll(parent.states());
        }
        final Map<String, Object> given = own.given();
        if (given.containsKey(KEY_SIZE)
                || given.containsKey(KEY_ROUND)
                || given.containsKey(KEY_WIDTH)) {
            // A new shape replaces all of the old one, but a height can carry over
            values.keySet().removeAll(List.of(KEY_SIZE, KEY_ROUND, KEY_WIDTH, KEY_UP));
        }
        final Map<String, Object> properties = new TreeMap<>(properties(values));
        properties.putAll(properties(given));
        values.putAll(given);
        values.put(KEY_PROPERTIES, properties);
        for (String text : own.texts(KEY_STATE)) {
            State.parse(text)
                    .filter(state -> checkState(file, KEY_STATE, state, states))
                    .ifPresentOrElse(
                            state -> allStates.put(state.group(), state),
                            () -> {
                                if (State.parse(text).isEmpty()) {
                                    problems.add(
                                            file, KEY_STATE, ProblemKind.STATE_NOT_WRITTEN, text);
                                }
                            });
        }
        return new Unfinished(values, allTags, allStates);
    }

    /**
     * The stats a blueprint says itself.
     *
     * @param values What it says.
     * @return The stats by name.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(@NonNull Map<String, Object> values) {
        return (Map<String, Object>) values.getOrDefault(KEY_PROPERTIES, Map.of());
    }

    /**
     * Stats as text.
     *
     * @param properties The stats, as numbers or text.
     * @return The same as text.
     */
    private static SortedMap<String, String> texts(@NonNull Map<String, Object> properties) {
        final SortedMap<String, String> out = new TreeMap<>();
        properties.forEach(
                (name, value) ->
                        out.put(
                                name,
                                value instanceof Number number
                                        ? BigDecimal.valueOf(number.doubleValue()).toPlainString()
                                        : String.valueOf(value)));
        return out;
    }

    /**
     * Check that a state exists.
     *
     * @param file The file that names it.
     * @param field The field it is in.
     * @param state The state.
     * @param known The groups of states there are.
     * @return True if it does.
     */
    private boolean checkState(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull State state,
            @NonNull SortedMap<String, StateGroup> known) {
        final StateGroup group = known.get(state.group());
        if (group != null && group.states().contains(state.value())) {
            return true;
        }
        problems.add(
                file,
                field,
                ProblemKind.STATE_UNKNOWN,
                state,
                (group == null ? known.values().stream() : Stream.of(group))
                        .flatMap(
                                found ->
                                        found.states().stream()
                                                .map(value -> new State(found.name(), value)))
                        .map(State::toString)
                        .collect(Collectors.joining(", ")));
        return false;
    }

    /**
     * Read the states a file says something is in.
     *
     * @param file The file.
     * @param field The field they are in.
     * @param texts The states as written.
     * @param blueprint The kind of thing that is in them.
     * @param definitions What there is.
     * @return The good ones.
     */
    public List<State> states(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull List<String> texts,
            @NonNull Blueprint blueprint,
            @NonNull Definitions definitions) {
        final SortedMap<String, State> out = new TreeMap<>();
        for (String text : texts) {
            final State state = State.parse(text).orElse(null);
            if (state == null) {
                problems.add(file, field, ProblemKind.STATE_NOT_WRITTEN, text);
            } else if (checkState(file, field, state, definitions.states())) {
                final StateGroup group = definitions.states().get(state.group());
                if (!group.isFor(blueprint)) {
                    problems.add(
                            file,
                            field,
                            ProblemKind.STATE_NOT_FOR,
                            blueprint.id(),
                            state,
                            String.join(", ", group.tags()));
                } else if (out.putIfAbsent(state.group(), state) != null) {
                    problems.add(file, field, ProblemKind.STATE_TWICE, state.group());
                }
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * Make a blueprint from everything that is said about it.
     *
     * @param id Its ID.
     * @param parent The one it builds on, or null.
     * @param file Its file.
     * @param all What it and those it builds on say.
     * @return The blueprint, or empty if its size isn't good.
     */
    private Optional<Blueprint> finish(
            @NonNull String id, String parent, @NonNull PackFile file, @NonNull Unfinished all) {
        final Schema.Values values = BLUEPRINT.read(all.values());
        final String material = knownMaterial(file, values.text(KEY_MATERIAL));
        final SortedSet<String> allTags = Definitions.withParents(tags, all.tags());
        if (material != null) {
            allTags.addAll(
                    Definitions.withParents(
                            tags,
                            materials.find(material).orElseThrow().tags().stream()
                                    .map(Tag::name)
                                    .toList()));
        }
        final Size size = sizeOf(file, values);
        if (size == null && !values.flag(KEY_ABSTRACT)) {
            return Optional.empty();
        }
        final Blueprint out =
                new Blueprint(
                        id,
                        parent,
                        values.flag(KEY_ABSTRACT),
                        material,
                        allTags,
                        size,
                        values.flag(KEY_BLOCKS),
                        List.copyOf(all.states().values()),
                        texts(properties(all.values())));
        for (State state : out.states()) {
            if (!states.get(state.group()).isFor(out) && !out.isAbstract()) {
                problems.add(
                        file,
                        KEY_STATE,
                        ProblemKind.STATE_NOT_FOR,
                        id,
                        state,
                        String.join(", ", states.get(state.group()).tags()));
            }
        }
        return Optional.of(out);
    }

    /**
     * How much room a blueprint takes up.
     *
     * @param file Its file.
     * @param values Everything that is said about it.
     * @return The size, or null if it has none, which is noted unless it is abstract.
     */
    private Size sizeOf(@NonNull PackFile file, @NonNull Schema.Values values) {
        final Map<String, Object> given = values.given();
        final long shapes =
                List.of(KEY_SIZE, KEY_ROUND, KEY_WIDTH).stream().filter(given::containsKey).count();
        if (shapes > 1) {
            problems.add(file, "", ProblemKind.SIZE_TWICE);
            return null;
        }
        final int height = length(file, KEY_HEIGHT, given.get(KEY_HEIGHT));
        if (given.get(KEY_SIZE) instanceof List<?> size) {
            final int width = length(file, KEY_SIZE, size.get(0));
            final int depth = length(file, KEY_SIZE, size.get(1));
            final int tall = length(file, KEY_SIZE, size.get(2));
            return width > 0 && depth > 0 && tall > 0 ? new Size(width, depth, 0, tall, 0) : null;
        }
        if (shapes == 1 && height > 0) {
            final int radius = length(file, KEY_ROUND, given.get(KEY_ROUND));
            final int width = length(file, KEY_WIDTH, given.get(KEY_WIDTH));
            if (radius > 0) {
                return new Size(0, 0, radius, height, 0);
            }
            if (width > 0) {
                final int up =
                        given.get(KEY_UP) instanceof Number number && number.doubleValue() > 0
                                ? length(file, KEY_UP, number)
                                : 0;
                return new Size(width, 0, 0, height, up);
            }
            return null;
        }
        if (!values.flag(KEY_ABSTRACT)) {
            problems.add(file, "", ProblemKind.SIZE_MISSING);
        }
        return null;
    }
}
