package com.ikalagaming.factory.networking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestDirection;
import com.ikalagaming.factory.networking.request.clientbound.ServerHello;
import com.ikalagaming.factory.networking.request.serverbound.Hello;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TestRequestRegistry {

    @BeforeEach
    void registerRequests() {
        RequestRegistry.purge();
        RequestRegistry.registerDefaults();
    }

    /**
     * The types have the numbers from 0 up, and each number's type has that number.
     *
     * @param direction The direction the requests go.
     */
    @ParameterizedTest
    @EnumSource
    void testRegistry(RequestDirection direction) {
        assertNull(RequestRegistry.getType(direction, -1));
        assertNotNull(RequestRegistry.getType(direction, 0));
        Class<? extends Request> type;
        for (int id = 0; (type = RequestRegistry.getType(direction, id)) != null; ++id) {
            assertEquals(id, RequestRegistry.getID(direction, type), type.getSimpleName());
        }
    }

    /** A request is only known in the direction it goes. */
    @Test
    void testDirections() {
        assertKnownOnly(RequestDirection.CLIENT_BOUND, ServerHello.class);
        assertKnownOnly(RequestDirection.SERVER_BOUND, Hello.class);
    }

    private static void assertKnownOnly(
            RequestDirection expected, Class<? extends Request> request) {
        for (RequestDirection direction : RequestDirection.values()) {
            final boolean known = RequestRegistry.getID(direction, request) != -1;
            assertEquals(direction == expected, known, direction + " " + request.getSimpleName());
        }
    }
}
