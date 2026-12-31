package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What someone thinks of others.
 *
 * @param of The number for each, see {@link Manners}. Those who aren't in it are at 0.
 */
record Attitudes(@NonNull Map<ThingId, Integer> of) {

    /** Nobody matters yet. */
    static final Attitudes NONE = new Attitudes(Map.of());

    /** Makes the map unchangeable. */
    Attitudes {
        of = Collections.unmodifiableMap(new LinkedHashMap<>(of));
    }

    /**
     * What they think of someone.
     *
     * @param whom Whom.
     * @return The number.
     */
    int of(@NonNull ThingId whom) {
        return of.getOrDefault(whom, 0);
    }

    /**
     * This with another number for someone.
     *
     * @param whom Whom.
     * @param attitude The number.
     * @return What they think then.
     */
    Attitudes with(@NonNull ThingId whom, int attitude) {
        final Map<ThingId, Integer> out = new LinkedHashMap<>(of);
        out.put(whom, Manners.clamp(attitude));
        return new Attitudes(out);
    }
}
