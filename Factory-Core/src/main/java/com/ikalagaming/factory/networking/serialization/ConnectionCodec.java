package com.ikalagaming.factory.networking.serialization;

import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestDirection;
import com.ikalagaming.factory.networking.request.clientbound.Disconnect;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.networking.request.serverbound.PlayerInputs;
import com.ikalagaming.networking.Compression;
import com.ikalagaming.networking.MessageCodec;

import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Optional;

/**
 * One end's requests as bytes. The first byte says how the rest is written:
 *
 * <ul>
 *   <li>{@link #INPUTS} and {@link #STATE}: the per-frame messages, packed by {@link FrameCodec}
 *       against what this end last sent and received.
 *   <li>{@link #GENERAL}: anything else, as {@link RequestCodec} writes it.
 *   <li>{@link #DEFLATED}: the same, compressed, for large ones that {@link Compression} makes
 *       smaller, like chunks.
 * </ul>
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectionCodec implements MessageCodec<Request> {

    /** A request written as its id and a tree. */
    static final byte GENERAL = 0;

    /** {@link PlayerInputs}, packed by {@link FrameCodec}. */
    static final byte INPUTS = 1;

    /** {@link PlayerState}, packed by {@link FrameCodec}. */
    static final byte STATE = 2;

    /** A {@link #GENERAL} request, compressed. */
    static final byte DEFLATED = 3;

    /** Which way requests this end sends go, which picks their ids. */
    private final RequestDirection outgoing;

    /** Which way requests that arrive came. */
    private final RequestDirection incoming;

    /** Packs inputs and states. Network thread only. */
    private final FrameCodec frames = new FrameCodec();

    /**
     * The codec for a client's end of a connection.
     *
     * @return A new codec.
     */
    public static ConnectionCodec forClient() {
        return new ConnectionCodec(RequestDirection.SERVER_BOUND, RequestDirection.CLIENT_BOUND);
    }

    /**
     * The codec for a server's end of a connection.
     *
     * @return A new codec.
     */
    public static ConnectionCodec forServer() {
        return new ConnectionCodec(RequestDirection.CLIENT_BOUND, RequestDirection.SERVER_BOUND);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalArgumentException If a general request can't be written.
     */
    @Override
    public byte[] encode(@NonNull Request request) {
        if (isStateful(request)) {
            return frames.encode(request);
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(GENERAL);
        RequestCodec.encode(request, outgoing, out);
        return Compression.compress(out.toByteArray(), DEFLATED);
    }

    @Override
    public Optional<Request> decode(byte @NonNull [] data, long now) {
        if (data.length == 0) {
            throw new IllegalArgumentException("Empty");
        }
        return switch (data[0]) {
            case INPUTS, STATE -> frames.decode(data, now);
            case GENERAL -> Optional.of(general(ByteBuffer.wrap(data, 1, data.length - 1)));
            case DEFLATED -> Optional.of(general(ByteBuffer.wrap(Compression.inflate(data))));
            default -> throw new IllegalArgumentException("Unknown type " + data[0]);
        };
    }

    /**
     * Read a general request.
     *
     * @param bytes Its id and tree.
     * @return The request.
     * @throws IllegalArgumentException If the bytes don't make one.
     */
    private Request general(@NonNull ByteBuffer bytes) {
        return RequestCodec.decode(bytes, incoming)
                .orElseThrow(() -> new IllegalArgumentException("Not a request"));
    }

    @Override
    public boolean isReliable(@NonNull Request request) {
        return request.isReliable();
    }

    @Override
    public boolean isStateful(@NonNull Request request) {
        return FrameCodec.handles(request);
    }

    @Override
    public boolean isLast(@NonNull Request request) {
        return request instanceof Disconnect;
    }
}
