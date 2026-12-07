package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Item entities in chunks the client has that appeared, moved, changed count or went in one command
 * frame. Items aren't predicted; the client draws them between the positions it is sent. See the
 * Item Entities design doc, "Network".
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it. A local connection passes the object itself, so nothing may change it after it is
 * sent.
 */
@Data
@NoArgsConstructor
public class ItemUpdates implements Request {

    /** Marks an item that went without being picked up. */
    public static final long NOBODY = -1;

    /** The command frame. */
    private long frame;

    /** Each updated item's entity. */
    private List<Long> ids = new ArrayList<>();

    /** Each updated item's item name, or empty when the client has it already. */
    private List<String> items = new ArrayList<>();

    /** Each updated item's count. */
    private List<Long> counts = new ArrayList<>();

    /** Each updated item's x, y and z in fixed point, three numbers an item. */
    private List<Long> positions = new ArrayList<>();

    /** Items that went. */
    private List<Long> gone = new ArrayList<>();

    /** For each item that went, the player entity that picked it up, or {@link #NOBODY}. */
    private List<Long> collectors = new ArrayList<>();

    /**
     * Updates in a frame, with none yet.
     *
     * @param frame The command frame.
     */
    public ItemUpdates(long frame) {
        this.frame = frame;
    }

    /**
     * Add an item that appeared, moved or changed count.
     *
     * @param id Its entity.
     * @param item Its item name, or empty when the client has it.
     * @param count Its count.
     * @param x Its x, in fixed point.
     * @param y Its y.
     * @param z Its z.
     */
    public void update(long id, @NonNull String item, long count, long x, long y, long z) {
        ids.add(id);
        items.add(item);
        counts.add(count);
        positions.add(x);
        positions.add(y);
        positions.add(z);
    }

    /**
     * Add an item that went.
     *
     * @param id Its entity.
     * @param collector The player entity that picked it up, or {@link #NOBODY}.
     */
    public void remove(long id, long collector) {
        gone.add(id);
        collectors.add(collector);
    }

    /**
     * Whether there is nothing in it.
     *
     * @return True if empty.
     */
    public boolean isEmpty() {
        return ids.isEmpty() && gone.isEmpty();
    }

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
