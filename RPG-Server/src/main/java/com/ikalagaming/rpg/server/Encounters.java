package com.ikalagaming.rpg.server;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The encounters there are.
 *
 * @param all All of them, in the order they started.
 * @param made How many there have ever been, for numbering the next.
 */
record Encounters(@NonNull List<Encounter> all, int made) {

    /** Makes the list unchangeable. */
    Encounters {
        all = List.copyOf(all);
    }

    /**
     * These with one changed, or without it.
     *
     * @param id Its number.
     * @param now What it is now, or null if it is over.
     * @return The encounters.
     */
    Encounters with(int id, Encounter now) {
        final List<Encounter> out = new ArrayList<>();
        for (Encounter one : all) {
            if (one.id() != id) {
                out.add(one);
            } else if (now != null) {
                out.add(now);
            }
        }
        return new Encounters(out, made);
    }

    /**
     * These with a new one, in its first round. Its number is {@link #made()} afterwards.
     *
     * @return The encounters.
     */
    Encounters more() {
        final List<Encounter> out = new ArrayList<>(all);
        out.add(new Encounter(made + 1, 1, false, 0));
        return new Encounters(out, made + 1);
    }
}
