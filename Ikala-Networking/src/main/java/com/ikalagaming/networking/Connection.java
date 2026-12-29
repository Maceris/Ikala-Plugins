package com.ikalagaming.networking;

import lombok.NonNull;

/**
 * A connection that messages are sent back and forth over, the same for a far end in this process
 * as for one across a network.
 *
 * @param <M> The game's messages.
 */
public interface Connection<M> {

    /** Initiate a connection with the remote. */
    void connect();

    /** Close a connection from the remote. */
    void disconnect();

    /**
     * Whether this is a local connection.
     *
     * @return True if the remote is in the same process, false if it is over a network.
     */
    boolean isLocal();

    /**
     * Forward a message to the handler on this end of the connection.
     *
     * @param message The message that was received from the remote.
     */
    void receive(@NonNull M message);

    /**
     * Send a message to the remote end of the connection.
     *
     * @param message The message to send to the remote.
     */
    void send(@NonNull M message);
}
