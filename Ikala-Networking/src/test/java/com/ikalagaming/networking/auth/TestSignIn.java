package com.ikalagaming.networking.auth;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.networking.auth.SignInException.Reason;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** Tests both ends of signing in, against each other and against ones that lie. */
class TestSignIn {

    private static final GameName GAME = new GameName("test");
    private static final String NAME = "Somebody";
    private static final byte[] ID = new byte[SignInProof.SERVER_ID_BYTES];

    private final Identity player = new Identity(GAME, new byte[Identity.SECRET_BYTES]);
    private final HostIdentity host = new HostIdentity(ID, Ed25519.generate());

    /** Where the pinned keys are. */
    @TempDir Path folder;

    private Path pinned;

    @BeforeEach
    void setUp() {
        pinned = folder.resolve(KnownHosts.FILE);
    }

    /**
     * A player's end of a new connection.
     *
     * @param game The game they play.
     * @return The end.
     */
    private ClientSignIn client(GameName game) {
        return new ClientSignIn(game, player, new KnownHosts(pinned), NAME);
    }

    /**
     * Check why something fails.
     *
     * @param reason The reason.
     * @param attempt What fails.
     */
    private static void assertFails(Reason reason, Executable attempt) {
        assertEquals(reason, assertThrows(SignInException.class, attempt).getReason());
    }

    /**
     * 32 bytes that are all the same.
     *
     * @param value The byte.
     * @return The bytes.
     */
    private static byte[] filled(int value) {
        final byte[] out = new byte[32];
        Arrays.fill(out, (byte) value);
        return out;
    }

    /** Both ends prove who they are, and the server learns the player's key for it. */
    @Test
    void testBothEnds() throws Exception {
        for (int visit = 0; visit < 2; ++visit) {
            final ClientSignIn client = client(GAME);
            final ServerSignIn server = new ServerSignIn(GAME, host, client.nonce());
            final PlayerProof proof = client.answer(server.proof());
            assertEquals(NAME, proof.username());
            assertArrayEquals(player.keyFor(ID).getPublic().getEncoded(), server.verify(proof));
        }
        assertEquals(KnownHosts.Result.MATCH, new KnownHosts(pinned).check(ID, host.publicKey()));
        assertNotEquals(client(GAME).nonce(), client(GAME).nonce());
    }

    /** Proofs from one connection are no good on another. */
    @Test
    void testReplay() throws Exception {
        final ClientSignIn first = client(GAME);
        final ServerSignIn server = new ServerSignIn(GAME, host, first.nonce());
        final PlayerProof proof = first.answer(server.proof());
        assertFails(Reason.UNPROVEN, () -> client(GAME).answer(server.proof()));
        // The same greeting again, so only the server's nonce differs
        final ServerSignIn later = new ServerSignIn(GAME, host, first.nonce());
        assertFails(Reason.UNPROVEN, () -> later.verify(proof));
    }

    /** A server in the middle can't pass on another server's challenge to sign in as the player. */
    @Test
    void testPassedOn() throws Exception {
        final ClientSignIn client = client(GAME);
        final ServerSignIn real = new ServerSignIn(GAME, host, client.nonce());
        final HostIdentity fake = new HostIdentity(ID, Ed25519.generate());
        final byte[] nonce = Base64.getDecoder().decode(real.proof().serverNonce());
        final byte[] clientNonce = Base64.getDecoder().decode(client.nonce());
        final Base64.Encoder base64 = Base64.getEncoder();
        final byte[] signature =
                Ed25519.sign(
                        fake.getHostKey().getPrivate(),
                        SignInProof.host(GAME, ID, fake.publicKey(), clientNonce, nonce));
        final PlayerProof proof =
                client.answer(
                        new HostProof(
                                real.proof().serverId(),
                                base64.encodeToString(fake.publicKey()),
                                real.proof().serverNonce(),
                                base64.encodeToString(signature)));
        assertFails(Reason.UNPROVEN, () -> real.verify(proof));
        // Now the fake is pinned, so the real one is what looks changed
        assertFails(Reason.HOST_KEY_CHANGED, () -> client.answer(real.proof()));
    }

    /** The two ends of different games don't get along. */
    @Test
    void testOtherGame() throws Exception {
        final GameName other = new GameName("other");
        final ClientSignIn client = client(other);
        final ServerSignIn server = new ServerSignIn(GAME, host, client.nonce());
        assertFails(Reason.UNPROVEN, () -> client.answer(server.proof()));
        final PlayerProof proof =
                client.answer(new ServerSignIn(other, host, client.nonce()).proof());
        assertFails(Reason.UNPROVEN, () -> server.verify(proof));
    }

    /** Changing any part of a proof is noticed, and a server that lies isn't pinned. */
    @Test
    void testChanged() throws Exception {
        final ClientSignIn client = client(GAME);
        final ServerSignIn server = new ServerSignIn(GAME, host, client.nonce());
        final HostProof proof = server.proof();
        final HostProof other =
                new ServerSignIn(
                                GAME,
                                new HostIdentity(filled(1), Ed25519.generate()),
                                client.nonce())
                        .proof();
        for (HostProof bad :
                List.of(
                        new HostProof(
                                other.serverId(),
                                proof.hostKey(),
                                proof.serverNonce(),
                                proof.signature()),
                        new HostProof(
                                proof.serverId(),
                                other.hostKey(),
                                proof.serverNonce(),
                                proof.signature()),
                        new HostProof(
                                proof.serverId(),
                                proof.hostKey(),
                                other.serverNonce(),
                                proof.signature()),
                        new HostProof(
                                proof.serverId(),
                                proof.hostKey(),
                                proof.serverNonce(),
                                other.signature()),
                        new HostProof(
                                "AAAA", proof.hostKey(), proof.serverNonce(), proof.signature()))) {
            assertFails(Reason.UNPROVEN, () -> client.answer(bad));
        }
        assertFalse(Files.exists(pinned));

        final PlayerProof mine = client.answer(proof);
        final ClientSignIn stranger =
                new ClientSignIn(GAME, new Identity(GAME, filled(2)), new KnownHosts(pinned), NAME);
        final PlayerProof theirs =
                stranger.answer(new ServerSignIn(GAME, host, stranger.nonce()).proof());
        for (PlayerProof bad :
                List.of(
                        new PlayerProof("Else", mine.publicKey(), mine.signature()),
                        new PlayerProof(null, mine.publicKey(), mine.signature()),
                        new PlayerProof(NAME, theirs.publicKey(), mine.signature()),
                        new PlayerProof(NAME, mine.publicKey(), theirs.signature()))) {
            assertFails(Reason.UNPROVEN, () -> server.verify(bad));
        }
    }

    /** What can't be read says so, whatever it is. */
    @Test
    void testMalformed() throws Exception {
        final ClientSignIn client = client(GAME);
        final ServerSignIn server = new ServerSignIn(GAME, host, client.nonce());
        final HostProof proof = server.proof();
        final PlayerProof mine = client.answer(proof);
        for (String bad : new String[] {null, "!", "\u00e9"}) {
            assertFails(Reason.MALFORMED, () -> new ServerSignIn(GAME, host, bad));
            assertFails(
                    Reason.MALFORMED,
                    () ->
                            client.answer(
                                    new HostProof(
                                            bad,
                                            proof.hostKey(),
                                            proof.serverNonce(),
                                            proof.signature())));
            assertFails(
                    Reason.MALFORMED,
                    () ->
                            client.answer(
                                    new HostProof(
                                            proof.serverId(),
                                            proof.hostKey(),
                                            proof.serverNonce(),
                                            bad)));
            assertFails(
                    Reason.MALFORMED,
                    () -> server.verify(new PlayerProof(NAME, bad, mine.signature())));
            assertFails(
                    Reason.MALFORMED,
                    () -> server.verify(new PlayerProof(NAME, mine.publicKey(), bad)));
        }
        // Base64, but not a nonce or a key
        assertFails(Reason.MALFORMED, () -> new ServerSignIn(GAME, host, "AAAA"));
        assertFails(
                Reason.MALFORMED,
                () -> server.verify(new PlayerProof(NAME, "AAAA", mine.signature())));
    }
}
