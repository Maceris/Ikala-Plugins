package com.ikalagaming.rpg.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.networking.auth.Identity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/** Checks what both ends have to agree on. */
class RpgNetworkTest {

    /**
     * If this fails, every player would lose their characters in every game they joined. Change the
     * code back, not the test.
     *
     * @param folder A scratch folder.
     */
    @Test
    void keysLast(@TempDir Path folder) throws Exception {
        final Path file = folder.resolve("identity.key");
        final byte[] secret = new byte[Identity.SECRET_BYTES];
        final byte[] server = new byte[Identity.SECRET_BYTES];
        for (int i = 0; i < secret.length; ++i) {
            secret[i] = (byte) i;
            server[i] = (byte) (0x40 + i);
        }
        Files.writeString(
                file, "rpg-identity-v1\n" + Base64.getEncoder().encodeToString(secret) + "\n");
        assertEquals(
                "302a300506032b657003210002547b2b32c241646893606abe82a7bb"
                        + "3140ce4f56e6e7bc5db1941e1b9acc0b",
                HexFormat.of()
                        .formatHex(
                                Identity.loadOrCreate(RpgNetwork.GAME, file)
                                        .keyFor(server)
                                        .getPublic()
                                        .getEncoded()));
    }

    @Test
    void namesAreTidied() {
        assertEquals(Optional.of("Zoë"), RpgNetwork.name("  Zoe\u0308 "));
        assertEquals(Optional.of("Mary-Ann O'Neil 2nd"), RpgNetwork.name("Mary-Ann O'Neil 2nd"));
        assertEquals(Optional.of("김민준"), RpgNetwork.name("김민준"));
        assertEquals(Optional.of("x".repeat(24)), RpgNetwork.name("x".repeat(24)));
    }

    /**
     * Names that could mess up what others read, or that nobody could tell apart.
     *
     * @param name The name.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "a  b",
                "2nd",
                "a\nb",
                "a\u001b[2J",
                "{who}",
                "a\u202eb",
                "a-",
                "a.b",
                "xxxxxxxxxxxxxxxxxxxxxxxxx"
            })
    void badNamesAreRefused(String name) {
        assertEquals(Optional.empty(), RpgNetwork.name(name));
    }

    @Test
    void noNameIsRefused() {
        assertEquals(Optional.empty(), RpgNetwork.name(null));
    }

    @ParameterizedTest
    @CsvSource({
        "127.0.0.1, 127.0.0.1, 25740",
        "127.0.0.1:7, 127.0.0.1, 7",
        "[::1], 0:0:0:0:0:0:0:1, 25740",
        "[::1]:65535, 0:0:0:0:0:0:0:1, 65535"
    })
    void addressesAreRead(String text, String computer, int port) {
        final InetSocketAddress address = RpgNetwork.address(text);
        assertEquals(computer, address.getAddress().getHostAddress());
        assertEquals(port, address.getPort());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ":7", "a:b", "127.0.0.1:65536", "::1", "[::1"})
    void otherAddressesAreRefused(String text) {
        assertThrows(IllegalArgumentException.class, () -> RpgNetwork.address(text));
    }
}
