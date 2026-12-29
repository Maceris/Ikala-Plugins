package com.ikalagaming.networking;

import lombok.NonNull;

import java.util.Optional;

/**
 * How a game's messages travel over a network: as which bytes, and what each one needs. Each end of
 * a connection has a codec of its own, so one can remember what it sent and received and write only
 * what changed since. Connections within a process pass the messages themselves and need none.
 *
 * @param <M> The game's messages.
 */
public interface MessageCodec<M> {

    /**
     * Write a message. Those that {@link #isStateful} says so for are written on the network
     * thread, in the order they are sent. All others are written on the thread that sends them,
     * which may be several at once.
     *
     * @param message The message.
     * @return The bytes.
     * @throws RuntimeException If it can't be written. It is then not sent.
     */
    byte[] encode(@NonNull M message);

    /**
     * Read a message. Network thread only.
     *
     * @param data The bytes, as the far end's codec wrote them, if it can be trusted.
     * @param now The time, by {@link System#nanoTime()}.
     * @return The message, or empty if it is fine but of no use any more, such as a change to
     *     something this end has forgotten.
     * @throws IllegalArgumentException If the bytes don't make a message, which closes the
     *     connection.
     */
    Optional<M> decode(byte @NonNull [] data, long now);

    /**
     * Whether a message must arrive, in order with the others that must. The rest may be lost or
     * arrive out of order.
     *
     * @param message The message.
     * @return True if it must arrive.
     */
    boolean isReliable(@NonNull M message);

    /**
     * Whether a message is written against what this end sent and received before.
     *
     * @param message The message.
     * @return True if so. Always false for codecs that remember nothing.
     */
    boolean isStateful(@NonNull M message);

    /**
     * Whether a message is a goodbye, after which the connection closes once the far end has it, or
     * after a while.
     *
     * @param message The message.
     * @return True if nothing comes after it.
     */
    boolean isLast(@NonNull M message);
}
