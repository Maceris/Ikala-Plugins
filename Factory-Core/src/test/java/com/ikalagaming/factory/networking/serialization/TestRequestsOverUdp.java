package com.ikalagaming.factory.networking.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.RequestRegistry;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.Disconnect;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.networking.request.clientbound.UpdateTagRegistry;
import com.ikalagaming.factory.networking.request.serverbound.Hello;
import com.ikalagaming.factory.networking.request.serverbound.PlayerInputs;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.networking.udp.PacketEndpoint;
import com.ikalagaming.networking.udp.UdpClient;
import com.ikalagaming.networking.udp.UdpConnection;
import com.ikalagaming.networking.udp.UdpServer;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/** Tests this game's requests over real sockets, with packets dropped. */
class TestRequestsOverUdp {

    /** How long to wait for anything. */
    private static final long WAIT_SECONDS = 10;

    /** The share of packets dropped. */
    private static final double DROP_SHARE = 0.2;

    /** Drops the same packets each run for the same traffic. */
    private static final PacketEndpoint.Settings SETTINGS =
            PacketEndpoint.Settings.DEFAULT.withDropSeed(20261229L);

    /**
     * Send a request that may be lost until it arrives, as the game does every frame.
     *
     * @param <T> The type of request.
     * @param from The end that sends it.
     * @param request The request.
     * @param to What the other end got.
     * @param type The type of request.
     * @return The request as it arrived.
     * @throws InterruptedException If interrupted.
     */
    private static <T extends Request> T sendUntilThere(
            UdpConnection<Request> from, T request, BlockingQueue<Request> to, Class<T> type)
            throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            from.send(request);
            final Request got = to.poll(20, TimeUnit.MILLISECONDS);
            if (got != null) {
                return type.cast(got);
            }
        }
        throw new AssertionError("No " + type.getSimpleName() + " arrived");
    }

    /**
     * Requests of every sort arrive as they were sent, and turning a client away disconnects it.
     */
    @Test
    void testRequests() throws Exception {
        RequestRegistry.registerDefaults();
        final BlockingQueue<Request> atServer = new LinkedBlockingQueue<>();
        final BlockingQueue<Request> atClient = new LinkedBlockingQueue<>();
        final CompletableFuture<UdpConnection<Request>> accepted = new CompletableFuture<>();
        final CountDownLatch clientSawClose = new CountDownLatch(1);
        try (UdpServer<Request> server =
                new UdpServer<>(
                        new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                        ConnectionCodec::forServer,
                        connection -> {
                            accepted.complete(connection);
                            return atServer::add;
                        },
                        connection -> {},
                        SETTINGS,
                        DROP_SHARE)) {
            final UdpConnection<Request> client =
                    UdpClient.<Request>connect(
                                    new InetSocketAddress(
                                            InetAddress.getLoopbackAddress(), server.getPort()),
                                    ConnectionCodec.forClient(),
                                    atClient::add,
                                    connection -> clientSawClose.countDown(),
                                    SETTINGS,
                                    DROP_SHARE)
                            .get(WAIT_SECONDS, TimeUnit.SECONDS);
            final UdpConnection<Request> toClient = accepted.get(WAIT_SECONDS, TimeUnit.SECONDS);

            final Hello hello = new Hello("Player");
            client.send(hello);
            assertEquals(hello, atServer.poll(WAIT_SECONDS, TimeUnit.SECONDS));

            // Big enough to be compressed and still take many packets
            final UpdateTagRegistry update = new UpdateTagRegistry();
            update.setUpdateType(UpdateTagRegistry.UpdateType.REPLACE);
            update.setTags(
                    IntStream.range(0, 5000)
                            .mapToObj(i -> "lotomation:a_fairly_long_tag_name_" + i)
                            .toList());
            toClient.send(update);
            assertEquals(update, atClient.poll(WAIT_SECONDS, TimeUnit.SECONDS));

            final PlayerInputs inputs = PlayerInputs.of(3, List.of(PlayerInput.NONE));
            assertEquals(
                    3,
                    sendUntilThere(client, inputs, atServer, PlayerInputs.class).getFirstFrame());
            final PlayerState state =
                    PlayerState.of(
                            7, Movement.at(MoveMode.FLYING, 1, 2, 3), GameMode.SURVIVAL, 0, 0);
            assertEquals(
                    7, sendUntilThere(toClient, state, atClient, PlayerState.class).getFrame());

            toClient.send(new Disconnect("No room"));
            Request last = atClient.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            while (last instanceof PlayerState) {
                last = atClient.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            }
            assertEquals(new Disconnect("No room"), last);
            assertTrue(clientSawClose.await(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }
}
