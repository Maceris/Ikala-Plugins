package com.ikalagaming.rpg.game;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;

import lombok.NonNull;

import java.util.function.Consumer;

/** A game that whoever is at this computer plays, wherever it runs. */
interface OpenGame extends AutoCloseable {

    /**
     * What is played.
     *
     * @return The packs.
     */
    LoadedPacks packs();

    /**
     * What tells this playthrough from others, to remember things about it.
     *
     * @return An ID that is the same the next time.
     */
    String id();

    /**
     * Start playing.
     *
     * @param hear Told whatever the server says, on another thread.
     */
    void enter(@NonNull Consumer<ToClient> hear);

    /**
     * Do what the player wants. This can be called from any thread, even once it is over.
     *
     * @param message What.
     */
    void send(@NonNull ToServer message);

    /** Stop playing, which can take a moment. */
    @Override
    void close();
}
