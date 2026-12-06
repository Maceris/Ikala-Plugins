package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Changes to the player's inventory and hotbars. The server sends the whole inventory when the
 * player joins, then only the items whose counts changed, by item. See the Inventories design doc,
 * "Networking and Saves".
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it. A local connection passes the object itself, so nothing may change it after it is
 * sent.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class InventoryUpdate implements Request {

    /** Whether this is the whole inventory, so items it doesn't list are gone. */
    private boolean whole;

    /** The items whose counts are given, by full name. */
    private List<String> items = new ArrayList<>();

    /** Each item's count now, in the same order; 0 means it is gone. */
    private List<Long> counts = new ArrayList<>();

    /**
     * Every hotbar slot's item in slot order, blank for empty; empty if the hotbars didn't change.
     */
    private List<String> hotbars = new ArrayList<>();

    /**
     * An update with some counts.
     *
     * @param whole Whether it is the whole inventory.
     * @param counts Each item's count, 0 for gone.
     * @param hotbars Every hotbar slot's item, or empty if unchanged.
     * @return The message.
     */
    public static InventoryUpdate of(
            boolean whole, @NonNull Map<String, Long> counts, @NonNull List<String> hotbars) {
        final InventoryUpdate update = new InventoryUpdate();
        update.whole = whole;
        counts.forEach(
                (item, count) -> {
                    update.items.add(item);
                    update.counts.add(count);
                });
        update.hotbars = new ArrayList<>(hotbars);
        return update;
    }

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
