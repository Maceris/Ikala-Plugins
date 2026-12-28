package com.ikalagaming.factory.networking.serialization;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeBinarySerialization;
import com.ikalagaming.factory.FactoryStrings;
import com.ikalagaming.factory.networking.RequestRegistry;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.base.RequestDirection;
import com.ikalagaming.util.SafeResourceLoader;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.handler.codec.EncoderException;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
     * @param out Where to write it.
     * @throws EncoderException If it isn't registered, can't be serialized, or is too big for a
     *     frame.
     */
    public static void encode(
            @NonNull Request request, @NonNull RequestDirection direction, @NonNull ByteBuf out) {
        final int id = RequestRegistry.getID(direction, request.getClass());
        if (id == -1) {
            throw new EncoderException(
                    SafeResourceLoader.getStringFormatted(
                            "UNSUPPORTED_REQUEST_TYPE",
                            FactoryStrings.bundle(),
                            request.getClass().getSimpleName()));
        }
        Node tree = TreeRequestSerialization.fromObject(request).orElseThrow(() -> failed(id));
        final int start = out.writerIndex();
        out.writeInt(id);
        try (OutputStream output = new ByteBufOutputStream(out)) {
            if (!TreeBinarySerialization.write(tree, output)) {
                throw failed(id);
            }
        } catch (IOException e) {
            throw new EncoderException(e);
        }
        final int size = out.writerIndex() - start;
        if (size > MAX_FRAME_BYTES) {
            out.writerIndex(start);
            throw new EncoderException(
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
    private static EncoderException failed(int id) {
        return new EncoderException(
                SafeResourceLoader.getStringFormatted(
                        "ERROR_ENCODING_REQUEST", FactoryStrings.bundle(), Integer.toString(id)));
    }

    /**
     * Decode one whole frame.
     *
     * @param frame The frame, which this reads all of.
     * @param direction The direction the request travels.
     * @return The request, or empty if the frame isn't a valid request (which is logged).
     */
    public static Optional<Request> decode(
            @NonNull ByteBuf frame, @NonNull RequestDirection direction) {
        if (frame.readableBytes() < Integer.BYTES) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "REQUEST_TOO_SHORT",
                            FactoryStrings.bundle(),
                            Integer.toString(frame.readableBytes())));
            return Optional.empty();
        }
        final int id = frame.readInt();
        Class<? extends Request> type = RequestRegistry.getType(direction, id);
        if (type == null) {
            log.warn(
                    SafeResourceLoader.getStringFormatted(
                            "UNKNOWN_REQUEST_ID", FactoryStrings.bundle(), Integer.toString(id)));
            return Optional.empty();
        }
        try (InputStream input = new ByteBufInputStream(frame)) {
            Optional<Node> contents = TreeBinarySerialization.read(input);
            // Leftover bytes mean the sizes inside don't match the frame
            if (contents.isPresent() && !frame.isReadable()) {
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
