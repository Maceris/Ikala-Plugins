package com.ikalagaming.factory.client;

import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

import java.util.ArrayList;
import java.util.List;

/**
 * The creatures this client has been told about, drawn a little in the past between the places the
 * server sent, as other players and items are. Creatures aren't predicted. See the Creatures design
 * doc, "Network". Main thread only.
 */
public final class ClientCreatures {

    /** A creature as drawn, moved to each time it is drawn at. */
    @Getter
    @Accessors(fluent = true)
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Drawn implements EntityList.Entry {
        /**
         * Its entity on the server.
         *
         * @return The entity.
         */
        private final long id;

        /**
         * Its kind's full name.
         *
         * @return The name.
         */
        private final @NonNull String kind;

        /** The frame it appeared in. */
        @Getter(AccessLevel.NONE)
        private final long appeared;

        /** The places the server said it was. */
        @Getter(AccessLevel.NONE)
        private final PositionSamples samples;

        /** The frame it went in, or {@link Long#MAX_VALUE} while it is here. */
        @Getter(AccessLevel.NONE)
        private long goneFrame = Long.MAX_VALUE;

        /**
         * The x of its feet.
         *
         * @return The x, in meters.
         */
        private double x;

        /**
         * The y of its feet.
         *
         * @return The y, in meters.
         */
        private double y;

        /**
         * The z of its feet.
         *
         * @return The z, in meters.
         */
        private double z;

        /**
         * Which way it faces.
         *
         * @return The yaw, a 16-bit angle.
         */
        private int yaw;

        /**
         * Move it to where it was at a time.
         *
         * @param at The time, in frames.
         */
        private void moveTo(double at) {
            x = samples.at(at, 0);
            y = samples.at(at, 1);
            z = samples.at(at, 2);
            yaw = samples.yawAt(at);
        }
    }

    /** The creatures. */
    private final EntityList<Drawn> entries = new EntityList<>();

    /** The creatures drawn last, a list kept to be used again. */
    private final List<Drawn> shown = new ArrayList<>();

    /** When they are drawn. */
    private final DrawClock clock = new DrawClock();

    /**
     * Take an update from the server.
     *
     * @param updates The update.
     * @param clientFrame The client's frame when it arrived, to measure how far ahead it runs.
     */
    public void onUpdates(@NonNull CreatureUpdates updates, long clientFrame) {
        final long frame = updates.getFrame();
        clock.onUpdate(frame, clientFrame);
        for (int i = 0; i < updates.getIds().size(); ++i) {
            final long id = updates.getIds().get(i);
            final String kind = updates.getKinds().get(i);
            Drawn entry = entries.find(id);
            if (entry == null || entry.goneFrame != Long.MAX_VALUE) {
                if (kind.isEmpty()) {
                    // Told of a move before it appeared: it went and came back, so wait for news
                    continue;
                }
                entry = new Drawn(id, kind, frame, new PositionSamples());
                entries.put(entry);
            }
            entry.samples.add(
                    frame,
                    updates.getPositions().get(i * 3),
                    updates.getPositions().get(i * 3 + 1),
                    updates.getPositions().get(i * 3 + 2),
                    updates.getYaws().get(i));
        }
        for (long id : updates.getGone()) {
            final Drawn entry = entries.find(id);
            if (entry != null) {
                entry.goneFrame = frame;
            }
        }
    }

    /**
     * The creatures as they were a little in the past, dropping those gone by then.
     *
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     * @return The creatures to draw, by entity. Asking again changes this list and the creatures in
     *     it.
     */
    public List<Drawn> drawn(double clientFrame) {
        shown.clear();
        if (!clock.isKnown()) {
            return shown;
        }
        final double at = clock.advance(clientFrame);
        for (int i = 0; i < entries.size(); ++i) {
            final Drawn entry = entries.get(i);
            if (at >= entry.goneFrame) {
                entries.remove(i);
                --i;
            } else if (at >= entry.appeared) {
                entry.moveTo(at);
                shown.add(entry);
            }
        }
        return shown;
    }

    /**
     * Each creature still here as the server last placed it, by entity, which is the order they
     * were added in: for tests and scripts.
     *
     * @return The creatures.
     */
    public List<Drawn> newest() {
        final List<Drawn> out = new ArrayList<>();
        for (int i = 0; i < entries.size(); ++i) {
            final Drawn entry = entries.get(i);
            if (entry.goneFrame == Long.MAX_VALUE) {
                final Drawn copy = new Drawn(entry.id, entry.kind, entry.appeared, entry.samples);
                copy.moveTo(Double.POSITIVE_INFINITY);
                out.add(copy);
            }
        }
        return out;
    }

    /**
     * How many creatures are known, including those gone but not yet drawn gone.
     *
     * @return The count.
     */
    public int size() {
        return entries.size();
    }

    /** Forget every creature, as when leaving the world. */
    public void clear() {
        entries.clear();
        shown.clear();
        clock.reset();
    }
}
