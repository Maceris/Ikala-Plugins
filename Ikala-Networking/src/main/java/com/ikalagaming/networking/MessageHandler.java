package com.ikalagaming.networking;

import lombok.NonNull;

/**
 * One end of a connection, which handles the messages that arrive there.
 *
 * @param <M> The game's messages.
 */
@FunctionalInterface
public interface MessageHandler<M> {
    /**
     * Process a message from the far end.
     *
     * @param message The message.
     */
    void process(@NonNull M message);
}
