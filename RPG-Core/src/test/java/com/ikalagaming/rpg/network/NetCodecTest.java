package com.ikalagaming.rpg.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.networking.auth.HostProof;
import com.ikalagaming.networking.auth.PlayerProof;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

/** Sends messages through the codec. */
class NetCodecTest {

    private final NetCodec codec = new NetCodec();

    static Stream<NetMessage> doorMessages() {
        final PackPrint print = new PackPrint("inn", "0.1.0", "ab".repeat(32));
        return Stream.of(
                new NetMessage.Hello(3, "nonce"),
                new NetMessage.Host(new HostProof("a", "b", "c", "d")),
                new NetMessage.SignIn(new PlayerProof("Zoe", "e", "f"), "proof"),
                new NetMessage.SignIn(new PlayerProof("Zoe", "e", "f"), null),
                new NetMessage.Packs(List.of(print, print)),
                new NetMessage.Enter("inn:guest"),
                new NetMessage.Enter(null),
                new NetMessage.Goodbye(Parting.NAME_TAKEN));
    }

    private NetMessage across(NetMessage message) {
        return codec.decode(codec.encode(message), 0).orElseThrow();
    }

    /**
     * What is said about joining comes back the same.
     *
     * @param message The message.
     */
    @ParameterizedTest
    @MethodSource("doorMessages")
    void messagesSurvive(NetMessage message) {
        assertEquals(message, across(message));
        assertTrue(codec.isReliable(message));
        assertEquals(message instanceof NetMessage.Goodbye, codec.isLast(message));
    }

    /** What the game says is passed on as it is, short or long. */
    @Test
    void playIsPassedOn() {
        final byte[] noise = new byte[5000];
        new Random(1).nextBytes(noise);
        for (byte[] bytes : List.of(new byte[0], new byte[] {1, 2, 3}, new byte[5000], noise)) {
            final NetMessage.Play out =
                    assertInstanceOf(NetMessage.Play.class, across(new NetMessage.Play(bytes)));
            assertArrayEquals(bytes, out.message());
        }
        assertTrue(codec.encode(new NetMessage.Play(new byte[5000])).length < 100);
    }

    /** Every message there is has been tried above. */
    @Test
    void everyMessageIsTested() {
        assertEquals(
                List.of(NetMessage.class.getPermittedSubclasses()),
                Stream.concat(doorMessages(), Stream.of(new NetMessage.Play(new byte[0])))
                        .<Class<?>>map(Object::getClass)
                        .distinct()
                        .toList());
    }

    /** Bytes that are cut short or something else are refused, which closes the connection. */
    @Test
    void otherBytesAreRefused() {
        final byte[] whole = codec.encode(new NetMessage.Hello(1, "nonce"));
        for (int length = 0; length < whole.length; ++length) {
            final byte[] part = Arrays.copyOf(whole, length);
            assertThrows(IllegalArgumentException.class, () -> codec.decode(part, 0));
        }
    }

    /**
     * So is anything that doesn't say how it is written, or lies about it.
     *
     * @param first The first byte.
     */
    @ParameterizedTest
    @ValueSource(bytes = {0, 1, 3, 4, -1})
    void nonsenseIsRefused(byte first) {
        final byte[] bytes = new byte[40];
        Arrays.fill(bytes, (byte) 9);
        bytes[0] = first;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(bytes, 0));
    }
}
