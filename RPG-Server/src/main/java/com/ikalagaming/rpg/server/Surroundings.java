package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.server.space.Sight;
import com.ikalagaming.rpg.server.space.Solid;
import com.ikalagaming.rpg.server.space.Space;
import com.ikalagaming.rpg.server.space.Walls;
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

    /** How far from something a creature can touch it, from its own edge. */
    static final int REACH = 500;

    /** The tag of what is alive, which others have to walk around. */
    static final String CREATURE = "creature";

    /** The tag of openings that can be looked through while they are closed. */
    static final String SEE_THROUGH = "see_through";

    /** The playthrough. */
    private final GameState state;

    /** The walls of maps, which never change. */
    private final Map<String, Walls> walls = new HashMap<>();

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
     * A map's walls.
     *
     * @param map The map's ID.
     * @return The walls.
     */
    Walls walls(@NonNull String map) {
        return walls.computeIfAbsent(map, id -> Walls.of(state.getPacks(), map(id)));
    }

    /**
     * Whether an opening isn't closed.
     *
     * @param map The map's ID.
     * @param opening The opening.
     * @return True if it is open, or can't be closed.
     */
    private boolean isOpen(@NonNull String map, @NonNull Walls.Opening opening) {
        final OptionalLong entity = state.find(new ThingId(map, opening.id()));
        if (entity.isEmpty()) {
            return true;
        }
        final State openness =
                state.get(GameState.STATES, entity.getAsLong()).of(GameState.OPENNESS);
        return openness == null || GameState.OPEN.equals(openness);
    }

    /**
     * How much room a kind of creature takes up, from its middle.
     *
     * @param blueprint The kind.
     * @return Its radius.
     */
    static int radius(@NonNull Blueprint blueprint) {
        final Size size = blueprint.size();
        if (size == null) {
            return 0;
        }
        return size.isRound() ? size.radius() : Math.max(size.width(), size.depth()) / 2;
    }

    /**
     * How high a kind of thing is.
     *
     * @param blueprint The kind.
     * @return Its height, 0 if nobody says.
     */
    private static int height(@NonNull Blueprint blueprint) {
        return blueprint.size() == null ? 0 : blueprint.size().height();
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
        final int height = height(blueprint);
        final List<Solid> solids = new ArrayList<>();
        for (long entity : thingsOn(map)) {
            final Blueprint kind = state.blueprint(entity);
            final Size size = kind.size();
            final boolean creature = kind.has(CREATURE);
            if (entity == self
                    || size == null
                    || size.isOpening()
                    || !(creature ? others : kind.blocks())
                    || isInside(entity)
                    || isCarried(entity)) {
                continue;
            }
            final Position at = state.whereIs(entity);
            if (at.up() < Math.max(height, 1)) {
                final Solid solid = Solid.of(size, at.at(), at.turn());
                // What something fell on can get out from under it
                if (self < 0
                        || solid.distance(state.whereIs(self).at()) >= radius(blueprint) / 2.0) {
                    solids.add(solid);
                }
            }
        }
        return new Space(
                walls(map),
                solids,
                opening ->
                        opening.size().up() == 0
                                && opening.size().height() >= height
                                && isOpen(map, opening),
                cell -> state.ground(map, cell),
                state.getPacks().definitions().turns().climb(),
                radius(blueprint));
    }

    /**
     * Whether a thing is in something, or on something that is.
     *
     * @param entity The thing.
     * @return True if it can't be seen from outside.
     */
    boolean isInside(long entity) {
        Held held = state.get(GameState.HELD, entity);
        while (held != null) {
            if (held.relation() == Relation.IN) {
                return true;
            }
            held = state.get(GameState.HELD, held.holder());
        }
        return false;
    }

    /**
     * Whether a creature can look into what a thing is in. It has to be next to it, or carry it,
     * and all of it has to be open.
     *
     * @param who The creature.
     * @param entity The thing, which is inside something.
     * @return True if nothing but walls can hide the thing from it.
     */
    boolean canLookInto(long who, long entity) {
        final Held held = state.get(GameState.HELD, entity);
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
        Held held = state.get(GameState.HELD, container);
        while (held != null) {
            root = held.holder();
            if (held.relation() == Relation.IN && isShut(root)) {
                return false;
            }
            if (root == who) {
                return true;
            }
            if (held.relation() == Relation.HELD_BY || held.relation() == Relation.WORN_BY) {
                return false;
            }
            held = state.get(GameState.HELD, root);
        }
        final Position at = state.whereIs(root);
        final Position from = state.whereIs(who);
        return at.map().equals(from.map())
                && solid(id(root), state.blueprint(root), at).distance(from.at())
                        <= radius(state.blueprint(who)) + (double) REACH;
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
                        .beside(radius(kind) + 50.0)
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
        return place == null ? null : new Position(from.map(), place, 0, from.turn());
    }

    /**
     * Whether a creature holds or wears a thing, or something it is on or in. It isn't in anyone's
     * way then, least of all in that of who carries it.
     *
     * @param entity The thing.
     * @return True if one does.
     */
    private boolean isCarried(long entity) {
        Held held = state.get(GameState.HELD, entity);
        while (held != null) {
            if (held.relation() == Relation.HELD_BY || held.relation() == Relation.WORN_BY) {
                return true;
            }
            held = state.get(GameState.HELD, held.holder());
        }
        return false;
    }

    /**
     * What can be seen on a map.
     *
     * @param map The map's ID.
     * @return What can be seen from where.
     */
    Sight sight(@NonNull String map) {
        return new Sight(
                walls(map),
                opening ->
                        isOpen(map, opening)
                                || state.find(new ThingId(map, opening.id())).stream()
                                        .anyMatch(door -> state.blueprint(door).has(SEE_THROUGH)));
    }

    /**
     * How high the floor is somewhere.
     *
     * @param map The map's ID.
     * @param at The place.
     * @return The height, 0 if there is no floor.
     */
    private int floor(@NonNull String map, @NonNull Point at) {
        if (map(map).roomAt(at).isPresent()) {
            return 0;
        }
        final Ground ground = state.ground(map, Cell.at(at));
        return ground == null ? 0 : ground.height();
    }

    /**
     * Where a creature looks from.
     *
     * @param entity The creature.
     * @return A place a little below the top of its head.
     */
    Sight.Spot eye(long entity) {
        final Position at = state.whereIs(entity);
        final int height = height(state.blueprint(entity));
        return new Sight.Spot(at.at(), floor(at.map(), at.at()) + at.up() + height * 9 / 10);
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
        final int bottom = floor(at.map(), at.at()) + at.up();
        final Size size = blueprint.size();
        if (size == null) {
            return List.of(new Sight.Spot(at.at(), bottom));
        }
        return size.isOpening()
                ? sight.openingSpots(id.id())
                : Sight.spots(size, at.at(), bottom, at.turn());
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
        final Size size = blueprint.size();
        if (size == null) {
            return Solid.of(new Size(0, 0, 1, 0, 0), at.at(), 0);
        }
        return size.isOpening()
                ? walls(at.map()).solid(id.id())
                : Solid.of(size, at.at(), at.turn());
    }
}
