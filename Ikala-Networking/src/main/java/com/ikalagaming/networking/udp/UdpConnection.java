package com.ikalagaming.networking.udp;

import com.ikalagaming.networking.Connection;
import com.ikalagaming.networking.MessageCodec;
import com.ikalagaming.networking.MessageHandler;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.socket.DatagramPacket;
import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * One connection over UDP, at either end. The game's {@link MessageCodec} writes and reads its
 * messages, on the caller's thread or on the network thread as {@link MessageCodec#encode} says.
 * They are queued on the network thread, which owns the {@link PacketEndpoint}, and those that
 * arrive go to the local handler from it.
 *
 * <p>Sending a message that {@link MessageCodec#isLast} closes the connection once the far end has
 * it, or after a while.
 *
 * @param <M> The game's messages.
 */
@Slf4j
public final class UdpConnection<M> implements Connection<M> {

    /** How many times a disconnect is sent, since it gets no answer. */
    private static final int DISCONNECT_COPIES = 3;

    /** The longest a connection waits for the far end to get why it is closing. */
    private static final long CLOSING_NANOS = 2_000_000_000L;

    /** How often the byte rates are measured. */
    private static final long RATE_NANOS = 1_000_000_000L;

    /** The socket. */
    private final Channel channel;

    /**
     * The far end's address.
     *
     * @return The address.
     */
    @Getter private final InetSocketAddress remote;

    /** The reliability layer. Network thread only. */
    private final PacketEndpoint endpoint;

    /** Writes and reads this end's messages. */
    private final MessageCodec<M> codec;

    /** The share of outgoing packets to drop, for testing over a perfect network; 0 normally. */
    private final double dropShare;

    /** Decides which packets to drop. Network thread only. */
    private final SplittableRandom random;

    /** Told once when the connection closes, from the network thread. */
    private final Consumer<UdpConnection<M>> onClose;

    /**
     * Handles messages that arrive.
     *
     * @return The handler, or null until set.
     */
    @Getter private volatile MessageHandler<M> local;

    /** Whether the connection has closed. */
    private volatile boolean closed;

    /** Whether a goodbye was sent, after which this closes. Network thread only. */
    private boolean closing;

    /** When the goodbye was sent. Network thread only. */
    private long closingSince;

    /** When the connection was made, by {@link System#nanoTime()}. */
    private final long openedNanos = System.nanoTime();

    /** When the rates were last measured. Network thread only. */
    private long rateSince = openedNanos;

    /** Bytes sent when the rates were last measured. Network thread only. */
    private long sentAtRate;

    /** Bytes received when the rates were last measured. Network thread only. */
    private long receivedAtRate;

    /** Bytes sent a second, over the last second, without the IP and UDP headers. */
    private volatile double sendRate;

    /** Bytes received a second, over the last second, without the IP and UDP headers. */
    private volatile double receiveRate;

    /**
     * A connection.
     *
     * @param channel The socket.
     * @param remote The far end's address.
     * @param endpoint The reliability layer, with the connection's id.
     * @param codec Writes and reads this end's messages.
     * @param dropShare The share of outgoing packets to drop, for testing; 0 normally.
     * @param dropSeed Decides which packets are dropped, or null for a random choice.
     * @param onClose Told once when the connection closes.
     */
    UdpConnection(
            @NonNull Channel channel,
            @NonNull InetSocketAddress remote,
            @NonNull PacketEndpoint endpoint,
            @NonNull MessageCodec<M> codec,
            double dropShare,
            Long dropSeed,
            @NonNull Consumer<UdpConnection<M>> onClose) {
        this.channel = channel;
        this.remote = remote;
        this.endpoint = endpoint;
        this.codec = codec;
        this.dropShare = dropShare;
        random = dropSeed == null ? new SplittableRandom() : new SplittableRandom(dropSeed);
        this.onClose = onClose;
    }

    /**
     * Set what handles messages that arrive. Must be set before any data arrives.
     *
     * @param handler The handler.
     */
    void setLocal(@NonNull MessageHandler<M> handler) {
        local = handler;
    }

    /**
     * The connection's id.
     *
     * @return The id.
     */
    public long getConnectionId() {
        return endpoint.getConnectionId();
    }

    @Override
    public void connect() {
        // Connected by the handshake before this exists
    }

    @Override
    public void disconnect() {
        onNetworkThread(() -> close(true));
    }

    /**
     * Do something on the network thread, unless the connection has closed. A client's thread stops
     * with its connection, which can happen at any moment.
     *
     * @param task What to do.
     */
    private void onNetworkThread(@NonNull Runnable task) {
        if (closed) {
            return;
        }
        try {
            channel.eventLoop().execute(task);
        } catch (RejectedExecutionException e) {
            log.debug("The connection to {} closed just now", remote, e);
        }
    }

    @Override
    public boolean isLocal() {
        return false;
    }

    @Override
    public void receive(@NonNull M message) {
        final MessageHandler<M> handler = local;
        if (handler != null) {
            handler.process(message);
        }
    }

    @Override
    public void send(@NonNull M message) {
        if (closed) {
            return;
        }
        if (codec.isStateful(message)) {
            onNetworkThread(
                    () -> {
                        if (!closed) {
                            encoded(message).ifPresent(bytes -> queue(message, bytes));
                        }
                    });
            return;
        }
        encoded(message).ifPresent(bytes -> onNetworkThread(() -> queue(message, bytes)));
    }

    /**
     * Turn a message into bytes.
     *
     * @param message The message.
     * @return The bytes, or empty if it can't be written, which is logged.
     */
    private Optional<byte[]> encoded(M message) {
        try {
            return Optional.of(codec.encode(message));
        } catch (RuntimeException e) {
            log.warn("Could not write {} to {}", message.getClass().getSimpleName(), remote, e);
            return Optional.empty();
        }
    }

    /**
     * Queue a message and send what is due. Network thread only.
     *
     * @param message The message.
     * @param bytes What it was written as.
     */
    private void queue(M message, byte[] bytes) {
        if (closed) {
            return;
        }
        try {
            endpoint.queue(bytes, codec.isReliable(message));
        } catch (IllegalArgumentException e) {
            log.warn("Could not send {} to {}", message.getClass().getSimpleName(), remote, e);
            return;
        }
        final long now = System.nanoTime();
        flush(now);
        if (!closing && codec.isLast(message)) {
            closing = true;
            closingSince = now;
        }
    }

    /**
     * Whether the connection has closed.
     *
     * @return True once closed.
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Take a data packet. Network thread only.
     *
     * @param packet The packet.
     * @param now The time.
     */
    void onData(byte[] packet, long now) {
        if (closed) {
            return;
        }
        for (PacketEndpoint.Delivered delivered : endpoint.receive(packet, now)) {
            final Optional<M> message;
            try {
                message = codec.decode(delivered.data(), now);
            } catch (IllegalArgumentException e) {
                log.warn("{} sent a message this can't read ({}); closing", remote, e.getMessage());
                close(true);
                return;
            }
            if (message.isPresent()) {
                receive(message.get());
            }
        }
        if (endpoint.isBroken()) {
            log.warn("{} sent packets this can't make sense of; closing", remote);
            close(true);
        } else if (!closed && endpoint.isAckDue()) {
            flush(now);
        }
    }

    /**
     * Send what is due, and close the connection if the far end has gone quiet. Network thread
     * only.
     *
     * @param now The time.
     */
    void tick(long now) {
        if (closed) {
            return;
        }
        if (endpoint.isTimedOut(now)) {
            log.info("{} timed out", remote);
            close(false);
            return;
        }
        flush(now);
        if (closing && (endpoint.pendingFragments() == 0 || now - closingSince > CLOSING_NANOS)) {
            close(true);
            return;
        }
        final long elapsed = now - rateSince;
        if (elapsed >= RATE_NANOS) {
            sendRate = (endpoint.getBytesSent() - sentAtRate) * 1e9 / elapsed;
            receiveRate = (endpoint.getBytesReceived() - receivedAtRate) * 1e9 / elapsed;
            sentAtRate = endpoint.getBytesSent();
            receivedAtRate = endpoint.getBytesReceived();
            rateSince = now;
        }
    }

    /**
     * Bytes sent a second, over the last second.
     *
     * @return The rate, without the IP and UDP headers.
     */
    public double sendRate() {
        return sendRate;
    }

    /**
     * Bytes received a second, over the last second.
     *
     * @return The rate, without the IP and UDP headers.
     */
    public double receiveRate() {
        return receiveRate;
    }

    /**
     * Send the packets the endpoint has ready. Network thread only.
     *
     * @param now The time.
     */
    private void flush(long now) {
        for (byte[] packet : endpoint.poll(now)) {
            write(packet);
        }
    }

    /**
     * Put a packet on the wire, unless testing drops it.
     *
     * @param packet The packet.
     */
    private void write(byte[] packet) {
        if (dropShare > 0 && random.nextDouble() < dropShare) {
            return;
        }
        channel.writeAndFlush(new DatagramPacket(Unpooled.wrappedBuffer(packet), remote));
    }

    /**
     * Close the connection. Network thread only.
     *
     * @param tellFarEnd Whether to send a disconnect.
     */
    void close(boolean tellFarEnd) {
        if (closed) {
            return;
        }
        closed = true;
        final double seconds = Math.max(1e-9, (System.nanoTime() - openedNanos) / 1e9);
        log.info(
                "Closed {} after {} s: {} packets ({} B/s) sent, {} B/s received, {} lost, {} resends",
                remote,
                String.format("%.1f", seconds),
                endpoint.getPacketsSent(),
                Math.round(endpoint.getBytesSent() / seconds),
                Math.round(endpoint.getBytesReceived() / seconds),
                endpoint.getPacketsLost(),
                endpoint.getResends());
        if (tellFarEnd) {
            final ByteBuffer packet = ByteBuffer.allocate(PacketFormat.PREFIX + Long.BYTES);
            packet.putInt(PacketFormat.MAGIC)
                    .put(PacketFormat.DISCONNECT)
                    .putLong(endpoint.getConnectionId());
            for (int i = 0; i < DISCONNECT_COPIES; ++i) {
                channel.writeAndFlush(
                        new DatagramPacket(Unpooled.wrappedBuffer(packet.array()), remote));
            }
        }
        onClose.accept(this);
    }

    /**
     * The round trip the reliability layer measures.
     *
     * @return The round trip in milliseconds, or -1 before one is measured.
     */
    public double roundTripMillis() {
        return endpoint.roundTripMillis();
    }

    /**
     * Packets sent.
     *
     * @return The count.
     */
    public long packetsSent() {
        return endpoint.getPacketsSent();
    }

    /**
     * Packets sent that were never acked.
     *
     * @return The count.
     */
    public long packetsLost() {
        return endpoint.getPacketsLost();
    }

    /**
     * Reliable fragments sent again.
     *
     * @return The count.
     */
    public long resends() {
        return endpoint.getResends();
    }
}
