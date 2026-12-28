package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.message.ToServer;

import lombok.NonNull;

/** What is around a {@link TextPlayer}: the way to the server, and where the player reads. */
public interface Surface {

    /**
     * Send something to the server.
     *
     * @param message What.
     */
    void send(@NonNull ToServer message);

    /**
     * Add something to what the player reads.
     *
     * @param text A paragraph, which can have several lines.
     */
    void print(@NonNull String text);

    /** The player wants the game saved. */
    void save();

    /** The player wants to stop playing. */
    void quit();
}
