package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/** Tests for sharing builds between requests. */
class TestBuildCache {

    /** What the builds are built against. */
    private static final Object AGAINST = new Object();

    /** A second request for a key shares the first build; another key starts its own. */
    @Test
    void testShared() {
        BuildCache<String, String> cache = new BuildCache<>(4);
        AtomicInteger started = new AtomicInteger();
        CompletableFuture<String> first =
                cache.get(
                        "miner",
                        AGAINST,
                        () ->
                                CompletableFuture.completedFuture(
                                        "built " + started.incrementAndGet()));
        CompletableFuture<String> second =
                cache.get(
                        "miner",
                        AGAINST,
                        () ->
                                CompletableFuture.completedFuture(
                                        "built " + started.incrementAndGet()));
        assertSame(first, second);
        assertEquals(1, started.get());
        cache.get(
                "farmer",
                AGAINST,
                () -> CompletableFuture.completedFuture("built " + started.incrementAndGet()));
        assertEquals(2, started.get());
        assertEquals(2, cache.size());
    }

    /** Past its capacity, the least recently used build goes. */
    @Test
    void testLeastRecentlyUsedGoes() {
        BuildCache<String, String> cache = new BuildCache<>(2);
        CompletableFuture<String> a =
                cache.get("a", AGAINST, () -> CompletableFuture.completedFuture("a"));
        cache.get("b", AGAINST, () -> CompletableFuture.completedFuture("b"));
        // Using a makes b the oldest
        assertSame(a, cache.get("a", AGAINST, CompletableFuture::new));
        cache.get("c", AGAINST, () -> CompletableFuture.completedFuture("c"));
        assertEquals(2, cache.size());
        assertSame(a, cache.get("a", AGAINST, CompletableFuture::new));
        CompletableFuture<String> b = cache.get("b", AGAINST, CompletableFuture::new);
        assertFalse(b.isDone(), "b was built again");
    }

    /** Builds against other definitions are dropped, and failed builds are tried again. */
    @Test
    void testDroppedBuilds() {
        BuildCache<String, String> cache = new BuildCache<>(4);
        CompletableFuture<String> old =
                cache.get("a", AGAINST, () -> CompletableFuture.completedFuture("old"));
        CompletableFuture<String> reloaded =
                cache.get("a", new Object(), () -> CompletableFuture.completedFuture("new"));
        assertNotSame(old, reloaded);
        assertEquals(1, cache.size());

        Object against = new Object();
        CompletableFuture<String> failing = new CompletableFuture<>();
        assertSame(failing, cache.get("broken", against, () -> failing));
        failing.completeExceptionally(new IllegalArgumentException("No design"));
        assertNotSame(
                failing,
                cache.get("broken", against, () -> CompletableFuture.completedFuture("fixed")));
        assertThrows(IllegalArgumentException.class, () -> new BuildCache<String, String>(0));
    }
}
