package com.ikalagaming.factory.networking.udp;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.RequestRegistry;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestHandler;
import com.ikalagaming.factory.networking.request.clientbound.Disconnect;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.networking.request.clientbound.UpdateTagRegistry;
import com.ikalagaming.factory.networking.request.serverbound.Hello;
import com.ikalagaming.factory.networking.request.serverbound.PlayerInputs;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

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
     * @param connection The connection.
     */
    private record Client(UdpConnection connection) implements AutoCloseable {
        /**
         * Connect a client to a server on this machine.
         *
         * @param port The server's port.
         * @param local Handles what the server sends.
         * @param onClose Told when the connection closes.
         * @param dropShare The share of packets to drop.
         * @return The client.
         * @throws Exception If it doesn't connect in time.
         */
        static Client connect(
                int port, RequestHandler local, Consumer<UdpConnection> onClose, double dropShare)
                throws Exception {
            return new Client(
                    UdpClient.connect(
                                    new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
                                    local,
                                    onClose,
                                    SETTINGS,
                                    dropShare)
                            .get(WAIT_SECONDS, TimeUnit.SECONDS));
        }

        @Override
        public void close() {
            if (connection.isClosed()) {
                return;
            }
            try {
                connection.disconnect();
            } catch (RejectedExecutionException alreadyStopped) {
                // Its network thread has stopped, so it has closed already
            }
        }
    }

    /** Register the requests. */
    @BeforeAll
    static void setUp() {
        RequestRegistry.registerDefaults();
    }

    /**
     * Take requests until one of a type arrives.
     *
     * @param <T> The type.
     * @param queue The requests.
     * @param type The type.
     * @return The request.
     * @throws InterruptedException If interrupted.
     */
    private static <T extends Request> T next(BlockingQueue<Request> queue, Class<T> type)
            throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            final Request request = queue.poll(100, TimeUnit.MILLISECONDS);
            if (type.isInstance(request)) {
                return type.cast(request);
            }
        }
        throw new AssertionError("No " + type.getSimpleName() + " arrived");
    }

    /**
     * How many requests of a type have arrived.
     *
     * @param queue The requests.
     * @param type The type.
     * @return The count.
     */
    private static long count(BlockingQueue<Request> queue, Class<? extends Request> type) {
        return queue.stream().filter(type::isInstance).count();
    }

    /**
     * Connect, send both ways with a fifth of all packets dropped, and disconnect from each side:
     * reliable messages arrive whole and in order, unreliable ones mostly arrive, and each side
     * hears when the other leaves.
     */
    @Test
    void testConnectSendAndLeave() throws Exception {
        final BlockingQueue<Request> atServer = new LinkedBlockingQueue<>();
        final BlockingQueue<Request> atClient = new LinkedBlockingQueue<>();
        final AtomicReference<UdpConnection> serverSide = new AtomicReference<>();
        final CountDownLatch serverSawClose = new CountDownLatch(1);
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer server =
                        new UdpServer(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                                connection -> {
                                    serverSide.set(connection);
                                    return atServer::add;
                                },
                                connection -> serverSawClose.countDown(),
                                SETTINGS,
                                DROP_SHARE);
                Client connected =
                        Client.connect(
                                server.getPort(),
                                atClient::add,
                                connection -> clientSawClose.countDown(),
                                DROP_SHARE)) {
            final UdpConnection client = connected.connection();
            assertEquals(1, server.connectionCount());

            // Reliable, client to server, in order
            for (int i = 0; i < 50; ++i) {
                client.send(new Hello("Player " + i));
            }
            for (int i = 0; i < 50; ++i) {
                assertEquals("Player " + i, next(atServer, Hello.class).getClientNonce());
            }

            // A big reliable message, server to client, in many fragments
            final List<String> tags = new ArrayList<>();
            for (int i = 0; i < 5000; ++i) {
                tags.add("lotomation:a_fairly_long_tag_name_" + i);
            }
            final UdpConnection toClient = serverSide.get();
            assertNotNull(toClient);
            final UpdateTagRegistry update = new UpdateTagRegistry();
            update.setUpdateType(UpdateTagRegistry.UpdateType.REPLACE);
            update.setTags(tags);
            toClient.send(update);
            assertEquals(tags, next(atClient, UpdateTagRegistry.class).getTags());

            // Unreliable both ways: most arrive. The pause between sends spreads them over many
            // packets, so one lost packet loses few of them.
            for (int i = 0; i < 100; ++i) {
                client.send(PlayerInputs.of(i, List.of(PlayerInput.NONE)));
                toClient.send(
                        PlayerState.of(
                                i, Movement.at(MoveMode.FLYING, i, 0, 0), GameMode.SURVIVAL, 0, 0));
                TimeUnit.MILLISECONDS.sleep(2);
            }
            await().atMost(WAIT_SECONDS, TimeUnit.SECONDS)
                    .until(
                            () ->
                                    count(atServer, PlayerInputs.class) > 60
                                            && count(atClient, PlayerState.class) > 60);
            assertTrue(count(atServer, PlayerInputs.class) <= 100, "inputs were duplicated");
            assertTrue(count(atClient, PlayerState.class) <= 100, "states were duplicated");
            assertTrue(client.resends() > 0 || toClient.resends() > 0, "nothing was resent");
            assertTrue(client.roundTripMillis() >= 0, "no round trip measured");

            // The client leaves; the server hears
            client.disconnect();
            assertTrue(serverSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(clientSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** Turning a client away tells it why, even over a bad network, then closes the connection. */
    @Test
    void testDisconnectCloses() throws Exception {
        final BlockingQueue<Request> atClient = new LinkedBlockingQueue<>();
        final CountDownLatch serverSawClose = new CountDownLatch(1);
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer server =
                        new UdpServer(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                                connection -> request -> connection.send(new Disconnect("No room")),
                                connection -> serverSawClose.countDown(),
                                SETTINGS,
                                DROP_SHARE);
                Client client =
                        Client.connect(
                                server.getPort(),
                                atClient::add,
                                connection -> clientSawClose.countDown(),
                                DROP_SHARE)) {
            client.connection().send(new Hello("Player"));
            assertEquals("No room", next(atClient, Disconnect.class).getReason());
            assertTrue(serverSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(0, server.connectionCount());
            assertTrue(clientSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    /** Closing the server tells connected clients. */
    @Test
    void testServerCloses() throws Exception {
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer server =
                        new UdpServer(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                                connection -> request -> {},
                                connection -> {},
                                SETTINGS,
                                0);
                Client client =
                        Client.connect(
                                server.getPort(),
                                request -> {},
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
                            request -> {},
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
}
