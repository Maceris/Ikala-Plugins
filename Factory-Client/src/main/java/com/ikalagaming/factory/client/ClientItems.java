package com.ikalagaming.factory.client;

import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.sim.Fixed;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The item entities this client has been told about, drawn a little in the past between the
 * positions the server sent, as other players are. An item picked up flies to whoever took it
 * before it goes. Items aren't predicted. See the Item Entities design doc, "Network". Main thread
 * only.
 */
public final class ClientItems {

    /** How many frames behind the newest update items are drawn. */
    static final double DELAY_FRAMES = 2;

    /** How many frames a picked up item takes to fly to the player. */
    public static final double FLY_FRAMES = 6;

    /** How many positions each item keeps. */
    private static final int SAMPLES = 4;

    /** How quickly the measured lead follows new measurements. */
    private static final double LEAD_SMOOTHING = 0.05;

    /** A jump in the lead bigger than this many frames is taken at once. */
    private static final double LEAD_RESET_FRAMES = 8;

    /**
     * An item as drawn.
     *
     * @param id Its entity on the server.
     * @param item Its item name.
     * @param count How many.
     * @param x Its x, the middle of its bottom, in meters.
     * @param y Its bottom.
     * @param z Its z.
     * @param flying How far it has flown to the player who took it, 0 to 1, or -1 while lying.
     * @param collector The player entity that took it, or {@link ItemUpdates#NOBODY}.
     */
    public record Drawn(
            long id,
            @NonNull String item,
            long count,
            double x,
            double y,
            double z,
            double flying,
            long collector) {}

    /** One item. */
    private static final class Entry {
        /** Its item name. */
        private final String item;

        /** The frame it appeared in. */
        private final long appeared;

        /** Its count. */
        private long count;

        /** The frames of its positions, oldest first. */
        private final long[] frames = new long[SAMPLES];

        /** Its positions in fixed point, three numbers each. */
        private final long[] positions = new long[SAMPLES * 3];

        /** How many positions it has. */
        private int samples;

        /** The frame it went in, or {@link Long#MAX_VALUE} while it lies. */
        private long goneFrame = Long.MAX_VALUE;

        /** Who took it, or {@link ItemUpdates#NOBODY}. */
        private long collector = ItemUpdates.NOBODY;

        /**
         * An item.
         *
         * @param item Its item name.
         * @param appeared The frame it appeared in.
         */
        private Entry(String item, long appeared) {
            this.item = item;
            this.appeared = appeared;
        }

        /**
         * Keep a position.
         *
         * @param frame Its frame.
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         */
        private void add(long frame, long x, long y, long z) {
            if (samples == SAMPLES) {
                System.arraycopy(frames, 1, frames, 0, SAMPLES - 1);
                System.arraycopy(positions, 3, positions, 0, (SAMPLES - 1) * 3);
                --samples;
            }
            frames[samples] = frame;
            positions[samples * 3] = x;
            positions[samples * 3 + 1] = y;
            positions[samples * 3 + 2] = z;
            ++samples;
        }

        /**
         * Where it was at a time, between the positions around it.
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
    }

    /** The items, by entity. */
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
    public void onUpdates(@NonNull ItemUpdates updates, long clientFrame) {
        final long frame = updates.getFrame();
        final double measured = (double) clientFrame - frame;
        if (Double.isNaN(lead) || Math.abs(measured - lead) > LEAD_RESET_FRAMES) {
            lead = measured;
        } else {
            lead += (measured - lead) * LEAD_SMOOTHING;
        }
        for (int i = 0; i < updates.getIds().size(); ++i) {
            final long id = updates.getIds().get(i);
            final String item = updates.getItems().get(i);
            Entry entry = entries.get(id);
            if (entry == null || entry.goneFrame != Long.MAX_VALUE) {
                if (item.isEmpty()) {
                    // Told of a move before it appeared: it went and came back, so wait for news
                    continue;
                }
                entry = new Entry(item, frame);
                entries.put(id, entry);
            }
            entry.count = updates.getCounts().get(i);
            entry.add(
                    frame,
                    updates.getPositions().get(i * 3),
                    updates.getPositions().get(i * 3 + 1),
                    updates.getPositions().get(i * 3 + 2));
        }
        for (int i = 0; i < updates.getGone().size(); ++i) {
            final Entry entry = entries.get(updates.getGone().get(i));
            if (entry != null) {
                entry.goneFrame = frame;
                entry.collector = updates.getCollectors().get(i);
            }
        }
    }

    /**
     * The items as they were a little in the past, dropping those gone long enough.
     *
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     * @return The items to draw.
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
            if (at < entry.appeared) {
                continue;
            }
            double flying = -1;
            if (at >= entry.goneFrame) {
                if (entry.collector == ItemUpdates.NOBODY || at >= entry.goneFrame + FLY_FRAMES) {
                    each.remove();
                    continue;
                }
                flying = (at - entry.goneFrame) / FLY_FRAMES;
            }
            out.add(
                    new Drawn(
                            pair.getKey(),
                            entry.item,
                            entry.count,
                            entry.at(at, 0),
                            entry.at(at, 1),
                            entry.at(at, 2),
                            flying,
                            entry.collector));
        }
        return out;
    }

    /**
     * How many items are known, including those flying away.
     *
     * @return The count.
     */
    public int size() {
        return entries.size();
    }

    /** Forget every item, as when leaving the world. */
    public void clear() {
        entries.clear();
        lead = Double.NaN;
        drawn = Double.NEGATIVE_INFINITY;
    }
}
