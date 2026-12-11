package com.ikalagaming.factory.client;

import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.sim.Fixed;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The creatures this client has been told about, drawn a little in the past between the places the
 * server sent, as other players and items are. Creatures aren't predicted. See the Creatures design
 * doc, "Network". Main thread only.
 */
public final class ClientCreatures {

    /** How many frames behind the newest update creatures are drawn. */
    static final double DELAY_FRAMES = ClientItems.DELAY_FRAMES;

    /** How many places each creature keeps. */
    private static final int SAMPLES = 4;

    /** How quickly the measured lead follows new measurements. */
    private static final double LEAD_SMOOTHING = 0.05;

    /** A jump in the lead bigger than this many frames is taken at once. */
    private static final double LEAD_RESET_FRAMES = 8;

    /**
     * A creature as drawn.
     *
     * @param id Its entity on the server.
     * @param kind Its kind's full name.
     * @param x The x of its feet, in meters.
     * @param y The y of its feet.
     * @param z The z of its feet.
     * @param yaw Which way it faces, a 16-bit angle.
     */
    public record Drawn(long id, @NonNull String kind, double x, double y, double z, int yaw) {}

    /** One creature. */
    private static final class Entry {
        /** Its kind. */
        private final String kind;

        /** The frame it appeared in. */
        private final long appeared;

        /** The frames of its places, oldest first. */
        private final long[] frames = new long[SAMPLES];

        /** Its places in fixed point, three numbers each. */
        private final long[] positions = new long[SAMPLES * 3];

        /** Which way it faced at each place. */
        private final int[] yaws = new int[SAMPLES];

        /** How many places it has. */
        private int samples;

        /** The frame it went in, or {@link Long#MAX_VALUE} while it is here. */
        private long goneFrame = Long.MAX_VALUE;

        /**
         * A creature.
         *
         * @param kind Its kind.
         * @param appeared The frame it appeared in.
         */
        private Entry(String kind, long appeared) {
            this.kind = kind;
            this.appeared = appeared;
        }

        /**
         * Keep a place.
         *
         * @param frame Its frame.
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @param yaw Which way it faced.
         */
        private void add(long frame, long x, long y, long z, int yaw) {
            if (samples == SAMPLES) {
                System.arraycopy(frames, 1, frames, 0, SAMPLES - 1);
                System.arraycopy(positions, 3, positions, 0, (SAMPLES - 1) * 3);
                System.arraycopy(yaws, 1, yaws, 0, SAMPLES - 1);
                --samples;
            }
            frames[samples] = frame;
            positions[samples * 3] = x;
            positions[samples * 3 + 1] = y;
            positions[samples * 3 + 2] = z;
            yaws[samples] = yaw;
            ++samples;
        }

        /**
         * Where it was at a time, between the places around it.
         *
         * @param at The time, in frames.
         * @param axis Which axis.
         * @return The coordinate, in meters.
         */
        private double at(double at, int axis) {
            if (at <= frames[0]) {
                return (double) positions[axis] / Fixed.ONE;
            }
            for (int i = 1; i < samples; ++i) {
                if (at <= frames[i]) {
                    final double t = (at - frames[i - 1]) / (frames[i] - frames[i - 1]);
                    final double a = (double) positions[(i - 1) * 3 + axis] / Fixed.ONE;
                    final double b = (double) positions[i * 3 + axis] / Fixed.ONE;
                    return a + (b - a) * t;
                }
            }
            return (double) positions[(samples - 1) * 3 + axis] / Fixed.ONE;
        }

        /**
         * Which way it faced at a time: as at the last place at or before it.
         *
         * @param at The time, in frames.
         * @return The yaw.
         */
        private int yawAt(double at) {
            int yaw = yaws[0];
            for (int i = 1; i < samples && frames[i] <= at; ++i) {
                yaw = yaws[i];
            }
            return yaw;
        }
    }

    /** The creatures, by entity. */
    private final Map<Long, Entry> entries = new TreeMap<>();

    /** How far the client's frames run ahead of the server's updates, or NaN before any. */
    private double lead = Double.NaN;

    /** The time last drawn, which never goes back. */
    private double drawn = Double.NEGATIVE_INFINITY;

    /**
     * Take an update from the server.
     *
     * @param updates The update.
     * @param clientFrame The client's frame when it arrived, to measure how far ahead it runs.
     */
    public void onUpdates(@NonNull CreatureUpdates updates, long clientFrame) {
        final long frame = updates.getFrame();
        final double measured = (double) clientFrame - frame;
        if (Double.isNaN(lead) || Math.abs(measured - lead) > LEAD_RESET_FRAMES) {
            lead = measured;
        } else {
            lead += (measured - lead) * LEAD_SMOOTHING;
        }
        for (int i = 0; i < updates.getIds().size(); ++i) {
            final long id = updates.getIds().get(i);
            final String kind = updates.getKinds().get(i);
            Entry entry = entries.get(id);
            if (entry == null || entry.goneFrame != Long.MAX_VALUE) {
                if (kind.isEmpty()) {
                    // Told of a move before it appeared: it went and came back, so wait for news
                    continue;
                }
                entry = new Entry(kind, frame);
                entries.put(id, entry);
            }
            entry.add(
                    frame,
                    updates.getPositions().get(i * 3),
                    updates.getPositions().get(i * 3 + 1),
                    updates.getPositions().get(i * 3 + 2),
                    updates.getYaws().get(i));
        }
        for (long id : updates.getGone()) {
            final Entry entry = entries.get(id);
            if (entry != null) {
                entry.goneFrame = frame;
            }
        }
    }

    /**
     * The creatures as they were a little in the past, dropping those gone by then.
     *
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     * @return The creatures to draw.
     */
    public List<Drawn> drawn(double clientFrame) {
        final List<Drawn> out = new ArrayList<>();
        if (Double.isNaN(lead)) {
            return out;
        }
        final double at = Math.max(drawn, clientFrame - lead - DELAY_FRAMES);
        drawn = at;
        final Iterator<Map.Entry<Long, Entry>> each = entries.entrySet().iterator();
        while (each.hasNext()) {
            final Map.Entry<Long, Entry> pair = each.next();
            final Entry entry = pair.getValue();
            if (at >= entry.goneFrame) {
                each.remove();
                continue;
            }
            if (at < entry.appeared) {
                continue;
            }
            out.add(
                    new Drawn(
                            pair.getKey(),
                            entry.kind,
                            entry.at(at, 0),
                            entry.at(at, 1),
                            entry.at(at, 2),
                            entry.yawAt(at)));
        }
        return out;
    }

    /**
     * Each creature still here as the server last placed it, by entity, which is the order they
     * were added in: for tests and scripts.
     *
     * @return The creatures.
     */
    public List<Drawn> newest() {
        final List<Drawn> out = new ArrayList<>();
        for (Map.Entry<Long, Entry> pair : entries.entrySet()) {
            final Entry entry = pair.getValue();
            if (entry.goneFrame != Long.MAX_VALUE) {
                continue;
            }
            final int last = entry.samples - 1;
            out.add(
                    new Drawn(
                            pair.getKey(),
                            entry.kind,
                            (double) entry.positions[last * 3] / Fixed.ONE,
                            (double) entry.positions[last * 3 + 1] / Fixed.ONE,
                            (double) entry.positions[last * 3 + 2] / Fixed.ONE,
                            entry.yaws[last]));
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
        lead = Double.NaN;
        drawn = Double.NEGATIVE_INFINITY;
    }
}
