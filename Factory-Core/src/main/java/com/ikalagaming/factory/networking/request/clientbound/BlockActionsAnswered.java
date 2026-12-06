package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

/**
 * The server has handled the player's block actions, such as placing, up to a command frame, and
 * every change they made has been sent before this. A block the client predicted for a frame up to
 * this one that no change confirmed was refused, so the client puts back what the server has. See
 * the Command Frames design doc, "Blocks in Frames".
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it. A local connection passes the object itself, so nothing may change it after it is
 * sent.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BlockActionsAnswered implements Request {

    /** The newest command frame whose block actions have been handled. */
    private long frame;

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
