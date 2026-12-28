package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.util.List;

/**
 * Counts what code allocates once it is warmed up, for tests that hold the code run each frame to
 * allocating nothing.
 *
 * <p>The counts come from HotSpot's per-thread allocation counter and depend on the JIT's escape
 * analysis, so tests using this are slow tests, and call {@link #requireMeaningfulCounts} to be
 * skipped where the counts would mean nothing.
 */
public final class Allocations {
    /**
     * Runs before measuring, so pools and caches reach their size and the JIT has compiled the
     * code: before that, objects it would keep off the heap still count.
     */
    private static final int WARMUP = 1000;

    /** Runs in each measurement. */
    private static final int MEASURED = 60;

    /** Measurements made; the lowest counts, as the JIT settles. */
    private static final int MEASUREMENTS = 5;

    /** Counts the bytes this thread allocates, or null on a JVM without the counter. */
    private static final com.sun.management.ThreadMXBean THREADS =
            ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                    ? bean
                    : null;

    /**
     * JVM arguments that change what gets allocated: coverage and debug agents, which instrument or
     * deoptimize code, and running without the JIT.
     */
    private static final List<String> DISTORTING_ARGUMENTS =
            List.of("jacoco", "-agentlib:jdwp", "-Xdebug", "-Xrunjdwp", "-Xint");

    /**
     * Skip the test where the counts would mean nothing: on a JVM without the counter, in the
     * interpreter, or with a coverage or debug agent attached.
     */
    public static void requireMeaningfulCounts() {
        assumeTrue(
                THREADS != null
                        && THREADS.isThreadAllocatedMemorySupported()
                        && THREADS.isThreadAllocatedMemoryEnabled(),
                "This JVM doesn't count allocated bytes per thread");
        final List<String> arguments = ManagementFactory.getRuntimeMXBean().getInputArguments();
        for (String argument : arguments) {
            for (String distorting : DISTORTING_ARGUMENTS) {
                assumeFalse(
                        argument.contains(distorting),
                        "Allocation counts are distorted by the JVM argument " + argument);
            }
        }
    }

    /**
     * How many bytes a run of some code allocates, once warmed up.
     *
     * @param code The code, such as one frame's work.
     * @return The bytes per run.
     */
    public static long perRun(Runnable code) {
        for (int i = 0; i < WARMUP; ++i) {
            code.run();
        }
        long best = Long.MAX_VALUE;
        for (int measurement = 0; measurement < MEASUREMENTS; ++measurement) {
            final long before = THREADS.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < MEASURED; ++i) {
                code.run();
            }
            best = Math.min(best, (THREADS.getCurrentThreadAllocatedBytes() - before) / MEASURED);
        }
        return best;
    }

    /** Static helpers only. */
    private Allocations() {}
}
