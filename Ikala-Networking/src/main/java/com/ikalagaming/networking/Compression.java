package com.ikalagaming.networking;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Compresses messages, for codecs whose messages start with a byte that says how the rest is
 * written. A compressed one has another such byte, then the length before compression as 4 bytes,
 * then the rest of the message deflated.
 */
public final class Compression {

    /** The smallest a message has to be to be worth compressing, in bytes after the first. */
    public static final int COMPRESS_FROM = 128;

    /**
     * The largest a compressed message may be once inflated, so a hostile peer can't make the other
     * end inflate a few bytes into gigabytes.
     */
    public static final int MAX_INFLATED = 16 * 1024 * 1024;

    /** What comes before the deflated bytes: the first byte and the length. */
    private static final int HEADER = 1 + Integer.BYTES;

    /**
     * Compress a message, if that makes it smaller.
     *
     * @param message The message.
     * @param type The first byte of a compressed message.
     * @return The message compressed, or as it was.
     */
    public static byte[] compress(byte @NonNull [] message, byte type) {
        final int length = message.length - 1;
        if (length < COMPRESS_FROM || length > MAX_INFLATED) {
            return message;
        }
        final Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try {
            deflater.setInput(message, 1, length);
            deflater.finish();
            final byte[] out = new byte[message.length];
            final int size = deflater.deflate(out, HEADER, out.length - HEADER);
            if (!deflater.finished()) {
                return message;
            }
            ByteBuffer.wrap(out).put(type).putInt(length);
            return Arrays.copyOf(out, HEADER + size);
        } finally {
            deflater.end();
        }
    }

    /**
     * Undo {@link #compress} for a message it made smaller.
     *
     * @param compressed The compressed message.
     * @return The message without its first byte.
     * @throws IllegalArgumentException If it doesn't inflate to the length it gives.
     */
    public static byte[] inflate(byte @NonNull [] compressed) {
        if (compressed.length < HEADER) {
            throw new IllegalArgumentException("Cut off");
        }
        final int length = ByteBuffer.wrap(compressed, 1, Integer.BYTES).getInt();
        if (length < COMPRESS_FROM || length > MAX_INFLATED) {
            throw new IllegalArgumentException("Inflated length out of range: " + length);
        }
        final Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(compressed, HEADER, compressed.length - HEADER);
            final byte[] out = new byte[length];
            int at = 0;
            while (at < length) {
                final int got = inflater.inflate(out, at, length - at);
                if (got == 0) {
                    break;
                }
                at += got;
            }
            // With the output full, raw deflate may need one more call to reach the stream's end
            final boolean longer =
                    at == length && !inflater.finished() && inflater.inflate(new byte[1]) != 0;
            if (longer || at != length || !inflater.finished() || inflater.getRemaining() != 0) {
                throw new IllegalArgumentException("Doesn't inflate to " + length + " bytes");
            }
            return out;
        } catch (DataFormatException e) {
            throw new IllegalArgumentException("Not deflated data", e);
        } finally {
            inflater.end();
        }
    }

    private Compression() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
