package com.ikalagaming.rpg.server;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Lets time pass in a game at the speed it should, on a thread of its own. Whatever else is to be
 * done with the game goes through {@link #submit}, since only one thread may touch it.
 */
@Slf4j
public final class GameLoop implements AutoCloseable {

    /** How long to wait for the last step of time when closing, in seconds. */
    private static final int PATIENCE = 5;

    /** The game. */
    private final Game game;

    /** The thread. */
    private final ScheduledExecutorService thread =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("rpg-server").daemon().factory());

    /** Whether time stands still, without anyone in the game noticing. */
    private volatile boolean isHeld;

    /**
     * Take care of a game. Nothing happens in it before {@link #start}.
     *
     * @param game The game, which nothing else should call from here on, apart from {@link
     *     Game#receive}.
     */
    public GameLoop(@NonNull Game game) {
        this.game = game;
    }

    /** Let time pass from now on. */
    public void start() {
        start(1);
    }

    /**
     * Let time pass from now on, at another speed than usual.
     *
     * @param speed How many times as fast. It gets slower than that if the steps take too long.
     */
    public void start(int speed) {
        final long step = TimeUnit.SECONDS.toNanos(1) / Game.STEPS_PER_SECOND / speed;
        thread.scheduleAtFixedRate(this::tick, step, step, TimeUnit.NANOSECONDS);
    }

    /**
     * Have time stand still or go on, as while whoever plays alone looks at a menu. Unlike a pause,
     * nothing in the game knows about it, and what players ask for waits.
     *
     * @param isHeld Whether it should stand still.
     */
    public void hold(boolean isHeld) {
        this.isHeld = isHeld;
    }

    private void tick() {
        if (isHeld) {
            return;
        }
        try {
            game.tick();
        } catch (RuntimeException | Error e) {
            // Time would stand still for good if this got out, and nobody would know why. That goes
            // for errors too, like running out of stack over one player's request
            log.error("A step of time went wrong", e);
        }
    }

    /**
     * Do something with the game between two steps of time.
     *
     * @param task What to do.
     * @param <T> What comes of it.
     * @return What comes of it, once it is done.
     */
    public <T> Future<T> submit(@NonNull Callable<T> task) {
        return thread.submit(task);
    }

    /** Stop time, after what was submitted before is done. */
    @Override
    public void close() {
        thread.shutdown();
        try {
            if (!thread.awaitTermination(PATIENCE, TimeUnit.SECONDS)) {
                log.warn(
                        "The game is still busy {} seconds after it should have stopped", PATIENCE);
                thread.shutdownNow();
            }
        } catch (InterruptedException e) {
            thread.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
