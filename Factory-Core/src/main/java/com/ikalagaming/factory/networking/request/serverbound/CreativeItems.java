package com.ikalagaming.factory.networking.request.serverbound;

import com.ikalagaming.factory.networking.base.Request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

/**
 * Use the creative menu: add items from it to the player's inventory, or destroy some the player
 * holds by dropping them on it. The server refuses it unless the player is in creative mode. See
 * the Inventories design doc, "Creative Menu".
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CreativeItems implements Request {

    /** The item's full name. */
    private String item;

    /** How many to add, or, below zero, how many to destroy. */
    private long count;

    @Override
    public void handleUsing(@NonNull ServerBoundRequestHandler handler) {
        handler.handle(this);
    }
}
