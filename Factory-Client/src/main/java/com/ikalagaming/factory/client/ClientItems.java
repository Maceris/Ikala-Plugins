package com.ikalagaming.factory.client;

import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

import java.util.ArrayList;
import java.util.List;

/**
 * The item entities this client has been told about, drawn a little in the past between the
 * positions the server sent, as other players are. An item picked up flies to whoever took it
 * before it goes. Items aren't predicted. See the Item Entities design doc, "Network". Main thread
 * only.
 */
public final class ClientItems {

    /** How many frames a picked up item takes to fly to the player. */
    public static final double FLY_FRAMES = 6;

    /** An item as drawn, moved to each time it is drawn at. */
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
         * Its item name.
         *
         * @return The name.
         */
        private final @NonNull String item;

        /** The frame it appeared in. */
        @Getter(AccessLevel.NONE)
        private final long appeared;

        /** The places the server said it was. */
        @Getter(AccessLevel.NONE)
        private final PositionSamples samples = new PositionSamples();

        /** The frame it went in, or {@link Long#MAX_VALUE} while it lies. */
        @Getter(AccessLevel.NONE)
        private long goneFrame = Long.MAX_VALUE;

        /**
         * How many of the item there are.
         *
         * @return The count.
         */
        private long count;

        /**
         * Its x, the middle of its bottom.
         *
         * @return The x, in meters.
         */
        private double x;

        /**
         * The y of its bottom.
         *
         * @return The y, in meters.
         */
        private double y;

        /**
         * Its z.
         *
         * @return The z, in meters.
         */
        private double z;

        /**
         * How far it has flown to the player who took it.
         *
         * @return From 0 to 1, or -1 while it lies.
         */
        private double flying = -1;

        /**
         * The player entity that took it.
         *
         * @return The entity, or {@link ItemUpdates#NOBODY}.
         */
        private long collector = ItemUpdates.NOBODY;
    }

    /** The items. */
    private final EntityList<Drawn> entries = new EntityList<>();

    /** The items drawn last, a list kept to be used again. */
    private final List<Drawn> shown = new ArrayList<>();

    /** When they are drawn. */
    private final DrawClock clock = new DrawClock();

    /**
     * Take an update from the server.
     *
     * @param updates The update.
     * @param clientFrame The client's frame when it arrived, to measure how far ahead it runs.
     */
    public void onUpdates(@NonNull ItemUpdates updates, long clientFrame) {
        final long frame = updates.getFrame();
        clock.onUpdate(frame, clientFrame);
        for (int i = 0; i < updates.getIds().size(); ++i) {
            final long id = updates.getIds().get(i);
            final String item = updates.getItems().get(i);
            Drawn entry = entries.find(id);
            if (entry == null || entry.goneFrame != Long.MAX_VALUE) {
                if (item.isEmpty()) {
                    // Told of a move before it appeared: it went and came back, so wait for news
                    continue;
                }
                entry = new Drawn(id, item, frame);
                entries.put(entry);
            }
            entry.count = updates.getCounts().get(i);
            entry.samples.add(
                    frame,
                    updates.getPositions().get(i * 3),
                    updates.getPositions().get(i * 3 + 1),
                    updates.getPositions().get(i * 3 + 2),
                    0);
        }
        for (int i = 0; i < updates.getGone().size(); ++i) {
            final Drawn entry = entries.find(updates.getGone().get(i));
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
     * @return The items to draw, by entity. Asking again changes this list and the items in it.
     */
    public List<Drawn> drawn(double clientFrame) {
        shown.clear();
        if (!clock.isKnown()) {
            return shown;
        }
        final double at = clock.advance(clientFrame);
        for (int i = 0; i < entries.size(); ++i) {
            final Drawn entry = entries.get(i);
            if (at < entry.appeared) {
                continue;
            }
            if (at >= entry.goneFrame) {
                if (entry.collector == ItemUpdates.NOBODY || at >= entry.goneFrame + FLY_FRAMES) {
                    entries.remove(i);
                    --i;
                    continue;
                }
                entry.flying = (at - entry.goneFrame) / FLY_FRAMES;
            }
            entry.x = entry.samples.at(at, 0);
            entry.y = entry.samples.at(at, 1);
            entry.z = entry.samples.at(at, 2);
            shown.add(entry);
        }
        return shown;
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
        shown.clear();
        clock.reset();
    }
}
