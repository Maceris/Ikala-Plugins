package com.ikalagaming.rpg.talk;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.rules.RuleReader;
import com.ikalagaming.rpg.rules.Selector;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/** Reads what people say without being spoken to. */
@RequiredArgsConstructor
final class BarkReader {

    private static final String KEY_ON = "on";
    private static final String KEY_SEES = "sees";
    private static final String KEY_EACH_ROUND = "each_round";
    private static final String KEY_WHEN = "when";
    private static final String KEY_TEST = "test";
    private static final String KEY_BY = "by";
    private static final String KEY_WITH = "with";
    private static final String KEY_URGENCY = "urgency";
    private static final String KEY_REST = "rest";
    private static final String KEY_ROOM = "room";
    private static final String KEY_CHANCE = "chance";

    /** What one can be called. */
    private static final String NAME_FORMAT = "[a-z][a-z0-9_]*";

    /** The most rounds one can rest. */
    private static final int LONGEST = 1_000_000;

    private static final int PERCENT = 100;

    private static final Schema BARK =
            Schema.of(
                    "a remark",
                    Field.object(
                                    KEY_ON,
                                    Schema.of(
                                            "what sets it off",
                                            Field.text(KEY_SEES, null, "The state of what is seen"),
                                            Field.text(KEY_EACH_ROUND, null, "Their own state")),
                                    "What sets it off")
                            .asRequired(),
                    Field.object(
                            KEY_WHEN,
                            Schema.of(
                                    KEY_WHEN,
                                    Field.object(Bark.PATIENT, RuleReader.SELECTOR, "What is seen"),
                                    Field.text(KEY_TEST, null, "What has to be true")),
                            "What has to fit"),
                    Field.object(KEY_BY, RuleReader.SELECTOR, "Who says it").asRequired(),
                    Field.map(KEY_WITH, Field.text("id", null, "Who"), "Who else takes part"),
                    Field.integer(KEY_URGENCY, 0, 0, PERCENT, "How much it matters"),
                    Field.object(
                            KEY_REST,
                            Schema.of(
                                    KEY_REST,
                                    Field.integer(
                                            Manners.SPEAKER,
                                            0,
                                            0,
                                            LONGEST,
                                            "Rounds until they say it again"),
                                    Field.integer(
                                            KEY_ROOM,
                                            0,
                                            0,
                                            LONGEST,
                                            "Rounds until anyone close by says it")),
                            "How long until it is said again"),
                    Field.integer(KEY_CHANCE, PERCENT, 1, PERCENT, "How likely it is, in percent"));

    /** What read the rest. */
    private final TalkReader talk;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /**
     * Read one file.
     *
     * @param id Its ID.
     * @param file The file.
     * @param out Gets what is good.
     */
    void read(@NonNull String id, @NonNull PackFile file, @NonNull Map<String, Bark> out) {
        PackYaml.read(file, problems)
                .orElse(Map.of())
                .forEach(
                        (name, given) -> {
                            if (!name.matches(NAME_FORMAT) || !(given instanceof Map<?, ?>)) {
                                problems.add(file, name, ProblemKind.BARK_NOT_FIELDS);
                                return;
                            }
                            final Schema.Values values =
                                    PackYaml.values(
                                            file, name + ".", fields(given), BARK, problems);
                            if (values.errors().isEmpty()) {
                                final Bark bark = read(id + "/" + name, file, name + ".", values);
                                if (bark != null) {
                                    out.put(bark.id(), bark);
                                }
                            }
                        });
    }

    private Bark read(
            @NonNull String id,
            @NonNull PackFile file,
            @NonNull String prefix,
            @NonNull Schema.Values values) {
        final int before = problems.errors().size();
        final Map<String, Object> on = fields(values.get(KEY_ON));
        final Map<String, Object> when = fields(values.get(KEY_WHEN));
        final boolean isSeen = on.containsKey(KEY_SEES);
        if (on.size() != 1 || !isSeen && when.containsKey(Bark.PATIENT)) {
            problems.add(file, prefix + KEY_ON, ProblemKind.BARK_TRIGGER);
            return null;
        }
        final String key = isSeen ? KEY_SEES : KEY_EACH_ROUND;
        final State state =
                talk.getReader()
                        .state(file, prefix + KEY_ON + "." + key, String.valueOf(on.get(key)));
        final SortedMap<String, String> with = new TreeMap<>();
        final Set<String> roles = new TreeSet<>(Set.of(Manners.SPEAKER));
        if (isSeen) {
            roles.add(Bark.PATIENT);
        }
        fields(values.get(KEY_WITH))
                .forEach(
                        (role, who) -> {
                            final String field = prefix + KEY_WITH + "." + role;
                            final String kind = PackIds.within(file.pack(), String.valueOf(who));
                            if (!role.matches(NAME_FORMAT) || !roles.add(role)) {
                                problems.add(file, field, ProblemKind.TALK_NAME, role);
                            } else if (talk.isSomeone(file, field, kind)) {
                                with.put(role, kind);
                            }
                        });
        final Formula test =
                talk.condition(
                        file,
                        prefix + KEY_WHEN + "." + KEY_TEST,
                        (String) when.get(KEY_TEST),
                        roles);
        final Map<String, Object> rest = fields(values.get(KEY_REST));
        final Selector patient =
                selector(file, prefix + KEY_WHEN + "." + Bark.PATIENT, when.get(Bark.PATIENT));
        final Selector by = selector(file, prefix + KEY_BY, values.get(KEY_BY));
        return problems.errors().size() > before
                ? null
                : new Bark(
                        id,
                        file,
                        isSeen,
                        state,
                        patient,
                        by,
                        with,
                        test,
                        (int) values.number(KEY_URGENCY),
                        rounds(rest, Manners.SPEAKER),
                        rounds(rest, KEY_ROOM),
                        (int) values.number(KEY_CHANCE));
    }

    /** Read what something has to be, where a kind without a pack is one of the same pack. */
    private Selector selector(@NonNull PackFile file, @NonNull String field, Object given) {
        final Map<String, Object> out = new LinkedHashMap<>(fields(given));
        out.computeIfPresent(
                RuleReader.KEY_IS,
                (key, kind) -> PackIds.within(file.pack(), String.valueOf(kind)));
        return talk.getRules().selector(file, field, out);
    }

    private static int rounds(@NonNull Map<String, Object> rest, @NonNull String key) {
        return rest.get(key) instanceof Number number ? number.intValue() : 0;
    }
}
