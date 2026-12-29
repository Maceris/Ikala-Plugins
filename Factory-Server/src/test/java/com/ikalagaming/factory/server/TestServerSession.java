package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.auth.LotomationKeys;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.Disconnect;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.networking.request.clientbound.ServerHello;
import com.ikalagaming.factory.networking.request.serverbound.Hello;
import com.ikalagaming.factory.networking.request.serverbound.SignIn;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.PermissionNodes;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.server.ServerFixtures.Session;
import com.ikalagaming.networking.auth.Ed25519;
import com.ikalagaming.networking.auth.SignInProof;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;

/**
 * Tests for how the server lets clients in. The clients here make their proofs by hand, as any
 * version of the game does.
 */
@ExtendWith(PermissionNodes.class)
class TestServerSession {

    private static final Base64.Encoder BASE64 = Base64.getEncoder();
    private static final Base64.Decoder UNBASE64 = Base64.getDecoder();
    private static final byte[] NONCE = new byte[SignInProof.NONCE_BYTES];
    private static final String NAME = "Miner_1";

    /** Where the world would save. */
    @TempDir Path folder;

    private Session world;

    @BeforeEach
    void open() {
        world = Session.inAir(folder);
    }

    @AfterEach
    void close() {
        world.close();
    }

    /**
     * A client connected to the world.
     *
     * @param world The world.
     * @param session The server's end.
     * @param got What the client was sent.
     */
    private record Client(Session world, ServerSession session, Recorder got) {
        /**
         * Connect.
         *
         * @param world The world.
         * @param local Whether the client is in the server's process.
         * @return The client.
         */
        static Client connect(Session world, boolean local) {
            final Client client =
                    new Client(world, new ServerSession(world.world, local), new Recorder());
            client.session.setConnection(client.got);
            return client;
        }

        /**
         * Send a request and run a frame.
         *
         * @param request The request.
         */
        void send(Request request) {
            session.process(request);
            world.world.frame();
        }

        /**
         * Say hello.
         *
         * @return The server's answer.
         */
        ServerHello greet() {
            send(new Hello(BASE64.encodeToString(NONCE)));
            return got.newest(ServerHello.class);
        }

        /**
         * Sign in with a proof for a server's answer.
         *
         * @param hello The answer.
         * @param key The player's key.
         * @param name The name they prove.
         * @param sentName The name they send.
         */
        void signIn(ServerHello hello, KeyPair key, String name, String sentName) {
            final byte[] publicKey = key.getPublic().getEncoded();
            final byte[] proof =
                    SignInProof.signIn(
                            LotomationKeys.GAME,
                            UNBASE64.decode(hello.getServerId()),
                            UNBASE64.decode(hello.getHostKey()),
                            NONCE,
                            UNBASE64.decode(hello.getServerNonce()),
                            name,
                            publicKey);
            send(
                    new SignIn(
                            sentName,
                            BASE64.encodeToString(publicKey),
                            BASE64.encodeToString(Ed25519.sign(key.getPrivate(), proof))));
        }

        /**
         * Check that the client was turned away, once, and never joined.
         *
         * @param reason Why.
         */
        void assertRefused(String reason) {
            assertEquals(1, got.count(Disconnect.class));
            assertEquals(reason, got.newest(Disconnect.class).getReason());
            assertEquals(0, got.count(Joined.class));
        }
    }

    /** The server proves who it is, and only answers one hello. */
    @Test
    void testHello() {
        final Client client = Client.connect(world, false);
        final ServerHello hello = client.greet();
        final ServerWorld.Access access = world.world.getAccess();
        final byte[] id = UNBASE64.decode(hello.getServerId());
        final byte[] key = UNBASE64.decode(hello.getHostKey());
        final byte[] nonce = UNBASE64.decode(hello.getServerNonce());
        assertArrayEquals(access.host().getServerId(), id);
        assertArrayEquals(access.host().publicKey(), key);
        assertEquals(SignInProof.NONCE_BYTES, nonce.length);
        assertTrue(
                Ed25519.verify(
                        access.host().getHostKey().getPublic(),
                        SignInProof.host(LotomationKeys.GAME, id, key, NONCE, nonce),
                        UNBASE64.decode(hello.getSignature())));
        client.greet();
        assertEquals(1, client.got.sent.size());
    }

    /** A new player gets an account, and has it again the next time. */
    @Test
    void testJoin() {
        final KeyPair key = Ed25519.generate();
        final Client client = Client.connect(world, false);
        client.signIn(client.greet(), key, NAME, NAME);
        assertEquals(1, client.got.count(Joined.class));
        assertEquals(0, client.got.count(Disconnect.class));
        final Accounts accounts = world.world.getAccess().accounts();
        final Accounts.Account made = accounts.byKey(key.getPublic().getEncoded()).orElseThrow();
        assertEquals(NAME, made.username());
        assertEquals(Accounts.Role.PLAYER, made.role());

        final Client twice = Client.connect(world, false);
        twice.signIn(twice.greet(), key, NAME, NAME);
        twice.assertRefused("You are already playing on this server");

        client.session.leave();
        world.world.frame();
        final Client again = Client.connect(world, false);
        again.signIn(again.greet(), key, "Other", "Other");
        assertEquals(1, again.got.count(Joined.class));
        assertEquals(1, accounts.all().size());
    }

    /** The first player in the server's own process owns the save. */
    @Test
    void testOwner() {
        final Client client = Client.connect(world, true);
        client.signIn(client.greet(), Ed25519.generate(), NAME, NAME);
        assertEquals(1, client.got.count(Joined.class));
        assertEquals(
                Accounts.Role.OWNER,
                world.world.getAccess().accounts().byName(NAME).orElseThrow().role());
    }

    /** A greeting that isn't one is refused, and nothing after it is answered. */
    @Test
    void testBadHello() {
        for (String nonce : new String[] {null, "", "!", BASE64.encodeToString(new byte[31])}) {
            final Client client = Client.connect(world, false);
            client.send(new Hello(nonce));
            client.assertRefused("The greeting was malformed");
            client.send(new Hello(BASE64.encodeToString(NONCE)));
            assertEquals(1, client.got.sent.size());
        }
    }

    /** Signing in needs a hello first, and bytes that make a key. */
    @Test
    void testBadSignIn() {
        final Client early = Client.connect(world, false);
        early.send(new SignIn(NAME, "", ""));
        early.assertRefused("Sign in after saying hello");

        final String key = BASE64.encodeToString(Ed25519.generate().getPublic().getEncoded());
        for (SignIn bad :
                new SignIn[] {
                    new SignIn(NAME, null, ""),
                    new SignIn(NAME, "!", ""),
                    new SignIn(NAME, "AAAA", ""),
                    new SignIn(NAME, key, null),
                    new SignIn(NAME, key, "!")
                }) {
            final Client client = Client.connect(world, false);
            client.greet();
            client.send(bad);
            client.assertRefused("The sign-in was malformed");
        }
    }

    /** A proof for another connection or another name is refused, and makes no account. */
    @Test
    void testWrongProof() {
        final String reason = "The sign-in's signature didn't check out";
        final KeyPair key = Ed25519.generate();
        final ServerHello other = Client.connect(world, false).greet();
        final Client replayed = Client.connect(world, false);
        replayed.greet();
        replayed.signIn(other, key, NAME, NAME);
        replayed.assertRefused(reason);

        final Client renamed = Client.connect(world, false);
        renamed.signIn(renamed.greet(), key, NAME, "Other");
        renamed.assertRefused(reason);

        final Client nameless = Client.connect(world, false);
        nameless.signIn(nameless.greet(), key, NAME, null);
        nameless.assertRefused(reason);
        // Once turned away, the right proof is too late
        nameless.signIn(nameless.got.newest(ServerHello.class), key, NAME, NAME);
        nameless.assertRefused(reason);
        assertTrue(world.world.getAccess().accounts().all().isEmpty());
    }
}
