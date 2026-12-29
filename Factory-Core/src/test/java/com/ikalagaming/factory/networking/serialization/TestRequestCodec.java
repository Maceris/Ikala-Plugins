package com.ikalagaming.factory.networking.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.factory.networking.RequestRegistry;
import com.ikalagaming.factory.networking.SimpleRequest;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestDirection;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.UpdateTagRegistry;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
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
    private static byte[] encoded(Request request) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        RequestCodec.encode(request, RequestDirection.CLIENT_BOUND, out);
        return out.toByteArray();
    }

    /**
     * Read a request.
     *
     * @param bytes The bytes.
     * @return The request, or empty if they aren't one.
     */
    private static Optional<Request> decoded(byte[] bytes) {
        return RequestCodec.decode(ByteBuffer.wrap(bytes), RequestDirection.CLIENT_BOUND);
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
        final byte[] good = encoded(request());

        // Unknown request ID
        final byte[] unknown = good.clone();
        ByteBuffer.wrap(unknown).putInt(12_345);
        // Too short for an ID
        final byte[] tiny = {0, 1};
        // Garbage instead of a tree
        final byte[] garbage =
                ByteBuffer.allocate(16).putInt(0).putLong(Long.MAX_VALUE).putInt(-1).array();
        // Bytes left over after the tree
        final byte[] extra = Arrays.copyOf(good, good.length + 1);
        // A tree cut short
        final byte[] cut = Arrays.copyOf(good, good.length - 3);

        for (byte[] bad : List.of(unknown, tiny, garbage, extra, cut)) {
            assertEquals(Optional.empty(), decoded(bad));
        }
    }

    @Test
    void unregisteredRequestsAreNotSent() {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThrows(
                IllegalArgumentException.class,
                () -> RequestCodec.encode(new SimpleRequest(), RequestDirection.CLIENT_BOUND, out));
        assertEquals(0, out.size(), "Nothing is written");
    }
}
