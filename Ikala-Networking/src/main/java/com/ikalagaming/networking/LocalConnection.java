package com.ikalagaming.networking;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

/**
 * A connection within the same process, that transparently passes messages directly to the handler
 * without serializing anything.
 *
 * @param <M> The game's messages.
 */
@RequiredArgsConstructor
public class LocalConnection<M> implements Connection<M> {

    /** This end of the connection, that handles messages sent by the remote. */
    private final MessageHandler<M> local;

    /**
     * The other end of the connection, which we will directly send messages to, bypassing a network
     * connection.
     */
    private final MessageHandler<M> remote;

    @Override
    public void connect() {}

    @Override
    public void disconnect() {}

    @Override
    public boolean isLocal() {
        return true;
    }

    @Override
    public void receive(@NonNull M message) {
        local.process(message);
    }

    @Override
    public void send(@NonNull M message) {
        remote.process(message);
    }
}
