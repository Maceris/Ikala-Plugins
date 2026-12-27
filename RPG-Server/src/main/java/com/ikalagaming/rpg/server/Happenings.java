package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Check;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Effect;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Outcome;
import com.ikalagaming.rpg.rules.Rule;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.rules.Selector;
import com.ikalagaming.rpg.rules.Trigger;
import com.ikalagaming.rpg.server.space.Solid;
import com.ikalagaming.rpg.server.space.Space;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Works out what comes of what characters do, by the rules of the packs. One rule at most answers
 * each thing that happens, and what it does can set off others.
 */
@Slf4j
@RequiredArgsConstructor
final class Happenings {

    /** How many rules can set each other off in a row. More is a mistake in a pack. */
    private static final int DEEPEST = 32;

    /** The most things one effect can make. */
    private static final int MOST_MADE = 50;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what happens. */
    private final Party party;

    /** Whether someone should give up on what they keep doing. */
    private boolean isStopped;

    /** How many rules have set each other off so far. */
    private int depth;

    /**
     * Who does what to what.
     *
     * @param actor Who.
     * @param instrument What with, which is the actor for bare hands.
     * @param patient To what.
     */
    private record Scene(long actor, long instrument, long patient) {

        /**
         * One of them.
         *
         * @param role Which one.
         * @return The entity.
         */
        long get(@NonNull String role) {
            return switch (role) {
                case Rules.ACTOR -> actor;
                case Rules.INSTRUMENT -> instrument;
                default -> patient;
            };
        }
    }

    /**
     * What names stand for.
     *
     * @param scene Who and what is involved.
     * @param locals The names that aren't anybody's.
     */
    private record Names(
            @NonNull GameState state, @NonNull Scene scene, @NonNull Map<String, Long> locals)
            implements Scope {
        @Override
        public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
            if (name.role() == null) {
                return locals.getOrDefault(name.name(), 0L);
            }
            final long entity = scene.get(name.role());
            return name.name().startsWith(Rules.CARRIED)
                    ? carried(entity, name.name().substring(Rules.CARRIED.length()), dice)
                    : own(entity, name.name(), dice);
        }

        /**
         * A number of one thing.
         *
         * @param entity The thing.
         * @param name The number.
         * @param dice Rolls dice, if the number has any.
         * @return The number, in thousandths.
         */
        private long own(long entity, @NonNull String name, @NonNull Dice dice) {
            final Rules rules = state.getPacks().rules();
            final long full = rules.number(state.blueprint(entity), name, dice);
            return rules.isPool(name) ? full - state.get(GameState.LOST, entity).of(name) : full;
        }

        /**
         * A number added up over everything that is on something.
         *
         * @param entity What it is on.
         * @param name The number.
         * @param dice Rolls dice, if the number has any.
         * @return The sum, in thousandths.
         */
        private long carried(long entity, @NonNull String name, @NonNull Dice dice) {
            long out = 0;
            for (long thing : state.on(entity)) {
                out += own(thing, name, dice) + carried(thing, name, dice);
            }
            return out;
        }

        @Override
        public boolean has(@NonNull String role, @NonNull String tag) {
            return state.blueprint(scene.get(role)).has(tag);
        }

        @Override
        public boolean is(@NonNull String role, @NonNull String written) {
            final State wanted = State.parse(written).orElseThrow();
            return wanted.equals(state.get(GameState.STATES, scene.get(role)).of(wanted.group()));
        }

        @Override
        public boolean carries(@NonNull String holder, @NonNull String role) {
            return isOn(state, scene.get(role), scene.get(holder));
        }
    }

    /**
     * Whether a thing is on another, in it, or held or worn by it, directly or not.
     *
     * @param state The playthrough.
     * @param entity The thing.
     * @param holder The other.
     * @return True if it is.
     */
    private static boolean isOn(@NonNull GameState state, long entity, long holder) {
        Held held = state.get(GameState.HELD, entity);
        while (held != null) {
            if (held.holder() == holder) {
                return true;
            }
            held = state.get(GameState.HELD, held.holder());
        }
        return false;
    }

    /**
     * Why something can't be done, before it costs anything.
     *
     * @param actor Who wants to.
     * @param action What.
     * @param instrument What with, which is the actor for bare hands.
     * @param patient To what.
     * @return The ID of the message about it, or null if nothing is in the way.
     */
    String obstacle(long actor, @NonNull ActionKind action, long instrument, long patient) {
        final Scene scene = new Scene(actor, instrument, patient);
        final Names names = new Names(state, scene, Map.of());
        for (ActionKind.Need need : action.needs()) {
            if (!need.test().isTrue(names)) {
                return need.say();
            }
        }
        for (Outcome outcome : action.outcomes().values()) {
            for (Effect effect : outcome.effects()) {
                final String obstacle =
                        effect instanceof Effect.Move move ? obstacle(scene, move) : null;
                if (obstacle != null) {
                    return obstacle;
                }
            }
        }
        return null;
    }

    /**
     * Why something can't be moved.
     *
     * @param scene Who and what is involved.
     * @param move What is to move, and where.
     * @return The ID of the message about it, or null if it can.
     */
    private String obstacle(@NonNull Scene scene, @NonNull Effect.Move move) {
        final long what = scene.get(move.what());
        final Blueprint kind = state.blueprint(what);
        final Held held = state.get(GameState.HELD, what);
        if (what == scene.actor() || kind.size() != null && kind.size().isOpening()) {
            return MessageIds.ACTION_CANNOT;
        }
        if (move.relation() == null) {
            if (held == null) {
                return MessageIds.ACTION_ALREADY;
            }
            return surroundings.floorNextTo(scene.actor(), kind) == null
                    ? MessageIds.ACTION_NO_ROOM
                    : null;
        }
        final long holder = scene.get(move.holder());
        if (held != null && held.holder() == holder && held.relation() == move.relation()) {
            return MessageIds.ACTION_ALREADY;
        }
        return holder == what
                        || isOn(state, holder, what)
                        || !state.canHold(move.relation(), holder)
                ? MessageIds.ACTION_CANNOT
                : null;
    }

    /**
     * Roll a die of the playthrough.
     *
     * @param sides How many sides it has.
     * @return The side.
     */
    private int roll(int sides) {
        while (true) {
            final Rolls rolls = state.shared(Parts.ROLLS).next();
            state.share(Parts.ROLLS, rolls);
            final long number = rolls.number();
            final long side = number % sides;
            // Past the last whole set of sides, the first sides would come up a bit too often
            if (number - side + (sides - 1) >= 0) {
                return (int) side + 1;
            }
        }
    }

    private boolean isThere(long entity) {
        return state.get(GameState.KIND, entity) != null;
    }

    /**
     * Whether something is what an action or a rule is about.
     *
     * @param selector What it is about.
     * @param entity The thing.
     * @return True if it is.
     */
    boolean fits(@NonNull Selector selector, long entity) {
        return selector.fits(
                surroundings.id(entity).toString(),
                state.blueprint(entity),
                state.get(GameState.STATES, entity)::of,
                state.getPacks().definitions());
    }

    /**
     * Have a character do something once, after everything that could keep it from it was looked
     * at.
     *
     * @param actor The character.
     * @param action What it does.
     * @param instrument What it uses, which is the character itself for bare hands.
     * @param patient What it does it to.
     * @return Whether there is a point in doing it again.
     */
    boolean perform(long actor, @NonNull ActionKind action, long instrument, long patient) {
        final Scene scene = new Scene(actor, instrument, patient);
        final List<ToClient.Value> values = new ArrayList<>();
        String degree = ActionKind.ALWAYS;
        Map<String, Long> locals = Map.of();
        if (action.check() != null) {
            final Check check = state.getPacks().rules().checks().get(action.check());
            final Names names = new Names(state, scene, locals);
            final long total = check.total().value(names, this::roll);
            final long against = check.against().value(names, Dice.MOST);
            locals = Map.of(Check.TOTAL, total, Check.AGAINST, against);
            degree = degree(check, new Names(state, scene, locals));
            values.add(new ToClient.Value(MessageIds.TOTAL, text(total)));
            values.add(new ToClient.Value(MessageIds.AGAINST, text(against)));
        }
        isStopped = false;
        depth = 0;
        carryOut(scene, action.outcome(degree), locals, values);
        final State until = action.until();
        return until != null
                && !isStopped
                && isThere(patient)
                && !until.equals(state.get(GameState.STATES, patient).of(until.group()));
    }

    private static String degree(@NonNull Check check, @NonNull Names names) {
        return check.degrees().stream()
                .filter(one -> one.when() == null || one.when().isTrue(names))
                .findFirst()
                .orElseThrow()
                .name();
    }

    /**
     * A number of a formula as players are told it.
     *
     * @param value The number, in thousandths.
     * @return The whole number below it.
     */
    private static String text(long value) {
        return Long.toString(Math.floorDiv(value, Formula.ONE));
    }

    /**
     * Have whatever answers something happen.
     *
     * @param scene Who and what is involved.
     * @param trigger What happened.
     * @param locals What the rules can use.
     */
    private void happen(
            @NonNull Scene scene, @NonNull Trigger trigger, @NonNull Map<String, Long> locals) {
        if (!isThere(scene.patient())) {
            return;
        }
        final Rules rules = state.getPacks().rules();
        final Names names = new Names(state, scene, locals);
        final List<Rule> fitting =
                rules.rules().stream()
                        .filter(
                                rule ->
                                        rule.trigger().equals(trigger)
                                                && fits(rule.patient(), scene.patient())
                                                && fits(rule.actor(), scene.actor())
                                                && fits(rule.instrument(), scene.instrument())
                                                && (rule.test() == null
                                                        || rule.test().isTrue(names)))
                        .toList();
        final Rule rule = rules.first(fitting);
        if (rule == null) {
            return;
        }
        if (depth >= DEEPEST) {
            log.warn("Rules keep setting each other off, the last one {}", rule.id());
            return;
        }
        ++depth;
        carryOut(scene, rule.outcome(), locals, List.of());
        --depth;
    }

    /**
     * Do what an outcome says. It is told first, while everyone can still see what it is about.
     *
     * @param scene Who and what is involved.
     * @param outcome The outcome.
     * @param locals What its formulas can use.
     * @param more What else to tell about it.
     */
    private void carryOut(
            @NonNull Scene scene,
            @NonNull Outcome outcome,
            @NonNull Map<String, Long> locals,
            @NonNull List<ToClient.Value> more) {
        if (outcome.say() != null) {
            final List<ToClient.Value> values = new ArrayList<>();
            values.add(new ToClient.Value(MessageIds.THING, idOf(scene.patient())));
            if (scene.instrument() != scene.actor()) {
                values.add(new ToClient.Value(MessageIds.INSTRUMENT, idOf(scene.instrument())));
            }
            values.addAll(more);
            party.tellAround(scene.actor(), scene.patient(), outcome.say(), values);
        }
        final Names names = new Names(state, scene, locals);
        for (Effect effect : outcome.effects()) {
            if (effect instanceof Effect.Stop) {
                isStopped = true;
            } else if (isThere(scene.patient())) {
                carryOut(scene, effect, names);
            }
        }
    }

    private String idOf(long entity) {
        return surroundings.id(entity).toString();
    }

    private void carryOut(@NonNull Scene scene, @NonNull Effect effect, @NonNull Names names) {
        final long patient = scene.patient();
        switch (effect) {
            case Effect.SetState(State now) -> {
                final State before = state.get(GameState.STATES, patient).of(now.group());
                if (before != null && !before.equals(now)) {
                    state.set(patient, now);
                    happen(scene, new Trigger(Trigger.Kind.BECOMES, now.toString()), Map.of());
                }
            }
            case Effect.Lower(String pool, Formula by) -> {
                final int amount = (int) Math.max(0, by.value(names, this::roll));
                if (amount > 0) {
                    state.lose(patient, pool, amount);
                    happen(scene, new Trigger(Trigger.Kind.LOWERED, pool), Map.of());
                }
            }
            case Effect.Apply(String what, Formula much) ->
                    happen(
                            scene,
                            new Trigger(Trigger.Kind.APPLIED, what),
                            Map.of(what, much.value(names, this::roll)));
            case Effect.Replace(String with, Formula count, List<String> keep) ->
                    replace(patient, made(patient, with), count(count, names), keep);
            case Effect.Spawn(String what, Formula count) -> {
                final Blueprint kind = made(patient, what);
                for (int i = count(count, names); i > 0 && kind != null; --i) {
                    state.make(kind.id(), beside(scene, kind));
                }
            }
            case Effect.Move move -> {
                if (obstacle(scene, move) == null) {
                    final long what = scene.get(move.what());
                    if (move.relation() == null) {
                        state.move(
                                what,
                                surroundings.floorNextTo(scene.actor(), state.blueprint(what)));
                    } else {
                        state.put(
                                what,
                                new Held(move.relation(), scene.get(move.holder()), Point.ZERO, 0));
                    }
                }
            }
            case Effect.Destroy destroy -> state.remove(patient);
            case Effect.Stop stop -> isStopped = true;
        }
    }

    private int count(@NonNull Formula formula, @NonNull Names names) {
        return (int)
                Math.clamp(
                        Math.floorDiv(formula.value(names, this::roll), Formula.ONE), 0, MOST_MADE);
    }

    /**
     * What an effect makes.
     *
     * @param patient What it is made from.
     * @param what A product or the ID of a blueprint.
     * @return The kind of thing, or null if the thing's material doesn't turn into any.
     */
    private Blueprint made(long patient, @NonNull String what) {
        final Definitions definitions = state.getPacks().definitions();
        final String id =
                what.indexOf(':') >= 0 ? what : definitions.product(state.blueprint(patient), what);
        return id == null ? null : definitions.blueprints().get(id);
    }

    /**
     * Put things on the floor in place of another, along its longer side.
     *
     * @param patient The other thing.
     * @param kind What kind of things, or null for none.
     * @param count How many.
     * @param keep The groups of states they take over.
     */
    private void replace(long patient, Blueprint kind, int count, @NonNull List<String> keep) {
        final Position at = state.whereIs(patient);
        final Size size = state.blueprint(patient).size();
        final var states = state.get(GameState.STATES, patient);
        state.remove(patient);
        if (kind == null) {
            return;
        }
        final int length =
                size.isRound() ? 2 * size.radius() : Math.max(size.width(), size.depth());
        for (int i = 0; i < count; ++i) {
            final int along = (int) ((2L * i + 1 - count) * length / (2L * count));
            final Point offset =
                    size.depth() > size.width() ? new Point(0, along) : new Point(along, 0);
            final long made =
                    state.make(
                            kind.id(),
                            new Position(
                                    at.map(),
                                    at.at().plus(offset.turned(at.turn())),
                                    0,
                                    at.turn()));
            for (String group : keep) {
                final State kept = states.of(group);
                if (kept != null && state.get(GameState.STATES, made).of(group) != null) {
                    state.set(made, kept);
                }
            }
        }
    }

    /**
     * Where something made next to another thing goes: on the floor on the actor's side.
     *
     * @param scene Who and what is involved.
     * @param kind What is made.
     * @return The place.
     */
    private Position beside(@NonNull Scene scene, @NonNull Blueprint kind) {
        final Position at = state.whereIs(scene.patient());
        final Position from = state.whereIs(scene.actor());
        final Solid solid =
                surroundings.solid(
                        surroundings.id(scene.patient()), state.blueprint(scene.patient()), at);
        final Space space = surroundings.space(kind, at.map(), -1, false);
        final Point place =
                solid.beside(Surroundings.radius(kind) + 1.0).stream()
                        .filter(space::isFree)
                        .min(
                                Comparator.comparingDouble(
                                        point ->
                                                point.distance(at.at())
                                                        + point.distance(from.at())))
                        .orElse(from.at());
        return new Position(at.map(), place, 0, at.turn());
    }
}
