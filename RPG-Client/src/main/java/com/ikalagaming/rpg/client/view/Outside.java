package com.ikalagaming.rpg.client.view;

import com.ikalagaming.rpg.message.ToServer;

import lombok.NonNull;

/** What is around a game that is shown: the way to the server, and everything about saves. */
public interface Outside {

    /**
     * Send something to the server.
     *
     * @param message What. This can be called from any thread.
     */
    void send(@NonNull ToServer message);

    /** Save the game quickly. This can be called from any thread. */
    void save();

    /** Go back to the last quick save. */
    void load();

    /** Open the menu. */
    void menu();

    /** Stop playing this game. This can be called from any thread. */
    void leave();
}
