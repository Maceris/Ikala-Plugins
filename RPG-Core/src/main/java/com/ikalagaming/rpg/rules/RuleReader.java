package com.ikalagaming.rpg.rules;

import com.ikalagaming.content.Material;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.textcommand.Language;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Reads how things work from packs, after everything there is has been read. Whatever is wrong is
 * noted and left out.
 */
@RequiredArgsConstructor
public final class RuleReader {

    /** The file with the numbers things have. */
    public static final String STATS_FILE = "stats.yml";

    /** The file with how big things can be. */
    public static final String SIZES_FILE = "sizes.yml";

    /** The file with what there is to tell about things. */
    public static final String INFO_FILE = "info.yml";

    /** The folder with checks. */
    public static final String CHECKS_FOLDER = "checks";

    /** The folder with actions. */
    public static final String ACTIONS_FOLDER = "actions";

    /** The folder with rules. */
    public static final String RULES_FOLDER = "rules";

    private static final String KEY_UP_TO = "up_to";
    private static final String KEY_POOL = "pool";
    private static final String KEY_USUAL = "usual";
    private static final String KEY_TOTAL = "total";
    private static final String KEY_AGAINST = "against";
    private static final String KEY_DEGREES = "degrees";
    private static final String KEY_COST = "cost";
    private static final String KEY_UNTIL = "until";
    private static final String KEY_CHECK = "check";
    private static final String KEY_THEN = "then";
    private static final String KEY_DO = "do";
    private static final String KEY_SAY = "say";
    private static final String KEY_ON = "on";
    private static final String KEY_BECOMES = "becomes";
    private static final String KEY_LOWERED = "lowered";
    private static final String KEY_WHEN = "when";
    private static final String KEY_TEST = "test";
    private static final String KEY_OVER = "over";
    private static final String KEY_THING = "thing";
    private static final String KEY_IS = "is";
    private static final String KEY_TAG = "tag";
    private static final String KEY_STATE = "state";
    private static final String KEY_HAS_PRODUCT = "has_product";
    private static final String KEY_OPENING = "opening";
    private static final String KEY_SET_STATE = "set_state";
    private static final String KEY_LOWER = "lower";
    private static final String KEY_APPLY = "apply";
    private static final String KEY_REPLACE = "replace";
    private static final String KEY_WITH = "with";
    private static final String KEY_COUNT = "count";
    private static final String KEY_KEEP = "keep";
    private static final String KEY_SPAWN = "spawn";
    private static final String KEY_WHAT = "what";
    private static final String KEY_MOVE = "move";
    private static final String KEY_NEEDS = "needs";
    private static final String KEY_DESTROY = "destroy";
    private static final String KEY_STOP = "stop";
    private static final String KEY_RAISE = "raise";
    private static final String KEY_RESTART = "restart";
    private static final String KEY_TO = "to";
    private static final String KEY_EACH_ROUND = "each_round";
    private static final String KEY_ENTERED = "entered";
    private static final String KEY_SELF = "self";
    private static final String KEY_TAKES = "takes";
    private static final String KEY_ROUNDS = "rounds";
    private static final String KEY_SAID = "said";

    /** The only patient of an action is whoever does it. */
    private static final String SELF_ONLY = "only";

    /** Whoever does an action can be its patient too. */
    private static final String SELF_ALSO = "also";

    /** Where something moves that isn't to be on anything. */
    private static final String FLOOR = "floor";

    /** What the last degree of a check says instead of a formula. */
    private static final String OTHERWISE = "otherwise";

    /** What stats, and whatever is applied to things, can be called. */
    private static final String NAME_FORMAT = "[a-z][a-z0-9_]{0,63}";

    /** The most actions something can take. */
    private static final int MOST_COST = 100;

    /** Who and what an action or a rule involves. */
    private static final Set<String> ROLES = Set.of(Rules.ACTOR, Rules.INSTRUMENT, Rules.PATIENT);

    /** Who and what something can be done to instead, besides what is on the patient. */
    private static final Set<String> TARGETS =
            Set.of(Rules.ACTOR, Rules.INSTRUMENT, Effect.HOLDER, Effect.TOUCHING);

    /** A stat that is more than a formula. */
    private static final Schema STAT =
            Schema.of(
                    "a stat",
                    Field.flag(KEY_POOL, false, "Whether it goes down and up, like hit points"),
                    formula(KEY_USUAL, "What it is for things that don't say").asRequired());

    /** A check. */
    private static final Schema CHECK =
            Schema.of(
                    "a check",
                    formula(KEY_TOTAL, "What is rolled and added").asRequired(),
                    formula(KEY_AGAINST, "What it is compared with").asRequired(),
                    Field.map(
                                    KEY_DEGREES,
                                    Field.text("degree", null, "When it goes this way"),
                                    "How it can go, the first that fits")
                            .asRequired());

    /** Which things something is about. */
    private static final Schema SELECTOR =
            Schema.of(
                    "what it is about",
                    Field.text(KEY_THING, null, "One thing on a map"),
                    Field.text(KEY_IS, null, "The blueprint it has to be or build on"),
                    texts(KEY_TAG, "The tags it needs"),
                    texts(KEY_STATE, "The states it has to be in"),
                    Field.text(KEY_HAS_PRODUCT, null, "What its material has a product for"),
                    Field.flag(KEY_OPENING, false, "Whether it has to be in a wall"));

    /** One effect, of which exactly one has to be given. */
    private static final Schema EFFECT =
            Schema.of(
                    "an effect",
                    Field.text(KEY_SET_STATE, null, "The state to put it into"),
                    Field.map(KEY_LOWER, formula("by", "How much"), "What to take off its pools"),
                    Field.map(KEY_RAISE, formula("by", "How much"), "What to put into its pools"),
                    Field.text(KEY_RESTART, null, "The state whose rounds to count anew"),
                    texts(KEY_TO, "Who or what it is done to instead"),
                    Field.map(KEY_APPLY, formula("amount", "How much"), "What to do to it"),
                    Field.object(
                            KEY_REPLACE,
                            Schema.of(
                                    KEY_REPLACE,
                                    Field.text(KEY_WITH, null, "A product, or a blueprint")
                                            .asRequired(),
                                    formula(KEY_COUNT, "How many"),
                                    texts(KEY_KEEP, "The groups of states to take over")),
                            "What to put in its place"),
                    Field.object(
                            KEY_SPAWN,
                            Schema.of(
                                    KEY_SPAWN,
                                    Field.text(KEY_WHAT, null, "A product, or a blueprint")
                                            .asRequired(),
                                    formula(KEY_COUNT, "How many")),
                            "What to make next to it"),
                    Field.map(
                            KEY_MOVE,
                            Field.union(
                                    "to",
                                    "Where it goes",
                                    Field.text("place", null, "The floor"),
                                    Field.map(
                                            "holder",
                                            Field.text("role", null, "Who or what"),
                                            "What it is to be on")),
                            "What to move"),
                    Field.flag(KEY_DESTROY, false, "Takes it out of the world"),
                    Field.flag(KEY_STOP, false, "Has whoever keeps doing this give up"));

    /** What follows, as a field. */
    private static final Field DO =
            Field.union(
                    KEY_DO,
                    "What it does",
                    Field.object("effect", EFFECT, "One effect"),
                    Field.list(
                            "effects",
                            Field.object("effect", EFFECT, "One effect"),
                            "Several, in order"));

    /** What is said, as a field. */
    private static final Field SAY = Field.text(KEY_SAY, null, "The message about it");

    /** An action. */
    private static final Schema ACTION =
            Schema.of(
                    "an action",
                    Field.object(Rules.PATIENT, SELECTOR, "What it can be done to").asRequired(),
                    Field.object(Rules.INSTRUMENT, SELECTOR, "What it takes to do it"),
                    Field.map(
                            KEY_SAID,
                            Field.text("part", null, "The part of a sentence"),
                            "What both are when someone says it"),
                    Field.list(
                            KEY_NEEDS,
                            Field.object(
                                    "need",
                                    Schema.of(
                                            "something it needs",
                                            Field.text(KEY_TEST, null, "What has to be true")
                                                    .asRequired(),
                                            Field.text(KEY_SAY, null, "What to say if it isn't")
                                                    .asRequired()),
                                    "One thing"),
                            "What has to be true"),
                    Field.integer(KEY_COST, 1, 0, MOST_COST, "How many actions it takes"),
                    Field.text(KEY_SELF, null, "Whether one can do it to oneself"),
                    Field.object(
                            KEY_TAKES,
                            Schema.of(
                                    KEY_TAKES,
                                    formula(KEY_ROUNDS, "For how many rounds").asRequired(),
                                    Field.text(KEY_SAY, null, "What to say at the start")),
                            "How long it goes on first"),
                    Field.number(KEY_MOVE, 0, 0, 1, "How much of a round's walking it takes"),
                    Field.text(KEY_UNTIL, null, "The state to go on until"),
                    Field.text(KEY_CHECK, null, "The check that says how it goes"),
                    Field.map(
                            KEY_THEN,
                            Field.object("outcome", Schema.of("an outcome", DO, SAY), "What comes"),
                            "What comes of each way it can go"),
                    DO,
                    SAY);

    /** A rule. */
    private static final Schema RULE =
            Schema.of(
                    "a rule",
                    Field.union(
                                    KEY_ON,
                                    "What sets it off",
                                    Field.text("applied", null, "What is done to a thing"),
                                    Field.object(
                                            "happening",
                                            Schema.of(
                                                    "what sets it off",
                                                    Field.text(
                                                            KEY_BECOMES, null, "A state it starts"),
                                                    Field.text(
                                                            KEY_LOWERED,
                                                            null,
                                                            "A pool that goes down"),
                                                    Field.text(
                                                            KEY_EACH_ROUND,
                                                            null,
                                                            "A state it stays in"),
                                                    Field.text(
                                                            KEY_ENTERED,
                                                            null,
                                                            "The state of what is walked into")),
                                            "Something else that happens to it"))
                            .asRequired(),
                    Field.object(
                            KEY_WHEN,
                            Schema.of(
                                    KEY_WHEN,
                                    Field.object(Rules.PATIENT, SELECTOR, "What it is about"),
                                    Field.object(Rules.ACTOR, SELECTOR, "Whose doing it is"),
                                    Field.object(
                                            Rules.INSTRUMENT, SELECTOR, "What it is done with"),
                                    Field.text(KEY_TEST, null, "What has to be true")),
                            "What has to fit"),
                    texts(KEY_OVER, "The rules it goes before"),
                    DO,
                    SAY);

    /** The packs. */
    private final PackSet packs;

    /** What there is. */
    private final Definitions definitions;

    /** The maps, for rules about one thing. */
    private final Map<String, GameMap> maps;

    /** What read the definitions. */
    private final DefinitionReader reader;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** The numbers formulas can ask for. */
    private final SortedSet<String> numbers = new TreeSet<>(Rules.MEASURES);

    /** Every stat a file names, even bad ones. */
    private final SortedSet<String> statNames = new TreeSet<>();

    /** Every pool a file names, even bad ones. */
    private final SortedSet<String> pools = new TreeSet<>();

    /** The stats read so far. */
    private final SortedMap<String, Stat> stats = new TreeMap<>();

    /** The files of checks. */
    private final SortedMap<String, PackFile> checkFiles = new TreeMap<>();

    /** The IDs of every rule there is, even bad ones. */
    private final SortedSet<String> ruleIds = new TreeSet<>();

    /**
     * A formula or a plain number.
     *
     * @param key The key.
     * @param description What it is.
     * @return The field.
     */
    private static Field formula(@NonNull String key, @NonNull String description) {
        return Field.union(
                key,
                description,
                Field.number("number", 0, -Units.BIGGEST_NUMBER, Units.BIGGEST_NUMBER, "It"),
                Field.text("formula", null, "How to work it out"));
    }

    /**
     * One text or a list of them.
     *
     * @param key The key.
     * @param description What they are.
     * @return The field.
     */
    private static Field texts(@NonNull String key, @NonNull String description) {
        return Field.union(
                key,
                description,
                Field.text("one", null, "One"),
                Field.textList("several", null, "Several"));
    }

    /**
     * What a field made with {@link #texts} holds.
     *
     * @param given The value, or null.
     * @return The texts.
     */
    private static List<String> list(Object given) {
        if (given instanceof List<?> several) {
            return several.stream().map(String::valueOf).toList();
        }
        return given == null ? List.of() : List.of(String.valueOf(given));
    }

    /**
     * What an object in a file holds, once a schema has gone over it.
     *
     * @param given The value, or null.
     * @return Its fields.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Object given) {
        return given instanceof Map<?, ?> ? (Map<String, Object>) given : Map.of();
    }

    /**
     * Read all of it.
     *
     * @return What is good.
     */
    public Rules read() {
        final List<SizeClass> sizes = readSizes();
        readStats();
        final SortedMap<String, Map<String, Formula>> properties = readProperties();
        final SortedMap<String, Check> checks = readChecks();
        final SortedMap<String, ActionKind> actions = readActions(checks);
        final List<Rule> rules = readRules();
        final Info info = new InfoReader(packs, reader, this, problems).read();
        return new Rules(definitions, stats, sizes, properties, checks, actions, rules, info);
    }

    /**
     * The numbers things have.
     *
     * @return Their names.
     */
    Set<String> numbers() {
        return Collections.unmodifiableSet(numbers);
    }

    /**
     * The file at the top of the last pack that has it. It replaces those of packs before it.
     *
     * @param name What it is called.
     * @return The file, or null if there is none.
     */
    private PackFile last(@NonNull String name) {
        PackFile out = null;
        for (PackManifest pack : packs.packs()) {
            final Path path = pack.folder().resolve(name);
            if (Files.isRegularFile(path)) {
                out = pack.file(path);
            }
        }
        return out;
    }

    /**
     * Read how big things can be.
     *
     * @return The sizes, the smallest first.
     */
    private List<SizeClass> readSizes() {
        final PackFile file = last(SIZES_FILE);
        if (file == null) {
            return List.of();
        }
        final List<SizeClass> out = new ArrayList<>();
        final Set<Set<String>> columns = new HashSet<>();
        final Set<Integer> limits = new HashSet<>();
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        for (Map.Entry<String, Object> entry : root.entrySet()) {
            final SortedMap<String, Long> values = new TreeMap<>();
            fields(entry.getValue())
                    .forEach(
                            (key, value) -> {
                                final Long number = number(file, entry.getKey() + "." + key, value);
                                values.put(key, number == null ? 0 : number);
                            });
            final Long limit = values.remove(KEY_UP_TO);
            columns.add(values.keySet());
            values.keySet().forEach(key -> numbers.add(Rules.SIZE + key));
            final int upTo = limit == null ? Integer.MAX_VALUE : limit.intValue();
            limits.add(upTo);
            out.add(new SizeClass(entry.getKey(), upTo, values));
        }
        if (columns.size() != 1
                || limits.size() != out.size()
                || !limits.contains(Integer.MAX_VALUE)) {
            problems.add(file, "", ProblemKind.SIZES_BAD);
        }
        out.sort(Comparator.comparingInt(SizeClass::upTo));
        return out;
    }

    /**
     * A number in a file.
     *
     * @param file The file.
     * @param field The field it is in.
     * @param value What the file says.
     * @return The number in thousandths, or null if it isn't one, which is noted.
     */
    private Long number(@NonNull PackFile file, @NonNull String field, Object value) {
        try {
            if (value instanceof Number number) {
                return (long) Units.thousandths(number.doubleValue());
            }
            problems.add(file, field, ProblemKind.SIZES_BAD);
        } catch (IllegalArgumentException e) {
            problems.add(file, field, ProblemKind.FIELD_BAD, e.getMessage());
        }
        return null;
    }

    /** Read the numbers things have. A pack that loads later can replace one. */
    private void readStats() {
        final Map<String, PackFile> files = new HashMap<>();
        final Map<String, Object> given = new LinkedHashMap<>();
        for (PackManifest pack : packs.packs()) {
            final Path path = pack.folder().resolve(STATS_FILE);
            if (Files.isRegularFile(path)) {
                final PackFile file = pack.file(path);
                PackYaml.read(file, problems)
                        .orElse(Map.of())
                        .forEach(
                                (name, value) -> {
                                    files.put(name, file);
                                    given.put(name, value);
                                });
            }
        }
        // Any stat can use any other, so all their names come first
        for (Map.Entry<String, PackFile> entry : files.entrySet()) {
            final String name = entry.getKey();
            if (!name.matches(NAME_FORMAT)
                    || Rules.MEASURES.contains(name)
                    || name.startsWith(Rules.FULL)
                    || name.startsWith(Rules.CARRIED)) {
                problems.add(entry.getValue(), name, ProblemKind.STAT_BAD_NAME, name);
                continue;
            }
            statNames.add(name);
            numbers.add(name);
            if (fields(given.get(name)).get(KEY_POOL) == Boolean.TRUE) {
                numbers.add(Rules.FULL + name);
                pools.add(name);
            }
        }
        for (String name : statNames) {
            readStat(files.get(name), name, given.get(name));
        }
        for (String name : List.copyOf(stats.keySet())) {
            if (needs(name, name, new HashSet<>())) {
                problems.add(files.get(name), name, ProblemKind.STAT_LOOP, name);
                stats.remove(name);
            }
        }
    }

    /**
     * Read one stat.
     *
     * @param file The file it is in.
     * @param name What it is called.
     * @param given What the file says.
     */
    private void readStat(@NonNull PackFile file, @NonNull String name, Object given) {
        boolean pool = false;
        String field = name;
        Object usual = given;
        if (given instanceof Map<?, ?>) {
            final Schema.Values values =
                    PackYaml.values(file, name + ".", fields(given), STAT, problems);
            if (!values.errors().isEmpty()) {
                return;
            }
            pool = values.flag(KEY_POOL);
            field = name + "." + KEY_USUAL;
            usual = values.get(KEY_USUAL);
        }
        final Formula formula = formula(file, field, usual, Set.of(Rules.SELF), Set.of());
        if (formula != null) {
            stats.put(name, new Stat(name, pool, formula));
        }
    }

    /**
     * Whether working out one stat needs another.
     *
     * @param name The one.
     * @param wanted The other.
     * @param seen Those already looked at.
     * @return True if it does.
     */
    private boolean needs(@NonNull String name, @NonNull String wanted, @NonNull Set<String> seen) {
        final Stat stat = stats.get(name);
        if (stat == null || !seen.add(name)) {
            return false;
        }
        return stat.usual().names().stream()
                .map(Formula.Name::name)
                .map(
                        used ->
                                used.startsWith(Rules.FULL)
                                        ? used.substring(Rules.FULL.length())
                                        : used)
                .anyMatch(used -> used.equals(wanted) || needs(used, wanted, seen));
    }

    /**
     * Read a formula and check that it only uses what there is.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param given What the file says, a text or a number.
     * @param roles Whose numbers it can ask for.
     * @param locals The names it can use that aren't anybody's.
     * @return The formula, or null if it isn't good, which is noted.
     */
    Formula formula(
            @NonNull PackFile file,
            @NonNull String field,
            Object given,
            @NonNull Set<String> roles,
            @NonNull Collection<String> locals) {
        final Formula out;
        try {
            out =
                    Formula.parse(
                            given instanceof Number number
                                    ? BigDecimal.valueOf(number.doubleValue()).toPlainString()
                                    : String.valueOf(given));
        } catch (IllegalArgumentException e) {
            problems.add(file, field, ProblemKind.FORMULA_BAD, given, e.getMessage());
            return null;
        }
        final SortedSet<String> known = new TreeSet<>(locals);
        for (String role : roles) {
            numbers.forEach(number -> known.add(role + "." + number));
            if (ROLES.contains(role)) {
                statNames.forEach(stat -> known.add(role + "." + Rules.CARRIED + stat));
            }
        }
        boolean good = true;
        for (Formula.Name name : out.names()) {
            if (!known.contains(name.toString())) {
                problems.add(
                        file,
                        field,
                        ProblemKind.FORMULA_NAME,
                        name,
                        References.suggestion(name.toString(), known));
                good = false;
            }
        }
        // Only what is happening has states and carries things, not a kind of thing
        final Set<String> present = roles.contains(Rules.SELF) ? Set.of() : roles;
        for (Formula.StateUse use : out.states()) {
            good &=
                    isRole(file, field, use.role(), present)
                            && reader.state(file, field, use.state()) != null;
        }
        for (Formula.CarryUse use : out.carries()) {
            good &=
                    isRole(file, field, use.holder(), present)
                            && isRole(file, field, use.role(), present);
        }
        for (Formula.TagUse use : out.tags()) {
            good &= isRole(file, field, use.role(), roles);
            good &= !reader.knownTags(file, field, List.of(use.tag())).isEmpty();
        }
        return good ? out : null;
    }

    private boolean isRole(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String role,
            @NonNull Set<String> roles) {
        if (roles.contains(role)) {
            return true;
        }
        problems.add(
                file,
                field,
                ProblemKind.FORMULA_NAME,
                role,
                References.suggestion(role, new TreeSet<>(roles)));
        return false;
    }

    /**
     * Read the numbers that blueprints say themselves, or have from their material.
     *
     * @return The numbers by blueprint and stat.
     */
    private SortedMap<String, Map<String, Formula>> readProperties() {
        if (!statNames.isEmpty()) {
            for (String name : new TreeSet<>(definitions.materials().getNames())) {
                final Material material = definitions.materials().find(name).orElseThrow();
                for (String property : material.properties().keySet()) {
                    if (material.parent() == null
                            || !material.parent().properties().containsKey(property)) {
                        isStat(reader.materialFile(material.name()), property);
                    }
                }
            }
        }
        final SortedMap<String, Map<String, Formula>> out = new TreeMap<>();
        for (Blueprint blueprint : definitions.blueprints().values()) {
            final Map<String, Formula> own = new TreeMap<>();
            if (blueprint.material() != null) {
                definitions
                        .materials()
                        .find(blueprint.material())
                        .orElseThrow()
                        .properties()
                        .forEach(
                                (name, value) ->
                                        own.put(
                                                name,
                                                Formula.parse(
                                                        BigDecimal.valueOf(value)
                                                                .toPlainString())));
            }
            final PackFile file = reader.blueprintFile(blueprint.id());
            final Blueprint parent =
                    blueprint.parent() == null
                            ? null
                            : definitions.blueprints().get(blueprint.parent());
            blueprint
                    .properties()
                    .forEach(
                            (name, text) -> {
                                final boolean inherited =
                                        parent != null
                                                && text.equals(parent.properties().get(name));
                                if (inherited) {
                                    // Parents may be read later, and note what is wrong
                                    try {
                                        own.put(name, Formula.parse(text));
                                    } catch (IllegalArgumentException e) {
                                        own.remove(name);
                                    }
                                    return;
                                }
                                final Formula formula =
                                        formula(
                                                file,
                                                DefinitionReader.KEY_PROPERTIES + "." + name,
                                                text,
                                                Set.of(),
                                                Set.of());
                                if (isStat(file, name) && formula != null) {
                                    own.put(name, formula);
                                }
                            });
            out.put(blueprint.id(), own);
        }
        return out;
    }

    /**
     * Note a property that isn't a stat.
     *
     * @param file The file it is in.
     * @param name What it is called.
     * @return True if it is one.
     */
    private boolean isStat(@NonNull PackFile file, @NonNull String name) {
        if (statNames.contains(name)) {
            return true;
        }
        problems.add(
                file,
                DefinitionReader.KEY_PROPERTIES + "." + name,
                ProblemKind.STAT_UNKNOWN,
                name,
                References.suggestion(name, statNames));
        return false;
    }

    /**
     * Read the checks.
     *
     * @return The good ones by ID.
     */
    private SortedMap<String, Check> readChecks() {
        final SortedMap<String, Check> out = new TreeMap<>();
        checkFiles.putAll(PackFiles.list(packs, CHECKS_FOLDER, problems));
        checkFiles.forEach(
                (id, file) -> {
                    final Schema.Values values = PackYaml.read(file, CHECK, problems).orElse(null);
                    if (values == null || !values.errors().isEmpty()) {
                        return;
                    }
                    final Formula total =
                            formula(file, KEY_TOTAL, values.get(KEY_TOTAL), ROLES, Set.of());
                    final Formula against =
                            formula(file, KEY_AGAINST, values.get(KEY_AGAINST), ROLES, Set.of());
                    final List<Check.Degree> degrees =
                            readDegrees(file, fields(values.get(KEY_DEGREES)));
                    if (total != null && against != null && degrees != null) {
                        out.put(id, new Check(id, total, against, degrees));
                    }
                });
        return out;
    }

    /**
     * Read how a check can go.
     *
     * @param file The check's file.
     * @param given What it says.
     * @return The degrees, or null if they aren't good.
     */
    private List<Check.Degree> readDegrees(
            @NonNull PackFile file, @NonNull Map<String, Object> given) {
        final List<Check.Degree> out = new ArrayList<>();
        boolean good = true;
        for (Map.Entry<String, Object> entry : given.entrySet()) {
            final boolean isLast = out.size() == given.size() - 1;
            final boolean isDefault = OTHERWISE.equals(entry.getValue());
            if (isDefault != isLast) {
                problems.add(file, KEY_DEGREES, ProblemKind.CHECK_NO_DEFAULT);
                return null;
            }
            final Formula when =
                    isDefault
                            ? null
                            : formula(
                                    file,
                                    KEY_DEGREES + "." + entry.getKey(),
                                    entry.getValue(),
                                    ROLES,
                                    List.of(Check.TOTAL, Check.AGAINST));
            good &= isDefault || when != null;
            out.add(new Check.Degree(entry.getKey(), when));
        }
        if (out.isEmpty()) {
            problems.add(file, KEY_DEGREES, ProblemKind.CHECK_NO_DEFAULT);
        }
        return good && !out.isEmpty() ? out : null;
    }

    /**
     * Read the actions.
     *
     * @param checks The checks.
     * @return The good ones by ID.
     */
    private SortedMap<String, ActionKind> readActions(@NonNull SortedMap<String, Check> checks) {
        final SortedMap<String, ActionKind> out = new TreeMap<>();
        PackFiles.list(packs, ACTIONS_FOLDER, problems)
                .forEach(
                        (id, file) -> {
                            final Schema.Values values =
                                    PackYaml.read(file, ACTION, problems).orElse(null);
                            if (values != null && values.errors().isEmpty()) {
                                final ActionKind action = readAction(id, file, values, checks);
                                if (action != null) {
                                    out.put(id, action);
                                }
                            }
                        });
        return out;
    }

    private ActionKind readAction(
            @NonNull String id,
            @NonNull PackFile file,
            @NonNull Schema.Values values,
            @NonNull SortedMap<String, Check> checks) {
        final int before = problems.errors().size();
        final Selector patient = selector(file, Rules.PATIENT, values.get(Rules.PATIENT));
        final ActionKind.Self self = self(file, values.text(KEY_SELF));
        final Selector instrument =
                values.given().containsKey(Rules.INSTRUMENT)
                        ? selector(file, Rules.INSTRUMENT, values.get(Rules.INSTRUMENT))
                        : null;
        final List<ActionKind.Need> needs = new ArrayList<>();
        if (values.get(KEY_NEEDS) instanceof List<?> given) {
            for (int i = 0; i < given.size(); ++i) {
                final Map<String, Object> need = fields(given.get(i));
                final Formula test =
                        formula(
                                file,
                                KEY_NEEDS + "[" + i + "]." + KEY_TEST,
                                need.get(KEY_TEST),
                                ROLES,
                                Set.of());
                if (test != null) {
                    needs.add(
                            new ActionKind.Need(
                                    test, message(file, String.valueOf(need.get(KEY_SAY)))));
                }
            }
        }
        final int cost = (int) values.number(KEY_COST);
        if (definitions.turns() != null && cost > definitions.turns().actions()) {
            problems.add(
                    file,
                    KEY_COST,
                    ProblemKind.ACTION_TOO_DEAR,
                    cost,
                    definitions.turns().actions());
        }
        final ActionKind.Takes takes = takes(file, fields(values.get(KEY_TAKES)));
        final int move = (int) Math.rint(values.number(KEY_MOVE) * Units.THOUSAND);
        final String until = values.text(KEY_UNTIL);
        final State state = until == null ? null : reader.state(file, KEY_UNTIL, until);
        final String check = values.text(KEY_CHECK);
        final Map<String, Object> given = values.given();
        final SortedMap<String, Outcome> outcomes = new TreeMap<>();
        if (check == null
                ? given.containsKey(KEY_THEN)
                : given.containsKey(KEY_DO) || given.containsKey(KEY_SAY)) {
            problems.add(file, KEY_CHECK, ProblemKind.ACTION_OUTCOMES);
            return null;
        }
        if (check == null) {
            outcomes.put(ActionKind.ALWAYS, outcome(file, "", given, Set.of()));
        } else if (reader.getReferences()
                .check(file, KEY_CHECK, check, checkFiles.keySet(), CHECKS_FOLDER)) {
            final Check found = checks.get(check);
            fields(given.get(KEY_THEN))
                    .forEach(
                            (degree, what) -> {
                                final String field = KEY_THEN + "." + degree;
                                if (found != null) {
                                    checkDegree(file, field, degree, found);
                                }
                                outcomes.put(
                                        degree,
                                        outcome(
                                                file,
                                                field + ".",
                                                fields(what),
                                                List.of(Check.TOTAL, Check.AGAINST)));
                            });
        }
        if (instrument == null
                && outcomes.values().stream().anyMatch(RuleReader::movesInstrument)) {
            problems.add(file, KEY_MOVE, ProblemKind.MOVE_NO_INSTRUMENT);
        }
        final SortedMap<String, String> said =
                said(file, fields(values.get(KEY_SAID)), self, instrument);
        return problems.errors().size() == before
                ? new ActionKind(
                        id,
                        file,
                        said,
                        patient,
                        self,
                        instrument,
                        needs,
                        cost,
                        takes,
                        move,
                        state,
                        check,
                        outcomes)
                : null;
    }

    /**
     * Read what the patient and the instrument are in a sentence. What characters do to themselves
     * has no patient unless the file says so, and what bare hands can do has no instrument.
     *
     * @param file The action's file.
     * @param given What it says about it.
     * @param self Whether characters can do it to themselves.
     * @param instrument What it takes, or null.
     * @return The part of each.
     */
    private SortedMap<String, String> said(
            @NonNull PackFile file,
            @NonNull Map<String, Object> given,
            @NonNull ActionKind.Self self,
            Selector instrument) {
        final SortedMap<String, String> out = new TreeMap<>();
        if (self != ActionKind.Self.ONLY) {
            out.put(Rules.PATIENT, Language.OBJECT);
        }
        if (instrument != null) {
            out.put(Rules.INSTRUMENT, Language.TOOL);
        }
        given.forEach((role, part) -> out.put(role, String.valueOf(part)));
        final boolean isGood =
                Set.of(Rules.PATIENT, Rules.INSTRUMENT).containsAll(out.keySet())
                        && ActionKind.PARTS.containsAll(out.values())
                        && Set.copyOf(out.values()).size() == out.size();
        if (!isGood) {
            problems.add(
                    file,
                    KEY_SAID,
                    ProblemKind.ACTION_SAID,
                    out,
                    String.join(", ", new TreeSet<>(ActionKind.PARTS)));
        }
        return out;
    }

    private ActionKind.Self self(@NonNull PackFile file, String given) {
        if (given == null) {
            return ActionKind.Self.NEVER;
        }
        if (!SELF_ONLY.equals(given) && !SELF_ALSO.equals(given)) {
            problems.add(file, KEY_SELF, ProblemKind.ACTION_SELF);
        }
        return SELF_ONLY.equals(given) ? ActionKind.Self.ONLY : ActionKind.Self.ALSO;
    }

    private ActionKind.Takes takes(@NonNull PackFile file, @NonNull Map<String, Object> given) {
        if (given.isEmpty()) {
            return null;
        }
        final Formula rounds =
                formula(file, KEY_TAKES + "." + KEY_ROUNDS, given.get(KEY_ROUNDS), ROLES, Set.of());
        final String say = (String) given.get(KEY_SAY);
        return rounds == null
                ? null
                : new ActionKind.Takes(rounds, say == null ? null : message(file, say));
    }

    private static boolean movesInstrument(@NonNull Outcome outcome) {
        return outcome.effects().stream()
                .anyMatch(
                        effect ->
                                effect instanceof Effect.Move move
                                        && Rules.INSTRUMENT.equals(move.what()));
    }

    /**
     * The ID of a message.
     *
     * @param file The file that says it.
     * @param say What it says. Without a pack, it is the file's own.
     * @return The ID.
     */
    private static String message(@NonNull PackFile file, @NonNull String say) {
        return say.indexOf(':') >= 0 ? say : file.pack() + ":" + say;
    }

    private void checkDegree(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String degree,
            @NonNull Check check) {
        final List<String> known = check.degrees().stream().map(Check.Degree::name).toList();
        if (!known.contains(degree)) {
            problems.add(
                    file,
                    field,
                    ProblemKind.DEGREE_UNKNOWN,
                    check.id(),
                    degree,
                    String.join(", ", known));
        }
    }

    /**
     * Read the rules.
     *
     * @return The good ones, those of packs that load later last.
     */
    private List<Rule> readRules() {
        final Map<String, Map<String, Object>> files = new LinkedHashMap<>();
        final SortedMap<String, PackFile> listed = PackFiles.list(packs, RULES_FOLDER, problems);
        listed.forEach(
                (id, file) -> {
                    final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
                    files.put(id, root);
                    root.keySet().forEach(name -> ruleIds.add(id + "/" + name));
                });
        final List<Rule> out = new ArrayList<>();
        files.forEach(
                (id, root) ->
                        root.forEach(
                                (name, raw) -> {
                                    final Rule rule = readRule(id, listed.get(id), name, raw);
                                    if (rule != null) {
                                        out.add(rule);
                                    }
                                }));
        final List<String> order = packs.packs().stream().map(PackManifest::id).toList();
        out.sort(
                Comparator.comparingInt((Rule rule) -> order.indexOf(rule.file().pack()))
                        .thenComparing(Rule::id));
        return out;
    }

    private Rule readRule(
            @NonNull String fileId, @NonNull PackFile file, @NonNull String name, Object raw) {
        if (!(raw instanceof Map<?, ?>) || !name.matches(NAME_FORMAT)) {
            problems.add(file, name, ProblemKind.RULE_NOT_FIELDS);
            return null;
        }
        final String prefix = name + ".";
        final Schema.Values values = PackYaml.values(file, prefix, fields(raw), RULE, problems);
        if (!values.errors().isEmpty()) {
            return null;
        }
        final int before = problems.errors().size();
        final Trigger trigger = trigger(file, prefix + KEY_ON, values.get(KEY_ON));
        final Map<String, Object> when = fields(values.get(KEY_WHEN));
        final Set<String> locals = locals(trigger);
        final String within = prefix + KEY_WHEN + ".";
        final Formula test =
                when.containsKey(KEY_TEST)
                        ? formula(file, within + KEY_TEST, when.get(KEY_TEST), ROLES, locals)
                        : null;
        final List<String> over = new ArrayList<>();
        for (String other : list(values.get(KEY_OVER))) {
            final String full = other.indexOf(':') < 0 ? fileId + "/" + other : other;
            if (reader.getReferences()
                    .check(file, prefix + KEY_OVER, full, ruleIds, RULES_FOLDER)) {
                over.add(full);
            }
        }
        final Selector patient = selector(file, within + Rules.PATIENT, when.get(Rules.PATIENT));
        final Selector actor = selector(file, within + Rules.ACTOR, when.get(Rules.ACTOR));
        final Selector instrument =
                selector(file, within + Rules.INSTRUMENT, when.get(Rules.INSTRUMENT));
        final Outcome outcome = outcome(file, prefix, values.given(), locals);
        return problems.errors().size() == before
                ? new Rule(
                        fileId + "/" + name,
                        file,
                        trigger,
                        patient,
                        actor,
                        instrument,
                        test,
                        over,
                        outcome)
                : null;
    }

    /**
     * The names that mean something because of what sets a rule off.
     *
     * @param trigger What does, or null.
     * @return The names.
     */
    private static Set<String> locals(Trigger trigger) {
        if (trigger == null) {
            return Set.of();
        }
        return switch (trigger.kind()) {
            case APPLIED -> Set.of(trigger.what());
            case EACH_ROUND -> Set.of(Rules.ROUNDS);
            default -> Set.of();
        };
    }

    /**
     * Read what sets a rule off.
     *
     * @param file The rule's file.
     * @param field The field it is in.
     * @param given What the file says.
     * @return What it is, or null if it isn't good, which is noted.
     */
    private Trigger trigger(@NonNull PackFile file, @NonNull String field, Object given) {
        if (given instanceof String what) {
            if (!what.matches(NAME_FORMAT)) {
                problems.add(file, field, ProblemKind.TRIGGER_BAD);
                return null;
            }
            return new Trigger(Trigger.Kind.APPLIED, what);
        }
        final Map<String, Object> fields = fields(given);
        if (fields.size() != 1) {
            problems.add(file, field, ProblemKind.TRIGGER_BAD);
            return null;
        }
        if (fields.containsKey(KEY_LOWERED)) {
            final String pool = String.valueOf(fields.get(KEY_LOWERED));
            return isPool(file, field + "." + KEY_LOWERED, pool)
                    ? new Trigger(Trigger.Kind.LOWERED, pool)
                    : null;
        }
        final String key = fields.keySet().iterator().next();
        final State state = reader.state(file, field + "." + key, String.valueOf(fields.get(key)));
        final Trigger.Kind kind =
                switch (key) {
                    case KEY_EACH_ROUND -> Trigger.Kind.EACH_ROUND;
                    case KEY_ENTERED -> Trigger.Kind.ENTERED;
                    default -> Trigger.Kind.BECOMES;
                };
        return state == null ? null : new Trigger(kind, state.toString());
    }

    private boolean isPool(@NonNull PackFile file, @NonNull String field, @NonNull String name) {
        if (pools.contains(name)) {
            return true;
        }
        problems.add(
                file, field, ProblemKind.POOL_UNKNOWN, name, References.suggestion(name, pools));
        return false;
    }

    /**
     * Read which things something is about.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param raw What the file says, or null for anything.
     * @return Which things. What isn't good is noted and left out.
     */
    private Selector selector(@NonNull PackFile file, @NonNull String field, Object raw) {
        if (raw == null) {
            return Selector.ANY;
        }
        final Map<String, Object> given = fields(raw);
        String is = (String) given.get(KEY_IS);
        if (is != null) {
            reader.getReferences()
                    .check(
                            file,
                            field + "." + KEY_IS,
                            is,
                            reader.blueprintIds(),
                            DefinitionReader.BLUEPRINTS_FOLDER);
        }
        final String thing = (String) given.get(KEY_THING);
        if (thing != null) {
            final String kind = kindOf(thing);
            if (kind == null) {
                problems.add(file, field + "." + KEY_THING, ProblemKind.RULE_THING, thing);
            } else if (is == null) {
                is = kind;
            }
        }
        final List<State> states = new ArrayList<>();
        for (String text : list(given.get(KEY_STATE))) {
            final State state = reader.state(file, field + "." + KEY_STATE, text);
            if (state != null) {
                states.add(state);
            }
        }
        final String product = (String) given.get(KEY_HAS_PRODUCT);
        if (product != null) {
            checkProduct(file, field + "." + KEY_HAS_PRODUCT, product);
        }
        return new Selector(
                thing,
                is,
                reader.knownTags(file, field + "." + KEY_TAG, list(given.get(KEY_TAG))),
                states,
                product,
                given.get(KEY_OPENING) == Boolean.TRUE);
    }

    /**
     * The kind of a thing on a map.
     *
     * @param thing The map's ID, a slash and the thing's.
     * @return The ID of its blueprint, or null if there is no such thing.
     */
    private String kindOf(@NonNull String thing) {
        final int slash = thing.lastIndexOf('/');
        final GameMap map = slash < 0 ? null : maps.get(thing.substring(0, slash));
        final MapThing found = map == null ? null : map.things().get(thing.substring(slash + 1));
        return found == null ? null : found.blueprint();
    }

    private void checkProduct(
            @NonNull PackFile file, @NonNull String field, @NonNull String product) {
        final SortedSet<String> known = new TreeSet<>();
        for (String name : definitions.materials().getNames()) {
            known.addAll(definitions.materials().find(name).orElseThrow().products().keySet());
        }
        if (!known.contains(product)) {
            problems.add(
                    file,
                    field,
                    ProblemKind.PRODUCT_UNKNOWN,
                    product,
                    References.suggestion(product, known));
        }
    }

    /**
     * Check what an effect makes.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param what A product or the ID of a blueprint.
     */
    private void checkMade(@NonNull PackFile file, @NonNull String field, @NonNull String what) {
        if (what.indexOf(':') < 0) {
            checkProduct(file, field, what);
        } else if (reader.getReferences()
                .check(
                        file,
                        field,
                        what,
                        reader.blueprintIds(),
                        DefinitionReader.BLUEPRINTS_FOLDER)) {
            final Blueprint made = definitions.blueprints().get(what);
            if (made != null && !made.canBeMade()) {
                problems.add(file, field, ProblemKind.PRODUCT_NOT_MADE, what);
            }
        }
    }

    /**
     * Read what follows from something.
     *
     * @param file The file it is in.
     * @param prefix What goes before the names of its fields in messages.
     * @param given The fields, once a schema has gone over them.
     * @param locals The names its formulas can use that aren't anybody's.
     * @return What follows. What isn't good is noted and left out.
     */
    private Outcome outcome(
            @NonNull PackFile file,
            @NonNull String prefix,
            @NonNull Map<String, Object> given,
            @NonNull Collection<String> locals) {
        final Object raw = given.get(KEY_DO);
        final List<Effect> effects = new ArrayList<>();
        final List<?> several = raw instanceof List<?> found ? found : List.of(fields(raw));
        if (raw != null) {
            for (int i = 0; i < several.size(); ++i) {
                final String field =
                        prefix + KEY_DO + (raw instanceof List<?> ? "[" + i + "]" : "");
                effects.addAll(effects(file, field, fields(several.get(i)), locals));
            }
        }
        final String say = (String) given.get(KEY_SAY);
        return new Outcome(effects, say == null ? null : message(file, say));
    }

    private List<Effect> effects(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull Map<String, Object> given,
            @NonNull Collection<String> locals) {
        if (given.containsKey(KEY_TO)) {
            final Map<String, Object> rest = new LinkedHashMap<>(given);
            final List<String> targets = list(rest.remove(KEY_TO));
            for (String target : targets) {
                if (!TARGETS.contains(target) && Relation.of(target).isEmpty()) {
                    problems.add(file, field + "." + KEY_TO, ProblemKind.EFFECT_TO, target);
                }
            }
            return effects(file, field, rest, locals).stream()
                    .map(effect -> (Effect) new Effect.To(targets, effect))
                    .toList();
        }
        if (given.size() != 1) {
            problems.add(file, field, ProblemKind.EFFECT_ONE);
            return List.of();
        }
        final String key = given.keySet().iterator().next();
        final Object value = given.get(key);
        final String within = field + "." + key;
        final List<Effect> out = new ArrayList<>();
        switch (key) {
            case KEY_SET_STATE -> {
                final State state = reader.state(file, within, String.valueOf(value));
                if (state != null) {
                    out.add(new Effect.SetState(state));
                }
            }
            case KEY_RESTART -> {
                final State state = reader.state(file, within, String.valueOf(value));
                if (state != null) {
                    out.add(new Effect.Restart(state));
                }
            }
            case KEY_LOWER, KEY_RAISE ->
                    fields(value)
                            .forEach(
                                    (pool, by) -> {
                                        final String at = within + "." + pool;
                                        final Formula much = formula(file, at, by, ROLES, locals);
                                        if (isPool(file, at, pool) && much != null) {
                                            out.add(
                                                    KEY_RAISE.equals(key)
                                                            ? new Effect.Raise(pool, much)
                                                            : new Effect.Lower(pool, much));
                                        }
                                    });
            case KEY_APPLY ->
                    fields(value)
                            .forEach(
                                    (what, amount) -> {
                                        final String at = within + "." + what;
                                        final Formula much =
                                                formula(file, at, amount, ROLES, locals);
                                        if (!what.matches(NAME_FORMAT)) {
                                            problems.add(file, at, ProblemKind.TRIGGER_BAD);
                                        } else if (much != null) {
                                            out.add(new Effect.Apply(what, much));
                                        }
                                    });
            case KEY_REPLACE -> {
                final String with = String.valueOf(fields(value).get(KEY_WITH));
                checkMade(file, within + "." + KEY_WITH, with);
                final List<String> keep = list(fields(value).get(KEY_KEEP));
                for (String group : keep) {
                    if (!definitions.states().containsKey(group)) {
                        problems.add(
                                file,
                                within + "." + KEY_KEEP,
                                ProblemKind.STATES_UNKNOWN,
                                group,
                                References.suggestion(group, definitions.states().keySet()));
                    }
                }
                final Formula count = count(file, within, fields(value), locals);
                if (count != null) {
                    out.add(new Effect.Replace(with, count, keep));
                }
            }
            case KEY_SPAWN -> {
                final String what = String.valueOf(fields(value).get(KEY_WHAT));
                checkMade(file, within + "." + KEY_WHAT, what);
                final Formula count = count(file, within, fields(value), locals);
                if (count != null) {
                    out.add(new Effect.Spawn(what, count));
                }
            }
            case KEY_MOVE -> {
                final Effect.Move move = move(fields(value));
                if (move == null) {
                    problems.add(file, within, ProblemKind.MOVE_BAD);
                } else {
                    out.add(move);
                }
            }
            case KEY_DESTROY -> out.add(new Effect.Destroy());
            default -> out.add(new Effect.Stop());
        }
        return out;
    }

    /**
     * Read where something moves.
     *
     * @param given What the file says.
     * @return The effect, or null if it makes no sense.
     */
    private static Effect.Move move(@NonNull Map<String, Object> given) {
        if (given.size() != 1) {
            return null;
        }
        final String what = given.keySet().iterator().next();
        final Object to = given.get(what);
        if (!Rules.PATIENT.equals(what) && !Rules.INSTRUMENT.equals(what)) {
            return null;
        }
        if (FLOOR.equals(to)) {
            return new Effect.Move(what, null, null);
        }
        if (fields(to).size() != 1) {
            return null;
        }
        final Map.Entry<String, Object> on = fields(to).entrySet().iterator().next();
        final String holder = String.valueOf(on.getValue());
        return ROLES.contains(holder) && !holder.equals(what)
                ? Relation.of(on.getKey())
                        .map(relation -> new Effect.Move(what, relation, holder))
                        .orElse(null)
                : null;
    }

    private Formula count(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull Map<String, Object> given,
            @NonNull Collection<String> locals) {
        return formula(
                file, field + "." + KEY_COUNT, given.getOrDefault(KEY_COUNT, 1), ROLES, locals);
    }
}
