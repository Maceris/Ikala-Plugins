package com.ikalagaming.rpg.game;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.network.Parting;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.server.Game;
import com.ikalagaming.rpg.server.GameHost;
import com.ikalagaming.rpg.server.GameLoop;
import com.ikalagaming.rpg.state.SaveFolder;
import com.ikalagaming.rpg.talk.Talks;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * A game in this process. Whoever is at this computer plays everyone in the party who isn't a
 * guest's, and others can join while it is open to them.
 */
@Slf4j
final class LocalGame implements OpenGame {

    /** Whose game it is as long as nobody needs to tell them from others. */
    static final String PLAYER = "you";

    private final Game game;
    private final GameLoop loop;

    /** Where it is saved, or null if it never is by itself. */
    private final SaveFolder saves;

    /** Told what the server says to whoever is at this computer. */
    private Consumer<ToClient> hear;

    /** The ID of whoever is at this computer. */
    private volatile String player;

    /** How others can join, or null while they can't. Only for the thread that opens it. */
    @Getter private volatile Hosting hosting;

    private volatile GameHost host;

    private LocalGame(@NonNull Game game, SaveFolder saves) {
        this.game = game;
        this.saves = saves;
        player = game.getHost();
        loop = new GameLoop(game);
    }

    /**
     * Start a new one, with whom the campaign starts with.
     *
     * @param packs The packs, with a campaign.
     * @param saves Where it is saved, or null to never do that by itself.
     * @return The game.
     */
    static LocalGame start(@NonNull LoadedPacks packs, SaveFolder saves) {
        final Game game = Game.start(packs, PLAYER);
        if (game.enterAll(PLAYER).isEmpty()) {
            throw new IllegalStateException(GameStrings.format("NOBODY"));
        }
        return new LocalGame(game, saves);
    }

    /**
     * Go on with a saved one.
     *
     * @param file The save.
     * @param library The packs there are.
     * @param saves Where it is saved from now on.
     * @return The game.
     * @throws IOException If the file can't be read.
     * @throws PackException If the save can't be loaded with the packs.
     */
    static LocalGame load(
            @NonNull Path file, @NonNull PackLibrary library, @NonNull SaveFolder saves)
            throws IOException, PackException {
        return new LocalGame(Game.load(file, library), saves);
    }

    @Override
    public LoadedPacks packs() {
        return game.getState().getPacks();
    }

    @Override
    public String id() {
        return game.getPlaythrough();
    }

    @Override
    public void enter(@NonNull Consumer<ToClient> hear) {
        this.hear = hear;
        submit(
                () -> {
                    join();
                    return null;
                });
        loop.start();
    }

    private void join() {
        game.join(player, bytes -> hear.accept(RecordTrees.fromBytes(ToClient.class, bytes)));
    }

    @Override
    public void send(@NonNull ToServer message) {
        game.receive(player, RecordTrees.toBytes(ToServer.class, message));
    }

    /**
     * Save it. The oldest saves of the same kind go if the player didn't name them.
     *
     * @param kind Who does.
     * @param name What to call it if the player does, or null.
     * @param tell Told whether it worked, on the game's thread.
     */
    void save(@NonNull SaveFolder.Kind kind, String name, @NonNull Consumer<Boolean> tell) {
        final SaveFolder to = saves == null ? SaveFolder.ofHome() : saves;
        submit(
                () -> {
                    boolean isSaved = false;
                    try {
                        game.save(name == null ? to.next(kind, id()) : to.file(name));
                        isSaved = true;
                        if (name == null) {
                            to.prune(kind, id());
                        }
                    } catch (IOException | RuntimeException e) {
                        // Nobody waits for this, so nobody else would tell
                        log.error("Can't save to {}", to.folder(), e);
                    }
                    tell.accept(isSaved);
                    return null;
                });
    }

    /**
     * Wait until everything asked for so far is done, like saving it.
     *
     * @throws InterruptedException If something wants this to stop.
     */
    void settle() throws InterruptedException {
        try {
            loop.submit(() -> null).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Save it without anyone having asked, unless it is one that isn't kept. */
    void saveByItself() {
        if (saves != null) {
            save(SaveFolder.Kind.AUTO, null, isSaved -> {});
        }
    }

    /**
     * Let others join, which takes a moment.
     *
     * @param how How.
     * @throws IllegalStateException If a guest of this playthrough has the host's name, or it can't
     *     listen on the port, with a message for the player.
     * @throws IOException If a file can't be read.
     * @throws InterruptedException If something wants this to stop.
     */
    void open(@NonNull Hosting how) throws IOException, InterruptedException {
        if (host != null) {
            return;
        }
        try {
            loop.submit(
                            () -> {
                                rename(how.name());
                                return null;
                            })
                    .get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IllegalArgumentException) {
                throw new IllegalStateException(GameStrings.format(Parting.NAME_TAKEN.name()), e);
            }
            throw new IllegalStateException("Can't get the game ready for others", e);
        }
        try {
            host = GameHost.open(game, loop, how.password(), how.port());
        } catch (IllegalStateException e) {
            throw new IllegalStateException(
                    GameStrings.format("CANT_HOST", String.valueOf(how.port())), e);
        }
        hosting = how;
    }

    private void rename(@NonNull String name) {
        if (name.equals(player)) {
            return;
        }
        final String before = player;
        final boolean isHere = hear != null;
        if (isHere) {
            game.leave(before);
        }
        try {
            game.callHost(name);
            player = name;
        } finally {
            if (isHere) {
                join();
            }
        }
    }

    /** Send every guest away, and let nobody join anymore. */
    void shut() {
        final GameHost before = host;
        host = null;
        hosting = null;
        if (before != null) {
            before.close();
        }
    }

    /**
     * Who else is here.
     *
     * @return The players, without whoever is at this computer.
     */
    List<String> guests() {
        final GameHost now = host;
        return now == null ? List.of() : now.getPlayers();
    }

    /**
     * Where others can join.
     *
     * @return The UDP port, or 0 while they can't.
     */
    int port() {
        final GameHost now = host;
        return now == null ? 0 : now.getPort();
    }

    /**
     * Send a guest away until this is opened again.
     *
     * @param guest The player.
     */
    void sendAway(@NonNull String guest) {
        final GameHost now = host;
        if (now != null) {
            now.sendAway(guest);
        }
    }

    /**
     * Go on with what people talk about now.
     *
     * @param talks What they talk about.
     * @param tell Lets the player's side know, between two steps of the game.
     */
    void refresh(@NonNull Talks talks, @NonNull Runnable tell) {
        submit(
                () -> {
                    // They have to know a line before somebody says it
                    tell.run();
                    game.refresh(talks);
                    return null;
                });
    }

    /**
     * Have time stand still or go on without anyone noticing.
     *
     * @param isHeld Whether it should stand still.
     */
    void hold(boolean isHeld) {
        loop.hold(isHeld);
    }

    private void submit(@NonNull Callable<Void> task) {
        try {
            loop.submit(
                    () -> {
                        try {
                            return task.call();
                        } catch (RuntimeException e) {
                            log.error("Something went wrong in the game", e);
                            return null;
                        }
                    });
        } catch (RejectedExecutionException e) {
            log.debug("The game is over already", e);
        }
    }

    /** Save it and stop. */
    @Override
    public void close() {
        shut();
        if (hear != null) {
            saveByItself();
        }
        loop.close();
    }
}
