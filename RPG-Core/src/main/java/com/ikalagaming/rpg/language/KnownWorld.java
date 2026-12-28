package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.RpgStrings;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapLink;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Effect;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.rules.Selector;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Order;
import com.ikalagaming.textcommand.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a player knows of the world, for finding out what they mean. It never changes. The rules are
 * asked what would make sense, but only as far as the player could know, so that how a text is
 * understood gives nothing away.
 */
public final class KnownWorld implements World<ThingId> {

    /** How a language's places say that someone has something on them, held, worn or put away. */
    private static final String CARRIED = "carried";

    /** How a language's places say that something is close to another. */
    private static final String NEAR = "near";

    /**
     * The furthest something can be from the edge of what it is near, in thousandths of a meter.
     */
    private static final int NEAR_DISTANCE = 1000;

    /** How much speaks against using a place like a thing. */
    private static final int NOT_A_THING = 3;

    /** The packs. */
    private final LoadedPacks packs;

    /** The character of whoever types, or null. */
    private final ThingId speaker;

    /** Whoever acts, or null. */
    private final ThingId self;

    /** Whom the player can tell what to do. */
    private final Set<ThingId> party;

    /** What the player knows about each thing. */
    private final Map<ThingId, ThingView> things;

    /** The areas the player knows on the map of whoever acts, and the ways from there. */
    private final Set<ThingId> places;

    /** How to get hold of something, or null if there is no way. */
    private final ActionKind take;

    /** Thrown when a formula asks what the player can't know. */
    private static final class UnknowableException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private UnknowableException() {
            super(null, null, false, false);
        }
    }

    /**
     * What a player knows.
     *
     * @param packs The packs.
     * @param self The character that acts unless someone else is told to, or null.
     * @param party The characters the player can tell what to do.
     * @param things Everything the player knows of.
     */
    public KnownWorld(
            @NonNull LoadedPacks packs,
            ThingId self,
            @NonNull Collection<ThingId> party,
            @NonNull Collection<ThingView> things) {
        this(packs, self, self, Set.copyOf(party), byId(things), Set.of(), taking(packs.rules()));
    }

    /**
     * This, with places to talk about.
     *
     * @param areas The areas the player knows, see {@link Places}. Those on other maps than whoever
     *     acts are left out.
     * @return What they know with them.
     */
    public KnownWorld with(@NonNull Collection<ThingId> areas) {
        final ThingView own = self == null ? null : things.get(self);
        final Set<ThingId> now = new LinkedHashSet<>();
        areas.stream()
                .filter(area -> own != null && area.map().equals(own.at().map()))
                .sorted(Comparator.comparing(ThingId::id))
                .forEach(now::add);
        now.addAll(Places.ways(packs, List.copyOf(now)));
        return new KnownWorld(packs, speaker, self, party, things, now, take);
    }

    private KnownWorld(
            LoadedPacks packs,
            ThingId speaker,
            ThingId self,
            Set<ThingId> party,
            Map<ThingId, ThingView> things,
            Set<ThingId> places,
            ActionKind take) {
        this.packs = packs;
        this.speaker = speaker;
        this.self = self;
        this.places = Collections.unmodifiableSet(places);
        this.party = party;
        this.things = Collections.unmodifiableMap(things);
        this.take = take;
    }

    /**
     * Everything on a map as it starts, and someone who knows all of it. This is for trying out
     * what can be said there, not for playing.
     *
     * @param packs The packs.
     * @param map The map's ID.
     * @param at Where the one who knows it stands.
     * @return What they know. There is nobody if the packs have no creatures.
     */
    public static KnownWorld ofMap(
            @NonNull LoadedPacks packs, @NonNull String map, @NonNull Point at) {
        final GameState state = new GameState(packs);
        state.open(map);
        final String own = map.substring(0, map.indexOf(':') + 1);
        // Someone of the campaign's own, or whoever there is
        final Blueprint speaker =
                packs.definitions().blueprints().values().stream()
                        .filter(kind -> kind.canBeMade())
                        .filter(kind -> kind.has(Relation.HELD_BY.getHolderTag()))
                        .min(Comparator.comparing((Blueprint kind) -> !kind.id().startsWith(own)))
                        .orElse(null);
        final ThingId self =
                speaker == null
                        ? null
                        : id(state, state.make(speaker.id(), new Position(map, at, 0, 0)));
        final List<ThingView> known = new ArrayList<>();
        for (long thing : state.things()) {
            final Position where = state.whereIs(thing);
            if (map.equals(where.map())) {
                final Held held = state.get(GameState.HELD, thing);
                known.add(
                        new ThingView(
                                id(state, thing),
                                state.blueprint(thing).id(),
                                where,
                                held == null ? null : held.relation(),
                                held == null ? null : id(state, held.holder()),
                                state.get(GameState.STATES, thing).values(),
                                ThingView.IN_SIGHT,
                                state.isUndisturbed(thing)));
            }
        }
        return new KnownWorld(packs, self, List.of(), known);
    }

    private static ThingId id(@NonNull GameState state, long thing) {
        return state.get(GameState.KIND, thing).id();
    }

    /**
     * What is known about a thing.
     *
     * @param thing One of {@link #known()}.
     * @return How it was when last seen, or null if nothing is known of it.
     */
    public ThingView view(@NonNull ThingId thing) {
        return things.get(thing);
    }

    /**
     * Things by ID, always in the same order.
     *
     * @param views The things.
     * @return The same by ID.
     */
    private static Map<ThingId, ThingView> byId(@NonNull Collection<ThingView> views) {
        final Map<ThingId, ThingView> out = new LinkedHashMap<>();
        views.stream()
                .sorted(Comparator.comparing((ThingView view) -> view.id().toString()))
                .forEach(view -> out.put(view.id(), view));
        return out;
    }

    /**
     * The action that puts something into one's hands.
     *
     * @param rules The rules.
     * @return The action, or null if there is none.
     */
    private static ActionKind taking(@NonNull Rules rules) {
        final Effect wanted = new Effect.Move(Rules.PATIENT, Relation.HELD_BY, Rules.ACTOR);
        return rules.actions().values().stream()
                .filter(action -> action.instrument() == null)
                .filter(action -> action.outcome(ActionKind.ALWAYS).effects().contains(wanted))
                .findFirst()
                .orElse(null);
    }

    @Override
    public ThingId self() {
        return self;
    }

    @Override
    public boolean isOwnName(@NonNull String noun) {
        return noun.startsWith(PackLanguage.PROPER) && self != null && fits(self, noun);
    }

    @Override
    public ThingId speaker() {
        return speaker;
    }

    @Override
    public Collection<ThingId> known() {
        if (places.isEmpty()) {
            return things.keySet();
        }
        final Set<ThingId> out = new LinkedHashSet<>(things.keySet());
        out.addAll(places);
        return out;
    }

    private Blueprint kind(@NonNull ThingId thing) {
        return packs.blueprint(things.get(thing).blueprint());
    }

    private State state(@NonNull ThingId thing, @NonNull String group) {
        for (State state : things.get(thing).states()) {
            if (state.group().equals(group)) {
                return state;
            }
        }
        return null;
    }

    /**
     * Whether a word's quality is true of a thing.
     *
     * @param thing The thing.
     * @param quality What the word was added as.
     * @return True if so.
     */
    private boolean fits(@NonNull ThingId thing, @NonNull String quality) {
        final int end = quality.indexOf(' ') + 1;
        final String what = quality.substring(end);
        if (Places.isPlace(thing)) {
            return switch (quality.substring(0, end)) {
                case PackLanguage.AREA -> what.equals(Places.areaOf(packs, thing).toString());
                case PackLanguage.MAP ->
                        Places.isWay(thing)
                                && what.equals(
                                        packs.maps()
                                                .get(thing.map())
                                                .links()
                                                .get(Places.name(thing))
                                                .to());
                default -> false;
            };
        }
        final Blueprint kind = kind(thing);
        return switch (quality.substring(0, end)) {
            case PackLanguage.KIND -> what.equals(kind.id());
            case PackLanguage.THING -> what.equals(thing.toString());
            case PackLanguage.MATERIAL -> what.equals(kind.material());
            case PackLanguage.TAG -> kind.has(what);
                // Only those who know someone know what they are called
            case PackLanguage.PROPER -> party.contains(thing) && fits(thing, what);
            default ->
                    things.get(thing).states().stream()
                            .anyMatch(state -> what.equals(state.toString()));
        };
    }

    @Override
    public boolean isCalled(@NonNull ThingId thing, @NonNull String noun) {
        return fits(thing, noun);
    }

    @Override
    public boolean is(@NonNull ThingId thing, @NonNull String adjective) {
        return fits(thing, adjective);
    }

    @Override
    public boolean isAt(@NonNull ThingId thing, @NonNull String relation, @NonNull ThingId place) {
        if (Places.isPlace(thing)) {
            return false;
        }
        if (Places.isPlace(place)) {
            return (Relation.IN.getKey().equals(relation) || NEAR.equals(relation))
                    && isFrom(thing, place);
        }
        if (NEAR.equals(relation)) {
            return isNear(thing, place);
        }
        if (CARRIED.equals(relation)) {
            return kind(place).has(Relation.HELD_BY.getHolderTag()) && isFrom(thing, place);
        }
        final ThingView view = things.get(thing);
        return place.equals(view.holder()) && relation.equals(view.relation().getKey());
    }

    private boolean isNear(@NonNull ThingId thing, @NonNull ThingId other) {
        final Position here = things.get(thing).at();
        final Position there = things.get(other).at();
        final Size size = kind(other).size();
        final int reach =
                size == null
                        ? 0
                        : Math.max(size.radius(), Math.max(size.width(), size.depth()) / 2);
        return !thing.equals(other)
                && here.map().equals(there.map())
                && here.at().distance(there.at()) <= (double) reach + NEAR_DISTANCE;
    }

    @Override
    public boolean isFrom(@NonNull ThingId thing, @NonNull ThingId place) {
        if (Places.isPlace(thing)) {
            return false;
        }
        if (Places.isPlace(place)) {
            final Position at = things.get(thing).at();
            return at.map().equals(place.map()) && Places.shape(packs, place).contains(at.at());
        }
        ThingView view = things.get(thing);
        // What is remembered can be out of date, even so that things are in each other
        for (int i = 0; i < things.size() && view != null && view.holder() != null; ++i) {
            if (view.holder().equals(place)) {
                return true;
            }
            view = things.get(view.holder());
        }
        return false;
    }

    @Override
    public boolean areAlike(@NonNull ThingId one, @NonNull ThingId other) {
        if (one.equals(other)) {
            return true;
        }
        if (Places.isPlace(one) || Places.isPlace(other)) {
            return Places.isPlace(one)
                    && Places.isPlace(other)
                    && Places.areaOf(packs, one).equals(Places.areaOf(packs, other));
        }
        final ThingView view = things.get(one);
        final ThingView second = things.get(other);
        return view.blueprint().equals(second.blueprint())
                && Set.copyOf(view.states()).equals(Set.copyOf(second.states()))
                && things.values().stream()
                        .noneMatch(
                                thing ->
                                        one.equals(thing.holder()) || other.equals(thing.holder()));
    }

    @Override
    public boolean areOneKind(@NonNull ThingId one, @NonNull ThingId other) {
        if (Places.isPlace(one) || Places.isPlace(other)) {
            return one.equals(other);
        }
        return kind(one).equals(kind(other));
    }

    @Override
    public boolean isCarried(@NonNull ThingId thing) {
        return self != null && isFrom(thing, self);
    }

    private boolean isHeld(@NonNull ThingId thing) {
        final ThingView view = things.get(thing);
        return self != null
                && view != null
                && self.equals(view.holder())
                && view.relation() == Relation.HELD_BY;
    }

    /**
     * Whether another creature has something on it.
     *
     * @param thing The thing.
     * @return True if so.
     */
    private boolean isSomeoneElses(@NonNull ThingId thing) {
        return things.keySet().stream()
                .filter(other -> !other.equals(self))
                .anyMatch(other -> isAt(thing, CARRIED, other));
    }

    @Override
    public long distance(@NonNull ThingId thing) {
        if (self == null || isCarried(thing)) {
            return 0;
        }
        final Position here = things.get(self).at();
        if (Places.isPlace(thing)) {
            return (long) here.at().distance(Places.middle(Places.shape(packs, thing)));
        }
        final Position there = things.get(thing).at();
        return here.map().equals(there.map())
                ? (long) here.at().distance(there.at())
                : Long.MAX_VALUE;
    }

    @Override
    public int against(@NonNull String action, @NonNull Map<String, ThingId> involved) {
        final int[] out = new int[1];
        judge(action, involved, (weight, key, arguments) -> out[0] += weight);
        return out[0];
    }

    @Override
    public List<String> objections(@NonNull String action, @NonNull Map<String, ThingId> involved) {
        final List<String> out = new ArrayList<>();
        judge(
                action,
                involved,
                (weight, key, arguments) -> out.add(RpgStrings.format(key, arguments)));
        return out;
    }

    /** Told about each thing that speaks against doing something. */
    @FunctionalInterface
    private interface Objections {
        /**
         * Something speaks against it.
         *
         * @param weight How much.
         * @param key The key of the message that tells what.
         * @param arguments What goes into the message.
         */
        void add(int weight, @NonNull String key, Object... arguments);
    }

    /**
     * Find everything that speaks against doing something, as far as the player can know.
     *
     * @param action The action's ID.
     * @param involved Who and what it involves, by role.
     * @param out Told about each thing.
     */
    private void judge(
            @NonNull String action,
            @NonNull Map<String, ThingId> involved,
            @NonNull Objections out) {
        final GameCommand command = GameCommand.of(action).orElse(null);
        if (command != null) {
            judge(command, involved.get(Rules.PATIENT), out);
            return;
        }
        for (ThingId thing : involved.values()) {
            if (Places.isPlace(thing)) {
                out.add(NOT_A_THING, "AGAINST_PLACE", Places.name(thing));
                return;
            }
        }
        final ActionKind kind = packs.rules().actions().get(action);
        final Scene scene = new Scene(kind, involved);
        final ThingId patient = scene.patient;
        final ThingId instrument = involved.get(Rules.INSTRUMENT);
        if (patient != null) {
            judge(kind.patient(), patient, out);
            final boolean isSelf = patient.equals(self);
            if (kind.self() == ActionKind.Self.NEVER && isSelf) {
                out.add(1, "AGAINST_SELF");
            }
            if (kind.self() == ActionKind.Self.ONLY && self != null && !isSelf) {
                out.add(1, "AGAINST_OTHERS");
            }
            if (isSomeoneElses(patient)) {
                out.add(1, "AGAINST_SOMEONE_ELSES", patient.id());
            }
            if (patient.equals(instrument)) {
                out.add(1, "AGAINST_SAME", patient.id());
            }
        }
        if (instrument != null) {
            if (kind.instrument() != null) {
                judge(kind.instrument(), instrument, out);
            }
            if (!isHeld(instrument) && !canTake(instrument)) {
                out.add(1, "AGAINST_OUT_OF_REACH", instrument.id());
            }
        }
        scene.judge(kind, out);
    }

    /**
     * Find everything that speaks against doing something that isn't an action of the rules.
     *
     * @param command What.
     * @param thing What it is about, or null.
     * @param out Told about each thing.
     */
    private void judge(@NonNull GameCommand command, ThingId thing, @NonNull Objections out) {
        if (thing == null) {
            return;
        }
        final boolean isPlace = Places.isPlace(thing);
        final boolean isGood =
                switch (command) {
                    case GO_TO -> isPlace || !isCarried(thing) && !thing.equals(self);
                    case LEAVE -> link(thing) != null;
                    case FOLLOW -> !isPlace && !thing.equals(self) && isCreature(thing);
                    case PLAY_AS -> party.contains(thing);
                    case LOOK_IN -> !isPlace && kind(thing).has(Relation.IN.getHolderTag());
                    default -> !isPlace;
                };
        if (!isGood) {
            out.add(isPlace ? NOT_A_THING : 1, "AGAINST_COMMAND", thing.id());
        }
        // Whoever acts can be anywhere, but only gets to what is on the same map
        if (command != GameCommand.PLAY_AS
                && !isPlace
                && self != null
                && !things.get(thing).at().map().equals(things.get(self).at().map())) {
            out.add(1, "AGAINST_ELSEWHERE", thing.id());
        }
    }

    private boolean isCreature(@NonNull ThingId thing) {
        return kind(thing).has(Relation.HELD_BY.getHolderTag());
    }

    /**
     * The way to another map that something is, or that goes through it.
     *
     * @param thing A way, an area or a door.
     * @return The way, or null if there is none.
     */
    private MapLink link(@NonNull ThingId thing) {
        final GameMap map = packs.maps().get(thing.map());
        if (Places.isWay(thing)) {
            return map.links().get(Places.name(thing));
        }
        return map.links().values().stream()
                .filter(
                        link ->
                                Places.isArea(thing)
                                        ? link.area().equals(Places.name(thing))
                                        : thing.id().equals(link.through()))
                .findFirst()
                .orElse(null);
    }

    @Override
    public List<ThingId> usual(@NonNull String action, @NonNull String role) {
        return GameCommand.LEAVE.getId().equals(action)
                ? places.stream().filter(Places::isWay).toList()
                : List.of();
    }

    /**
     * Find out whether a thing is what it should be. It is worse if it never could than if it is
     * only in the wrong state.
     *
     * @param selector What it should be.
     * @param thing The thing.
     * @param out Told if it isn't.
     */
    private void judge(
            @NonNull Selector selector, @NonNull ThingId thing, @NonNull Objections out) {
        final Blueprint kind = kind(thing);
        if (selector.fits(
                thing.toString(), kind, group -> state(thing, group), packs.definitions())) {
            return;
        }
        if (selector.canBe(kind, packs.definitions())) {
            out.add(1, "AGAINST_STATE", thing.id(), selector);
        } else {
            out.add(2, "AGAINST_KIND", thing.id(), selector);
        }
    }

    private boolean canTake(@NonNull ThingId thing) {
        return take != null && against(take.id(), Map.of(Rules.PATIENT, thing)) == 0;
    }

    /** Who and what something would involve, as far as is known. */
    private final class Scene implements Scope {
        private final ThingId patient;
        private final ThingId instrument;

        private Scene(@NonNull ActionKind kind, @NonNull Map<String, ThingId> involved) {
            final ThingId given = involved.get(Rules.PATIENT);
            patient = given == null && kind.self() == ActionKind.Self.ONLY ? self : given;
            final ThingId with = involved.get(Rules.INSTRUMENT);
            // Bare hands count as whoever they are
            instrument = with == null && kind.instrument() == null ? self : with;
        }

        /**
         * Who or what has a role.
         *
         * @param role The role.
         * @return The thing.
         */
        private ThingId get(@NonNull String role) {
            final ThingId out =
                    switch (role) {
                        case Rules.ACTOR -> self;
                        case Rules.PATIENT -> patient;
                        case Rules.INSTRUMENT -> instrument;
                        default -> null;
                    };
            if (out == null) {
                throw new UnknowableException();
            }
            return out;
        }

        /**
         * Find out whether the first thing anyone would be told is why it can't be done.
         *
         * @param kind The action.
         * @param out Told if the player can know that.
         */
        private void judge(@NonNull ActionKind kind, @NonNull Objections out) {
            for (ActionKind.Need need : kind.needs()) {
                if (!mayBe(need.test())) {
                    out.add(1, "AGAINST_NEED", need.test());
                    return;
                }
            }
            for (Effect effect : kind.outcome(ActionKind.ALWAYS).effects()) {
                if (effect instanceof Effect.Move move && isPointless(move)) {
                    out.add(1, "AGAINST_POINTLESS");
                    return;
                }
            }
        }

        /**
         * Whether something could be true.
         *
         * @param test What.
         * @return False only if the player can know that it isn't.
         */
        private boolean mayBe(@NonNull Formula test) {
            try {
                return test.isTrue(this);
            } catch (UnknowableException e) {
                return true;
            }
        }

        /**
         * Whether something is already where it would be put, or can't ever be.
         *
         * @param move Where that is.
         * @return True if so.
         */
        private boolean isPointless(@NonNull Effect.Move move) {
            try {
                final ThingId what = get(move.what());
                final ThingView view = things.get(what);
                if (move.relation() == null) {
                    return view.holder() == null;
                }
                final ThingId holder = get(move.holder());
                return holder.equals(what)
                        || isFrom(holder, what)
                        || holder.equals(view.holder()) && view.relation() == move.relation();
            } catch (UnknowableException e) {
                return false;
            }
        }

        @Override
        public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
            if (name.role() == null) {
                throw new UnknowableException();
            }
            final ThingId thing = get(name.role());
            if (!name.name().startsWith(Rules.CARRIED)) {
                return own(thing, name.name(), dice);
            }
            final String stat = name.name().substring(Rules.CARRIED.length());
            return things.keySet().stream()
                    .filter(other -> isFrom(other, thing))
                    .mapToLong(other -> own(other, stat, dice))
                    .sum();
        }

        private long own(@NonNull ThingId thing, @NonNull String name, @NonNull Dice dice) {
            if (packs.rules().isPool(name)) {
                throw new UnknowableException();
            }
            return packs.rules().number(kind(thing), name, dice);
        }

        @Override
        public boolean has(@NonNull String role, @NonNull String tag) {
            return kind(get(role)).has(tag);
        }

        @Override
        public boolean is(@NonNull String role, @NonNull String state) {
            final State wanted = State.parse(state).orElseThrow();
            return wanted.equals(state(get(role), wanted.group()));
        }

        @Override
        public boolean carries(@NonNull String holder, @NonNull String role) {
            return isFrom(get(role), get(holder));
        }
    }

    @Override
    public KnownWorld after(@NonNull Order<ThingId> order) {
        if (GameCommand.of(order.action()).isPresent()
                || order.things().values().stream().anyMatch(Places::isPlace)) {
            return this;
        }
        final ActionKind kind = packs.rules().actions().get(order.action());
        final Scene scene = new Scene(kind, order.things());
        final Map<ThingId, ThingView> now = new LinkedHashMap<>(things);
        final ThingId instrument = order.things().get(Rules.INSTRUMENT);
        if (instrument != null && self != null) {
            put(now, instrument, Relation.HELD_BY, self);
        }
        for (Effect effect : kind.outcome(ActionKind.ALWAYS).effects()) {
            apply(now, scene, effect);
        }
        return new KnownWorld(packs, speaker, self, party, now, places, take);
    }

    /**
     * Change what is known the way an effect would. Only what is certain counts, so anything that
     * depends on a check or other rules is left as it is.
     *
     * @param now What is known, to be changed.
     * @param scene Who and what is involved.
     * @param effect The effect.
     */
    private static void apply(
            @NonNull Map<ThingId, ThingView> now, @NonNull Scene scene, @NonNull Effect effect) {
        try {
            if (effect instanceof Effect.Move move) {
                put(
                        now,
                        scene.get(move.what()),
                        move.relation(),
                        move.holder() == null ? null : scene.get(move.holder()));
            } else if (effect instanceof Effect.SetState(State state)) {
                set(now, scene.get(Rules.PATIENT), state);
            } else if (effect instanceof Effect.To(List<String> targets, Effect.SetState set)) {
                for (String target : targets) {
                    set(now, scene.get(target), set.state());
                }
            }
        } catch (UnknowableException e) {
            // It is done to something nobody was told about
        }
    }

    private static void put(
            @NonNull Map<ThingId, ThingView> now,
            @NonNull ThingId thing,
            Relation relation,
            ThingId holder) {
        now.computeIfPresent(
                thing,
                (id, view) ->
                        new ThingView(
                                id,
                                view.blueprint(),
                                holder == null || !now.containsKey(holder)
                                        ? view.at()
                                        : now.get(holder).at(),
                                relation,
                                holder,
                                view.states(),
                                view.lostAt(),
                                false));
    }

    private static void set(
            @NonNull Map<ThingId, ThingView> now, @NonNull ThingId thing, @NonNull State state) {
        now.computeIfPresent(
                thing,
                (id, view) -> {
                    final List<State> states = new ArrayList<>(view.states());
                    states.replaceAll(old -> old.group().equals(state.group()) ? state : old);
                    return new ThingView(
                            id,
                            view.blueprint(),
                            view.at(),
                            view.relation(),
                            view.holder(),
                            states,
                            view.lostAt(),
                            view.undisturbed());
                });
    }

    @Override
    public Optional<World<ThingId>> as(@NonNull ThingId who) {
        return things.containsKey(who) && party.contains(who)
                ? Optional.of(as(who, things))
                : Optional.empty();
    }

    private KnownWorld as(ThingId who, @NonNull Map<ThingId, ThingView> known) {
        return new KnownWorld(packs, speaker, who, party, known, places, take);
    }

    /**
     * The steps that do what someone wants, without what the game itself does. See {@link #deeds}.
     *
     * @param wanted What they want, understood in this world.
     * @return The steps, for the character in {@link Answer.Understood#who()}.
     */
    public List<Step> steps(@NonNull Answer.Understood<ThingId> wanted) {
        return deeds(wanted).stream()
                .filter(Deed.Do.class::isInstance)
                .map(deed -> ((Deed.Do) deed).step())
                .toList();
    }

    /**
     * What there is to do for someone to get what they want. What it takes and isn't in their hands
     * yet is taken first.
     *
     * @param wanted What they want, understood in this world.
     * @return It, for the character in {@link Answer.Understood#who()}.
     */
    public List<Deed> deeds(@NonNull Answer.Understood<ThingId> wanted) {
        KnownWorld world = as(wanted.who(), things);
        final List<Deed> out = new ArrayList<>();
        for (Order<ThingId> order : wanted.orders()) {
            final GameCommand command = GameCommand.of(order.action()).orElse(null);
            if (command != null) {
                out.addAll(world.deeds(command, order.things().get(Rules.PATIENT)));
                continue;
            }
            final ThingId instrument = order.things().get(Rules.INSTRUMENT);
            if (instrument != null && take != null && !world.isHeld(instrument)) {
                out.add(new Deed.Do(new Step.Act(take.id(), instrument, null)));
            }
            final ThingId patient = order.things().getOrDefault(Rules.PATIENT, wanted.who());
            if (world.hasToBeFetched(order, patient)) {
                out.add(new Deed.Do(new Step.Act(take.id(), patient, null)));
            }
            out.add(new Deed.Do(new Step.Act(order.action(), patient, instrument)));
            world = world.after(order);
        }
        return out;
    }

    /**
     * Whether something can only be done to a thing in one's hands, and it isn't there yet.
     *
     * @param order What is to be done.
     * @param patient The thing.
     * @return True if taking it first would help. It is never so for letting go of something, since
     *     nobody means to pick it up for that.
     */
    private boolean hasToBeFetched(@NonNull Order<ThingId> order, @NonNull ThingId patient) {
        if (take == null
                || patient.equals(self)
                || Places.isPlace(patient)
                || isCarried(patient)
                || packs
                        .rules()
                        .actions()
                        .get(order.action())
                        .outcome(ActionKind.ALWAYS)
                        .effects()
                        .stream()
                        .anyMatch(
                                effect ->
                                        effect instanceof Effect.Move move
                                                && Rules.PATIENT.equals(move.what()))
                || !canTake(patient)) {
            return false;
        }
        final Map<ThingId, ThingView> now = new LinkedHashMap<>(things);
        put(now, patient, Relation.HELD_BY, self);
        return as(self, now).against(order.action(), order.things())
                < against(order.action(), order.things());
    }

    private List<Deed> deeds(@NonNull GameCommand command, ThingId thing) {
        return switch (command) {
            case GO_TO -> {
                if (Places.isArea(thing)) {
                    yield List.of(new Deed.Do(new Step.WalkInto(thing.map(), Places.name(thing))));
                }
                yield List.of(
                        new Deed.Do(
                                Places.isWay(thing)
                                        ? new Step.Leave(thing.map(), Places.name(thing))
                                        : new Step.GoTo(thing)));
            }
            case LEAVE -> {
                final MapLink link = link(thing);
                // The server knows best what to say about what is no way out
                yield List.of(
                        new Deed.Do(
                                new Step.Leave(
                                        thing.map(), link == null ? thing.id() : link.id())));
            }
            case FOLLOW -> List.of(new Deed.Do(new Step.Follow(thing)));
            case LOOK_IN ->
                    isCarried(thing) || Places.isPlace(thing)
                            ? List.of(new Deed.Command(command, thing))
                            : List.of(
                                    new Deed.Do(new Step.GoTo(thing)),
                                    new Deed.Command(command, thing));
            default -> List.of(new Deed.Command(command, thing));
        };
    }
}
