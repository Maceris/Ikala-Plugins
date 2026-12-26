package com.ikalagaming.music.compose;

import java.util.List;
import java.util.Random;
import java.util.function.ToDoubleFunction;

/**
 * Random numbers named by what they decide. Each decision has its own stream, so changing one part
 * of the music leaves the others as they were.
 */
final class Rand {
    /** How many of the best candidates have a chance. */
    private static final int BEST = 5;

    /** Mixes a name into a seed. */
    private static final long MIX = 0x9E3779B97F4A7C15L;

    /** Half a long, for folding its high bits into its low ones. */
    private static final int FOLD = 32;

    private Rand() {}

    /**
     * The random stream for a decision.
     *
     * @param seed The music's seed.
     * @param names What is being decided, like a phrase's number and a role.
     * @return The stream, the same every time for the same names.
     */
    static Random of(long seed, Object... names) {
        long mixed = seed * MIX;
        for (Object name : names) {
            // Text rather than hash codes, which differ between runs for enums
            mixed = (mixed ^ name.toString().hashCode()) * MIX;
            mixed ^= mixed >>> FOLD;
        }
        return new Random(mixed);
    }

    /**
     * Pick one of the best few candidates, favoring higher scores.
     *
     * @param random The random stream.
     * @param candidates The candidates, at least one.
     * @param score Scores a candidate, higher being better.
     * @param <T> The kind of candidate.
     * @return The pick.
     */
    static <T> T best(Random random, List<T> candidates, ToDoubleFunction<T> score) {
        record Scored<T>(T value, double score) {}

        final List<Scored<T>> top =
                candidates.stream()
                        .map(value -> new Scored<>(value, score.applyAsDouble(value)))
                        .sorted((a, b) -> Double.compare(b.score(), a.score()))
                        .limit(BEST)
                        .toList();
        final double highest = top.getFirst().score();
        return weighted(random, top, scored -> Math.exp(scored.score() - highest)).value();
    }

    /**
     * Pick a candidate by weight.
     *
     * @param random The random stream.
     * @param candidates The candidates, at least one.
     * @param weight A candidate's weight, 0 or more.
     * @param <T> The kind of candidate.
     * @return The pick.
     */
    static <T> T weighted(Random random, List<T> candidates, ToDoubleFunction<T> weight) {
        final double total = candidates.stream().mapToDouble(weight).sum();
        double left = random.nextDouble() * total;
        for (T candidate : candidates) {
            left -= weight.applyAsDouble(candidate);
            if (left < 0) {
                return candidate;
            }
        }
        return candidates.getLast();
    }
}
