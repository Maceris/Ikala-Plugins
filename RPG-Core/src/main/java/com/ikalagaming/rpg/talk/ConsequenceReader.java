package com.ikalagaming.rpg.talk;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.dialog.DialogReader;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.rules.RuleReader;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Reads what comes of the lines and replies in one file. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ConsequenceReader {

    /** The key of: A quest that goes on. */
    public static final String KEY_SET_QUEST = "set_quest";

    /** The key of: Something that is remembered. */
    public static final String KEY_REMEMBER = "remember";

    /** The key of: Whose name the party learns. */
    public static final String KEY_INTRODUCE = "introduce";

    /** The key of: A state to put someone into. */
    public static final String KEY_SET_STATE = "set_state";

    /** The key of: Whom something is for. */
    public static final String KEY_TO = "to";

    /** The key of: New things for someone. */
    public static final String KEY_GIVE = "give";

    /** The key of: Who thinks better or worse of the one who talks. */
    public static final String KEY_ATTITUDE = "attitude";

    /** The key of: Things that change hands. */
    public static final String KEY_MOVE = "move";

    /** The key of: A payment. */
    public static final String KEY_PAY = "pay";

    /** The key of: How much is paid. */
    public static final String KEY_AMOUNT = "amount";

    /** The key of: Who pays. */
    public static final String KEY_FROM = "from";

    /** The key of: Who attacks. */
    public static final String KEY_FIGHT = "fight";

    /** The key of: Whom to trade with. */
    public static final String KEY_TRADE = "trade";

    /** The key of: A script to run. */
    public static final String KEY_RUN = "run";

    /** The most of a kind of thing that can be given at once. */
    private static final int MOST = 50;

    private static final String KIND = "The ID of a blueprint";

    /** The fields of an effect, of which each has one. */
    static final Schema SCHEMA =
            Schema.of(
                    "an effect",
                    Field.text(KEY_SET_QUEST, null, "A quest and its new state"),
                    Field.text(KEY_REMEMBER, null, "What is remembered"),
                    Field.text(KEY_INTRODUCE, null, "Whose name the party learns"),
                    Field.map(
                            KEY_ATTITUDE,
                            Field.integer(
                                    "change",
                                    0,
                                    Manners.WORST - Manners.BEST,
                                    Manners.BEST - Manners.WORST,
                                    "By how much"),
                            "Who thinks better or worse of the one who talks"),
                    Field.text(KEY_SET_STATE, null, "The state to put someone into"),
                    Field.text(KEY_TO, null, "Whom to put into it"),
                    Field.map(
                            KEY_GIVE,
                            Field.union(
                                    "things",
                                    "What",
                                    Field.text("kind", null, KIND),
                                    Field.map(
                                            "kinds",
                                            Field.integer("count", 1, 1, MOST, "How many"),
                                            "Several, with how many of each")),
                            "Who gets new things"),
                    Field.map(
                            KEY_MOVE,
                            Field.map("where", Field.text("who", null, "Whose"), "Where it goes"),
                            "What changes hands"),
                    Field.object(
                            KEY_PAY,
                            Schema.of(
                                    "a payment",
                                    Field.text(KEY_TO, null, "Who gets it").asRequired(),
                                    Field.text(KEY_FROM, null, "Who has to have it"),
                                    DialogReader.amount(KEY_AMOUNT, "How much").asRequired()),
                            "Who gets money"),
                    Field.textList(KEY_FIGHT, null, "Who attacks the one they talk to"),
                    Field.text(KEY_TRADE, null, "Whom to trade with"),
                    Field.text(KEY_RUN, null, "A script and a label in it"));

    /** What read the rest. */
    private final TalkReader talk;

    /** The file. */
    private final PackFile file;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /**
     * Read an effect.
     *
     * @param field The field it is in.
     * @param given What the file says.
     * @param roles Whom it can be about.
     * @return The effect, or null if it is no good, which is noted.
     */
    Consequence read(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final Map<String, Object> rest = new TreeMap<>(given);
        final Object to = rest.remove(KEY_TO);
        if (rest.size() != 1 || to != null && !rest.containsKey(KEY_SET_STATE)) {
            problems.add(file, field, ProblemKind.EFFECT_ONE);
            return null;
        }
        final String key = rest.keySet().iterator().next();
        final Object value = rest.get(key);
        final String text = String.valueOf(value);
        final String within = field + "." + key;
        return switch (key) {
            case KEY_SET_QUEST -> setQuest(within, text);
            case KEY_REMEMBER -> {
                final String memory = PackIds.within(file.pack(), text);
                yield talk.isMemory(file, within, memory) ? new Consequence.Remember(memory) : null;
            }
            case KEY_INTRODUCE ->
                    isRole(within, text, roles) ? new Consequence.Introduce(text) : null;
            case KEY_ATTITUDE -> attitude(within, fields(value), roles);
            case KEY_GIVE -> give(within, fields(value), roles);
            case KEY_MOVE -> move(within, fields(value), roles);
            case KEY_PAY -> pay(within, fields(value), roles);
            case KEY_FIGHT -> fight(within, (List<?>) value, roles);
            case KEY_TRADE -> trade(within, text, roles);
            case KEY_RUN -> run(within, text);
            default -> {
                final String who = to == null ? Rules.ACTOR : String.valueOf(to);
                if (!isRole(field + "." + KEY_TO, who, roles)) {
                    yield null;
                }
                final State state = talk.getReader().state(file, within, text);
                yield state == null ? null : new Consequence.SetState(who, state);
            }
        };
    }

    private boolean isRole(@NonNull String field, @NonNull String who, @NonNull Set<String> roles) {
        if (roles.contains(who)) {
            return true;
        }
        problems.add(file, field, ProblemKind.FORMULA_NAME, who, References.suggestion(who, roles));
        return false;
    }

    private Consequence setQuest(@NonNull String field, @NonNull String value) {
        final int split = value.indexOf('!');
        if (split < 1) {
            problems.add(file, field, ProblemKind.QUEST_NOT_WRITTEN, value);
            return null;
        }
        final String quest = PackIds.within(file.pack(), value.substring(0, split));
        final String state = value.substring(split + 1);
        if (Quest.UNKNOWN.equals(state)) {
            problems.add(file, field, ProblemKind.QUEST_BACK);
            return null;
        }
        return talk.isState(file, field, quest, state, false)
                ? new Consequence.SetQuest(quest, state)
                : null;
    }

    private Consequence attitude(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final Set<String> others = new TreeSet<>(roles);
        others.remove(Rules.ACTOR);
        final SortedMap<String, Integer> out = new TreeMap<>();
        boolean isGood = !given.isEmpty();
        for (Map.Entry<String, Object> one : given.entrySet()) {
            isGood &= isRole(field + "." + one.getKey(), one.getKey(), others);
            out.put(one.getKey(), ((Number) one.getValue()).intValue());
        }
        return isGood ? new Consequence.Attitude(out) : null;
    }

    private Consequence give(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final List<Consequence.Gift> out = new ArrayList<>();
        boolean isGood = true;
        for (Map.Entry<String, Object> one : given.entrySet()) {
            final String who = one.getKey();
            final String at = field + "." + who;
            isGood &= isRole(at, who, roles);
            final Map<String, Object> several = fields(one.getValue());
            final Map<String, Object> kinds =
                    several.isEmpty() ? Map.of(String.valueOf(one.getValue()), 1) : several;
            for (Map.Entry<String, Object> kind : kinds.entrySet()) {
                final String id = PackIds.within(file.pack(), kind.getKey());
                isGood &= isItem(at, id, true);
                out.add(new Consequence.Gift(who, id, ((Number) kind.getValue()).intValue()));
            }
        }
        return isGood && !out.isEmpty() ? new Consequence.Give(out) : null;
    }

    /**
     * Whether something is a thing that people can have, and that can be made.
     *
     * @param field The field it is in.
     * @param id The ID.
     * @param isMade Whether there has to be one that is made, rather than any that builds on it.
     * @return True if so. Otherwise, that is noted.
     */
    private boolean isItem(@NonNull String field, @NonNull String id, boolean isMade) {
        final DefinitionReader reader = talk.getReader();
        if (!reader.getReferences()
                .check(
                        file,
                        field,
                        id,
                        reader.blueprintIds(),
                        DefinitionReader.BLUEPRINTS_FOLDER)) {
            return false;
        }
        final Rules rules = talk.getRules().rules();
        final Blueprint kind = rules.definitions().blueprints().get(id);
        if (kind != null && (isMade || kind.canBeMade()) && !rules.isItem(kind)) {
            problems.add(file, field, ProblemKind.GIVE_NOT_ITEM, id);
            return false;
        }
        return true;
    }

    private Consequence move(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final List<Consequence.Handover> out = new ArrayList<>();
        boolean isGood = true;
        for (Map.Entry<String, Object> one : given.entrySet()) {
            final String at = field + "." + one.getKey();
            final String kind = PackIds.within(file.pack(), one.getKey());
            isGood &= isItem(at, kind, false);
            final Map<String, Object> where = fields(one.getValue());
            final Relation relation =
                    where.size() == 1
                            ? Relation.of(where.keySet().iterator().next()).orElse(null)
                            : null;
            if (relation == null
                    || !Relation.HELD_BY.getHolderTag().equals(relation.getHolderTag())) {
                problems.add(
                        file,
                        at,
                        ProblemKind.MOVE_WHERE,
                        Arrays.stream(Relation.values())
                                .filter(
                                        other ->
                                                Relation.HELD_BY
                                                        .getHolderTag()
                                                        .equals(other.getHolderTag()))
                                .map(Relation::getKey)
                                .collect(Collectors.joining(", ")));
                return null;
            }
            final String who = String.valueOf(where.get(relation.getKey()));
            isGood &= isRole(at + "." + relation.getKey(), who, roles);
            out.add(new Consequence.Handover(kind, relation, who));
        }
        return isGood && !out.isEmpty() ? new Consequence.Move(out) : null;
    }

    private Consequence pay(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        if (!talk.hasMoney(file, field)) {
            return null;
        }
        final String to = String.valueOf(given.get(KEY_TO));
        final String from = (String) given.get(KEY_FROM);
        final boolean isGood =
                isRole(field + "." + KEY_TO, to, roles)
                        && (from == null || isRole(field + "." + KEY_FROM, from, roles));
        final Formula amount =
                talk.condition(
                        file,
                        field + "." + KEY_AMOUNT,
                        DialogReader.amountText(given.get(KEY_AMOUNT)),
                        roles);
        return isGood && amount != null ? new Consequence.Pay(from, to, amount) : null;
    }

    private Consequence fight(
            @NonNull String field, @NonNull List<?> given, @NonNull Set<String> roles) {
        final Rules rules = talk.getRules().rules();
        if (rules.definitions().turns() == null || rules.definitions().turns().attack() == null) {
            problems.add(file, field, ProblemKind.FIGHT_NO_ATTACK);
            return null;
        }
        final Set<String> others = new TreeSet<>(roles);
        others.remove(Rules.ACTOR);
        final List<String> who = given.stream().map(String::valueOf).distinct().toList();
        boolean isGood = !who.isEmpty();
        for (String role : who) {
            isGood &= isRole(field, role, others);
        }
        return isGood ? new Consequence.Fight(who) : null;
    }

    private Consequence trade(
            @NonNull String field, @NonNull String who, @NonNull Set<String> roles) {
        if (talk.getRules().rules().trade() == null) {
            problems.add(file, field, ProblemKind.TRADE_NONE, RuleReader.TRADE_FILE);
            return null;
        }
        final Set<String> others = new TreeSet<>(roles);
        others.remove(Rules.ACTOR);
        return isRole(field, who, others) ? new Consequence.Trade(who) : null;
    }

    private Consequence run(@NonNull String field, @NonNull String value) {
        final int label = value.indexOf(ScriptReader.LABEL);
        final String name = label < 0 ? value : value.substring(0, label);
        if (label < 0 || !name.endsWith(ScriptReader.EXTENSION)) {
            problems.add(file, field, ProblemKind.SCRIPT_NOT_WRITTEN, value);
            return null;
        }
        final String script =
                PackIds.within(
                        file.pack(),
                        name.substring(0, name.length() - ScriptReader.EXTENSION.length()));
        final Map<String, Script> scripts = talk.getScripts();
        if (!talk.getReader()
                .getReferences()
                .check(file, field, script, scripts.keySet(), ScriptReader.SCRIPTS_FOLDER)) {
            return null;
        }
        final Script program = scripts.get(script);
        final String start = value.substring(label + 1);
        if (program != null && !program.program().getEntryPoints().containsKey(start)) {
            problems.add(
                    file,
                    field,
                    ProblemKind.SCRIPT_LABEL,
                    script,
                    start,
                    String.join(", ", new TreeSet<>(program.program().getEntryPoints().keySet())));
            return null;
        }
        return program == null ? null : new Consequence.Run(script, start);
    }
}
