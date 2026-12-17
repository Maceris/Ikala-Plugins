package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Tests for {@link OrderedExecutor}. */
class TestOrderedExecutor {

    /** How long to wait for the work, in seconds. */
    private static final int WAIT_SECONDS = 10;

    /** Work handed over while the executor is busy runs by priority, then in the order given. */
    @Test
    void testBestFirst() throws InterruptedException {
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            final OrderedExecutor ordered = new OrderedExecutor(pool);
            final CountDownLatch busy = new CountDownLatch(1);
            final CountDownLatch done = new CountDownLatch(4);
            final List<String> ran = new CopyOnWriteArrayList<>();
            ordered.at(0)
                    .execute(
                            () -> {
                                try {
                                    busy.await();
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                }
                            });
            final String[][] work = {
                {"5", "late"}, {"1", "first"}, {"3", "middle"}, {"1", "second"}
            };
            for (String[] job : work) {
                ordered.at(Long.parseLong(job[0]))
                        .execute(
                                () -> {
                                    ran.add(job[1]);
                                    done.countDown();
                                });
            }
            busy.countDown();
            assertTrue(done.await(WAIT_SECONDS, TimeUnit.SECONDS), "The work didn't run");
            assertEquals(List.of("first", "second", "middle", "late"), ran);
        } finally {
            pool.shutdownNow();
        }
    }
}
