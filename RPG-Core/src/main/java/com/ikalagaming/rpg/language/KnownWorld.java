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
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Check;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Effect;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Hands;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.rules.Odds;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.rules.Selector;
import com.ikalagaming.rpg.rules.Skills;
import com.ikalagaming.rpg.rules.Trade;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.Set;
import java.util.TreeMap;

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

    /** How much a click means each command. Actions say it in their files, mostly from 1 to 99. */
    private static final Map<GameCommand, Integer> CLICKS =
            Map.of(
                    GameCommand.PLAY_AS, 200,
                    GameCommand.LEAVE, 100,
                    GameCommand.TALK, 90,
                    GameCommand.LOOK_IN, 25,
                    GameCommand.GO_TO, 1);

    /** The commands that are about a thing, in the order they are offered. */
    private static final List<GameCommand> OFFERED =
            List.of(
                    GameCommand.PLAY_AS,
                    GameCommand.LEAVE,
                    GameCommand.TALK,
                    GameCommand.TRADE,
                    GameCommand.LOOK_IN,
                    GameCommand.GO_TO,
                    GameCommand.FOLLOW);

    /** The packs. */
    private final LoadedPacks packs;

    /** The character of whoever types, or null. */
    private final ThingId speaker;

    /** Whoever acts, or null. */
    private final ThingId self;

    /** Whom the player can tell what to do. */
    private final Set<ThingId> party;

    /** Whose names the player knows besides those. */
    private final Set<ThingId> introduced;

    /** What the player knows about each thing. */
    private final Map<ThingId, ThingView> things;

    /** The areas the player knows on the map of whoever acts, and the ways from there. */
    private final Set<ThingId> places;

    /** What can be bought and sold right now. */
    private final Stock stock;

    /** How to get hold of something, or null if there is no way. */
    private final ActionKind take;

    /**
     * What can be bought and sold.
     *
     * @param with Who sells and buys it, or null if nobody does.
     * @param wares What can be bought.
     * @param goods What can be sold.
     */
    public record Stock(ThingId with, @NonNull Set<ThingId> wares, @NonNull Set<ThingId> goods) {
        /** Nobody trades. */
        public static final Stock NONE = new Stock(null, Set.of(), Set.of());

        /** Makes the collections unchangeable. */
        public Stock {
            wares = Set.copyOf(wares);
            goods = Set.copyOf(goods);
        }
    }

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
        this(
                packs,
                self,
                self,
                Set.copyOf(party),
                Set.of(),
                byId(things),
                Set.of(),
                Stock.NONE,
                taking(packs.rules()));
    }

    /**
     * This, with others whose names the player knows.
     *
     * @param others Who.
     * @return What they know with that.
     */
    public KnownWorld introducedTo(@NonNull Collection<ThingId> others) {
        return new KnownWorld(
                packs, speaker, self, party, Set.copyOf(others), things, places, stock, take);
    }

    /**
     * This, while whoever acts trades with someone.
     *
     * @param traded What can be bought and sold.
     * @return What they know with that.
     */
    public KnownWorld trading(@NonNull Stock traded) {
        return new KnownWorld(
                packs, speaker, self, party, introduced, things, places, traded, take);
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
        return new KnownWorld(packs, speaker, self, party, introduced, things, now, stock, take);
    }

    private KnownWorld(
            LoadedPacks packs,
            ThingId speaker,
            ThingId self,
            Set<ThingId> party,
            Set<ThingId> introduced,
            Map<ThingId, ThingView> things,
            Set<ThingId> places,
            Stock stock,
            ActionKind take) {
        this.packs = packs;
        this.speaker = speaker;
        this.self = self;
        this.places = Collections.unmodifiableSet(places);
        this.party = party;
        this.introduced = introduced;
        this.things = Collections.unmodifiableMap(things);
        this.stock = stock;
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
                .filter(action -> !freesHands(action))
                .findFirst()
                .orElse(null);
    }

    private static boolean freesHands(@NonNull ActionKind action) {
        return action.outcome(ActionKind.ALWAYS).effects().contains(new Effect.FreeHands());
    }

    /**
     * The action that has someone hold something whatever else they hold.
     *
     * @return The action, or null if there is none.
     */
    private ActionKind equipping() {
        return packs.rules().actions().values().stream()
                .filter(action -> action.instrument() == null && freesHands(action))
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
            case PackLanguage.PROPER ->
                    (party.contains(thing) || introduced.contains(thing)) && fits(thing, what);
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

    /** Whether whoever acts can use something without having to get it out of anything first. */
    private boolean isAtHand(@NonNull ThingId thing) {
        final ThingView view = things.get(thing);
        return isHeld(thing)
                || self != null
                        && view != null
                        && self.equals(view.holder())
                        && view.relation() == Relation.CARRIED_BY;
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
            final ThingId other = involved.get(Rules.INSTRUMENT);
            if (other != null && !other.equals(stock.with())) {
                out.add(1, "AGAINST_COMMAND", other.id());
            }
            return;
        }
        final ActionKind kind = packs.rules().actions().get(action);
        for (Map.Entry<String, ThingId> entry : involved.entrySet()) {
            final ThingId thing = entry.getValue();
            if (Places.isPlace(thing)) {
                if (Rules.INSTRUMENT.equals(entry.getKey()) || !mayAimAt(kind, thing)) {
                    out.add(NOT_A_THING, "AGAINST_PLACE", Places.name(thing));
                    return;
                }
                final Map<String, ThingId> rest = new LinkedHashMap<>(involved);
                rest.remove(Rules.PATIENT);
                judge(action, rest, out);
                return;
            }
        }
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
                    case TALK ->
                            !isPlace
                                    && !party.contains(thing)
                                    && !thing.equals(self)
                                    && packs.talks().of(kind(thing).id(), packs.definitions())
                                            != null;
                    case TRADE -> !isPlace && !thing.equals(self) && mayTrade(thing);
                    case BUY, ASK_FOR -> stock.wares().contains(thing);
                    case SELL, OFFER -> stock.goods().contains(thing);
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

    /** Whether someone trades, as far as the player can know. */
    private boolean mayTrade(@NonNull ThingId whom) {
        final Trade trade = packs.rules().trade();
        return trade != null
                && !party.contains(whom)
                && isCreature(whom)
                && new Scene(whom).mayBe(trade.with());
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

        /** The names that aren't anybody's. */
        private final Map<String, Long> locals = new HashMap<>();

        /** Whether only what never changes counts as known. */
        private boolean isTimeless;

        private Scene(@NonNull ActionKind kind, @NonNull Map<String, ThingId> involved) {
            final ThingId given = involved.get(Rules.PATIENT);
            patient = given == null && kind.self() == ActionKind.Self.ONLY ? self : given;
            final ThingId with = involved.get(Rules.INSTRUMENT);
            // Bare hands count as whoever they are
            instrument = with == null && kind.instrument() == null ? self : with;
        }

        /**
         * Whom to trade with.
         *
         * @param whom Who.
         */
        private Scene(@NonNull ThingId whom) {
            patient = whom;
            instrument = null;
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
                        case Rules.PATIENT, Trade.TRADER -> patient;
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
         * Why it can't be done.
         *
         * @param kind The action.
         * @return The ID of the message that says so, or null if the player knows of nothing.
         */
        private String obstacle(@NonNull ActionKind kind) {
            for (ActionKind.Need need : kind.needs()) {
                if (!mayBe(need.test())) {
                    return need.say();
                }
            }
            for (Effect effect : kind.outcome(ActionKind.ALWAYS).effects()) {
                if (effect instanceof Effect.Move move && isPointless(move)) {
                    return MessageIds.ACTION_ALREADY;
                }
            }
            return null;
        }

        /**
         * Whether it can't be done because of what things are, or because it is so already.
         *
         * @param kind The action.
         * @return True if so.
         */
        private boolean isNever(@NonNull ActionKind kind) {
            isTimeless = true;
            final boolean out = obstacle(kind) != null;
            isTimeless = false;
            return out;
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
            if (isTimeless || name.role() == null && !locals.containsKey(name.name())) {
                throw new UnknowableException();
            }
            if (name.role() == null) {
                return locals.get(name.name());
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
            final long full = packs.rules().number(kind(thing), name, dice);
            if (!packs.rules().isPool(name)) {
                return full;
            }
            // Everyone can see how well something is, but only while they see it
            final Info.Health health = packs.rules().info().health();
            if (health == null || !health.pool().equals(name) || !things.get(thing).inSight()) {
                throw new UnknowableException();
            }
            return full - things.get(thing).missing(name);
        }

        @Override
        public boolean has(@NonNull String role, @NonNull String tag) {
            return kind(get(role)).has(tag);
        }

        @Override
        public boolean is(@NonNull String role, @NonNull String state) {
            if (isTimeless) {
                throw new UnknowableException();
            }
            final State wanted = State.parse(state).orElseThrow();
            return wanted.equals(state(get(role), wanted.group()));
        }

        @Override
        public boolean carries(@NonNull String holder, @NonNull String role) {
            return isFrom(get(role), get(holder));
        }

        @Override
        public boolean holds(@NonNull String holder, @NonNull String role) {
            final ThingView view = things.get(get(role));
            return view.relation() == Relation.HELD_BY && get(holder).equals(view.holder());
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
        if (instrument != null && self != null && !isAtHand(instrument)) {
            put(now, instrument, Relation.HELD_BY, self);
        }
        for (Effect effect : kind.outcome(ActionKind.ALWAYS).effects()) {
            apply(now, scene, effect);
        }
        return new KnownWorld(packs, speaker, self, party, introduced, now, places, stock, take);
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
        return new KnownWorld(packs, speaker, who, party, introduced, known, places, stock, take);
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
            out.addAll(world.deeds(order));
            world = world.after(order);
        }
        return out;
    }

    /**
     * Something to do, for {@link #deeds(Order)}.
     *
     * @param action The ID of an action or a {@link GameCommand}.
     * @param involved Who and what it involves, by role.
     * @return It.
     */
    public static Order<ThingId> order(
            @NonNull String action, @NonNull Map<String, ThingId> involved) {
        return new Order<>(action, new TreeMap<>(involved), Set.of());
    }

    /**
     * What there is to do for whoever acts to get something done, see {@link
     * #deeds(Answer.Understood)}. Clicking and typing both come to this.
     *
     * @param order What is to be done.
     * @return It.
     */
    public List<Deed> deeds(@NonNull Order<ThingId> order) {
        final GameCommand command = GameCommand.of(order.action()).orElse(null);
        if (command != null) {
            return deeds(command, order.things().get(Rules.PATIENT));
        }
        final ThingId patient = order.things().getOrDefault(Rules.PATIENT, self);
        final ThingId instrument =
                order.things()
                        .getOrDefault(
                                Rules.INSTRUMENT,
                                wielded(packs.rules().actions().get(order.action()), patient));
        final List<Deed> out =
                new ArrayList<>(fetching(packs.rules().actions().get(order.action()), instrument));
        if (Places.isPlace(patient)) {
            out.add(
                    new Deed.Do(
                            new Step.ActAt(
                                    order.action(),
                                    patient.map(),
                                    Places.middle(Places.shape(packs, patient)),
                                    instrument,
                                    turn(order.action(), instrument))));
            return out;
        }
        if (hasToBeFetched(order, patient)) {
            out.add(new Deed.Do(new Step.Act(take.id(), patient, null)));
        }
        out.add(new Deed.Do(new Step.Act(order.action(), patient, instrument)));
        return out;
    }

    /**
     * What there is to do for whoever acts to do something to a place that has no name.
     *
     * @param action The ID of an action that can be aimed at places.
     * @param at The place, on the map of whoever acts.
     * @param instrument What to do it with.
     * @param turn How much further to turn that, in thousandths of a degree.
     * @return It.
     */
    public List<Deed> deedsAt(
            @NonNull String action, @NonNull Point at, @NonNull ThingId instrument, int turn) {
        final List<Deed> out =
                new ArrayList<>(fetching(packs.rules().actions().get(action), instrument));
        out.add(
                new Deed.Do(
                        new Step.ActAt(
                                action,
                                things.get(self).at().map(),
                                at,
                                instrument,
                                turn(action, instrument) + turn)));
        return out;
    }

    /** How something is turned afterwards. Moving it keeps that, and what flies lands anyhow. */
    private int turn(@NonNull String action, @NonNull ThingId instrument) {
        return packs.rules().actions().get(action).isMoving() && !isCarried(instrument)
                ? things.get(instrument).at().turn()
                : 0;
    }

    private List<Deed> fetching(@NonNull ActionKind kind, ThingId instrument) {
        final ActionKind equip = kind.inHand() ? equipping() : null;
        final ActionKind first = equip == null ? take : equip;
        return instrument != null
                        && first != null
                        && !(equip == null ? isAtHand(instrument) : isHeld(instrument))
                ? List.of(new Deed.Do(new Step.Act(first.id(), instrument, null)))
                : List.of();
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
                || !things.containsKey(patient)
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
            case TALK -> List.of(new Deed.Do(new Step.Talk(thing)));
            case TRADE -> List.of(new Deed.Do(new Step.Trade(thing)));
            case LOOK_IN ->
                    isCarried(thing) || Places.isPlace(thing)
                            ? List.of(new Deed.Command(command, thing))
                            : List.of(
                                    new Deed.Do(new Step.GoTo(thing)),
                                    new Deed.Command(command, thing));
            default -> List.of(new Deed.Command(command, thing));
        };
    }

    /**
     * The commands that can be offered for a thing, see {@link #choices}.
     *
     * @return The commands.
     */
    public static List<GameCommand> offered() {
        final List<GameCommand> out = new ArrayList<>(OFFERED);
        out.add(GameCommand.INSPECT);
        return out;
    }

    /**
     * Whether an action can be done to an area.
     *
     * @param kind The action.
     * @param place What stands for a place.
     * @return True if so.
     */
    private static boolean mayAimAt(@NonNull ActionKind kind, @NonNull ThingId place) {
        return kind.aim() != null && kind.aim().place() != null && Places.isArea(place);
    }

    /**
     * Everything whoever acts can do with a thing, or could if something about it was different.
     * What would never make sense isn't in here.
     *
     * @param thing The thing.
     * @return What can be done, what the thing is used for after what is done to it, and at last
     *     finding out about it.
     */
    public List<Choice> choices(@NonNull ThingId thing) {
        final List<Choice> out = new ArrayList<>();
        if (self == null || !things.containsKey(thing)) {
            return out;
        }
        final List<ActionKind> actions = List.copyOf(packs.rules().actions().values());
        actions.forEach(kind -> addTo(kind, thing, out));
        if (!thing.equals(self)) {
            actions.stream()
                    .filter(kind -> isUsedFor(thing, kind))
                    .forEach(kind -> out.add(with(kind, thing, null, 0)));
        }
        for (GameCommand command : OFFERED) {
            if (isOffered(command, thing)) {
                final Choice.Reason reason =
                        command == GameCommand.LEAVE && isClosed(thing)
                                ? new Choice.Reason(
                                        MessageIds.LEAVE_CLOSED, Map.of(MessageIds.WHO, self))
                                : null;
                out.add(command(command, reason));
            }
        }
        // What a click means comes first, and what one might regret last
        out.sort(Comparator.comparingLong(Choice::click).reversed().thenComparing(Choice::harms));
        out.add(command(GameCommand.INSPECT, null));
        return out;
    }

    /**
     * Whether a menu should offer to do something with a thing, to something that is still to be
     * picked. What it can't be used for as it is now isn't, since nobody would look for that there.
     *
     * @param thing The thing.
     * @param kind The action.
     * @return True if so.
     */
    private boolean isUsedFor(@NonNull ThingId thing, @NonNull ActionKind kind) {
        return kind.instrument() != null
                && (isCarried(thing)
                        ? kind.menu() != ActionKind.Menu.NEVER
                        : kind.menu() == ActionKind.Menu.ALWAYS && canTake(thing))
                && !isSenseless(kind, null, thing)
                && new Scene(kind, involved(null, thing)).obstacle(kind) == null;
    }

    /**
     * What someone uses for something if nobody says with what.
     *
     * @param kind The action.
     * @param patient What it is done to.
     * @return The best thing in their hands, or null if bare hands are as good or usual.
     */
    private ThingId wielded(@NonNull ActionKind kind, @NonNull ThingId patient) {
        if (kind.best() == null) {
            return null;
        }
        ThingId out = null;
        long most = weigh(kind.best(), kind, involved(patient, null));
        for (ThingId tool : carried()) {
            final long good =
                    !isHeld(tool) || tool.equals(patient)
                            ? Long.MIN_VALUE
                            : weigh(kind.best(), kind, involved(patient, tool));
            if (good > most) {
                most = good;
                out = tool;
            }
        }
        return out;
    }

    /**
     * What whoever acts could use for something that takes a tool, whatever it is done to.
     *
     * @param action The ID of the action.
     * @return What they have on them that would do, what is in their hands first.
     */
    public List<ThingId> instruments(@NonNull String action) {
        final ActionKind kind = packs.rules().actions().get(action);
        return carried().stream().filter(thing -> isUsedFor(thing, kind)).toList();
    }

    /**
     * What it takes to move a thing to a place on the floor, as dragging it there does.
     *
     * @param thing The thing.
     * @return It, with the reason if the thing can't be moved now, or empty if nobody would try.
     */
    public Optional<Choice> moving(@NonNull ThingId thing) {
        if (self == null
                || take == null
                || !things.containsKey(thing)
                || isCreature(thing)
                || isSenseless(take, thing, null) && !isCarried(thing)) {
            return Optional.empty();
        }
        final Choice.Reason reason = isCarried(thing) ? null : whyNot(take.id(), thing, null);
        return packs.rules().actions().values().stream()
                .filter(kind -> kind.isMoving() && !isSenseless(kind, null, thing))
                .findFirst()
                .map(kind -> with(kind, thing, reason, 0));
    }

    /**
     * What dragging a thing onto another means.
     *
     * @param thing What is dragged.
     * @param onto What it is dragged onto.
     * @return It, with the reason if it can't be done now, or empty if it means nothing more than
     *     dragging it to a place there.
     */
    public Optional<Choice> dragged(@NonNull ThingId thing, @NonNull ThingId onto) {
        return packs.rules().actions().values().stream()
                .filter(kind -> kind.drag() != null && !kind.isMoving())
                .filter(kind -> !isSenseless(kind, onto, thing))
                .map(
                        kind ->
                                with(
                                        kind,
                                        thing,
                                        whyNot(kind.id(), onto, thing),
                                        weigh(kind.drag(), kind, involved(onto, thing))))
                .filter(choice -> choice.click() > 0)
                .max(
                        Comparator.comparing((Choice choice) -> choice.reason() == null)
                                .thenComparingLong(Choice::click));
    }

    /**
     * What it takes for whoever acts to have something in their hands, whatever else is in them.
     *
     * @param thing The thing.
     * @return It, with the reason if it can't be done now, or empty if nobody would try.
     */
    public Optional<Choice> toHand(@NonNull ThingId thing) {
        final ActionKind equip = equipping();
        return toSelf(equip == null ? take : equip, thing);
    }

    /**
     * What it takes for whoever acts to put something away on them.
     *
     * @param thing The thing.
     * @return It, with the reason if it can't be done now, or empty if nobody would try.
     */
    public Optional<Choice> toPack(@NonNull ThingId thing) {
        final Effect wanted = new Effect.Move(Rules.PATIENT, Relation.CARRIED_BY, Rules.ACTOR);
        final ActionKind stow =
                packs.rules().actions().values().stream()
                        .filter(kind -> kind.instrument() == null)
                        .filter(kind -> kind.outcome(ActionKind.ALWAYS).effects().contains(wanted))
                        .findFirst()
                        .orElse(null);
        return toSelf(stow == null ? take : stow, thing);
    }

    private Optional<Choice> toSelf(ActionKind kind, @NonNull ThingId thing) {
        if (self == null
                || kind == null
                || !things.containsKey(thing)
                || isSenseless(kind, thing, null)) {
            return Optional.empty();
        }
        return Optional.of(
                new Choice(
                        kind.id(),
                        Rules.PATIENT,
                        List.of(),
                        true,
                        whyNot(kind.id(), thing, null),
                        kind.harms(),
                        0));
    }

    /**
     * Who has something on them, directly or not.
     *
     * @param thing The thing.
     * @return The creature, or empty if nobody does as far as is known.
     */
    public Optional<ThingId> carrier(@NonNull ThingId thing) {
        return things.keySet().stream().filter(other -> isAt(thing, CARRIED, other)).findFirst();
    }

    /**
     * How much someone carries.
     *
     * @param now How much it weighs, in thousandths.
     * @param most How much they can, or 0 if there is no limit.
     */
    public record Load(long now, long most) {}

    /**
     * How much someone carries.
     *
     * @param who Who.
     * @return It, as far as is known.
     */
    public Load load(@NonNull ThingId who) {
        final Hands hands = packs.rules().hands();
        return new Load(
                weight(who) - weightAlone(who),
                hands == null ? 0 : hands.limit(packs.rules(), kind(who)));
    }

    /**
     * How many hands someone has free.
     *
     * @param who Who.
     * @return How many, or 1 if there is no limit to what one can hold.
     */
    public int freeHands(@NonNull ThingId who) {
        final Hands hands = packs.rules().hands();
        return hands == null
                ? 1
                : hands.free(
                        packs.rules(),
                        kind(who),
                        things.values().stream()
                                .filter(view -> who.equals(view.holder()))
                                .filter(view -> view.relation() == Relation.HELD_BY)
                                .map(view -> kind(view.id()))
                                .toList());
    }

    /**
     * How much something weighs with everything on and in it.
     *
     * @param thing The thing.
     * @return How much, in thousandths.
     */
    public long weight(@NonNull ThingId thing) {
        return weightAlone(thing)
                + things.keySet().stream()
                        .filter(other -> isFrom(other, thing))
                        .mapToLong(this::weightAlone)
                        .sum();
    }

    private long weightAlone(@NonNull ThingId thing) {
        final Hands hands = packs.rules().hands();
        return hands == null ? 0 : hands.weight(packs.rules(), kind(thing));
    }

    /**
     * The same with someone else who acts.
     *
     * @param who One of the player's characters.
     * @return What they know, which is what everyone in the party does.
     */
    public KnownWorld actingAs(@NonNull ThingId who) {
        return who.equals(self) ? this : as(who, things);
    }

    private static Choice with(
            @NonNull ActionKind kind, @NonNull ThingId thing, Choice.Reason reason, long click) {
        return new Choice(
                kind.id(), Rules.INSTRUMENT, List.of(thing), false, reason, kind.harms(), click);
    }

    private static Choice command(@NonNull GameCommand command, Choice.Reason reason) {
        return new Choice(
                command.getId(),
                Rules.PATIENT,
                List.of(),
                true,
                reason,
                false,
                CLICKS.getOrDefault(command, 0) * (long) Formula.ONE);
    }

    private boolean isOffered(@NonNull GameCommand command, @NonNull ThingId thing) {
        final int[] against = new int[1];
        judge(command, thing, (weight, key, arguments) -> against[0] += weight);
        return against[0] == 0
                && !(command == GameCommand.PLAY_AS && thing.equals(self))
                && !(command == GameCommand.LOOK_IN && isClosed(thing))
                && !((command == GameCommand.TALK || command == GameCommand.TRADE)
                        && isHelpless(thing));
    }

    private boolean isHelpless(@NonNull ThingId thing) {
        return packs.definitions().turns() != null
                && packs.definitions().turns().helpless().stream()
                        .anyMatch(state -> state.equals(state(thing, state.group())));
    }

    private boolean isClosed(@NonNull ThingId thing) {
        final State openness = state(thing, GameState.OPENNESS);
        return openness != null && !GameState.OPEN.equals(openness);
    }

    /**
     * Add what an action can do to a thing. What takes a tool is offered for the tool instead.
     *
     * @param kind The action.
     * @param thing The thing.
     * @param out Where to add it.
     */
    private void addTo(
            @NonNull ActionKind kind, @NonNull ThingId thing, @NonNull List<Choice> out) {
        if (kind.menu() == ActionKind.Menu.NEVER
                || kind == take && isAtHand(thing)
                || kind.offered() != null
                        && weigh(kind.offered(), kind, Map.of(Rules.PATIENT, thing)) == 0
                || kind.instrument() != null
                || isSenseless(kind, thing, null)) {
            return;
        }
        final Choice.Reason reason = whyNot(kind.id(), thing, null);
        final List<ThingId> usable = new ArrayList<>();
        final ThingId wielded = wielded(kind, thing);
        if (reason != null) {
            // Nothing helps
        } else if (wielded != null) {
            usable.add(wielded);
        } else if (kind.best() == null && kind.mayHaveInstrument()) {
            carried().stream()
                    .filter(
                            tool ->
                                    !tool.equals(thing)
                                            && !isSenseless(kind, thing, tool)
                                            && whyNot(kind.id(), thing, tool) == null)
                    .forEach(usable::add);
        }
        out.add(
                new Choice(
                        kind.id(),
                        Rules.PATIENT,
                        usable,
                        wielded == null,
                        reason,
                        kind.harms(),
                        click(kind, thing)));
    }

    /**
     * What whoever acts has on them, what is in their hands first.
     *
     * @return The things.
     */
    private List<ThingId> carried() {
        return things.keySet().stream()
                .filter(this::isCarried)
                .sorted(Comparator.comparing((ThingId thing) -> !isHeld(thing)))
                .toList();
    }

    private long click(@NonNull ActionKind kind, @NonNull ThingId thing) {
        return kind.click() == null || kind.harms()
                ? 0
                : weigh(kind.click(), kind, Map.of(Rules.PATIENT, thing));
    }

    private long weigh(
            @NonNull Formula formula,
            @NonNull ActionKind kind,
            @NonNull Map<String, ThingId> involved) {
        try {
            return formula.value(new Scene(kind, involved), Dice.MOST);
        } catch (UnknowableException e) {
            return 0;
        }
    }

    /**
     * What a click on a thing means.
     *
     * @param thing The thing.
     * @return What it means, or empty if nothing can be done with it.
     */
    public Optional<Choice> obvious(@NonNull ThingId thing) {
        return choices(thing).stream()
                .filter(choice -> choice.reason() == null && choice.click() > 0)
                .max(Comparator.comparingLong(Choice::click));
    }

    /**
     * Whether something would never make sense, whatever state things were in, or not the way they
     * are.
     *
     * @param kind The action.
     * @param patient What it is done to, or null if that isn't known yet.
     * @param instrument What it is done with, or null for bare hands or if that isn't known yet.
     * @return True if nobody needs to be told that it can't be done.
     */
    private boolean isSenseless(@NonNull ActionKind kind, ThingId patient, ThingId instrument) {
        if (patient != null) {
            final boolean isSelf = patient.equals(self);
            if (kind.self() == (isSelf ? ActionKind.Self.NEVER : ActionKind.Self.ONLY)
                    || !fits(kind.patient(), patient)) {
                return true;
            }
        }
        if (instrument != null
                && kind.instrument() != null
                && !fits(kind.instrument(), instrument)) {
            return true;
        }
        final Map<String, ThingId> involved = involved(patient, instrument);
        final KnownWorld world = patient == null ? this : fetched(kind, involved);
        final Scene scene = world.new Scene(kind, involved);
        return scene.isNever(kind);
    }

    private boolean fits(@NonNull Selector selector, @NonNull ThingId thing) {
        return selector.fits(
                thing.toString(), kind(thing), group -> state(thing, group), packs.definitions());
    }

    private static Map<String, ThingId> involved(ThingId patient, ThingId instrument) {
        final Map<String, ThingId> out = new LinkedHashMap<>();
        if (patient != null) {
            out.put(Rules.PATIENT, patient);
        }
        if (instrument != null) {
            out.put(Rules.INSTRUMENT, instrument);
        }
        return out;
    }

    /**
     * What is known once what something is done to is in one's hands, if that is how it is done.
     *
     * @param kind The action.
     * @param involved Who and what it involves.
     * @return What is known then.
     */
    private KnownWorld fetched(@NonNull ActionKind kind, @NonNull Map<String, ThingId> involved) {
        final ThingId patient = involved.get(Rules.PATIENT);
        if (!hasToBeFetched(order(kind.id(), involved), patient)) {
            return this;
        }
        final Map<ThingId, ThingView> now = new LinkedHashMap<>(things);
        put(now, patient, Relation.HELD_BY, self);
        return as(self, now);
    }

    /**
     * Why something can't be done, as far as the player can know.
     *
     * @param action The ID of the action.
     * @param patient What it is done to.
     * @param instrument What it is done with, or null for bare hands.
     * @return Why not, or null if nothing speaks against it.
     */
    public Choice.Reason whyNot(
            @NonNull String action, @NonNull ThingId patient, ThingId instrument) {
        final ActionKind kind = packs.rules().actions().get(action);
        final Map<String, ThingId> about = new LinkedHashMap<>();
        about.put(MessageIds.WHO, self);
        about.put(MessageIds.THING, patient);
        if (instrument != null) {
            about.put(MessageIds.INSTRUMENT, instrument);
        }
        if (Places.isPlace(patient)) {
            return mayAimAt(kind, patient)
                    ? null
                    : new Choice.Reason(MessageIds.ACTION_CANNOT, about);
        }
        if (isSomeoneElses(patient)) {
            return new Choice.Reason(MessageIds.ACTION_CARRIED, about);
        }
        final boolean isSelf = patient.equals(self);
        if (kind.self() == (isSelf ? ActionKind.Self.NEVER : ActionKind.Self.ONLY)
                || !fits(kind.patient(), patient)
                || patient.equals(instrument)) {
            return new Choice.Reason(MessageIds.ACTION_CANNOT, about);
        }
        if (kind.instrument() != null) {
            if (instrument == null) {
                return new Choice.Reason(MessageIds.ACTION_NEEDS_INSTRUMENT, about);
            }
            if (!fits(kind.instrument(), instrument)) {
                about.put(MessageIds.THING, instrument);
                return new Choice.Reason(MessageIds.ACTION_CANNOT, about);
            }
        }
        if (instrument != null && !isAtHand(instrument) && !canTake(instrument)) {
            return new Choice.Reason(MessageIds.ACTION_NOT_HELD, about);
        }
        final Map<String, ThingId> involved = involved(patient, instrument);
        final String message = fetched(kind, involved).new Scene(kind, involved).obstacle(kind);
        return message == null ? null : new Choice.Reason(message, about);
    }

    /**
     * How far something can be aimed.
     *
     * @param near How far it goes well, in thousandths of a meter.
     * @param far How far it goes at all.
     */
    public record Range(int near, int far) {}

    /**
     * How far something can be done from.
     *
     * @param action The ID of the action.
     * @param instrument What it is done with, or null for bare hands.
     * @return How far, or null if it takes touching.
     */
    public Range range(@NonNull String action, ThingId instrument) {
        final ActionKind kind = packs.rules().actions().get(action);
        if (kind == null || kind.aim() == null) {
            return null;
        }
        final Scene scene = new Scene(kind, involved(null, instrument));
        try {
            final long near = kind.aim().near().value(scene, Dice.MOST);
            return new Range((int) near, (int) kind.aim().far().value(scene, Dice.MOST));
        } catch (UnknowableException e) {
            return null;
        }
    }

    /**
     * How likely something is to go as hoped.
     *
     * @param percent How likely, from 0 to 100.
     * @param against What the total has to be compared with.
     */
    public record Chance(int percent, long against) {}

    /** Which of several dice count. */
    public enum Keep {
        /** All of them, added up. */
        ALL,
        /** Only the highest. */
        BEST,
        /** Only the lowest. */
        WORST
    }

    /**
     * All that is known about a check before the dice fall.
     *
     * @param chance How likely it is to go as hoped, or null if that can't be told.
     * @param dice How many dice there are.
     * @param sides How many sides each has.
     * @param keep Which of them count.
     * @param adds What is added to them, in thousandths, by what the rules call it.
     */
    public record Trial(
            Chance chance,
            int dice,
            int sides,
            @NonNull Keep keep,
            @NonNull SequencedMap<String, Long> adds) {
        /** Makes the map unchangeable. */
        public Trial {
            adds = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(adds));
        }
    }

    /**
     * What there is to know about the check for something.
     *
     * @param action The ID of the action.
     * @param patient What it is done to.
     * @param instrument What it is done with, or null for bare hands.
     * @param distance How far away it is done from, in thousandths of a meter.
     * @return It, or null if nothing is rolled or nobody can know.
     */
    public Trial trial(
            @NonNull String action, @NonNull ThingId patient, ThingId instrument, int distance) {
        final ActionKind kind = packs.rules().actions().get(action);
        if (kind == null || kind.check() == null) {
            return null;
        }
        final Check check = packs.rules().checks().get(kind.check());
        return trial(check, scene(kind, patient, instrument, distance));
    }

    /**
     * What there is to know about something that can be tried in a conversation.
     *
     * @param packs The packs.
     * @param attempt What the server says about it.
     * @return It, or null if the rules have no skills.
     */
    public static Trial trial(@NonNull LoadedPacks packs, @NonNull ToClient.Attempt attempt) {
        final Skills skills = packs.rules().skills();
        return skills == null ? null : trial(skills.check(), new Skills.Try(attempt));
    }

    private static Trial trial(@NonNull Check check, @NonNull Scope scene) {
        final List<Integer> dice = new ArrayList<>();
        final SequencedMap<String, Long> adds = new LinkedHashMap<>();
        try {
            // With one die high and the others low, the result tells which of them count
            final long value =
                    check.rolled()
                            .value(
                                    scene,
                                    sides -> {
                                        dice.add(sides);
                                        return dice.size() == 1 ? sides : 1;
                                    });
            check.adds().forEach((name, add) -> adds.put(name, add.value(scene, Dice.MOST)));
            final int sides = dice.isEmpty() ? 0 : dice.getFirst();
            final Keep keep;
            if (dice.size() > 1 && value == sides * (long) Formula.ONE) {
                keep = Keep.BEST;
            } else {
                keep = dice.size() > 1 && value == Formula.ONE ? Keep.WORST : Keep.ALL;
            }
            return new Trial(chance(check, scene), dice.size(), sides, keep, adds);
        } catch (UnknowableException e) {
            return null;
        }
    }

    private Scene scene(
            @NonNull ActionKind kind, @NonNull ThingId patient, ThingId instrument, int distance) {
        final Range range = range(kind.id(), instrument);
        final Scene out = new Scene(kind, involved(patient, instrument));
        out.locals.put(Check.DISTANCE, range == null ? 0L : distance);
        out.locals.put(Check.NEAR, range == null ? 0L : range.near());
        return out;
    }

    /**
     * How likely something is to go as hoped, which is the first way its check can go.
     *
     * @param action The ID of the action.
     * @param patient What it is done to.
     * @param instrument What it is done with, or null for bare hands.
     * @param distance How far away it is done from, in thousandths of a meter.
     * @return How likely, or null if nothing is rolled or nobody can know.
     */
    public Chance chance(
            @NonNull String action, @NonNull ThingId patient, ThingId instrument, int distance) {
        final ActionKind kind = packs.rules().actions().get(action);
        if (kind == null || kind.check() == null) {
            return null;
        }
        return chance(
                packs.rules().checks().get(kind.check()),
                scene(kind, patient, instrument, distance));
    }

    private static Chance chance(@NonNull Check check, @NonNull Scope scene) {
        try {
            final SequencedMap<String, Double> odds = Odds.of(check, scene);
            return odds.isEmpty()
                    ? null
                    : new Chance(
                            (int) Math.round(odds.firstEntry().getValue() * 100),
                            Math.floorDiv(Odds.against(check, scene), Formula.ONE));
        } catch (UnknowableException e) {
            return null;
        }
    }
}
