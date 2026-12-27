package com.ikalagaming.rpg.server;

/** The way to a player's computer, or to the same one's client. */
@FunctionalInterface
public interface Client {
    /**
     * Send a message. This has to return soon, since the game waits for it.
     *
     * @param message A {@link com.ikalagaming.rpg.message.ToClient} as bytes.
     */
    void send(byte[] message);
}
