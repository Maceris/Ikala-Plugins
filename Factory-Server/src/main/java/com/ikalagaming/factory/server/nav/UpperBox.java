package com.ikalagaming.factory.server.nav;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * The groups of one box at level 3 or above: the groups of the eight boxes a level down, joined
 * where walks go both ways between them, so each is strongly connected inside the box. Never
 * changed once built.
 *
 * @param level The level, 3 or more.
 * @param x The box's x.
 * @param y The box's y.
 * @param z The box's z.
 * @param groupOf Each child group's group here.
 * @param links The links leaving each group.
 * @param representatives Each group's representative place, packed.
 */
public record UpperBox(
        int level,
        int x,
        int y,
        int z,
        @NonNull Map<GroupRef, Integer> groupOf,
        @NonNull List<List<Link>> links,
        @NonNull long[] representatives) {

    /**
     * How many groups the box has.
     *
     * @return The count.
     */
    public int count() {
        return representatives.length;
    }
}
