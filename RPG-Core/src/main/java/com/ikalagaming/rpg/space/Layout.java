package com.ikalagaming.rpg.space;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.state.Position;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * How a map is laid out for creatures: where they can stand, walk and see, and from where they can
 * touch things. The server uses it with how things are, and players with what they know, so that
 * what they are shown beforehand is what happens unless they are wrong about something.
 *
 * @param walls The map's walls.
 * @param ground The ground by cell, or null where there is none.
 * @param isOpen Whether the opening with an ID isn't closed.
 * @param isSeeThrough Whether it can be looked through while it is.
 * @param climb The highest step that can be taken, in thousandths of a meter.
 */
public record Layout(
        @NonNull Walls walls,
        @NonNull Function<Cell, Ground> ground,
        @NonNull Predicate<String> isOpen,
        @NonNull Predicate<String> isSeeThrough,
        int climb) {

    /** How far from something a creature can touch it, from its own edge. */
    public static final int REACH = 500;

    /** What is lower than this is under what stands in the same place, like a puddle. */
    private static final int FLAT = 20;

    /** How far from something a creature stops when it walks up to it. */
    private static final int GAP = 50;

    /** How far around a place that is taken to look for one that isn't. */
    private static final int AROUND = 1000;

    /** How many free places to look for. */
    private static final int PLACES = 8;

    /** How far into an area to go if there is room, so that nobody stops in its door. */
    private static final int INSIDE = 1000;

    /**
     * Something that may be in the way.
     *
     * @param kind What kind of thing it is.
     * @param at Where it is.
     */
    public record Body(@NonNull Blueprint kind, @NonNull Position at) {}

    /**
     * Whether a kind of thing is alive, which others have to walk around.
     *
     * @param kind The kind.
     * @return True if it is.
     */
    public static boolean isCreature(@NonNull Blueprint kind) {
        return kind.has(Relation.HELD_BY.getHolderTag());
    }

    /**
     * How much room a kind of creature takes up, from its middle.
     *
     * @param kind The kind.
     * @return Its radius.
     */
    public static int radius(@NonNull Blueprint kind) {
        final Size size = kind.size();
        if (size == null) {
            return 0;
        }
        return size.isRound() ? size.radius() : Math.max(size.width(), size.depth()) / 2;
    }

    /**
     * How high a kind of thing is.
     *
     * @param kind The kind.
     * @return Its height, 0 if nobody says.
     */
    private static int height(@NonNull Blueprint kind) {
        return kind.size() == null ? 0 : kind.size().height();
    }

    /**
     * Where a creature can walk.
     *
     * @param who What kind it is.
     * @param from Where it is, or null if it isn't there yet. What fell on it doesn't hold it.
     * @param bodies Everything else that isn't carried or in something.
     * @param others Whether other creatures are in the way.
     * @return Where it can walk.
     */
    public Space space(
            @NonNull Blueprint who, Point from, @NonNull List<Body> bodies, boolean others) {
        final int height = height(who);
        final List<Solid> solids = new ArrayList<>();
        for (Body body : bodies) {
            final Size size = body.kind().size();
            if (size == null
                    || size.isOpening()
                    || !(isCreature(body.kind()) ? others : body.kind().blocks())
                    || body.at().up() >= Math.max(height, 1)) {
                continue;
            }
            final Solid solid = Solid.of(size, body.at().at(), body.at().turn());
            if (from == null || solid.distance(from) >= radius(who) / 2.0) {
                solids.add(solid);
            }
        }
        return new Space(
                walls,
                solids,
                opening ->
                        opening.size().up() == 0
                                && opening.size().height() >= height
                                && isOpen.test(opening.id()),
                ground,
                climb,
                height < FLAT && !who.blocks() ? 0 : radius(who));
    }

    /**
     * What can be seen on the map.
     *
     * @return What can be seen from where.
     */
    public Sight sight() {
        return new Sight(
                walls, opening -> isOpen.test(opening.id()) || isSeeThrough.test(opening.id()));
    }

    /**
     * How high the floor is somewhere.
     *
     * @param at The place.
     * @return The height, 0 if there is no floor.
     */
    public int floor(@NonNull Point at) {
        if (walls.map().roomAt(at).isPresent()) {
            return 0;
        }
        final Ground cell = ground.apply(Cell.at(at));
        return cell == null ? 0 : cell.height();
    }

    /**
     * Where a creature looks from.
     *
     * @param who What kind it is.
     * @param at Where it is.
     * @return A place a little below the top of its head.
     */
    public Sight.Spot eye(@NonNull Blueprint who, @NonNull Position at) {
        return new Sight.Spot(at.at(), floor(at.at()) + at.up() + height(who) * 9 / 10);
    }

    /**
     * Places on a thing to look for.
     *
     * @param sight What can be seen on the map.
     * @param id What the map calls the thing.
     * @param kind What kind of thing it is.
     * @param at Where it is, or was.
     * @return The places.
     */
    public List<Sight.Spot> spots(
            @NonNull Sight sight,
            @NonNull String id,
            @NonNull Blueprint kind,
            @NonNull Position at) {
        final int bottom = floor(at.at()) + at.up();
        final Size size = kind.size();
        if (size == null) {
            return List.of(new Sight.Spot(at.at(), bottom));
        }
        return size.isOpening()
                ? sight.openingSpots(id)
                : Sight.spots(size, at.at(), bottom, at.turn());
    }

    /**
     * What a thing takes up.
     *
     * @param id What the map calls it.
     * @param kind What kind of thing it is.
     * @param at Where it is, or was.
     * @return What it takes up.
     */
    public Solid solid(@NonNull String id, @NonNull Blueprint kind, @NonNull Position at) {
        final Size size = kind.size();
        if (size == null) {
            return Solid.of(new Size(0, 0, 1, 0, 0), at.at(), 0);
        }
        return size.isOpening() ? walls.solid(id) : Solid.of(size, at.at(), at.turn());
    }

    /**
     * Whether something can be touched from a place, which it can't through a wall.
     *
     * @param who What kind of creature would touch it.
     * @param from The place.
     * @param id What the map calls the thing.
     * @param kind What kind of thing it is.
     * @param at Where it is.
     * @param distance How far away it can be from the creature's edge.
     * @return True if it can.
     */
    public boolean isInReach(
            @NonNull Blueprint who,
            @NonNull Position from,
            @NonNull String id,
            @NonNull Blueprint kind,
            @NonNull Position at,
            int distance) {
        if (solid(id, kind, at).distance(from.at()) > radius(who) + (double) distance) {
            return false;
        }
        final Sight sight = sight();
        return sight.seesAny(eye(who, from), spots(sight, id, kind, at));
    }

    /**
     * How far something is from a creature's edge.
     *
     * @param who What kind of creature it is.
     * @param from Where it is.
     * @param id What the map calls the thing.
     * @param kind What kind of thing it is.
     * @param at Where the thing is.
     * @return The distance, 0 if they touch.
     */
    public int distance(
            @NonNull Blueprint who,
            @NonNull Point from,
            @NonNull String id,
            @NonNull Blueprint kind,
            @NonNull Position at) {
        return (int) Math.max(0, Math.round(solid(id, kind, at).distance(from) - radius(who)));
    }

    /**
     * Whether nothing is between a creature and a place on the floor.
     *
     * @param who What kind of creature it is.
     * @param from Where it is.
     * @param to The place.
     * @return True if it could see something lying there.
     */
    public boolean sees(@NonNull Blueprint who, @NonNull Position from, @NonNull Point to) {
        return sight().isClear(eye(who, from), new Sight.Spot(to, floor(to) + GAP));
    }

    /**
     * The places from which a creature can touch something.
     *
     * @param who What kind of creature it is.
     * @param id What the map calls the thing.
     * @param kind What kind of thing it is.
     * @param at Where it is.
     * @return The places, some of which may be taken.
     */
    public List<Point> nextTo(
            @NonNull Blueprint who,
            @NonNull String id,
            @NonNull Blueprint kind,
            @NonNull Position at) {
        return solid(id, kind, at).beside(radius(who) + (double) GAP).stream()
                .filter(
                        place ->
                                isInReach(
                                        who,
                                        new Position(at.map(), place, 0, 0),
                                        id,
                                        kind,
                                        at,
                                        REACH))
                .toList();
    }

    /**
     * Where to go for someone who wants to be in a place.
     *
     * @param space Where they can stand.
     * @param to The place.
     * @return It, or if it is taken the closest that are free.
     */
    public static List<Point> at(@NonNull Space space, @NonNull Point to) {
        if (space.isFree(to)) {
            return List.of(to);
        }
        final Shape around =
                Shape.box(to.plus(new Point(-AROUND, -AROUND)), to.plus(new Point(AROUND, AROUND)));
        return space.freeIn(around, to, PLACES);
    }

    /**
     * Where to go for someone who wants to be in an area.
     *
     * @param space Where they can stand.
     * @param area The area.
     * @param from Where they are.
     * @return The closest free places that are well inside, or in a small or crowded area just
     *     inside.
     */
    public static List<Point> in(@NonNull Space space, @NonNull Shape area, @NonNull Point from) {
        final List<Point> inside =
                space.freeIn(area, from, Integer.MAX_VALUE).stream()
                        .filter(place -> isWellInside(area, place))
                        .limit(PLACES)
                        .toList();
        return inside.isEmpty() ? space.freeIn(area, from, PLACES) : inside;
    }

    private static boolean isWellInside(@NonNull Shape area, @NonNull Point place) {
        for (int x = -INSIDE; x <= INSIDE; x += INSIDE) {
            for (int y = -INSIDE; y <= INSIDE; y += INSIDE) {
                if (!area.contains(place.plus(new Point(x, y)))) {
                    return false;
                }
            }
        }
        return true;
    }
}
