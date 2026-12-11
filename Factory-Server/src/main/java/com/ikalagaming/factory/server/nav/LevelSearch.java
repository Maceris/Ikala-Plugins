package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Searches for long trips: one A* over every level at once, coarse in the middle and fine near the
 * start and the goal, then the first few groups of the result refined into moves by a level 0
 * search kept inside their boxes. The rest is refined later, from where that piece ends. Fine near
 * the start keeps the groups refined small, and so each piece's search. See the Navigation design
 * doc, "Queries".
 */
public final class LevelSearch {

    /** Trips shorter than this, in blocks, use plain A* at level 0. */
    public static final int SHORT_TRIP = 24;

    /** How many groups of the chain each piece refines, at least. */
    public static final int UNROLL = 3;

    /**
     * How many groups each level 0 search crosses, from where it enters the first: all of a piece's
     * at once, so the search picks its own crossings between them.
     */
    public static final int WINDOW = 3;

    /**
     * How many blocks past the groups' boxes a refining search may go. A chain of boxes is a
     * staircase, and the best path often cuts its corners.
     */
    public static final int MARGIN = 6;

    /**
     * How much farther from the goal, and from the start, than its box is wide a group must be to
     * be searched as itself rather than its children.
     */
    public static final double NEAR = 2;

    /** How many groups a chain search expands before giving up. */
    public static final int CHAIN_LIMIT = 20_000;

    /**
     * A group on the way: where the chain enters it, and the link it leaves by.
     *
     * @param group The group.
     * @param entry The packed place the chain enters it at.
     * @param exit The link to the next group, or null for the last.
     */
    public record Step(@NonNull GroupRef group, long entry, Link exit) {}

    /**
     * What a chain search found.
     *
     * @param steps The groups from the start, the last with no exit: a goal's level 2 group if one
     *     was reached, else the group reached nearest a goal.
     * @param reached Whether the chain reaches a goal's group.
     */
    public record Chain(@NonNull List<Step> steps, boolean reached) {}

    /** A group reached by the chain search. */
    private static final class Node {
        /** The group. */
        private final GroupRef group;

        /** Where it was first reached most cheaply. */
        private long entry;

        /** The cost from the start, estimated inside groups. */
        private long cost;

        /** The estimate to the goal. */
        private final long estimate;

        /** The node it was reached from, or null. */
        private Node parent;

        /** The link from the parent. */
        private Link via;

        /** When it was last queued, for ties. */
        private long order;

        /**
         * A node.
         *
         * @param group The group.
         * @param estimate The estimate to the goal.
         */
        Node(GroupRef group, long estimate) {
            this.group = group;
            this.estimate = estimate;
        }
    }

    /** A queued node at a cost, stale once the node's cost drops. */
    private record Entry(Node node, long cost, long order) {}

    /** Not made. */
    private LevelSearch() {}

    /**
     * The longest of the distances along x, y and z between two places.
     *
     * @param a One packed place.
     * @param b The other.
     * @return The distance, in blocks.
     */
    static int distance(long a, long b) {
        return Math.max(
                Math.abs(NavView.unpackX(a) - NavView.unpackX(b)),
                Math.max(
                        Math.abs(NavView.unpackY(a) - NavView.unpackY(b)),
                        Math.abs(NavView.unpackZ(a) - NavView.unpackZ(b))));
    }

    /**
     * The distance from a place to the nearest of some goals.
     *
     * @param place The packed place.
     * @param goals The packed goals, at least one.
     * @return The least {@link #distance}, in blocks.
     */
    static int distance(long place, long[] goals) {
        int least = Integer.MAX_VALUE;
        for (long goal : goals) {
            least = Math.min(least, distance(place, goal));
        }
        return least;
    }

    /**
     * The level a place's group is searched at: the coarsest whose box is far enough from every
     * goal and holds none.
     *
     * @param top The top level.
     * @param place The packed place.
     * @param goals The packed goals.
     * @param near How many box widths away from the goals a box must be.
     * @return The level, 2 or more.
     */
    static int levelFor(int top, long place, long[] goals, double near) {
        final int d = distance(place, goals);
        for (int level = top; level > GroupRef.CHUNK_LEVEL; --level) {
            if (GroupRef.blocksAcross(level) * near > d) {
                continue;
            }
            if (!holdsAny(level, place, goals)) {
                return level;
            }
        }
        return GroupRef.CHUNK_LEVEL;
    }

    /**
     * Whether the box at a level that holds a place holds any of some goals.
     *
     * @param level The level.
     * @param place The packed place.
     * @param goals The packed goals.
     * @return True if one is in the same box.
     */
    private static boolean holdsAny(int level, long place, long[] goals) {
        final int shift = GroupRef.cellShift(level);
        for (long goal : goals) {
            if (NavView.unpackX(place) >> shift == NavView.unpackX(goal) >> shift
                    && NavView.unpackY(place) >> shift == NavView.unpackY(goal) >> shift
                    && NavView.unpackZ(place) >> shift == NavView.unpackZ(goal) >> shift) {
                return true;
            }
        }
        return false;
    }

    /**
     * The chain of groups from a place to another, coarse far from the goal.
     *
     * @param hierarchy The size class's groups.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goal The packed goal place.
     * @param near How many box widths away from the goal a group is searched as itself.
     * @param limit The most groups to expand.
     * @return The chain, or one to the group reached nearest the goal, or null if the start or goal
     *     isn't a place for the class.
     */
    public static Chain chain(
            @NonNull Hierarchy hierarchy,
            @NonNull MovementProfile profile,
            long start,
            long goal,
            double near,
            int limit) {
        return chain(hierarchy, profile, start, new long[] {goal}, near, limit);
    }

    /**
     * The chain of groups from a place to the cheapest of several goals, coarse far from them.
     *
     * @param hierarchy The size class's groups.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goals The packed goal places, at least one.
     * @param near How many box widths away from the goals a group is searched as itself.
     * @param limit The most groups to expand.
     * @return The chain, or one to the group reached nearest a goal, or null if the start or every
     *     goal isn't a place for the class.
     */
    public static Chain chain(
            @NonNull Hierarchy hierarchy,
            @NonNull MovementProfile profile,
            long start,
            long @NonNull [] goals,
            double near,
            int limit) {
        // Fine near the start too, so the groups refined first are small
        final long[] ends = Arrays.copyOf(goals, goals.length + 1);
        ends[goals.length] = start;
        final Set<GroupRef> goalGroups = new HashSet<>();
        for (long goal : goals) {
            final GroupRef group = hierarchy.resolve(goal, GroupRef.CHUNK_LEVEL);
            if (group != null) {
                goalGroups.add(group);
            }
        }
        final GroupRef startGroup =
                hierarchy.resolve(start, levelFor(hierarchy.top(), start, ends, near));
        if (goalGroups.isEmpty() || startGroup == null) {
            return null;
        }
        final Reach reach = Reach.of(profile);
        final NavView view = hierarchy.view();
        final double perBlock = profile.cheapestMillisPerMeter();
        final Map<GroupRef, Node> nodes = new HashMap<>();
        final Set<GroupRef> closed = new HashSet<>();
        final PriorityQueue<Entry> open =
                new PriorityQueue<>(
                        (a, b) -> {
                            final int byF =
                                    Long.compare(
                                            a.cost() + a.node().estimate,
                                            b.cost() + b.node().estimate);
                            if (byF != 0) {
                                return byF;
                            }
                            final int byH = Long.compare(a.node().estimate, b.node().estimate);
                            return byH != 0 ? byH : Long.compare(a.order(), b.order());
                        });
        long order = 0;
        final Node first =
                new Node(
                        startGroup,
                        PathSearch.estimate(
                                NavView.unpackX(start), NavView.unpackZ(start), goals, perBlock));
        first.entry = start;
        nodes.put(startGroup, first);
        open.add(new Entry(first, 0, order++));
        Node nearest = first;
        int expanded = 0;
        while (!open.isEmpty()) {
            final Entry entry = open.poll();
            final Node node = entry.node();
            if (entry.cost() != node.cost || closed.contains(node.group)) {
                continue;
            }
            if (goalGroups.contains(node.group)) {
                return new Chain(steps(node), true);
            }
            // Converge quickly: a group whose parent was searched as itself is done with
            if (parentClosed(hierarchy, node, closed)) {
                continue;
            }
            closed.add(node.group);
            if (node.estimate < nearest.estimate
                    || node.estimate == nearest.estimate && node.cost < nearest.cost) {
                nearest = node;
            }
            if (++expanded > limit) {
                break;
            }
            for (Link link : hierarchy.links(node.group)) {
                if (!hierarchy.allows(view, reach, link)) {
                    continue;
                }
                final long target = link.move().place();
                final GroupRef group =
                        hierarchy.resolve(target, levelFor(hierarchy.top(), target, ends, near));
                if (group == null || closed.contains(group)) {
                    continue;
                }
                final long inside =
                        PathSearch.estimate(
                                NavView.unpackX(node.entry),
                                NavView.unpackZ(node.entry),
                                NavView.unpackX(link.from()),
                                NavView.unpackZ(link.from()),
                                perBlock);
                final long cost =
                        node.cost + inside + link.move().cost() + extra(view, profile, link);
                Node next = nodes.get(group);
                if (next == null) {
                    next =
                            new Node(
                                    group,
                                    PathSearch.estimate(
                                            NavView.unpackX(target),
                                            NavView.unpackZ(target),
                                            goals,
                                            perBlock));
                    nodes.put(group, next);
                } else if (cost >= next.cost) {
                    continue;
                }
                next.entry = target;
                next.cost = cost;
                next.parent = node;
                next.via = link;
                next.order = order++;
                open.add(new Entry(next, cost, next.order));
            }
        }
        return new Chain(steps(nearest), false);
    }

    /**
     * What a link costs a profile on top of its move: going into harmful places, or opening a
     * closed door, as {@link MoveGenerator#forSearch} costs them.
     *
     * @param view The world.
     * @param profile How the body moves.
     * @param link A link the profile makes.
     * @return The extra cost, in milliseconds.
     */
    private static long extra(NavView view, MovementProfile profile, Link link) {
        long extra = 0;
        if (link.need().harm()) {
            extra += Math.round(profile.harmfulMillis());
        }
        if (link.need().doors()) {
            final Move move = link.move();
            if ((view.marks(profile.size(), move.x(), move.y(), move.z()) & NavView.MARK_CLOSED)
                    != 0) {
                extra += MoveGenerator.DOOR_COST;
            }
        }
        return extra;
    }

    /**
     * Whether a group above a node's, holding its entry, was already searched as itself.
     *
     * @param hierarchy The groups.
     * @param node The node.
     * @param closed The groups searched.
     * @return True if one was.
     */
    private static boolean parentClosed(Hierarchy hierarchy, Node node, Set<GroupRef> closed) {
        for (int level = node.group.level() + 1; level <= hierarchy.top(); ++level) {
            final GroupRef above = hierarchy.resolve(node.entry, level);
            if (above != null && closed.contains(above)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The steps to a node.
     *
     * @param end The node at the goal.
     * @return The steps from the start.
     */
    private static List<Step> steps(Node end) {
        final List<Step> steps = new ArrayList<>();
        Link exit = null;
        for (Node node = end; node != null; node = node.parent) {
            steps.add(new Step(node.group, node.entry, exit));
            exit = node.via;
        }
        Collections.reverse(steps);
        return steps;
    }

    /**
     * The next piece of a path: plain A* for a short trip to a goal that can be reached, else the
     * first {@link #UNROLL} groups of the chain refined into moves, {@link #WINDOW} at a time. A
     * refining search is kept inside the groups' boxes grown by {@link #MARGIN}, which always finds
     * a way since each group is strongly connected inside its box, and ends wherever it first
     * enters the next group, with the cost so far plus the estimate onward to where the chain
     * leaves that group (or to the goal) least. With no chain to the goal, the chain leads to the
     * group reached nearest the goal, and the last piece ends at the place in that group's box
     * nearest the goal.
     *
     * @param hierarchy The size class's groups, or null to search at level 0 only.
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goal The packed goal place.
     * @param near How many box widths away from the goal a group is searched as itself.
     * @param limit The most places a level 0 search expands.
     * @return The piece.
     */
    public static NavPath next(
            Hierarchy hierarchy,
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long goal,
            double near,
            int limit) {
        return next(
                hierarchy,
                view,
                profile,
                start,
                new long[] {goal},
                near,
                limit,
                WINDOW,
                PathSearch.Penalty.NONE);
    }

    /**
     * The next piece of a path to the cheapest of several goals, such as the nearest of a few beds.
     * Goals that can't be reached are left out; if none can, the piece leads toward the nearest.
     * See {@link #next(Hierarchy, NavView, MovementProfile, long, long, double, int)}.
     *
     * @param hierarchy The size class's groups, or null to search at level 0 only.
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goals The packed goal places, at least one.
     * @param near How many box widths away from the goals a group is searched as itself.
     * @param limit The most places a level 0 search expands.
     * @return The piece, {@link NavPath#reached()} when it ends at any goal.
     */
    public static NavPath next(
            Hierarchy hierarchy,
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long @NonNull [] goals,
            double near,
            int limit) {
        return next(
                hierarchy,
                view,
                profile,
                start,
                goals,
                near,
                limit,
                WINDOW,
                PathSearch.Penalty.NONE);
    }

    /**
     * The next piece of a path to the cheapest of several goals, with a penalty for entering some
     * places in the level 0 searches. See {@link #next(Hierarchy, NavView, MovementProfile, long,
     * long[], double, int)}.
     *
     * @param hierarchy The size class's groups, or null to search at level 0 only.
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goals The packed goal places, at least one.
     * @param near How many box widths away from the goals a group is searched as itself.
     * @param limit The most places a level 0 search expands.
     * @param penalty What entering a place adds.
     * @return The piece, {@link NavPath#reached()} when it ends at any goal.
     */
    public static NavPath next(
            Hierarchy hierarchy,
            @NonNull NavView view,
            @NonNull MovementProfile profile,
            long start,
            long @NonNull [] goals,
            double near,
            int limit,
            PathSearch.@NonNull Penalty penalty) {
        return next(hierarchy, view, profile, start, goals, near, limit, WINDOW, penalty);
    }

    /**
     * The next piece of a path, refining a given number of groups at a time.
     *
     * @param hierarchy The size class's groups, or null to search at level 0 only.
     * @param view The world.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param wanted The packed goal places, at least one.
     * @param near How many box widths away from the goals a group is searched as itself.
     * @param limit The most places a level 0 search expands.
     * @param window How many groups each level 0 search crosses.
     * @param penalty What entering a place adds, in the level 0 searches.
     * @return The piece.
     */
    static NavPath next(
            Hierarchy hierarchy,
            NavView view,
            MovementProfile profile,
            long start,
            long[] wanted,
            double near,
            int limit,
            int window,
            PathSearch.Penalty penalty) {
        if (hierarchy == null) {
            // Level 0 only, for one that never leaves a fluid
            return PathSearch.search(view, profile, start, wanted, limit, place -> true, penalty);
        }
        final long[] reachable = reachable(hierarchy, profile, start, wanted);
        final long[] goals = reachable.length > 0 ? reachable : wanted.clone();
        Arrays.sort(goals);
        final LongPredicate isGoal = place -> Arrays.binarySearch(goals, place) >= 0;
        // A short trip to a goal that can't be reached would flood everything reachable
        if (reachable.length > 0 && distance(start, goals) < SHORT_TRIP) {
            return PathSearch.search(view, profile, start, goals, limit, place -> true, penalty);
        }
        final Chain found = chain(hierarchy, profile, start, goals, near, CHAIN_LIMIT);
        if (found == null) {
            return NavPath.none();
        }
        final List<Step> chain = found.steps();
        final List<Move> moves = new ArrayList<>();
        long cost = 0;
        int expanded = 0;
        long at = start;
        for (int i = 0; i < Math.min(UNROLL, chain.size()); i += window) {
            final List<Step> together = chain.subList(i, Math.min(i + window, chain.size()));
            final Step last = together.getLast();
            final int after = i + together.size();
            final LongPredicate done;
            final long[] aims;
            if (last.exit() == null) {
                aims = goals;
                done = isGoal;
            } else {
                // Cross into the next group wherever is best on the way to where it is left
                final Step next = chain.get(after);
                aims = next.exit() == null ? goals : new long[] {next.exit().from()};
                done = place -> within(hierarchy, next.group(), place);
            }
            NavPath inside =
                    PathSearch.search(
                            view,
                            profile,
                            at,
                            aims,
                            limit,
                            place -> inside(together, place),
                            done,
                            penalty);
            if (!inside.reached() && (last.exit() != null || found.reached())) {
                // Only if the groups are out of step with the world
                inside =
                        PathSearch.search(
                                view, profile, at, aims, limit, place -> true, done, penalty);
            }
            expanded += inside.expanded();
            if (moves.isEmpty()) {
                moves.addAll(inside.moves());
            } else {
                moves.addAll(inside.moves().subList(1, inside.moves().size()));
            }
            cost += inside.cost();
            if (!inside.reached()) {
                return new NavPath(moves, false, cost, expanded, false);
            }
            if (last.exit() == null) {
                return new NavPath(moves, true, cost, expanded, false);
            }
            at = moves.getLast().place();
        }
        return new NavPath(moves, false, cost, expanded, true);
    }

    /**
     * The goals a profile can reach from a place.
     *
     * @param hierarchy The groups.
     * @param profile How the body moves.
     * @param start The packed start place.
     * @param goals The packed goals.
     * @return The ones that can be reached, or might be.
     */
    private static long[] reachable(
            Hierarchy hierarchy, MovementProfile profile, long start, long[] goals) {
        final Reach reach = Reach.of(profile);
        return Arrays.stream(goals)
                .filter(
                        goal ->
                                hierarchy.reachable(reach, start, goal, Hierarchy.DEFAULT_LIMIT)
                                        != Hierarchy.Answer.NO)
                .toArray();
    }

    /**
     * Whether a place is in a group.
     *
     * @param hierarchy The groups.
     * @param group The group.
     * @param place The packed place.
     * @return True if it is.
     */
    private static boolean within(Hierarchy hierarchy, GroupRef group, long place) {
        return group.boxHolds(
                        NavView.unpackX(place), NavView.unpackY(place), NavView.unpackZ(place))
                && group.equals(hierarchy.resolve(place, group.level()));
    }

    /**
     * Whether a place is in the box of any step's group, grown by {@link #MARGIN}.
     *
     * @param steps The steps.
     * @param place The packed place.
     * @return True if one's grown box holds it.
     */
    private static boolean inside(List<Step> steps, long place) {
        final int x = NavView.unpackX(place);
        final int y = NavView.unpackY(place);
        final int z = NavView.unpackZ(place);
        for (Step step : steps) {
            if (step.group().boxHolds(x, y, z, MARGIN)) {
                return true;
            }
        }
        return false;
    }
}
