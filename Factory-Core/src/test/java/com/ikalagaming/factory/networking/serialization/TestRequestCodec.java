package com.ikalagaming.factory.networking.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.factory.networking.RequestRegistry;
import com.ikalagaming.factory.networking.SimpleRequest;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestDirection;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.UpdateTagRegistry;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.EncoderException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

/** Tests turning requests into bytes and back, including bytes a hostile peer could send. */
class TestRequestCodec {

    @BeforeAll
    static void registerRequests() {
        RequestRegistry.registerDefaults();
    }

    private static UpdateTagRegistry request() {
        UpdateTagRegistry request = new UpdateTagRegistry();
        request.setUpdateType(UpdateTagRegistry.UpdateType.ADD);
        request.setTags(List.of("factory:ore", "factory:metal"));
        return request;
    }

    /**
     * The bytes a request is sent as.
     *
     * @param request The request.
     * @return The bytes.
     */
    private static ByteBuf encoded(Request request) {
        final ByteBuf out = Unpooled.buffer();
        RequestCodec.encode(request, RequestDirection.CLIENT_BOUND, out);
        return out;
    }

    /**
     * Read a request.
     *
     * @param bytes The bytes.
     * @return The request, or empty if they aren't one.
     */
    private static Optional<Request> decoded(ByteBuf bytes) {
        return RequestCodec.decode(bytes, RequestDirection.CLIENT_BOUND);
    }

    @Test
    void requestsRoundTrip() {
        assertEquals(Optional.of(request()), decoded(encoded(request())));
    }

    /** Block changes, with negative positions and states, arrive as they were sent. */
    @Test
    void blockChangesRoundTrip() {
        final BlockChanges changes = new BlockChanges(123_456_789_012L);
        changes.add(-5, 63, 1_000_000, "lotomation:bronze");
        changes.add(0, -64, -1, "factory:air");
        changes.add(1, 2, 3, "lotomation:oak_stairs", "facing=east,half=top,shape=straight");
        assertEquals(Optional.of(changes), decoded(encoded(changes)));
    }

    @Test
    void badBytesAreRefused() {
        final ByteBuf good = encoded(request());

        // Unknown request ID
        ByteBuf unknown = good.copy();
        unknown.setInt(0, 12_345);
        // Too short for an ID
        ByteBuf tiny = Unpooled.buffer().writeShort(1);
        // Garbage instead of a tree
        ByteBuf garbage = Unpooled.buffer().writeInt(0).writeLong(Long.MAX_VALUE).writeInt(-1);
        // Bytes left over after the tree
        ByteBuf extra = good.copy().writeByte(0);
        // A tree cut short
        ByteBuf cut = good.copy(0, good.readableBytes() - 3);

        for (ByteBuf bad : List.of(unknown, tiny, garbage, extra, cut)) {
            assertEquals(Optional.empty(), decoded(bad));
        }
    }

    @Test
    void unregisteredRequestsAreNotSent() {
        final ByteBuf out = Unpooled.buffer();
        assertThrows(
                EncoderException.class,
                () -> RequestCodec.encode(new SimpleRequest(), RequestDirection.CLIENT_BOUND, out));
        assertEquals(0, out.readableBytes(), "Nothing is written");
    }
}
