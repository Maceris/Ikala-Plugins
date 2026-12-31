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
     * The more useful of what two characters know about the same thing.
     *
     * @param one What one knows.
     * @param other What the other knows.
     * @return The newer, or the one who knows what it is on.
     */
    static ThingView better(@NonNull ThingView one, @NonNull ThingView other) {
        if (one.lostAt() == other.lostAt()) {
            return one.holder() == null ? other : one;
        }
        if (one.inSight() || other.inSight()) {
            return one.inSight() ? one : other;
        }
        return one.lostAt() > other.lostAt() ? one : other;
    }

    /**
     * This with what another character knows about a thing, and about whatever it is on or in. What
     * this one sees for itself stays.
     *
     * @param other What the other knows.
     * @param thing What the thing is called, which the other knows of.
     * @param time What time it is.
     * @return Both, where the other's is only remembered, since this character doesn't see it.
     */
    Knowledge told(@NonNull Knowledge other, @NonNull ThingId thing, long time) {
        final Map<ThingId, Known> out = new LinkedHashMap<>(things);
        ThingView next = other.view(thing);
        while (next != null) {
            final ThingView own = view(next.id());
            if (own == null || !own.inSight()) {
                out.put(next.id(), new Known(next.inSight() ? next.lost(time) : next, false));
            }
            next = next.holder() == null ? null : other.view(next.holder());
        }
        return new Knowledge(out);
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
