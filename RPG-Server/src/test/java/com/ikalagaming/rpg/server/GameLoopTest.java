package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Lets a game run by itself. */
class GameLoopTest {

    @TempDir Path folder;

    @Test
    void timePassesByItself() throws Exception {
        final Game game = Game.start(new TestPacks(folder.resolve("packs")).load(), "ann");
        game.enter("rules:person", "ann");
        final CompletableFuture<Integer> checked = new CompletableFuture<>();
        final Future<String> last;
        try (GameLoop loop = new GameLoop(game)) {
            loop.submit(
                            () -> {
                                game.join(
                                        "ann",
                                        bytes -> {
                                            if (RecordTrees.fromBytes(ToClient.class, bytes)
                                                    instanceof ToClient.Checked(int number)) {
                                                checked.complete(number);
                                            }
                                        });
                                return null;
                            })
                    .get(10, TimeUnit.SECONDS);
            loop.start();
            game.receive("ann", RecordTrees.toBytes(ToServer.class, new ToServer.Check(3)));
            assertEquals(3, checked.get(10, TimeUnit.SECONDS));

            final Future<Object> bad =
                    loop.submit(
                            () -> {
                                throw new IllegalStateException("On purpose");
                            });
            assertThrows(ExecutionException.class, () -> bad.get(10, TimeUnit.SECONDS));
            last = loop.submit(() -> "done");
        }
        assertTrue(last.isDone(), "Closing waits for what was submitted");
        assertEquals("done", last.get());
    }

    /** Nothing happens while time is held, and everything afterwards. */
    @Test
    void timeCanBeHeld() throws Exception {
        final Game game = Game.start(new TestPacks(folder.resolve("packs")).load(), "ann");
        game.enter("rules:person", "ann");
        final CompletableFuture<Integer> checked = new CompletableFuture<>();
        game.join(
                "ann",
                bytes -> {
                    if (RecordTrees.fromBytes(ToClient.class, bytes)
                            instanceof ToClient.Checked(int number)) {
                        checked.complete(number);
                    }
                });
        try (GameLoop loop = new GameLoop(game)) {
            loop.hold(true);
            loop.start();
            game.receive("ann", RecordTrees.toBytes(ToServer.class, new ToServer.Check(3)));
            assertThrows(TimeoutException.class, () -> checked.get(300, TimeUnit.MILLISECONDS));
            loop.hold(false);
            assertEquals(3, checked.get(10, TimeUnit.SECONDS));
        }
    }

    /** One step that goes badly wrong doesn't stop time. */
    @Test
    void timeSurvivesErrors() throws Exception {
        final Game game = Game.start(new TestPacks(folder.resolve("packs")).load(), "ann");
        game.enter("rules:person", "ann");
        final CompletableFuture<Integer> thrown = new CompletableFuture<>();
        final CompletableFuture<Integer> checked = new CompletableFuture<>();
        game.join(
                "ann",
                bytes -> {
                    if (RecordTrees.fromBytes(ToClient.class, bytes)
                            instanceof ToClient.Checked(int number)) {
                        if (thrown.complete(number)) {
                            throw new StackOverflowError("On purpose");
                        }
                        checked.complete(number);
                    }
                });
        try (GameLoop loop = new GameLoop(game)) {
            loop.start();
            game.receive("ann", RecordTrees.toBytes(ToServer.class, new ToServer.Check(3)));
            assertEquals(3, thrown.get(10, TimeUnit.SECONDS));
            game.receive("ann", RecordTrees.toBytes(ToServer.class, new ToServer.Check(4)));
            assertEquals(4, checked.get(10, TimeUnit.SECONDS));
        }
    }
}
