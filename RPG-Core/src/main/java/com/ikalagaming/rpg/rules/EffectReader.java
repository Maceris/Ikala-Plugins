package com.ikalagaming.rpg.rules;

import static com.ikalagaming.rpg.rules.StatReader.formula;
import static com.ikalagaming.util.schema.Nested.fields;
import static com.ikalagaming.util.schema.Nested.oneOrMoreTexts;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/** Reads what follows from actions and rules. Whatever is wrong is noted and left out. */
@RequiredArgsConstructor
final class EffectReader {

    static final String KEY_DO = "do";
    static final String KEY_SAY = "say";
    static final String KEY_MOVE = "move";
    private static final String KEY_SET_STATE = "set_state";
    private static final String KEY_LOWER = "lower";
    private static final String KEY_APPLY = "apply";
    private static final String KEY_REPLACE = "replace";
    private static final String KEY_WITH = "with";
    private static final String KEY_COUNT = "count";
    private static final String KEY_KEEP = "keep";
    private static final String KEY_SPAWN = "spawn";
    private static final String KEY_WHAT = "what";
    private static final String KEY_DESTROY = "destroy";
    private static final String KEY_STOP = "stop";
    private static final String KEY_FREE_HANDS = "free_hands";
    private static final String KEY_RAISE = "raise";
    private static final String KEY_RESTART = "restart";
    private static final String KEY_TO = "to";

    /** Where something moves that isn't to be on anything. */
    private static final String FLOOR = "floor";

    /** Who and what something can be done to instead, besides what is on the patient. */
    private static final Set<String> TARGETS =
            Set.of(Rules.ACTOR, Rules.INSTRUMENT, Effect.HOLDER, Effect.TOUCHING);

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
                    Field.flag(KEY_FREE_HANDS, false, "Makes room in the actor's hands for it"),
                    Field.flag(KEY_DESTROY, false, "Takes it out of the world"),
                    Field.flag(KEY_STOP, false, "Has whoever keeps doing this give up"));

    /** What follows, as a field. */
    static final Field DO =
            Field.union(
                    KEY_DO,
                    "What it does",
                    Field.object("effect", EFFECT, "One effect"),
                    Field.list(
                            "effects",
                            Field.object("effect", EFFECT, "One effect"),
                            "Several, in order"));

    /** What is said, as a field. */
    static final Field SAY = Field.text(KEY_SAY, null, "The message about it");

    /** What there is. */
    private final Definitions definitions;

    /** What read the definitions. */
    private final DefinitionReader reader;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** What read the stats. */
    private final StatReader stats;

    /**
     * One text or a list of them.
     *
     * @param key The key.
     * @param description What they are.
     * @return The field.
     */
    static Field texts(@NonNull String key, @NonNull String description) {
        return Field.union(
                key,
                description,
                Field.text("one", null, "One"),
                Field.textList("several", null, "Several"));
    }

    void checkProduct(@NonNull PackFile file, @NonNull String field, @NonNull String product) {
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
        if (!PackIds.hasPack(what)) {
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
    Outcome outcome(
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
        return new Outcome(effects, say == null ? null : PackIds.within(file.pack(), say));
    }

    private List<Effect> effects(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull Map<String, Object> given,
            @NonNull Collection<String> locals) {
        if (given.containsKey(KEY_TO)) {
            final Map<String, Object> rest = new LinkedHashMap<>(given);
            final List<String> targets = oneOrMoreTexts(rest.remove(KEY_TO));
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
                                        final Formula much =
                                                stats.formula(
                                                        file, at, by, RuleReader.ROLES, locals);
                                        if (stats.isPool(file, at, pool) && much != null) {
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
                                                stats.formula(
                                                        file, at, amount, RuleReader.ROLES, locals);
                                        if (!what.matches(StatReader.NAME_FORMAT)) {
                                            problems.add(file, at, ProblemKind.TRIGGER_BAD);
                                        } else if (much != null) {
                                            out.add(new Effect.Apply(what, much));
                                        }
                                    });
            case KEY_REPLACE -> {
                final String with = String.valueOf(fields(value).get(KEY_WITH));
                checkMade(file, within + "." + KEY_WITH, with);
                final List<String> keep = oneOrMoreTexts(fields(value).get(KEY_KEEP));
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
            case KEY_FREE_HANDS -> out.add(new Effect.FreeHands());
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
        return RuleReader.ROLES.contains(holder) && !holder.equals(what)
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
        return stats.formula(
                file,
                field + "." + KEY_COUNT,
                given.getOrDefault(KEY_COUNT, 1),
                RuleReader.ROLES,
                locals);
    }
}
