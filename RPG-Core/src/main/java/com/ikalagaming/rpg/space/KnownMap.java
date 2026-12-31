package com.ikalagaming.rpg.space;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.Hiding;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * A map as far as a player knows it, for showing beforehand where a character would walk and what
 * it can reach. A door nobody has seen yet counts as closed.
 */
public final class KnownMap {

    /** The tag of openings that can be looked through while they are closed. */
    private static final String SEE_THROUGH = "see_through";

    /** How far apart the places are at which a way is tried, in thousandths of a meter. */
    private static final int STEP = 100;

    /** How wide the pieces are in which it is worked out what someone sees, by their turn. */
    private static final int PIECE = 4000;

    /** How exactly it is worked out how far they see, in thousandths of a meter. */
    private static final int CLOSE = 50;

    /** The packs. */
    private final LoadedPacks packs;

    /** The map's ID. */
    @Getter private final String id;

    /** What the player knows of the things on it. */
    private final Map<ThingId, ThingView> things;

    /** How it is laid out. */
    @Getter private final Layout layout;

    /**
     * Look at a map.
     *
     * @param packs The packs.
     * @param id The map's ID.
     * @param walls Its walls, see {@link Walls#of}. They never change.
     * @param views Everything the player knows of, on whatever map.
     */
    public KnownMap(
            @NonNull LoadedPacks packs,
            @NonNull String id,
            @NonNull Walls walls,
            @NonNull Collection<ThingView> views) {
        this.packs = packs;
        this.id = id;
        final GameMap map = packs.maps().get(id);
        things =
                views.stream()
                        .filter(view -> view.at().map().equals(id))
                        .collect(Collectors.toMap(ThingView::id, view -> view));
        layout =
                new Layout(
                        walls,
                        cell -> map.ground().get(cell),
                        this::isOpen,
                        opening -> {
                            final ThingView view = things.get(new ThingId(id, opening));
                            return view != null && kind(view).has(SEE_THROUGH);
                        },
                        packs.definitions().turns().climb());
    }

    private boolean isOpen(@NonNull String opening) {
        final ThingView view = things.get(new ThingId(id, opening));
        if (view == null) {
            return false;
        }
        for (State state : view.states()) {
            if (GameState.OPENNESS.equals(state.group())) {
                return GameState.OPEN.equals(state);
            }
        }
        return true;
    }

    private Blueprint kind(@NonNull ThingView view) {
        return packs.blueprint(view.blueprint());
    }

    /**
     * What a thing is on or in after all, or who carries it.
     *
     * @param thing The thing.
     * @return What is on the floor, or null if the thing isn't known to be on the map.
     */
    public ThingView root(@NonNull ThingId thing) {
        ThingView out = things.get(thing);
        // What is remembered can be out of date, even so that things are in each other
        for (int i = 0; i < things.size() && out != null && out.holder() != null; ++i) {
            final ThingView holder = things.get(out.holder());
            if (holder == null) {
                break;
            }
            out = holder;
        }
        return out;
    }

    private boolean isPutAway(@NonNull ThingView view) {
        ThingView now = view;
        for (int i = 0; i < things.size() && now != null && now.holder() != null; ++i) {
            if (now.relation() != Relation.ON) {
                return true;
            }
            now = things.get(now.holder());
        }
        return false;
    }

    /**
     * Where a creature can walk.
     *
     * @param who The creature.
     * @return Where it can.
     */
    public Space space(@NonNull ThingView who) {
        final List<Layout.Body> bodies = new ArrayList<>();
        for (ThingView view : things.values()) {
            if (!view.id().equals(who.id()) && !isPutAway(view)) {
                bodies.add(new Layout.Body(kind(view), view.at()));
            }
        }
        return layout.space(kind(who), who.at().at(), bodies, true);
    }

    /**
     * Whether there is room for a thing somewhere on the floor.
     *
     * @param thing The thing, which doesn't have to be there yet.
     * @param at The place.
     * @param who Whoever puts it there, who makes room for it.
     * @return True if so. What is on the thing comes along, so it isn't in the way either.
     */
    public boolean isFree(@NonNull ThingView thing, @NonNull Point at, @NonNull ThingView who) {
        final Blueprint kind = kind(thing);
        final List<Layout.Body> bodies = new ArrayList<>();
        for (ThingView view : things.values()) {
            if (!view.id().equals(who.id()) && !isPutAway(view) && !isOn(view, thing.id())) {
                bodies.add(new Layout.Body(kind(view), view.at()));
            }
        }
        return layout.space(kind, null, bodies, kind.blocks()).isFree(at);
    }

    /** Whether something is a thing, or on or in it, however deep. */
    private boolean isOn(@NonNull ThingView view, @NonNull ThingId thing) {
        ThingView now = view;
        for (int i = 0; i <= things.size() && now != null; ++i) {
            if (now.id().equals(thing)) {
                return true;
            }
            now = now.holder() == null ? null : things.get(now.holder());
        }
        return false;
    }

    /**
     * The way to a place, or to the closest free one.
     *
     * @param who Who walks.
     * @param to The place.
     * @return The places to walk to one after the other, or none if there is no way.
     */
    public List<Point> pathTo(@NonNull ThingView who, @NonNull Point to) {
        final Space space = space(who);
        return PathFinder.find(space, who.at().at(), Layout.at(space, to));
    }

    /**
     * The way to where a thing can be touched.
     *
     * @param who Who walks.
     * @param root The thing, which is on the floor.
     * @return The places to walk to one after the other, or none if there is no way or no need.
     */
    public List<Point> pathTo(@NonNull ThingView who, @NonNull ThingView root) {
        return isInReach(who, who.at().at(), root, Layout.REACH)
                ? List.of()
                : PathFinder.find(
                        space(who),
                        who.at().at(),
                        layout.nextTo(kind(who), root.id().id(), kind(root), root.at()));
    }

    /**
     * Whether something can be touched, or hit, from a place.
     *
     * @param who Who wants to.
     * @param from The place.
     * @param root The thing, which is on the floor.
     * @param distance How far away it can be from their edge.
     * @return True if nothing is in between and it isn't further away.
     */
    public boolean isInReach(
            @NonNull ThingView who, @NonNull Point from, @NonNull ThingView root, int distance) {
        return layout.isInReach(
                kind(who),
                new Position(id, from, 0, 0),
                root.id().id(),
                kind(root),
                root.at(),
                distance);
    }

    /**
     * How far a thing is from someone's edge.
     *
     * @param who Who.
     * @param from Where they are.
     * @param root The thing, which is on the floor.
     * @return The distance, in thousandths of a meter.
     */
    public int distance(@NonNull ThingView who, @NonNull Point from, @NonNull ThingView root) {
        return layout.distance(kind(who), from, root.id().id(), kind(root), root.at());
    }

    /**
     * Whether nothing is between someone and a place on the floor.
     *
     * @param who Who.
     * @param from Where they are.
     * @param to The place.
     * @return True if they could see something lying there.
     */
    public boolean sees(@NonNull ThingView who, @NonNull Point from, @NonNull Point to) {
        return layout.sees(kind(who), new Position(id, from, 0, 0), to);
    }

    /**
     * How far someone sees who could notice those who hide.
     *
     * @param who Who looks.
     * @param hiding How far and how wide.
     * @return The far edge of it, clockwise as seen from above. Walls cut it short.
     */
    public List<Point> front(@NonNull ThingView who, @NonNull Hiding hiding) {
        final Point from = who.at().at();
        final Sight sight = layout.sight();
        final Sight.Spot eye = layout.eye(kind(who), who.at());
        final int pieces = Math.max(1, Math.ceilDiv(hiding.angle(), PIECE));
        final List<Point> out = new ArrayList<>();
        for (int i = 0; i <= pieces; ++i) {
            final int turn =
                    who.at().turn()
                            - hiding.angle() / 2
                            + (int) ((long) hiding.angle() * i / pieces);
            int clear = 0;
            int blocked = hiding.reach();
            if (isClear(sight, eye, from, turn, blocked)) {
                clear = blocked;
            }
            while (blocked - clear > CLOSE) {
                final int middle = (clear + blocked) / 2;
                if (isClear(sight, eye, from, turn, middle)) {
                    clear = middle;
                } else {
                    blocked = middle;
                }
            }
            out.add(from.plus(new Point(0, clear).turned(turn)));
        }
        return out;
    }

    private static boolean isClear(
            @NonNull Sight sight,
            @NonNull Sight.Spot eye,
            @NonNull Point from,
            int turn,
            int distance) {
        return sight.isClear(
                eye, new Sight.Spot(from.plus(new Point(0, distance).turned(turn)), eye.height()));
    }

    /**
     * Follow a way as far as something isn't so yet.
     *
     * @param from Where it starts.
     * @param path The way.
     * @param isThere Whether a place on it is far enough.
     * @return The way up to there, or all of it if no place is.
     */
    public static List<Point> until(
            @NonNull Point from, @NonNull List<Point> path, @NonNull Predicate<Point> isThere) {
        final List<Point> out = new ArrayList<>();
        Point at = from;
        for (Point next : path) {
            final double length = at.distance(next);
            for (double done = STEP; done < length; done += STEP) {
                final Point place = between(at, next, done / length);
                if (isThere.test(place)) {
                    out.add(place);
                    return out;
                }
            }
            out.add(next);
            if (isThere.test(next)) {
                return out;
            }
            at = next;
        }
        return out;
    }

    private static Point between(@NonNull Point one, @NonNull Point other, double part) {
        return new Point(
                (int) Math.rint(one.x() + part * ((double) other.x() - one.x())),
                (int) Math.rint(one.y() + part * ((double) other.y() - one.y())));
    }

    /**
     * How long a way is.
     *
     * @param from Where it starts.
     * @param path The way.
     * @return The length, in thousandths of a meter.
     */
    public static long length(@NonNull Point from, @NonNull List<Point> path) {
        double out = 0;
        Point at = from;
        for (Point next : path) {
            out += at.distance(next);
            at = next;
        }
        return Math.round(out);
    }

    /**
     * How much of a round's way someone uses up on a way, which is more for those who crawl.
     *
     * @param who Who walks.
     * @param length How long the way is.
     * @return How much it takes, in thousandths of a meter.
     */
    public long effort(@NonNull ThingView who, long length) {
        final Map<String, Integer> slowed = packs.definitions().turns().slowed();
        long pace = Units.THOUSAND;
        for (State state : who.states()) {
            pace = pace * slowed.getOrDefault(state.toString(), Units.THOUSAND) / Units.THOUSAND;
        }
        return length * Units.THOUSAND / Math.max(1, pace);
    }
}
