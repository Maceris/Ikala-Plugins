package com.ikalagaming.factory.server.nav;

import lombok.NonNull;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The places creatures will enter in the next second, so level 0 searches steer others around them
 * and two creatures don't walk into each other or squeeze through one door together. Other
 * creatures are moving obstacles, not part of the nav data. See the Navigation design doc, "Many
 * Agents".
 *
 * <p>Each creature claims the places just ahead on its path; a place goes to the first to claim it.
 * A claim lasts {@link #CLAIM_NANOS} unless claimed again, so a creature that stops claiming, or is
 * gone, stops counting on its own. Claims are made on the tick thread and read by searches on any
 * thread.
 */
public final class Crowd {

    /** What entering a place another creature claimed adds to a move, in milliseconds. */
    public static final long PENALTY = 500;

    /** How long a claim lasts: a second. */
    static final long CLAIM_NANOS = 1_000_000_000L;

    /** How many claims are made between sweeps of the ones run out. */
    private static final int SWEEP_EVERY = 256;

    /** Who claimed a place, and until when. */
    private record Claim(int owner, long until) {}

    /** The claims, by packed place. */
    private final Map<Long, Claim> claims = new ConcurrentHashMap<>();

    /** The places each owner claimed last. */
    private final Map<Integer, long[]> byOwner = new ConcurrentHashMap<>();

    /** Gives out owner numbers. */
    private static final AtomicInteger OWNERS = new AtomicInteger();

    /** Claims made since the last sweep. */
    private int sinceSweep;

    /**
     * A number for a new creature to claim with.
     *
     * @return The number, never given out before.
     */
    public static int newOwner() {
        return OWNERS.incrementAndGet();
    }

    /**
     * Claim places, giving up the ones the owner claimed before and doesn't now. Tick thread only.
     *
     * @param owner Who claims.
     * @param places The packed places.
     * @param now The time, in {@link System#nanoTime()} units.
     */
    public void claim(int owner, long @NonNull [] places, long now) {
        release(owner, places);
        final Claim claim = new Claim(owner, now + CLAIM_NANOS);
        for (long place : places) {
            claims.merge(
                    place,
                    claim,
                    (held, mine) -> held.owner() == owner || held.until() < now ? mine : held);
        }
        byOwner.put(owner, places.clone());
        if (++sinceSweep >= SWEEP_EVERY) {
            sinceSweep = 0;
            claims.values().removeIf(held -> held.until() < now);
        }
    }

    /**
     * Give up every place an owner claimed. Tick thread only.
     *
     * @param owner Who claimed them.
     */
    public void clear(int owner) {
        release(owner, new long[0]);
        byOwner.remove(owner);
    }

    /**
     * Give up the places an owner claimed before that it doesn't keep.
     *
     * @param owner Who claimed them.
     * @param keep The places it keeps.
     */
    private void release(int owner, long[] keep) {
        final long[] before = byOwner.get(owner);
        if (before == null) {
            return;
        }
        for (long place : before) {
            boolean kept = false;
            for (long other : keep) {
                if (other == place) {
                    kept = true;
                    break;
                }
            }
            if (!kept) {
                claims.computeIfPresent(place, (key, held) -> held.owner() == owner ? null : held);
            }
        }
    }

    /**
     * The penalty for an asker entering places other creatures claimed.
     *
     * @param asker Who asks; its own claims cost nothing.
     * @return The penalty.
     */
    public PathSearch.Penalty penaltyFor(int asker) {
        if (claims.isEmpty()) {
            return PathSearch.Penalty.NONE;
        }
        final long now = System.nanoTime();
        return place -> {
            final Claim held = claims.get(place);
            return held != null && held.owner() != asker && held.until() >= now ? PENALTY : 0;
        };
    }

    /**
     * Who claimed a place.
     *
     * @param place The packed place.
     * @param now The time, in {@link System#nanoTime()} units.
     * @return The owner, or 0 if nobody holds it.
     */
    int owner(long place, long now) {
        final Claim held = claims.get(place);
        return held == null || held.until() < now ? 0 : held.owner();
    }
}
