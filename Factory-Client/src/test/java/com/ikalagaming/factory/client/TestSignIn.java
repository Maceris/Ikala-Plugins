package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.auth.LotomationKeys;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.ServerHello;
import com.ikalagaming.factory.networking.request.serverbound.Hello;
import com.ikalagaming.factory.networking.request.serverbound.SignIn;
import com.ikalagaming.networking.Connection;
import com.ikalagaming.networking.auth.Ed25519;
import com.ikalagaming.networking.auth.Identity;
import com.ikalagaming.networking.auth.KnownHosts;
import com.ikalagaming.networking.auth.SignInProof;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Tests for how a client signs in. The servers here make their proofs by hand, as any version of
 * the game does.
 */
class TestSignIn {

    private static final Base64.Encoder BASE64 = Base64.getEncoder();
    private static final Base64.Decoder UNBASE64 = Base64.getDecoder();
    private static final String NAME = "Miner_1";
    private static final byte[] SERVER_ID = new byte[SignInProof.SERVER_ID_BYTES];
    private static final byte[] SERVER_NONCE = new byte[SignInProof.NONCE_BYTES];

    private final Identity identity =
            new Identity(LotomationKeys.GAME, new byte[Identity.SECRET_BYTES]);

    /** Where the known hosts are kept. */
    @TempDir Path folder;

    /** A client that has said hello, what it sent since, and why it gave up. */
    private final class Joining implements Connection<Request> {
        final List<Request> sent = new ArrayList<>();
        final List<String> refused = new ArrayList<>();
        final ClientSession session =
                new ClientSession(
                        Runnable::run,
                        identity,
                        new KnownHosts(folder.resolve(KnownHosts.FILE)),
                        joined -> {},
                        refused::add);
        final byte[] nonce;

        Joining() {
            session.join(this, NAME);
            nonce = UNBASE64.decode(((Hello) sent.removeFirst()).getClientNonce());
            assertEquals(SignInProof.NONCE_BYTES, nonce.length);
        }

        @Override
        public void connect() {}

        @Override
        public void disconnect() {}

        @Override
        public boolean isLocal() {
            return true;
        }

        @Override
        public void receive(Request request) {}

        @Override
        public void send(Request request) {
            sent.add(request);
        }

        /**
         * Answer the client as a server.
         *
         * @param host The server's key.
         * @param provenNonce The client's nonce the server's proof covers.
         * @return The answer.
         */
        ServerHello answer(KeyPair host, byte[] provenNonce) {
            final byte[] key = host.getPublic().getEncoded();
            final byte[] proof =
                    SignInProof.host(
                            LotomationKeys.GAME, SERVER_ID, key, provenNonce, SERVER_NONCE);
            return new ServerHello(
                    BASE64.encodeToString(SERVER_ID),
                    BASE64.encodeToString(key),
                    BASE64.encodeToString(SERVER_NONCE),
                    BASE64.encodeToString(Ed25519.sign(host.getPrivate(), proof)));
        }

        /**
         * Check that the client gave up without signing in.
         *
         * @param reason What it told the player.
         */
        void assertRefused(String reason) {
            assertEquals(List.of(reason), refused);
            assertEquals(List.of(), sent);
        }
    }

    /** The client signs in once, with the player's key for the server, and pins the server's. */
    @Test
    void testSignIn() {
        final KeyPair host = Ed25519.generate();
        final Joining client = new Joining();
        final ServerHello hello = client.answer(host, client.nonce);
        client.session.handle(hello);
        client.session.handle(hello);
        assertEquals(List.of(), client.refused);
        assertEquals(1, client.sent.size());
        final SignIn signIn = (SignIn) client.sent.getFirst();
        final byte[] key = UNBASE64.decode(signIn.getPublicKey());
        assertEquals(NAME, signIn.getUsername());
        assertArrayEquals(identity.keyFor(SERVER_ID).getPublic().getEncoded(), key);
        assertTrue(
                Ed25519.verify(
                        Ed25519.publicKey(key),
                        SignInProof.signIn(
                                LotomationKeys.GAME,
                                SERVER_ID,
                                host.getPublic().getEncoded(),
                                client.nonce,
                                SERVER_NONCE,
                                NAME,
                                key),
                        UNBASE64.decode(signIn.getSignature())));
        assertEquals(
                KnownHosts.Result.MATCH,
                new KnownHosts(folder.resolve(KnownHosts.FILE))
                        .check(SERVER_ID, host.getPublic().getEncoded()));

        // Another key for the same server later
        final Joining later = new Joining();
        later.session.handle(later.answer(Ed25519.generate(), later.nonce));
        later.assertRefused(
                "This server's host key changed since you last joined it, so it may not be the same"
                        + " server. Not signing in.");
    }

    /** A server that proves nothing for this connection isn't signed in to, or pinned. */
    @Test
    void testUnproven() {
        final KeyPair host = Ed25519.generate();
        final Joining replayed = new Joining();
        replayed.session.handle(replayed.answer(host, SERVER_NONCE));
        replayed.assertRefused("The server couldn't prove who it is");

        final Joining shortId = new Joining();
        final ServerHello hello = shortId.answer(host, shortId.nonce);
        hello.setServerId("AAAA");
        shortId.session.handle(hello);
        shortId.assertRefused("The server couldn't prove who it is");
        assertFalse(Files.exists(folder.resolve(KnownHosts.FILE)));
    }

    /** An answer that can't be read is refused. */
    @Test
    void testUnreadable() {
        for (String key : new String[] {null, "!", "AAAA"}) {
            final Joining client = new Joining();
            final ServerHello hello = client.answer(Ed25519.generate(), client.nonce);
            hello.setHostKey(key);
            client.session.handle(hello);
            client.assertRefused("The server sent a greeting this can't read");
        }
    }
}
