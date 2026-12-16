package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.world.ChunkCodec;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

/**
 * A chunk's snow changed: as snow falls, settles, or goes where it can no longer lie. The levels
 * are a {@code fills} node from {@link ChunkCodec#encodeFills}.
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it. A local connection passes the object itself, so nothing may change it after it is
 * sent.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SnowLevels implements Request {
    /** The chunk's x, in chunks. */
    private int x;

    /** The chunk's y, in chunks. */
    private int y;

    /** The chunk's z, in chunks. */
    private int z;

    /** The chunk's fills. */
    private Node fills;

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
