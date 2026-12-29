package com.ikalagaming.rpg.game;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.server.Game;
import com.ikalagaming.rpg.server.GameLoop;

import lombok.NonNull;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/** A game in this process, with whoever is at this computer playing everyone in the party. */
final class LocalGame implements AutoCloseable {

    /** Whose game it is. There is nobody else to tell them from. */
    private static final String PLAYER = "you";

    private final GameLoop loop;

    /**
     * Start one.
     *
     * @param packs The packs, with a campaign.
     * @param hear Told whatever the server says, on the game's thread.
     * @throws InterruptedException If something wants this to stop.
     */
    LocalGame(@NonNull LoadedPacks packs, @NonNull Consumer<ToClient> hear)
            throws InterruptedException {
        final Game game = Game.start(packs, PLAYER);
        if (game.enterAll(PLAYER).isEmpty()) {
            throw new IllegalStateException("There is nobody to play");
        }
        loop = new GameLoop(game);
        try {
            loop.submit(
                            () -> {
                                game.join(
                                        PLAYER,
                                        bytes ->
                                                hear.accept(
                                                        RecordTrees.fromBytes(
                                                                ToClient.class, bytes)));
                                return null;
                            })
                    .get();
            loop.start(1);
        } catch (ExecutionException | CancellationException e) {
            loop.close();
            throw new IllegalStateException("Can't join the game", e);
        }
    }

    @Override
    public void close() {
        loop.close();
    }
}
