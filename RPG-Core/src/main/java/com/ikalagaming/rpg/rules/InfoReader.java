package com.ikalagaming.rpg.rules;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/** Reads what there is to tell about things from packs. Whatever is wrong is noted and left out. */
@RequiredArgsConstructor
final class InfoReader {

    private static final String KEY_ITEMS = "items";
    private static final String KEY_LISTED = "listed";
    private static final String KEY_TEXTS = "texts";
    private static final String KEY_FACTS = "facts";
    private static final String KEY_NEEDED = "needed";
    private static final String KEY_REMARKS = "remarks";
    private static final String KEY_STYLE = "style";
    private static final String KEY_PLACE = "place";
    private static final String KEY_IF = "if";
    private static final String KEY_NUMBERS = "numbers";
    private static final String KEY_NUMBER = "number";
    private static final String KEY_UNITS = "units";
    private static final String KEY_TAG = "tag";
    private static final String KEY_OTHERWISE = "otherwise";
    private static final String KEY_HEALTH = "health";
    private static final String KEY_DANGERS = "dangers";
    private static final String KEY_POOL = "pool";
    private static final String KEY_MONEY = "money";
    private static final String KEY_COLORS = "colors";

    /** What starts a color. */
    private static final String COLOR = "#";

    /** What a color is written in. */
    private static final int HEX = 16;

    /** How many digits of a color say what it is. More say how solid. */
    private static final int DIGITS = 6;

    private static final Schema NUMBER =
            Schema.of(
                    "a number",
                    Field.text(KEY_NUMBER, null, "The stat").asRequired(),
                    Field.map(
                                    KEY_UNITS,
                                    Field.number(
                                            "size",
                                            1,
                                            0.001,
                                            Units.BIGGEST_NUMBER,
                                            "How much one is"),
                                    "The units it is told in, such as coins")
                            .asRequired());

    private static final Schema SCHEMA =
            Schema.of(
                    "what there is to tell",
                    Field.text(KEY_ITEMS, null, "What is true of items and nothing else"),
                    Field.text(KEY_LISTED, null, "What is true of what looking around names"),
                    Field.map(
                            KEY_TEXTS,
                            Field.object(
                                    "text",
                                    Schema.of(
                                            "a kind of text",
                                            Field.flag(KEY_NEEDED, false, "All items have it"),
                                            Field.flag(KEY_REMARKS, false, "States are told"),
                                            choice(KEY_STYLE, Info.Style.values(), "Its look")),
                                    "One kind"),
                            "The kinds of texts about things"),
                    Field.map(
                            KEY_FACTS,
                            Field.object(
                                    "fact",
                                    Schema.of(
                                            "a fact",
                                            choice(KEY_PLACE, Info.Place.values(), "Where it is"),
                                            Field.text(KEY_IF, null, "What has to be true"),
                                            Field.map(
                                                    KEY_NUMBERS,
                                                    Field.union(
                                                            KEY_NUMBER,
                                                            "What it is",
                                                            Field.text("stat", null, "The stat"),
                                                            Field.object(
                                                                    "units", NUMBER, "With units")),
                                                    "Its numbers"),
                                            Field.text(KEY_TAG, null, "One for each under this"),
                                            Field.text(KEY_OTHERWISE, null, "The usual tag")),
                                    "One fact"),
                            "What the rules say about things"),
                    Field.object(
                            KEY_HEALTH,
                            Schema.of(
                                    "what tells how well a thing is",
                                    Field.text(KEY_POOL, null, "The pool").asRequired(),
                                    Field.text(EffectReader.KEY_SAY, null, "For losing some")
                                            .asRequired(),
                                    Field.map(
                                            KEY_COLORS,
                                            Field.color("color", null, "The color"),
                                            "Colors by what took it")),
                            "What everyone can see of everything"),
                    Field.textList(
                            KEY_DANGERS, null, "The states of what it is better to stay away from"),
                    Field.object(KEY_MONEY, NUMBER, "What someone has to spend at first"));

    /** The packs. */
    private final PackSet packs;

    /** What read the tags. */
    private final DefinitionReader definitions;

    /** What read the stats. */
    private final StatReader rules;

    /** Told about whatever is wrong. */
    private final Problems problems;

    private Formula items;
    private Formula listed;
    private Info.Health health;
    private Info.Number money;
    private final Set<State> dangers = new HashSet<>();
    private final SequencedMap<String, Info.TextKind> texts = new LinkedHashMap<>();
    private final SequencedMap<String, Info.FactKind> facts = new LinkedHashMap<>();

    private static <E extends Enum<E>> Field choice(
            @NonNull String key, @NonNull E[] of, @NonNull String description) {
        final String[] names =
                Arrays.stream(of)
                        .map(one -> one.name().toLowerCase(Locale.ROOT))
                        .toArray(String[]::new);
        return Field.choice(key, names[0], description, names);
    }

    private static <E extends Enum<E>> E chosen(
            @NonNull E[] of, @NonNull Map<?, ?> given, @NonNull String key) {
        return Arrays.stream(of)
                .filter(one -> one.name().equalsIgnoreCase(String.valueOf(given.get(key))))
                .findFirst()
                .orElse(of[0]);
    }

    /**
     * Read all of it. A pack that loads later can add to it, or replace an entry.
     *
     * @return What is good.
     */
    Info read() {
        for (PackFile file : packs.files(RuleReader.INFO_FILE)) {
            PackYaml.read(file, SCHEMA, problems).ifPresent(values -> read(file, values));
        }
        return new Info(items, listed, texts, facts, health, dangers, money);
    }

    private void read(@NonNull PackFile file, @NonNull Schema.Values values) {
        if (values.text(KEY_ITEMS) != null) {
            items = formula(file, KEY_ITEMS, values.text(KEY_ITEMS));
        }
        if (values.text(KEY_LISTED) != null) {
            listed = formula(file, KEY_LISTED, values.text(KEY_LISTED));
        }
        fields(values.get(KEY_TEXTS))
                .forEach(
                        (key, given) -> {
                            final String id = String.valueOf(key);
                            final Map<String, Object> text = fields(given);
                            texts.put(
                                    id,
                                    new Info.TextKind(
                                            id,
                                            text.get(KEY_NEEDED) == Boolean.TRUE,
                                            text.get(KEY_REMARKS) == Boolean.TRUE,
                                            chosen(Info.Style.values(), text, KEY_STYLE)));
                        });
        if (values.get(KEY_DANGERS) instanceof List<?> given) {
            given.stream()
                    .map(text -> definitions.state(file, KEY_DANGERS, String.valueOf(text)))
                    .filter(Objects::nonNull)
                    .forEach(dangers::add);
        }
        if (values.get(KEY_HEALTH) != null) {
            readHealth(file, fields(values.get(KEY_HEALTH)));
        }
        if (values.get(KEY_MONEY) != null) {
            final Info.Number read = number(file, KEY_MONEY, values.get(KEY_MONEY));
            if (read != null && read.units().lastEntry().getValue() != Units.THOUSAND) {
                problems.add(file, KEY_MONEY + "." + KEY_UNITS, ProblemKind.MONEY_COINS);
            } else if (read != null) {
                money = read;
            }
        }
        fields(values.get(KEY_FACTS))
                .forEach((id, given) -> readFact(file, String.valueOf(id), fields(given)));
    }

    private void readHealth(@NonNull PackFile file, @NonNull Map<String, Object> given) {
        final String pool = String.valueOf(given.get(KEY_POOL));
        if (!rules.pools().contains(pool)) {
            problems.add(
                    file,
                    KEY_HEALTH + "." + KEY_POOL,
                    ProblemKind.FORMULA_NAME,
                    pool,
                    References.suggestion(pool, rules.pools()));
            return;
        }
        final SortedMap<String, Integer> colors = new TreeMap<>();
        fields(given.get(KEY_COLORS))
                .forEach(
                        (what, color) ->
                                colors.put(
                                        what,
                                        Integer.parseInt(
                                                String.valueOf(color)
                                                        .substring(
                                                                COLOR.length(),
                                                                COLOR.length() + DIGITS),
                                                HEX)));
        health =
                new Info.Health(
                        pool,
                        PackIds.within(
                                file.pack(), String.valueOf(given.get(EffectReader.KEY_SAY))),
                        colors);
    }

    private Formula formula(@NonNull PackFile file, @NonNull String field, @NonNull Object text) {
        return rules.formula(file, field, text, Set.of(Rules.SELF), List.of());
    }

    private void readFact(@NonNull PackFile file, @NonNull String id, @NonNull Map<?, ?> given) {
        final String prefix = KEY_FACTS + "." + id + ".";
        Formula test = null;
        if (given.get(KEY_IF) != null) {
            test = formula(file, prefix + KEY_IF, given.get(KEY_IF));
            if (test == null) {
                return;
            }
        }
        for (String key : List.of(KEY_TAG, KEY_OTHERWISE)) {
            if (given.get(key) instanceof String tag
                    && definitions.knownTags(file, prefix + key, List.of(tag)).isEmpty()) {
                return;
            }
        }
        final SortedMap<String, Info.Number> numbers = new TreeMap<>();
        for (Map.Entry<?, ?> entry : fields(given.get(KEY_NUMBERS)).entrySet()) {
            final String name = String.valueOf(entry.getKey());
            final Info.Number number =
                    number(file, prefix + KEY_NUMBERS + "." + name, entry.getValue());
            if (number == null) {
                return;
            }
            numbers.put(name, number);
        }
        facts.put(
                id,
                new Info.FactKind(
                        id,
                        chosen(Info.Place.values(), given, KEY_PLACE),
                        test,
                        numbers,
                        (String) given.get(KEY_TAG),
                        (String) given.get(KEY_OTHERWISE)));
    }

    private Info.Number number(
            @NonNull PackFile file, @NonNull String field, @NonNull Object given) {
        final Map<String, Object> more = fields(given);
        final String stat = String.valueOf(more.isEmpty() ? given : more.get(KEY_NUMBER));
        if (!rules.numbers().contains(stat)) {
            problems.add(
                    file,
                    field,
                    ProblemKind.FORMULA_NAME,
                    stat,
                    References.suggestion(stat, rules.numbers()));
            return null;
        }
        return new Info.Number(stat, units(fields(more.get(KEY_UNITS))));
    }

    private static SequencedMap<String, Long> units(@NonNull Map<?, ?> given) {
        final SequencedMap<String, Long> out = new LinkedHashMap<>();
        given.entrySet().stream()
                .sorted(
                        (one, other) ->
                                Double.compare(size(other.getValue()), size(one.getValue())))
                .forEach(
                        unit ->
                                out.put(
                                        String.valueOf(unit.getKey()),
                                        Math.round(size(unit.getValue()) * Units.THOUSAND)));
        return out;
    }

    private static double size(Object given) {
        return ((Number) given).doubleValue();
    }
}
