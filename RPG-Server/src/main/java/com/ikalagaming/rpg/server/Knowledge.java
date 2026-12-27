package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a character knows about the things around it and those it has seen before.
 *
 * @param things What it knows about each.
 */
record Knowledge(@NonNull Map<ThingId, Known> things) {

    /** Knowing nothing. */
    static final Knowledge NONE = new Knowledge(Map.of());

    /** Makes the map unchangeable. */
    Knowledge {
        things = Collections.unmodifiableMap(new LinkedHashMap<>(things));
    }

    /**
     * What a character knows about a thing.
     *
     * @param view How it was when last seen.
     * @param watched Whether the place it was last seen at has been in sight ever since. Then the
     *     character saw it go, and isn't surprised that it isn't there.
     */
    record Known(@NonNull ThingView view, boolean watched) {}

    /**
     * What is known about a thing.
     *
     * @param id What it is called.
     * @return How it was when last seen, or null if the character doesn't know of it.
     */
    ThingView view(@NonNull ThingId id) {
        final Known known = things.get(id);
        return known == null ? null : known.view();
    }

    /**
     * This without a thing.
     *
     * @param id What it is called.
     * @return What is left.
     */
    Knowledge without(@NonNull ThingId id) {
        final Map<ThingId, Known> out = new LinkedHashMap<>(things);
        out.remove(id);
        return new Knowledge(out);
    }
}
