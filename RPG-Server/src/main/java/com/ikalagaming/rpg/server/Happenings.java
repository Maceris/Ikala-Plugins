package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Check;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Effect;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Hands;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.rules.Outcome;
import com.ikalagaming.rpg.rules.Rule;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.rules.Selector;
import com.ikalagaming.rpg.rules.Trigger;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.space.Solid;
import com.ikalagaming.rpg.space.Space;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Works out what comes of what characters do, by the rules of the packs. One rule at most answers
 * each thing that happens, and what it does can set off others.
 */
@Slf4j
final class Happenings {

    /** How many rules can set each other off in a row. More is a mistake in a pack. */
    private static final int DEEPEST = 32;

    /** The most rounds anything can take. */
    private static final int MOST_ROUNDS = 10_000;

    /** The most things one effect can make. */
    private static final int MOST_MADE = 50;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what happens. */
    private final Party party;

    /** How many steps of time a round has. */
    private final int stepsPerRound;

    /** The states rules ask about each round, as written. */
    private final Set<String> counted;

    /** The states of things that rules care about being walked into, as written. */
    private final Set<String> entered;

    /** Whether someone should give up on what they keep doing. */
    private boolean isStopped;

    /** What was done to the thing that rules answer now, or empty. */
    private String cause = "";

    /** All the way around, in thousandths of a degree. */
    private static final int FULL_TURN = 360_000;

    /** How many rules have set each other off so far. */
    private int depth;

    Happenings(
            @NonNull GameState state,
            @NonNull Surroundings surroundings,
            @NonNull Party party,
            int stepsPerRound) {
        this.state = state;
        this.surroundings = surroundings;
        this.party = party;
        this.stepsPerRound = stepsPerRound;
        counted = about(Trigger.Kind.EACH_ROUND);
        entered = about(Trigger.Kind.ENTERED);
    }

    private Set<String> about(@NonNull Trigger.Kind kind) {
        return state.getPacks().rules().rules().stream()
                .map(Rule::trigger)
                .filter(trigger -> trigger.kind() == kind)
                .map(Trigger::what)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Who does what to what.
     *
     * @param actor Who. For what happens by itself, that is the patient.
     * @param instrument What with, which is the actor for bare hands.
     * @param patient To what.
     */
    private record Scene(long actor, long instrument, long patient) {

        /**
         * What happens to another because of what happens to the patient.
         *
         * @param target The other.
         * @return The scene, in which the other is the patient.
         */
        Scene at(long target) {
            return new Scene(actor == patient ? target : actor, patient, target);
        }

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
            return state.isOn(scene.get(role), scene.get(holder));
        }

        @Override
        public boolean holds(@NonNull String holder, @NonNull String role) {
            final Held held = state.get(GameState.HELD, scene.get(role));
            return held != null
                    && held.relation() == Relation.HELD_BY
                    && held.holder() == scene.get(holder);
        }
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
                        switch (effect) {
                            case Effect.Move move ->
                                    obstacle(
                                            scene,
                                            move,
                                            outcome.effects().contains(new Effect.FreeHands()));
                            case Effect.SetState(State now) -> obstacle(patient, now);
                            default -> null;
                        };
                if (obstacle != null) {
                    return obstacle;
                }
            }
        }
        return null;
    }

    /**
     * Why something can't be put into a state.
     *
     * @param patient The thing.
     * @param now The state.
     * @return The ID of the message about it, or null if it can.
     */
    private String obstacle(long patient, @NonNull State now) {
        final Size size = state.blueprint(patient).size();
        return GameState.OPENNESS.equals(now.group())
                        && !GameState.OPEN.equals(now)
                        && size != null
                        && size.isOpening()
                        && surroundings.isObstructed(patient)
                ? MessageIds.ACTION_BLOCKED
                : null;
    }

    /**
     * Where something is put down: next to whoever carries it, or else next to the actor.
     *
     * @param scene Who and what is involved.
     * @param what The thing.
     * @return The creature.
     */
    private long putsDown(@NonNull Scene scene, long what) {
        long out = scene.actor();
        for (Held held : state.holding(what)) {
            if (Layout.isCreature(state.blueprint(held.holder()))) {
                out = held.holder();
            }
        }
        return out;
    }

    /**
     * Why something can't be moved.
     *
     * @param scene Who and what is involved.
     * @param move What is to move, and where.
     * @param isFreeing Whether there will be room in the actor's hands.
     * @return The ID of the message about it, or null if it can.
     */
    private String obstacle(@NonNull Scene scene, @NonNull Effect.Move move, boolean isFreeing) {
        final long what = scene.get(move.what());
        final Blueprint kind = state.blueprint(what);
        final Held held = state.get(GameState.HELD, what);
        if (Layout.isCreature(kind) && what == scene.actor()
                || kind.size() != null && kind.size().isOpening()) {
            return MessageIds.ACTION_CANNOT;
        }
        if (move.relation() == null) {
            if (held == null) {
                return MessageIds.ACTION_ALREADY;
            }
            return surroundings.floorNextTo(putsDown(scene, what), kind) == null
                    ? MessageIds.ACTION_NO_ROOM
                    : null;
        }
        final long holder = scene.get(move.holder());
        if (held != null && held.holder() == holder && held.relation() == move.relation()) {
            return MessageIds.ACTION_ALREADY;
        }
        if (move.relation() == Relation.HELD_BY
                && !isFreeing
                && held != null
                && held.holder() == holder
                && held.relation() == Relation.CARRIED_BY
                && tooMuch(holder, what, null).contains(what)) {
            // It would only be put away again
            return MessageIds.ACTION_ALREADY;
        }
        return holder == what || state.isOn(holder, what) || !state.canHold(move.relation(), holder)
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
     * @param distance How far away it does that from, in thousandths of a meter, or 0 for what
     *     takes touching.
     * @return Whether there is a point in doing it again.
     */
    boolean perform(
            long actor, @NonNull ActionKind action, long instrument, long patient, int distance) {
        final Scene scene = new Scene(actor, instrument, patient);
        final List<ToClient.Value> values = new ArrayList<>();
        String degree = ActionKind.ALWAYS;
        Map<String, Long> locals = Map.of();
        if (action.check() != null) {
            final Check check = state.getPacks().rules().checks().get(action.check());
            final long near = action.aim() == null ? 0 : range(actor, action, instrument).near();
            final Names names =
                    new Names(
                            state,
                            scene,
                            Map.of(Check.DISTANCE, (long) distance, Check.NEAR, near));
            final List<String> dice = new ArrayList<>();
            final long total =
                    check.total()
                            .value(
                                    names,
                                    sides -> {
                                        final int side = roll(sides);
                                        dice.add(Integer.toString(side));
                                        return side;
                                    });
            final long against = check.against().value(names, Dice.MOST);
            locals = Map.of(Check.TOTAL, total, Check.AGAINST, against);
            values.add(new ToClient.Value(MessageIds.DICE, String.join(", ", dice)));
            degree = degree(check, new Names(state, scene, locals));
            values.add(new ToClient.Value(MessageIds.TOTAL, text(total)));
            values.add(new ToClient.Value(MessageIds.AGAINST, text(against)));
            values.add(new ToClient.Value(MessageIds.DEGREE, degree));
        }
        if (action.aim() != null && action.aim().lands()) {
            long root = patient;
            for (Held held : state.holding(patient)) {
                root = held.holder();
            }
            state.move(
                    instrument, beside(new Scene(actor, actor, root), state.blueprint(instrument)));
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

    /**
     * Have a character do something to a place once, such as throwing something there.
     *
     * @param actor The character.
     * @param action What it does, which can be aimed at places.
     * @param instrument What it uses.
     * @param at The place, on the map the character is on.
     * @param turn How far what it uses is turned if it lands there.
     */
    void performAt(
            long actor, @NonNull ActionKind action, long instrument, @NonNull Point at, int turn) {
        if (action.aim().lands()) {
            final Blueprint kind = state.blueprint(instrument);
            final String map = state.whereIs(actor).map();
            final List<Point> free =
                    Layout.at(
                            action.isMoving()
                                    ? surroundings.room(kind, map, actor)
                                    : surroundings.space(kind, map, -1, kind.blocks()),
                            at);
            state.move(
                    instrument,
                    free.isEmpty()
                            ? state.whereIs(actor)
                            : new Position(
                                    map, free.getFirst(), 0, Math.floorMod(turn, FULL_TURN)));
            if (action.isMoving()) {
                makeRoom(actor);
            }
        }
        isStopped = false;
        depth = 0;
        carryOut(new Scene(actor, actor, instrument), action.aim().place(), Map.of(), List.of());
    }

    /**
     * Have a creature step aside if it stands in something.
     *
     * @param who The creature.
     */
    private void makeRoom(long who) {
        final Position now = state.whereIs(who);
        final List<Point> free =
                Layout.at(surroundings.room(state.blueprint(who), now.map(), who), now.at());
        if (!free.isEmpty() && !free.getFirst().equals(now.at())) {
            state.move(who, new Position(now.map(), free.getFirst(), now.up(), now.turn()));
        }
    }

    /**
     * How far something can be aimed.
     *
     * @param near How far it goes well, in thousandths of a meter.
     * @param far How far it goes at all.
     */
    record Range(int near, int far) {}

    /**
     * How far away a character can do something from.
     *
     * @param actor The character.
     * @param action What it does, which can be aimed.
     * @param instrument What it uses, which is the character itself for bare hands.
     * @return How far.
     */
    Range range(long actor, @NonNull ActionKind action, long instrument) {
        final Names names = new Names(state, new Scene(actor, instrument, actor), Map.of());
        return new Range(
                (int) action.aim().near().value(names, Dice.MOST),
                (int) action.aim().far().value(names, Dice.MOST));
    }

    /**
     * How long someone has to go on with something before anything comes of it.
     *
     * @param actor Who.
     * @param action What.
     * @param instrument What with, which is the actor for bare hands.
     * @param patient To what.
     * @return For how many rounds, at least 1.
     */
    int rounds(long actor, @NonNull ActionKind action, long instrument, long patient) {
        if (action.takes() == null) {
            return 1;
        }
        final Names names = new Names(state, new Scene(actor, instrument, patient), Map.of());
        return (int)
                Math.clamp(
                        Math.ceilDiv(action.takes().rounds().value(names, Dice.MOST), Formula.ONE),
                        1,
                        MOST_ROUNDS);
    }

    /**
     * Tell those around that someone starts on something that takes a while.
     *
     * @param actor Who.
     * @param action What.
     * @param instrument What with, which is the actor for bare hands.
     * @param patient To what.
     */
    void begin(long actor, @NonNull ActionKind action, long instrument, long patient) {
        carryOut(
                new Scene(actor, instrument, patient),
                new Outcome(List.of(), action.takes().say()),
                Map.of(),
                List.of());
    }

    /**
     * Everything that has a state rules ask about each round.
     *
     * @return The things, sorted.
     */
    List<Long> counted() {
        final List<Long> out = counted.isEmpty() ? new ArrayList<>() : state.things();
        out.removeIf(
                entity ->
                        state.get(Parts.CLOCKS, entity) == null
                                && state.get(GameState.STATES, entity).values().stream()
                                        .noneMatch(now -> counted.contains(now.toString())));
        return surroundings.sorted(out);
    }

    /**
     * Let one step of time pass for a thing, and have happen what does every round.
     *
     * @param entity The thing, which may be gone.
     */
    void pass(long entity) {
        if (!isThere(entity)) {
            return;
        }
        final Clocks before = state.get(Parts.CLOCKS, entity);
        final SortedMap<String, Integer> now = new TreeMap<>();
        final List<State> due = new ArrayList<>();
        for (State one : state.get(GameState.STATES, entity).values()) {
            final String written = one.toString();
            if (counted.contains(written)) {
                final int steps =
                        1 + (before == null ? 0 : before.steps().getOrDefault(written, 0));
                now.put(written, steps);
                if (steps % stepsPerRound == 0) {
                    due.add(one);
                }
            }
        }
        if (now.isEmpty()) {
            state.detach(Parts.CLOCKS, entity);
            return;
        }
        state.attach(Parts.CLOCKS, entity, new Clocks(now));
        for (State one : due) {
            // What happened for the one before may have changed this
            if (isThere(entity) && isIn(entity, one)) {
                final long rounds = now.get(one.toString()) / stepsPerRound;
                isStopped = false;
                depth = 0;
                happen(
                        new Scene(entity, entity, entity),
                        new Trigger(Trigger.Kind.EACH_ROUND, one.toString()),
                        Map.of(Rules.ROUNDS, rounds * Formula.ONE));
            }
        }
    }

    private boolean isIn(long entity, @NonNull State wanted) {
        return wanted.equals(state.get(GameState.STATES, entity).of(wanted.group()));
    }

    /**
     * Have happen what does when a creature walks into things.
     *
     * @param who The creature.
     * @param from Where it was before.
     */
    void walked(long who, @NonNull Position from) {
        final Position at = state.whereIs(who);
        if (entered.isEmpty() || at.equals(from)) {
            return;
        }
        for (long thing : surroundings.thingsOn(at.map())) {
            for (String written : entered) {
                if (thing != who
                        && isThere(thing)
                        && isIn(thing, State.parse(written).orElseThrow())
                        && surroundings.isTouching(who, at, thing)
                        && !surroundings.isTouching(who, from, thing)) {
                    isStopped = false;
                    depth = 0;
                    happen(
                            new Scene(who, who, thing),
                            new Trigger(Trigger.Kind.ENTERED, written),
                            Map.of());
                }
            }
        }
    }

    /**
     * Who or what an effect is for that isn't for the patient.
     *
     * @param scene Who and what is involved.
     * @param target What the pack calls them.
     * @return Them, sorted.
     */
    private List<Long> targets(@NonNull Scene scene, @NonNull String target) {
        final long patient = scene.patient();
        switch (target) {
            case Rules.ACTOR, Rules.INSTRUMENT -> {
                return List.of(scene.get(target));
            }
            case Effect.HOLDER -> {
                final Held held = state.get(GameState.HELD, patient);
                return held == null ? List.of() : List.of(held.holder());
            }
            case Effect.TOUCHING -> {
                return surroundings.touching(patient);
            }
            default -> {
                final Relation relation = Relation.of(target).orElseThrow();
                final List<Long> out = new ArrayList<>(state.on(patient));
                out.removeIf(other -> state.get(GameState.HELD, other).relation() != relation);
                return surroundings.sorted(out);
            }
        }
    }

    /**
     * Forget how long a thing has been in a state.
     *
     * @param entity The thing.
     * @param before The state.
     */
    private void restart(long entity, @NonNull State before) {
        final Clocks clocks = state.get(Parts.CLOCKS, entity);
        if (clocks != null) {
            state.attach(Parts.CLOCKS, entity, clocks.without(before.toString()));
        }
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
        final String before = cause;
        if (trigger.kind() == Trigger.Kind.APPLIED) {
            cause = trigger.what();
        }
        ++depth;
        carryOut(scene, rule.outcome(), locals, List.of());
        --depth;
        cause = before;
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
            } else if (effect instanceof Effect.To(List<String> targets, Effect what)
                    && targets.equals(List.of(Rules.INSTRUMENT))
                    && isThere(scene.instrument())) {
                // What it was done with is still there to be done something to
                final Scene left = new Scene(scene.actor(), scene.actor(), scene.instrument());
                carryOut(left, what, new Names(state, left, locals));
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
                    restart(patient, before);
                    if (surroundings.isHelpless(patient)
                            && state.get(Parts.ORDERS, patient) != null) {
                        state.attach(Parts.ORDERS, patient, Orders.NONE);
                    }
                    happen(scene, new Trigger(Trigger.Kind.BECOMES, now.toString()), Map.of());
                }
            }
            case Effect.Lower(String pool, Formula by) -> {
                final int amount = (int) Math.max(0, by.value(names, this::roll));
                if (amount > 0) {
                    state.lose(patient, pool, amount);
                    final Info.Health health = state.getPacks().rules().info().health();
                    if (health != null && health.pool().equals(pool)) {
                        party.tellLost(patient, amount, cause);
                    }
                    happen(scene, new Trigger(Trigger.Kind.LOWERED, pool), Map.of());
                }
            }
            case Effect.Raise(String pool, Formula by) ->
                    state.lose(patient, pool, (int) -Math.max(0, by.value(names, this::roll)));
            case Effect.Restart(State one) -> restart(patient, one);
            case Effect.To(List<String> targets, Effect what) -> {
                for (String name : targets) {
                    for (long target : targets(scene, name)) {
                        if (isThere(target) && isThere(patient)) {
                            final Scene there = scene.at(target);
                            carryOut(there, what, new Names(state, there, names.locals()));
                        }
                    }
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
                if (obstacle(scene, move, true) == null) {
                    final long what = scene.get(move.what());
                    if (move.relation() == null) {
                        state.move(
                                what,
                                surroundings.floorNextTo(
                                        putsDown(scene, what), state.blueprint(what)));
                    } else {
                        put(what, move.relation(), scene.get(move.holder()));
                    }
                }
            }
            case Effect.FreeHands free ->
                    tooMuch(scene.actor(), patient, patient).stream()
                            .filter(what -> what != patient)
                            .forEach(what -> put(what, Relation.CARRIED_BY, scene.actor()));
            case Effect.Destroy destroy -> state.remove(patient);
            case Effect.Stop stop -> isStopped = true;
        }
    }

    /**
     * Put something on another thing. What doesn't fit into someone's hands goes with what they
     * have put away.
     *
     * @param what The thing.
     * @param relation How it is to be there.
     * @param holder What it is to be on.
     */
    private void put(long what, @NonNull Relation relation, long holder) {
        final boolean isPutAway =
                relation == Relation.CARRIED_BY
                        || relation == Relation.HELD_BY
                                && tooMuch(holder, what, null).contains(what);
        state.put(
                what, new Held(isPutAway ? Relation.CARRIED_BY : relation, holder, Point.ZERO, 0));
        final Hands hands = state.getPacks().rules().hands();
        if (isPutAway && hands != null && hands.apply() != null) {
            happen(
                    new Scene(holder, holder, what),
                    new Trigger(Trigger.Kind.APPLIED, hands.apply()),
                    Map.of(hands.apply(), (long) Formula.ONE));
        }
    }

    /**
     * What has no place in a creature's hands.
     *
     * @param holder The creature.
     * @param more What it is about to hold as well.
     * @param last What is to stay in hand if anything can, or null if what it holds already does.
     * @return What doesn't fit.
     */
    private List<Long> tooMuch(long holder, long more, Long last) {
        final Rules rules = state.getPacks().rules();
        if (rules.hands() == null) {
            return List.of();
        }
        final List<Long> held = new ArrayList<>(state.on(holder));
        held.removeIf(
                other ->
                        other == more
                                || state.get(GameState.HELD, other).relation() != Relation.HELD_BY);
        if (last == null) {
            // Only what is new has to go
            final List<Long> all = new ArrayList<>(held);
            all.add(more);
            return rules.hands()
                            .tooMuch(rules, state.blueprint(holder), all, state::blueprint, null)
                            .isEmpty()
                    ? List.of()
                    : List.of(more);
        }
        final List<Long> all = new ArrayList<>(surroundings.sorted(held));
        all.add(more);
        return rules.hands().tooMuch(rules, state.blueprint(holder), all, state::blueprint, last);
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
                PackIds.hasPack(what) ? what : definitions.product(state.blueprint(patient), what);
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
     * Where something made next to another thing goes: on the floor on the actor's side, or next to
     * whoever carries the other thing.
     *
     * @param scene Who and what is involved.
     * @param kind What is made.
     * @return The place.
     */
    private Position beside(@NonNull Scene scene, @NonNull Blueprint kind) {
        if (state.get(GameState.HELD, scene.patient()) != null
                && putsDown(scene, scene.patient()) != scene.patient()) {
            final long who = putsDown(scene, scene.patient());
            final Position floor = surroundings.floorNextTo(who, kind);
            return floor == null ? state.whereIs(who) : floor;
        }
        final Position at = state.whereIs(scene.patient());
        final Position from = state.whereIs(scene.actor());
        final Solid solid =
                surroundings.solid(
                        surroundings.id(scene.patient()), state.blueprint(scene.patient()), at);
        final Space space = surroundings.space(kind, at.map(), -1, false);
        final Point place =
                solid.beside(Layout.radius(kind) + 1.0).stream()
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
