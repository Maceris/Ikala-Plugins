package com.ikalagaming.rpg.server.space;

import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;

/**
 * Finds shortest paths. A shortest path only turns at the corners of things, so it is enough to
 * look at the straight lines between those, and the result is exact however small the gaps are.
 */
public final class PathFinder {

    /**
     * Find the shortest path to any of some places.
     *
     * @param space Where the creature can walk.
     * @param from Where it is.
     * @param goals Where it would like to be. Ones it can't stand at are left out.
     * @return The places to walk to in straight lines, the last being one of the goals, or an empty
     *     list if there is no way.
     */
    public static List<Point> find(
            @NonNull Space space, @NonNull Point from, @NonNull List<Point> goals) {
        final List<Point> ends = goals.stream().distinct().filter(space::isFree).toList();
        if (ends.isEmpty()) {
            return List.of();
        }
        final List<Point> places = new ArrayList<>();
        places.add(from);
        places.addAll(ends);
        places.addAll(space.turns());
        final int count = places.size();
        final double[] length = new double[count];
        Arrays.fill(length, Double.MAX_VALUE);
        length[0] = 0;
        final double[] left = new double[count];
        for (int i = 0; i < count; ++i) {
            final Point place = places.get(i);
            left[i] = ends.stream().mapToDouble(place::distance).min().orElse(0);
        }
        final int[] before = new int[count];
        final boolean[] done = new boolean[count];
        while (true) {
            int next = -1;
            for (int i = 0; i < count; ++i) {
                if (!done[i]
                        && length[i] < Double.MAX_VALUE
                        && (next < 0 || length[i] + left[i] < length[next] + left[next])) {
                    next = i;
                }
            }
            if (next < 0) {
                return List.of();
            }
            if (next > 0 && next <= ends.size()) {
                return trace(places, before, next);
            }
            done[next] = true;
            for (int i = 1; i < count; ++i) {
                final double through = length[next] + places.get(next).distance(places.get(i));
                if (!done[i]
                        && through < length[i]
                        && space.isClear(places.get(next), places.get(i), Space.SLACK)) {
                    length[i] = through;
                    before[i] = next;
                }
            }
        }
    }

    /**
     * Go back from the end of a path.
     *
     * @param places All places.
     * @param before The place before each.
     * @param end The last one.
     * @return The path, without its start.
     */
    private static List<Point> trace(@NonNull List<Point> places, int @NonNull [] before, int end) {
        final LinkedList<Point> out = new LinkedList<>();
        for (int at = end; at != 0; at = before[at]) {
            out.addFirst(places.get(at));
        }
        return List.copyOf(out);
    }

    private PathFinder() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
