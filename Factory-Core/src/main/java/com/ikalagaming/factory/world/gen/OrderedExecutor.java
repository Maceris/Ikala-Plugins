package com.ikalagaming.factory.world.gen;

import lombok.NonNull;

import java.util.Comparator;
import java.util.concurrent.Executor;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs work on an executor by a priority given with it, the lowest first, and in the order given
 * among work of the same priority. For each job handed over, the executor is given one turn to run
 * the best job waiting then, so work handed over late with a better priority runs before work
 * waiting since earlier.
 */
final class OrderedExecutor {

    /**
     * A job waiting to run.
     *
     * @param priority Its priority, the lowest first.
     * @param order When it was handed over, to keep the order among the same priority.
     * @param task What to run.
     */
    private record Job(long priority, long order, Runnable task) {}

    /** The jobs waiting, the best first. */
    private final PriorityBlockingQueue<Job> waiting =
            new PriorityBlockingQueue<>(
                    INITIAL_CAPACITY,
                    Comparator.comparingLong(Job::priority).thenComparingLong(Job::order));

    /** How many jobs were handed over. */
    private final AtomicLong handed = new AtomicLong();

    /** Where the jobs run. */
    private final Executor executor;

    /** How many waiting jobs the queue first has room for. */
    private static final int INITIAL_CAPACITY = 64;

    /**
     * Run work on an executor.
     *
     * @param executor Where the work runs.
     */
    OrderedExecutor(@NonNull Executor executor) {
        this.executor = executor;
    }

    /**
     * An executor that hands its work over with a priority.
     *
     * @param priority The priority, the lowest first.
     * @return The executor.
     */
    Executor at(long priority) {
        return task -> {
            final Job job = new Job(priority, handed.getAndIncrement(), task);
            waiting.add(job);
            try {
                executor.execute(this::runBest);
            } catch (RejectedExecutionException e) {
                waiting.remove(job);
                throw e;
            }
        };
    }

    /** Run the best job waiting, if any is. */
    private void runBest() {
        final Job job = waiting.poll();
        if (job != null) {
            job.task().run();
        }
    }
}
