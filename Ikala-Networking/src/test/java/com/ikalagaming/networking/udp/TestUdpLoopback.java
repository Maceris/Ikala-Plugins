package com.ikalagaming.networking.udp;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.networking.MessageCodec;
import com.ikalagaming.networking.MessageHandler;

import org.junit.jupiter.api.Test;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Tests for real UDP sockets over loopback, with packets dropped to exercise the reliability. */
class TestUdpLoopback {

    /** How long to wait for anything. */
    private static final long WAIT_SECONDS = 10;

    /** The share of packets dropped where the tests drop packets. */
    private static final double DROP_SHARE = 0.2;

    /** Decides which packets are dropped, so each run sees the same losses for the same traffic. */
    private static final long DROP_SEED = 20261204L;

    /** The settings for every connection here: the defaults, with packet loss seeded. */
    private static final PacketEndpoint.Settings SETTINGS =
            PacketEndpoint.Settings.DEFAULT.withDropSeed(DROP_SEED);

    /** How long the handshake may take where nothing answers, in milliseconds. */
    private static final long SHORT_CONNECT_TIMEOUT_MILLIS = 200;

    /**
     * A client's connection, which a try-with-resources block closes whatever happened, unless it
     * has closed already.
     *
     * @param <M> The messages.
     * @param connection The connection.
     */
    private record Client<M>(UdpConnection<M> connection) implements AutoCloseable {
        /**
         * Connect a client to a server on this machine.
         *
         * @param <M> The messages.
         * @param port The server's port.
         * @param codec Writes and reads the client's messages.
         * @param local Handles what the server sends.
         * @param onClose Told when the connection closes.
         * @param dropShare The share of packets to drop.
         * @return The client.
         * @throws Exception If it doesn't connect in time.
         */
        static <M> Client<M> connect(
                int port,
                MessageCodec<M> codec,
                MessageHandler<M> local,
                Consumer<UdpConnection<M>> onClose,
                double dropShare)
                throws Exception {
            return new Client<>(
                    UdpClient.connect(
                                    new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
                                    codec,
                                    local,
                                    onClose,
                                    SETTINGS,
                                    dropShare)
                            .get(WAIT_SECONDS, TimeUnit.SECONDS));
        }

        @Override
        public void close() {
            connection.disconnect();
        }
    }

    /**
     * Messages that are lines of text. Those that start with {@link #LOSE} may be lost. Those that
     * are {@link #STALE} are of no use to whoever gets them.
     */
    private static final class TextCodec implements MessageCodec<String> {
        static final String LOSE = "?";
        static final String STALE = "stale";
        static final String GOODBYE = "goodbye";

        /** What can't be written, and what is written as something that can't be read. */
        static final String UNWRITABLE = "unwritable";

        static final String UNREADABLE = "unreadable";

        /** How many messages were written before, which stateful ones start with. */
        private int written;

        @Override
        public byte[] encode(String message) {
            if (UNWRITABLE.equals(message)) {
                throw new IllegalStateException("As the test asked");
            }
            final String text = isStateful(message) ? message + written++ : message;
            return text.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public Optional<String> decode(byte[] data, long now) {
            final String text = new String(data, StandardCharsets.UTF_8);
            if (UNREADABLE.equals(text)) {
                throw new IllegalArgumentException("As the test asked");
            }
            return STALE.equals(text) ? Optional.empty() : Optional.of(text);
        }

        @Override
        public boolean isReliable(String message) {
            return !message.startsWith(LOSE);
        }

        @Override
        public boolean isStateful(String message) {
            return message.endsWith("#");
        }

        @Override
        public boolean isLast(String message) {
            return GOODBYE.equals(message);
        }
    }

    /**
     * How many messages that may be lost have arrived.
     *
     * @param queue What arrived.
     * @return The count.
     */
    private static long unreliable(BlockingQueue<String> queue) {
        return queue.stream().filter(text -> text.startsWith(TextCodec.LOSE)).count();
    }

    /**
     * Connect, send both ways with a fifth of all packets dropped, and disconnect from each side:
     * reliable messages arrive whole and in order, unreliable ones mostly arrive, and each side
     * hears when the other leaves.
     */
    @Test
    void testConnectSendAndLeave() throws Exception {
        final BlockingQueue<String> atServer = new LinkedBlockingQueue<>();
        final BlockingQueue<String> atClient = new LinkedBlockingQueue<>();
        final AtomicReference<UdpConnection<String>> serverSide = new AtomicReference<>();
        final CountDownLatch serverSawClose = new CountDownLatch(1);
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer<String> server =
                        new UdpServer<>(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                                TextCodec::new,
                                connection -> {
                                    serverSide.set(connection);
                                    return atServer::add;
                                },
                                connection -> serverSawClose.countDown(),
                                SETTINGS,
                                DROP_SHARE);
                Client<String> connected =
                        Client.connect(
                                server.getPort(),
                                new TextCodec(),
                                atClient::add,
                                connection -> clientSawClose.countDown(),
                                DROP_SHARE)) {
            final UdpConnection<String> client = connected.connection();
            assertEquals(1, server.connectionCount());

            // Reliable, client to server, in order
            for (int i = 0; i < 50; ++i) {
                client.send("Player " + i);
            }
            for (int i = 0; i < 50; ++i) {
                assertEquals("Player " + i, atServer.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            }

            // A big reliable message, server to client, in many fragments
            final String big =
                    IntStream.range(0, 5000)
                            .mapToObj(i -> "a_fairly_long_name_" + i)
                            .collect(Collectors.joining(","));
            final UdpConnection<String> toClient = serverSide.get();
            assertNotNull(toClient);
            toClient.send(big);
            assertEquals(big, atClient.poll(WAIT_SECONDS, TimeUnit.SECONDS));

            // Unreliable both ways: most arrive. The pause between sends spreads them over many
            // packets, so one lost packet loses few of them.
            for (int i = 0; i < 100; ++i) {
                client.send(TextCodec.LOSE + i);
                toClient.send(TextCodec.LOSE + i);
                TimeUnit.MILLISECONDS.sleep(2);
            }
            await().atMost(WAIT_SECONDS, TimeUnit.SECONDS)
                    .until(() -> unreliable(atServer) > 60 && unreliable(atClient) > 60);
            assertTrue(unreliable(atServer) <= 100, "some were duplicated");
            assertTrue(unreliable(atClient) <= 100, "some were duplicated");
            assertTrue(client.resends() > 0 || toClient.resends() > 0, "nothing was resent");
            assertTrue(client.roundTripMillis() >= 0, "no round trip measured");

            // The client leaves; the server hears
            client.disconnect();
            assertTrue(serverSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(clientSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** A goodbye arrives, even over a bad network, then closes the connection. */
    @Test
    void testDisconnectCloses() throws Exception {
        final BlockingQueue<String> atClient = new LinkedBlockingQueue<>();
        final CountDownLatch serverSawClose = new CountDownLatch(1);
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer<String> server =
                        new UdpServer<>(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                                TextCodec::new,
                                connection -> text -> connection.send(TextCodec.GOODBYE),
                                connection -> serverSawClose.countDown(),
                                SETTINGS,
                                DROP_SHARE);
                Client<String> client =
                        Client.connect(
                                server.getPort(),
                                new TextCodec(),
                                atClient::add,
                                connection -> clientSawClose.countDown(),
                                DROP_SHARE)) {
            client.connection().send("hello");
            assertEquals(TextCodec.GOODBYE, atClient.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(serverSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(0, server.connectionCount());
            assertTrue(clientSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** A port that is taken is reported the way it says. */
    @Test
    void testPortTaken() {
        try (UdpServer<String> server = quietServer(0)) {
            final int port = server.getPort();
            assertThrows(IllegalStateException.class, () -> quietServer(port));
        }
    }

    /**
     * A server that does nothing with what it gets.
     *
     * @param port The port to listen on.
     * @return The server.
     */
    private static UdpServer<String> quietServer(int port) {
        return new UdpServer<>(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
                TextCodec::new,
                connection -> text -> {},
                connection -> {},
                SETTINGS,
                0);
    }

    /** Closing the server tells connected clients. */
    @Test
    void testServerCloses() throws Exception {
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer<String> server =
                        new UdpServer<>(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                                TextCodec::new,
                                connection -> text -> {},
                                connection -> {},
                                SETTINGS,
                                0);
                Client<String> client =
                        Client.connect(
                                server.getPort(),
                                new TextCodec(),
                                text -> {},
                                connection -> clientSawClose.countDown(),
                                0)) {
            server.close();
            assertTrue(clientSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(client.connection().isClosed());
        }
    }

    /**
     * Connecting to a socket that never answers fails with a timeout once the handshake's time is
     * up. The socket is bound, so no ICMP "port unreachable" comes back to end it another way.
     */
    @Test
    void testNobodyThere() throws Exception {
        try (DatagramSocket silent = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            final var future =
                    UdpClient.connect(
                            new InetSocketAddress(
                                    InetAddress.getLoopbackAddress(), silent.getLocalPort()),
                            new TextCodec(),
                            text -> {},
                            connection -> {},
                            SETTINGS.withConnectTimeoutMillis(SHORT_CONNECT_TIMEOUT_MILLIS),
                            0);
            final ExecutionException failed =
                    assertThrows(
                            ExecutionException.class,
                            () -> future.get(WAIT_SECONDS, TimeUnit.SECONDS),
                            "connected to nothing");
            assertInstanceOf(TimeoutException.class, failed.getCause());
        }
    }

    /**
     * Messages go through the game's codecs, one for each end of each connection. One that can't be
     * written or is of no use is skipped, and one that can't be read closes the connection.
     */
    @Test
    void testCodecs() throws Exception {
        final BlockingQueue<String> atServer = new LinkedBlockingQueue<>();
        final BlockingQueue<String> atClient = new LinkedBlockingQueue<>();
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer<String> server =
                        new UdpServer<>(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                                TextCodec::new,
                                connection ->
                                        text -> {
                                            atServer.add(text);
                                            connection.send(text + " to you #");
                                        },
                                connection -> {},
                                SETTINGS,
                                0);
                Client<String> first =
                        Client.connect(
                                server.getPort(),
                                new TextCodec(),
                                atClient::add,
                                connection -> clientSawClose.countDown(),
                                0);
                Client<String> second =
                        Client.connect(
                                server.getPort(),
                                new TextCodec(),
                                atClient::add,
                                connection -> {},
                                0)) {
            for (String text :
                    List.of("hello", TextCodec.UNWRITABLE, TextCodec.STALE, "goose #", "geese #")) {
                first.connection().send(text);
            }
            for (String text : List.of("hello", "goose #0", "geese #1")) {
                assertEquals(text, atServer.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            for (String text :
                    List.of("hello to you #0", "goose #0 to you #1", "geese #1 to you #2")) {
                assertEquals(text, atClient.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            // Counted for each connection
            second.connection().send(TextCodec.LOSE);
            assertEquals(TextCodec.LOSE, atServer.poll(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals("? to you #0", atClient.poll(WAIT_SECONDS, TimeUnit.SECONDS));

            first.connection().send(TextCodec.UNREADABLE);
            assertTrue(clientSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertFalse(second.connection().isClosed());
            second.connection().send(TextCodec.GOODBYE);
            await().atMost(WAIT_SECONDS, TimeUnit.SECONDS)
                    .until(() -> second.connection().isClosed());
            assertEquals(TextCodec.GOODBYE, atServer.poll(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }
}
