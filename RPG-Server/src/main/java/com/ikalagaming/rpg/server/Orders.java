package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.Step;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * What a character has to do.
 *
 * @param steps The steps, the current one first.
 * @param path The rest of the way for the current step, or nothing if it isn't worked out.
 * @param held Whether the character waits to be told to carry on.
 * @param waited For how many steps of time someone has been in the way.
 */
record Orders(@NonNull List<Step> steps, @NonNull List<Point> path, boolean held, int waited) {

    /** Nothing to do. */
    static final Orders NONE = new Orders(List.of(), List.of(), false, 0);

    /** Makes the lists unchangeable. */
    Orders {
        steps = List.copyOf(steps);
        path = List.copyOf(path);
    }

    /**
     * Only one thing to do.
     *
     * @param step What.
     * @return The orders.
     */
    static Orders only(@NonNull Step step) {
        return new Orders(List.of(step), List.of(), false, 0);
    }

    /**
     * These with one more at the end.
     *
     * @param step What else to do.
     * @return The orders.
     */
    Orders then(@NonNull Step step) {
        final List<Step> all = new ArrayList<>(steps);
        all.add(step);
        return new Orders(all, path, held, waited);
    }

    /**
     * These with one more before all others.
     *
     * @param step What to do first.
     * @return The orders.
     */
    Orders first(@NonNull Step step) {
        final List<Step> all = new ArrayList<>(steps);
        all.addFirst(step);
        return new Orders(all, List.of(), false, 0);
    }

    /**
     * What is left after the current step.
     *
     * @return The orders.
     */
    Orders next() {
        return new Orders(steps.subList(1, steps.size()), List.of(), false, 0);
    }

    /**
     * These, waiting to be told to carry on. Following someone isn't held up, since it does nothing
     * during turns and should go on after them.
     *
     * @return The orders.
     */
    Orders hold() {
        return steps.isEmpty() || steps.getFirst() instanceof Step.Follow
                ? this
                : new Orders(steps, List.of(), true, 0);
    }

    /**
     * These, going on.
     *
     * @return The orders.
     */
    Orders carryOn() {
        return new Orders(steps, path, false, 0);
    }

    /**
     * These with a different way to go.
     *
     * @param newPath The way.
     * @param newWaited For how long someone has been in it.
     * @return The orders.
     */
    Orders along(@NonNull List<Point> newPath, int newWaited) {
        return new Orders(steps, newPath, held, newWaited);
    }
}
