package com.ikalagaming.factory.networking.serialization;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeBinarySerialization;
import com.ikalagaming.factory.FactoryStrings;
import com.ikalagaming.factory.networking.RequestRegistry;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestDirection;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Optional;

/**
 * Turns requests into bytes and back, for sending them over the network: a 4 byte request ID, then
 * the request as a binary KVT tree.
 *
 * @author Ches Burks
 */
@Slf4j
public final class RequestCodec {
    /**
     * The largest encoded request, in bytes. Data bigger than this, like world chunks, should be
     * split across requests.
     */
    public static final int MAX_FRAME_BYTES = 4 << 20;

    /**
     * Encode one request.
     *
     * @param request The request.
     * @param direction The direction it travels.
     * @param out Where to write it. What it holds is no use if this fails.
     * @throws IllegalArgumentException If it isn't registered, can't be serialized, or is too big
     *     for a frame.
     */
    public static void encode(
            @NonNull Request request,
            @NonNull RequestDirection direction,
            @NonNull ByteArrayOutputStream out) {
        final int id = RequestRegistry.getID(direction, request.getClass());
        if (id == -1) {
            throw new IllegalArgumentException(
                    SafeResourceLoader.getStringFormatted(
                            "UNSUPPORTED_REQUEST_TYPE",
                            FactoryStrings.bundle(),
                            request.getClass().getSimpleName()));
        }
        final Node tree =
                TreeRequestSerialization.fromObject(request).orElseThrow(() -> failed(id));
        final int start = out.size();
        out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(id).array());
        if (!TreeBinarySerialization.write(tree, out)) {
            throw failed(id);
        }
        final int size = out.size() - start;
        if (size > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException(
                    SafeResourceLoader.getStringFormatted(
                            "REQUEST_TOO_BIG",
                            FactoryStrings.bundle(),
                            Integer.toString(id),
                            Integer.toString(size),
                            Integer.toString(MAX_FRAME_BYTES)));
        }
    }

    /**
     * The exception for a request that couldn't be serialized.
     *
     * @param id The request ID.
     * @return The exception.
     */
    private static IllegalArgumentException failed(int id) {
        return new IllegalArgumentException(
                SafeResourceLoader.getStringFormatted(
                        "ERROR_ENCODING_REQUEST", FactoryStrings.bundle(), Integer.toString(id)));
    }

    /**
     * Decode one whole frame.
     *
     * @param frame The frame, all that remains in an array backed buffer.
     * @param direction The direction the request travels.
     * @return The request, or empty if the frame isn't a valid request (which is logged).
     */
    public static Optional<Request> decode(
            @NonNull ByteBuffer frame, @NonNull RequestDirection direction) {
        if (frame.remaining() < Integer.BYTES) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "REQUEST_TOO_SHORT",
                            FactoryStrings.bundle(),
                            Integer.toString(frame.remaining())));
            return Optional.empty();
        }
        final int id = frame.getInt();
        Class<? extends Request> type = RequestRegistry.getType(direction, id);
        if (type == null) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "UNKNOWN_REQUEST_ID", FactoryStrings.bundle(), Integer.toString(id)));
            return Optional.empty();
        }
        try (ByteArrayInputStream input =
                new ByteArrayInputStream(
                        frame.array(), frame.arrayOffset() + frame.position(), frame.remaining())) {
            Optional<Node> contents = TreeBinarySerialization.read(input);
            // Leftover bytes mean the sizes inside don't match the frame
            if (contents.isPresent() && input.available() == 0) {
                Optional<? extends Request> request =
                        TreeRequestSerialization.toObject(contents.get(), type);
                if (request.isPresent()) {
                    return Optional.of(request.get());
                }
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Decoding request {} failed", id, e);
        }
        log.warn(
                SafeResourceLoader.getStringFormatted(
                        "ERROR_DECODING_REQUEST", FactoryStrings.bundle(), Integer.toString(id)));
        return Optional.empty();
    }

    /** Static helpers only. */
    private RequestCodec() {}
}
