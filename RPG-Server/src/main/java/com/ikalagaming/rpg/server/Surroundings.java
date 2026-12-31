package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.space.Sight;
import com.ikalagaming.rpg.space.Solid;
import com.ikalagaming.rpg.space.Space;
import com.ikalagaming.rpg.space.Walls;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

/** What is around characters: what is in their way and in their sight, as things are now. */
@RequiredArgsConstructor
final class Surroundings {

    /** The tag of openings that can be looked through while they are closed. */
    static final String SEE_THROUGH = "see_through";

    /** The playthrough. */
    private final GameState state;

    /** How maps are laid out, by their IDs. What can change in them is asked for each time. */
    private final Map<String, Layout> layouts = new HashMap<>();

    /**
     * What a thing is called.
     *
     * @param entity The thing.
     * @return Its ID.
     */
    ThingId id(long entity) {
        return state.get(GameState.KIND, entity).id();
    }

    /**
     * Sort things so that the order is the same after loading a save.
     *
     * @param entities The things, which are sorted.
     * @return The same list.
     */
    List<Long> sorted(@NonNull List<Long> entities) {
        entities.sort(Comparator.comparing(entity -> id(entity).toString()));
        return entities;
    }

    /**
     * Whether a creature is in a state in which it can't do or notice anything.
     *
     * @param who The creature.
     * @return True if so.
     */
    boolean isHelpless(long who) {
        return state.getPacks().definitions().turns().helpless().stream()
                .anyMatch(one -> one.equals(state.get(GameState.STATES, who).of(one.group())));
    }

    /**
     * How much of the way a creature gets in the states it is in.
     *
     * @param who The creature.
     * @return The share, in thousandths.
     */
    int pace(long who) {
        long out = Units.THOUSAND;
        final Map<String, Integer> slowed = state.getPacks().definitions().turns().slowed();
        for (State now : state.get(GameState.STATES, who).values()) {
            out = out * slowed.getOrDefault(now.toString(), Units.THOUSAND) / Units.THOUSAND;
        }
        return (int) Math.max(1, out);
    }

    /**
     * What is in the same place on the floor as a thing, without a wall between them. Something can
     * be under a table this way, like a puddle.
     *
     * @param entity The thing.
     * @return The other things, sorted. None if the thing isn't on the floor itself.
     */
    List<Long> touching(long entity) {
        if (!isOnFloor(entity)) {
            return List.of();
        }
        final Position at = state.whereIs(entity);
        final List<Long> out = thingsOn(at.map());
        out.removeIf(other -> other == entity || !isTouching(entity, at, other));
        return out;
    }

    /**
     * Whether a thing would be in the same place on the floor as another.
     *
     * @param entity The thing.
     * @param at Where it would be.
     * @param other The other.
     * @return True if so.
     */
    boolean isTouching(long entity, @NonNull Position at, long other) {
        final Position there = state.whereIs(other);
        if (!isOnFloor(other) || !at.map().equals(there.map())) {
            return false;
        }
        final Blueprint kind = state.blueprint(entity);
        final Blueprint otherKind = state.blueprint(other);
        final boolean isClose =
                solid(id(entity), kind, at).distance(there.at()) < within(otherKind)
                        || solid(id(other), otherKind, there).distance(at.at()) < within(kind);
        final Sight sight = sight(at.map());
        return isClose
                && sight.seesAny(
                        new Sight.Spot(at.at(), floor(at.map(), at.at())),
                        List.of(new Sight.Spot(there.at(), floor(there.map(), there.at()))));
    }

    private boolean isOnFloor(long entity) {
        final Size size = state.blueprint(entity).size();
        return state.get(GameState.HELD, entity) == null
                && size != null
                && !size.isOpening()
                && state.whereIs(entity).up() == 0;
    }

    /**
     * How far from its middle a kind of thing reaches on every side.
     *
     * @param blueprint The kind.
     * @return The distance.
     */
    private static int within(@NonNull Blueprint blueprint) {
        final Size size = blueprint.size();
        return size.isRound() ? size.radius() : Math.min(size.width(), size.depth()) / 2;
    }

    /**
     * Whether someone or something stands in an opening, so that it can't be closed.
     *
     * @param opening The door or window.
     * @return True if so.
     */
    boolean isObstructed(long opening) {
        final Position at = state.whereIs(opening);
        final Solid solid = solid(id(opening), state.blueprint(opening), at);
        return thingsOn(at.map()).stream()
                .filter(other -> other != opening && isOnFloor(other))
                .filter(
                        other ->
                                Layout.isCreature(state.blueprint(other))
                                        || state.blueprint(other).blocks())
                .anyMatch(
                        other ->
                                solid.distance(state.whereIs(other).at())
                                        < within(state.blueprint(other)));
    }

    /**
     * Everything on a map.
     *
     * @param map The map's ID.
     * @return The things, sorted.
     */
    List<Long> thingsOn(@NonNull String map) {
        final List<Long> out = new ArrayList<>(state.things());
        out.removeIf(entity -> !state.whereIs(entity).map().equals(map));
        return sorted(out);
    }

    /**
     * A map.
     *
     * @param id Its ID.
     * @return The map.
     */
    GameMap map(@NonNull String id) {
        return state.getPacks().maps().get(id);
    }

    /**
     * How a map is laid out, as things are now.
     *
     * @param map The map's ID.
     * @return The layout, which keeps up with what changes.
     */
    Layout layout(@NonNull String map) {
        return layouts.computeIfAbsent(
                map,
                id ->
                        new Layout(
                                Walls.of(state.getPacks(), map(id)),
                                cell -> state.ground(id, cell),
                                opening -> isOpen(id, opening),
                                opening ->
                                        state.find(new ThingId(id, opening)).stream()
                                                .anyMatch(
                                                        door ->
                                                                state.blueprint(door)
                                                                        .has(SEE_THROUGH)),
                                state.getPacks().definitions().turns().climb()));
    }

    /**
     * Whether an opening isn't closed.
     *
     * @param map The map's ID.
     * @param opening What the map calls the opening.
     * @return True if it is open, or can't be closed.
     */
    private boolean isOpen(@NonNull String map, @NonNull String opening) {
        final OptionalLong entity = state.find(new ThingId(map, opening));
        if (entity.isEmpty()) {
            return true;
        }
        final State openness =
                state.get(GameState.STATES, entity.getAsLong()).of(GameState.OPENNESS);
        return openness == null || GameState.OPEN.equals(openness);
    }

    /**
     * Where a creature can walk.
     *
     * @param blueprint What kind it is.
     * @param map The map's ID.
     * @param self The creature, which isn't in its own way, or -1.
     * @param others Whether other creatures are in the way.
     * @return Where it can walk.
     */
    Space space(@NonNull Blueprint blueprint, @NonNull String map, long self, boolean others) {
        return layout(map)
                .space(
                        blueprint,
                        self < 0 ? null : state.whereIs(self).at(),
                        bodies(map, self),
                        others);
    }

    /**
     * Where a kind of thing can be put down.
     *
     * @param blueprint The kind.
     * @param map The map's ID.
     * @param who Whoever puts it down, who makes room for it.
     * @return Where there is room.
     */
    Space room(@NonNull Blueprint blueprint, @NonNull String map, long who) {
        return layout(map).space(blueprint, null, bodies(map, who), blueprint.blocks());
    }

    private List<Layout.Body> bodies(@NonNull String map, long without) {
        final List<Layout.Body> out = new ArrayList<>();
        for (long entity : thingsOn(map)) {
            if (entity != without && !isInside(entity) && !isCarried(entity)) {
                out.add(new Layout.Body(state.blueprint(entity), state.whereIs(entity)));
            }
        }
        return out;
    }

    /**
     * Whether a thing is in something or put away on someone, or on something that is.
     *
     * @param entity The thing.
     * @return True if it can't be seen from outside.
     */
    boolean isInside(long entity) {
        return state.holding(entity).stream()
                .anyMatch(
                        held ->
                                held.relation() == Relation.IN
                                        || held.relation() == Relation.CARRIED_BY);
    }

    /**
     * How much something weighs with everything in and on it.
     *
     * @param thing The thing.
     * @return Its weight, in thousandths, or 0 if the rules don't care.
     */
    long weight(long thing) {
        final Rules rules = state.getPacks().rules();
        return rules.hands() == null
                ? 0
                : rules.hands().weight(rules, state.blueprint(thing)) + carried(thing);
    }

    /**
     * How much everything on something weighs.
     *
     * @param holder What it is on.
     * @return The weight, in thousandths.
     */
    long carried(long holder) {
        return state.on(holder).stream().mapToLong(this::weight).sum();
    }

    /** Whether someone shows a creature what they have, since the two trade. */
    private boolean isShown(long who, long holder) {
        final Bargain bargain = state.get(Parts.BARGAIN, who);
        return bargain != null && bargain.with().equals(id(holder));
    }

    /**
     * Whether a creature can look into what a thing is in. It has to be next to it, or carry it,
     * and all of it has to be open. What someone has put away is only for them, the party and
     * whoever trades with them to see.
     *
     * @param who The creature.
     * @param entity The thing, which is inside something.
     * @return True if nothing but walls can hide the thing from it.
     */
    boolean canLookInto(long who, long entity) {
        final Held held = state.get(GameState.HELD, entity);
        if (held.relation() == Relation.CARRIED_BY) {
            return held.holder() == who
                    || isShown(who, held.holder())
                    || state.get(Parts.CONTROL, who) != null
                            && state.get(Parts.CONTROL, held.holder()) != null;
        }
        return held.relation() == Relation.IN
                ? canLookInHere(who, held.holder())
                : canLookInto(who, held.holder());
    }

    /**
     * Whether a creature can look into a container.
     *
     * @param who The creature.
     * @param container The container.
     * @return True if it can.
     */
    boolean canLookInHere(long who, long container) {
        if (isShut(container)) {
            return false;
        }
        long root = container;
        for (Held held : state.holding(container)) {
            root = held.holder();
            if (held.relation() == Relation.IN && isShut(root)) {
                return false;
            }
            if (root == who) {
                return true;
            }
            if (held.isCarried()) {
                return false;
            }
        }
        final Position at = state.whereIs(root);
        final Position from = state.whereIs(who);
        return at.map().equals(from.map())
                && solid(id(root), state.blueprint(root), at).distance(from.at())
                        <= Layout.radius(state.blueprint(who)) + (double) Layout.REACH;
    }

    private boolean isShut(long entity) {
        final State openness = state.get(GameState.STATES, entity).of(GameState.OPENNESS);
        return openness != null && !GameState.OPEN.equals(openness);
    }

    /**
     * A free place on the floor for something that is put down.
     *
     * @param who Who puts it down, which is where it ends up close to.
     * @param kind What kind of thing it is.
     * @return The place, or null if there is none.
     */
    Position floorNextTo(long who, @NonNull Blueprint kind) {
        final Position from = state.whereIs(who);
        final Space space = space(kind, from.map(), -1, kind.blocks());
        final Sight sight = sight(from.map());
        final Sight.Spot eye = eye(who);
        final Point place =
                Solid.of(state.blueprint(who).size(), from.at(), from.turn())
                        .beside(Layout.radius(kind) + 50.0)
                        .stream()
                        .filter(space::isFree)
                        .filter(
                                point ->
                                        sight.seesAny(
                                                eye,
                                                List.of(
                                                        new Sight.Spot(
                                                                point, floor(from.map(), point)))))
                        .findFirst()
                        .orElse(kind.blocks() ? null : from.at());
        // What was carried is put down straight, whichever way they look
        return place == null ? null : new Position(from.map(), place, 0, 0);
    }

    /**
     * Whether a creature holds or wears a thing, or something it is on or in. It isn't in anyone's
     * way then, least of all in that of who carries it.
     *
     * @param entity The thing.
     * @return True if one does.
     */
    private boolean isCarried(long entity) {
        return state.holding(entity).stream().anyMatch(Held::isCarried);
    }

    /**
     * What can be seen on a map.
     *
     * @param map The map's ID.
     * @return What can be seen from where.
     */
    Sight sight(@NonNull String map) {
        return layout(map).sight();
    }

    private int floor(@NonNull String map, @NonNull Point at) {
        return layout(map).floor(at);
    }

    /**
     * Where a creature looks from.
     *
     * @param entity The creature.
     * @return A place a little below the top of its head.
     */
    Sight.Spot eye(long entity) {
        final Position at = state.whereIs(entity);
        return layout(at.map()).eye(state.blueprint(entity), at);
    }

    /**
     * Places on a thing to look for.
     *
     * @param sight What can be seen on its map.
     * @param id What it is called.
     * @param blueprint What kind of thing it is.
     * @param at Where it is, or was.
     * @return The places.
     */
    List<Sight.Spot> spots(
            @NonNull Sight sight,
            @NonNull ThingId id,
            @NonNull Blueprint blueprint,
            @NonNull Position at) {
        return layout(at.map()).spots(sight, id.id(), blueprint, at);
    }

    /**
     * What a thing takes up.
     *
     * @param id What it is called.
     * @param blueprint What kind of thing it is.
     * @param at Where it is, or was.
     * @return What it takes up.
     */
    Solid solid(@NonNull ThingId id, @NonNull Blueprint blueprint, @NonNull Position at) {
        return layout(at.map()).solid(id.id(), blueprint, at);
    }
}
