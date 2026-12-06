package com.ikalagaming.factory.networking.request.serverbound;

import com.ikalagaming.factory.networking.base.Request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

/**
 * Point one of the player's hotbar slots at an item, or empty it. The slot refers to the item and
 * holds none, so any item may go in it, held or not.
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SetHotbarSlot implements Request {

    /** The slot, numbered across every hotbar from 0. */
    private int slot;

    /** The item's full name, or blank to empty the slot. */
    private String item;

    @Override
    public void handleUsing(@NonNull ServerBoundRequestHandler handler) {
        handler.handle(this);
    }
}
