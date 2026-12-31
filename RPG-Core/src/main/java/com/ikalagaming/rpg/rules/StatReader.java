package com.ikalagaming.rpg.rules;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.content.Material;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.Getter;
import lombok.NonNull;

import java.math.BigDecimal;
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
 * Reads the numbers things have from packs, and the formulas that use them. Whatever is wrong is
 * noted and left out.
 */
final class StatReader {

    /** In what conversations and quests ask, everyone who plays together. */
    private static final String PARTY = "party";

    /** In what conversations and quests ask, nobody in particular. */
    private static final String WORLD = "world";

    private static final String KEY_UP_TO = "up_to";
    private static final String KEY_POOL = "pool";
    private static final String KEY_USUAL = "usual";

    /** What stats, and whatever is applied to things, can be called. */
    static final String NAME_FORMAT = "[a-z][a-z0-9_]{0,63}";

    /** A stat that is more than a formula. */
    private static final Schema STAT =
            Schema.of(
                    "a stat",
                    Field.flag(KEY_POOL, false, "Whether it goes down and up, like hit points"),
                    formula(KEY_USUAL, "What it is for things that don't say").asRequired());

    /** The packs. */
    private final PackSet packs;

    /** What there is. */
    private final Definitions definitions;

    /** What read the definitions. */
    private final DefinitionReader reader;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /**
     * Reads what people can be good at.
     *
     * @return It.
     */
    @Getter private final SkillReader skills;

    /** The numbers formulas can ask for. */
    private final SortedSet<String> numbers = new TreeSet<>(Rules.MEASURES);

    /** Every stat a file names, even bad ones. */
    private final SortedSet<String> statNames = new TreeSet<>();

    /** Every pool a file names, even bad ones. */
    private final SortedSet<String> pools = new TreeSet<>();

    /**
     * The stats read so far.
     *
     * @return The good ones by name.
     */
    @Getter private final SortedMap<String, Stat> stats = new TreeMap<>();

    /**
     * Create one.
     *
     * @param packs The packs.
     * @param definitions What there is.
     * @param reader What read the definitions.
     * @param problems Told about whatever is wrong.
     */
    StatReader(
            @NonNull PackSet packs,
            @NonNull Definitions definitions,
            @NonNull DefinitionReader reader,
            @NonNull Problems problems) {
        this.packs = packs;
        this.definitions = definitions;
        this.reader = reader;
        this.problems = problems;
        skills = new SkillReader(packs, problems);
    }

    /**
     * A formula or a plain number.
     *
     * @param key The key.
     * @param description What it is.
     * @return The field.
     */
    static Field formula(@NonNull String key, @NonNull String description) {
        return Field.union(
                key,
                description,
                Field.number("number", 0, -Units.BIGGEST_NUMBER, Units.BIGGEST_NUMBER, "It"),
                Field.text("formula", null, "How to work it out"));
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
     * The numbers that go down and up again.
     *
     * @return Their names.
     */
    Set<String> pools() {
        return Collections.unmodifiableSet(pools);
    }

    /**
     * Read how big things can be.
     *
     * @return The sizes, the smallest first.
     */
    List<SizeClass> readSizes() {
        final List<PackFile> files = packs.files(RuleReader.SIZES_FILE);
        if (files.isEmpty()) {
            return List.of();
        }
        // The last pack's replaces those before it
        final PackFile file = files.getLast();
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
    void readStats() {
        final Map<String, PackFile> files = new HashMap<>();
        final Map<String, Object> given = new LinkedHashMap<>();
        for (PackFile file : packs.files(RuleReader.STATS_FILE)) {
            PackYaml.read(file, problems)
                    .orElse(Map.of())
                    .forEach(
                            (name, value) -> {
                                files.put(name, file);
                                given.put(name, value);
                            });
        }
        final Map<String, SkillReader.Given> fromSkills = skills.read(given);
        fromSkills.forEach(
                (name, one) -> {
                    files.put(name, one.file());
                    given.put(name, one.given());
                });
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
        final Set<String> bad = new HashSet<>();
        for (String name : statNames) {
            final SkillReader.Given skill = fromSkills.get(name);
            if (skill == null) {
                readStat(files.get(name), name, name, given.get(name));
            } else if (!bad.contains(skill.field())
                    && !readStat(skill.file(), skill.field(), name, skill.given())) {
                // All of them share it, and it is enough to hear about that once
                bad.add(skill.field());
            }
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
     * @param at The field it is in.
     * @param name What it is called.
     * @param given What the file says.
     * @return Whether it is good.
     */
    private boolean readStat(
            @NonNull PackFile file, @NonNull String at, @NonNull String name, Object given) {
        boolean pool = false;
        String field = at;
        Object usual = given;
        if (given instanceof Map<?, ?>) {
            final Schema.Values values =
                    PackYaml.values(file, name + ".", fields(given), STAT, problems);
            if (!values.errors().isEmpty()) {
                return false;
            }
            pool = values.flag(KEY_POOL);
            field = name + "." + KEY_USUAL;
            usual = values.get(KEY_USUAL);
        }
        final Formula formula = formula(file, field, usual, Set.of(Rules.SELF), Set.of());
        if (formula != null) {
            stats.put(name, new Stat(name, pool, formula));
        }
        return formula != null;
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

    /** What a formula can ask besides what every one can. */
    enum Asking {
        /** Nothing. */
        NOTHING,
        /** What people think of each other. */
        ATTITUDES,
        /** That, and what only conversations and quests can. */
        STORIES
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
        return formula(file, field, given, roles, locals, Asking.NOTHING);
    }

    /**
     * Read a formula.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param given What the file says.
     * @param roles Whose numbers it can use.
     * @param locals The names it can use that aren't anybody's.
     * @param asking What it can ask besides that. Whether there is what it asks about isn't
     *     checked.
     * @return The formula, or null if it is no good, which is noted.
     */
    Formula formula(
            @NonNull PackFile file,
            @NonNull String field,
            Object given,
            @NonNull Set<String> roles,
            @NonNull Collection<String> locals,
            @NonNull Asking asking) {
        final Formula out;
        try {
            final String text = text(given);
            out =
                    switch (asking) {
                        case NOTHING -> Formula.parse(text);
                        case ATTITUDES -> Formula.parseAboutPeople(text);
                        case STORIES -> Formula.parse(text, file.pack());
                    };
        } catch (IllegalArgumentException e) {
            problems.add(file, field, ProblemKind.FORMULA_BAD, given, e.getMessage());
            return null;
        }
        final SortedSet<String> known = new TreeSet<>(locals);
        for (String role : roles) {
            numbers.forEach(number -> known.add(role + "." + number));
            if (!Rules.SELF.equals(role)) {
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
        final Set<String> askable = new TreeSet<>(present);
        askable.addAll(Set.of(PARTY, WORLD));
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
        for (Formula.Question use : out.questions()) {
            if (use.asked() == Formula.Asked.ATTITUDE) {
                good &=
                        isRole(file, field, use.who(), roles)
                                && isRole(file, field, use.what(), roles);
            } else {
                good &= use.who() == null || isRole(file, field, use.who(), askable);
            }
        }
        for (Formula.TagUse use : out.tags()) {
            good &= isRole(file, field, use.role(), roles);
            good &= !reader.knownTags(file, field, List.of(use.tag())).isEmpty();
        }
        return good ? out : null;
    }

    /**
     * A formula as text.
     *
     * @param given What a file says, a text or a number.
     * @return The text.
     */
    static String text(Object given) {
        return given instanceof Number number
                ? BigDecimal.valueOf(number.doubleValue()).toPlainString()
                : String.valueOf(given);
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
    SortedMap<String, Map<String, Formula>> readProperties() {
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

    boolean isPool(@NonNull PackFile file, @NonNull String field, @NonNull String name) {
        if (pools.contains(name)) {
            return true;
        }
        problems.add(
                file, field, ProblemKind.POOL_UNKNOWN, name, References.suggestion(name, pools));
        return false;
    }
}
