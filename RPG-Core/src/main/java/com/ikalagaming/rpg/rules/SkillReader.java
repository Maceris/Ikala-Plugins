package com.ikalagaming.rpg.rules;

import static com.ikalagaming.rpg.rules.StatReader.formula;
import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.Collection;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads which skills there are. Each one is three stats: how good someone is at it, how much they
 * have learned, and how well they do without trying. So anything that can ask for a stat can ask
 * for a skill, and any kind of creature can say what its own is.
 */
@RequiredArgsConstructor
final class SkillReader {

    /** The file with the skills. */
    static final String FILE = "skills.yml";

    private static final String KEY_CHECK = "check";
    private static final String KEY_BONUS = "bonus";
    private static final String KEY_PASSIVE = "passive";
    private static final String KEY_SKILLS = "skills";
    private static final String KEY_USES = "uses";

    /** In the bonus, the stat that a skill goes by. */
    private static final String ABILITY = "ability";

    /** In the bonus, how much someone has learned about it. */
    private static final String TRAINING = "trained";

    private static final Schema SCHEMA =
            Schema.of(
                    "the skills",
                    Field.text(KEY_CHECK, null, "How each is rolled"),
                    formula(KEY_BONUS, "How good someone is at one"),
                    formula(KEY_PASSIVE, "How well they do without trying"),
                    Field.map(
                            KEY_SKILLS,
                            Field.object(
                                    "skill",
                                    Schema.of(
                                            "a skill",
                                            Field.text(KEY_USES, null, "The stat it goes by")
                                                    .asRequired()),
                                    "One"),
                            "The skills"));

    private final PackSet packs;
    private final Problems problems;

    /** The stats the skills go by. */
    private final SortedMap<String, String> uses = new TreeMap<>();

    /** The files the skills are in. */
    private final Map<String, PackFile> files = new TreeMap<>();

    /** What the files say about all of them. A pack that loads later can replace each. */
    private final Map<String, Object> shared = new TreeMap<>();

    /** The files that say so. */
    private final Map<String, PackFile> sharedFiles = new TreeMap<>();

    /**
     * Something to be read as a stat.
     *
     * @param file The file it comes from.
     * @param field The field it comes from.
     * @param given What it is.
     */
    record Given(@NonNull PackFile file, @NonNull String field, @NonNull Object given) {}

    /**
     * Read the files.
     *
     * @param stats The stats there are, by name.
     * @return The stats that come from skills, by name.
     */
    Map<String, Given> read(@NonNull Map<String, ?> stats) {
        for (PackFile file : packs.files(FILE)) {
            final Schema.Values values = PackYaml.read(file, SCHEMA, problems).orElse(null);
            if (values == null || !values.errors().isEmpty()) {
                continue;
            }
            for (String key : new String[] {KEY_CHECK, KEY_BONUS, KEY_PASSIVE}) {
                if (values.given().get(key) != null) {
                    shared.put(key, values.given().get(key));
                    sharedFiles.put(key, file);
                }
            }
            fields(values.given().get(KEY_SKILLS))
                    .forEach(
                            (name, given) ->
                                    add(
                                            file,
                                            name,
                                            String.valueOf(fields(given).get(KEY_USES)),
                                            stats));
        }
        final Map<String, Given> out = new TreeMap<>();
        if (uses.isEmpty()) {
            return out;
        }
        for (String key : new String[] {KEY_CHECK, KEY_BONUS, KEY_PASSIVE}) {
            if (!shared.containsKey(key)) {
                problems.add(files.values().iterator().next(), key, ProblemKind.SKILLS_LACK, key);
                uses.clear();
                return out;
            }
        }
        uses.forEach(
                (name, stat) -> {
                    out.put(
                            Skills.TRAINED + name,
                            new Given(files.get(name), KEY_SKILLS + "." + name, 0));
                    out.put(
                            name,
                            shared(
                                    KEY_BONUS,
                                    Map.of(ABILITY, stat, TRAINING, Skills.TRAINED + name)));
                    out.put(Skills.PASSIVE + name, shared(KEY_PASSIVE, Map.of(Skills.BONUS, name)));
                });
        return out;
    }

    private void add(
            @NonNull PackFile file,
            @NonNull String name,
            @NonNull String stat,
            @NonNull Map<String, ?> stats) {
        final String field = KEY_SKILLS + "." + name;
        if (stats.containsKey(name)) {
            problems.add(file, field, ProblemKind.SKILL_IS_STAT, name);
        } else if (!stats.containsKey(stat)) {
            problems.add(
                    file,
                    field + "." + KEY_USES,
                    ProblemKind.STAT_UNKNOWN,
                    stat,
                    References.suggestion(stat, stats.keySet()));
        } else {
            uses.put(name, stat);
            files.put(name, file);
        }
    }

    /**
     * What all skills share, for one of them.
     *
     * @param key What.
     * @param names The stats that the names in it stand for.
     * @return It.
     */
    private Given shared(@NonNull String key, @NonNull Map<String, String> names) {
        String text = StatReader.text(shared.get(key));
        for (Map.Entry<String, String> one : names.entrySet()) {
            text =
                    Pattern.compile("(?<![\\w.:!])" + one.getKey() + "(?![\\w.:!])")
                            .matcher(text)
                            .replaceAll(
                                    Matcher.quoteReplacement(Rules.SELF + "." + one.getValue()));
        }
        return new Given(sharedFiles.get(key), key, text);
    }

    /**
     * What there is once the checks are read.
     *
     * @param checks The IDs of all checks, even bad ones.
     * @param good The good ones.
     * @param reader Looks up what files mean.
     * @return The skills, or null if there are none or their check is no good, which is noted.
     */
    Skills skills(
            @NonNull Collection<String> checks,
            @NonNull Map<String, Check> good,
            @NonNull DefinitionReader reader) {
        if (uses.isEmpty()) {
            return null;
        }
        final String id = String.valueOf(shared.get(KEY_CHECK));
        final PackFile file = sharedFiles.get(KEY_CHECK);
        if (!reader.getReferences().check(file, KEY_CHECK, id, checks, RuleReader.CHECKS_FOLDER)) {
            return null;
        }
        final Check check = good.get(id);
        if (check == null) {
            return null;
        }
        if (!check.isOnlyNumbers()) {
            problems.add(file, KEY_CHECK, ProblemKind.SKILLS_CHECK, id);
            return null;
        }
        return new Skills(check, uses);
    }
}
