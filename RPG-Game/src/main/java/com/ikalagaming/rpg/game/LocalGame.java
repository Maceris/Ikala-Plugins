package com.ikalagaming.rpg.game;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.server.Game;
import com.ikalagaming.rpg.server.GameLoop;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/** A game in this process, with whoever is at this computer playing everyone in the party. */
@Slf4j
final class LocalGame implements AutoCloseable {

    /** Whose game it is. There is nobody else to tell them from. */
    private static final String PLAYER = "you";

    private final Game game;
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
        game = Game.start(packs, PLAYER);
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

    /**
     * Do what the player wants.
     *
     * @param message What. This can be called from any thread.
     */
    void send(@NonNull ToServer message) {
        final byte[] bytes = RecordTrees.toBytes(ToServer.class, message);
        loop.submit(
                () -> {
                    game.receive(PLAYER, bytes);
                    return null;
                });
    }

    /**
     * Save the game.
     *
     * @param file Where to.
     * @param tell Told whether it worked, on the game's thread.
     */
    void save(@NonNull Path file, @NonNull Consumer<Boolean> tell) {
        loop.submit(
                () -> {
                    boolean isSaved = false;
                    try {
                        Files.createDirectories(file.getParent());
                        game.save(file);
                        isSaved = true;
                    } catch (IOException | RuntimeException e) {
                        // Nobody waits for this, so nobody else would tell
                        log.error("Can't save to {}", file, e);
                    }
                    tell.accept(isSaved);
                    return null;
                });
    }

    @Override
    public void close() {
        loop.close();
    }
}
