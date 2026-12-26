package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.theory.Chord;
import com.ikalagaming.music.theory.Scale;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

/** Chooses chords, and how to spread them over an instrument. */
final class Harmony {
    /** The fifth chord of a scale, which leads home, counted from 1. */
    private static final int LEADING = 5;

    /** Semitones in a plain fifth. Chords without one sound unstable. */
    private static final double FIFTH = 7;

    /** How often a classical chord that could lead to the next is made to pull there. */
    private static final double BORROWS = 0.4;

    /** How much less likely an unstable chord is. */
    private static final double UNSTABLE = 0.2;

    private Harmony() {}

    /**
     * Chords for a theme.
     *
     * @param random The random stream.
     * @param genre The genre, for its odds and habits.
     * @param scale The scale, to avoid unstable chords.
     * @return The chords' roots, as degrees from 0.
     */
    static List<Integer> progression(Random random, Genre genre, Scale scale) {
        if (!genre.forms().isEmpty()) {
            return genre.forms().get(random.nextInt(genre.forms().size()));
        }
        if (genre.loopLength() == 1 || scale.size() < Scale.SEVEN) {
            return List.of(0);
        }
        return genre.cadence()
                ? withCadence(random, genre, scale)
                : loop(random, genre, scale, genre.loopLength());
    }

    private static Map<Integer, Double> next(Genre genre, Scale scale, int from) {
        return genre.odds().getOrDefault(from, Map.of(1, 1.0)).entrySet().stream()
                .collect(
                        Collectors.toMap(
                                Map.Entry::getKey,
                                entry -> entry.getValue() * stability(scale, entry.getKey())));
    }

    private static double stability(Scale scale, int chord) {
        final double fifth = scale.pitch(0, chord + 3) - scale.pitch(0, chord - 1);
        return Math.abs(fifth - FIFTH) < 0.5 ? 1 : UNSTABLE;
    }

    /** Scores every loop as a circle, so the last chord leads back to the first. */
    private static List<Integer> loop(Random random, Genre genre, Scale scale, int length) {
        record Loop(List<Integer> chords, double weight) {}

        List<Loop> loops = List.of(new Loop(List.of(1), 1));
        for (int i = 1; i < length; ++i) {
            final List<Loop> longer = new ArrayList<>();
            for (Loop loop : loops) {
                next(genre, scale, loop.chords().getLast())
                        .forEach(
                                (chord, odds) -> {
                                    final List<Integer> chords = new ArrayList<>(loop.chords());
                                    chords.add(chord);
                                    longer.add(new Loop(chords, loop.weight() * odds));
                                });
            }
            loops = longer;
        }
        final List<Loop> closed =
                loops.stream()
                        .map(
                                loop -> {
                                    final Map<Integer, Double> after =
                                            next(genre, scale, loop.chords().getLast());
                                    final double total =
                                            after.values().stream().mapToDouble(v -> v).sum();
                                    // A loop that repeats chords is duller than one that doesn't
                                    final double variety =
                                            loop.chords().stream().distinct().count()
                                                    / (double) length;
                                    return new Loop(
                                            loop.chords(),
                                            loop.weight()
                                                    * after.getOrDefault(1, 0.0)
                                                    / total
                                                    * variety
                                                    * variety);
                                })
                        .filter(loop -> loop.weight() > 0)
                        .sorted((a, b) -> Double.compare(b.weight(), a.weight()))
                        .limit(8)
                        .toList();
        if (closed.isEmpty()) {
            return List.of(0);
        }
        // Square roots flatten the odds, or the commonest loop would win nearly every time
        return Rand.weighted(random, closed, loop -> Math.sqrt(loop.weight())).chords().stream()
                .map(chord -> chord - 1)
                .toList();
    }

    /** Fixes the ends of each half, then fills the middle by the odds of still getting there. */
    private static List<Integer> withCadence(Random random, Genre genre, Scale scale) {
        final int chords = Math.max(4, genre.phraseBars() / genre.barsPerChord());
        final int half = chords / 2;
        final List<Integer> path = new ArrayList<>(bridge(random, genre, scale, LEADING, half - 1));
        // Lead home: walk to the leading chord, so that what comes before it leads there too
        path.addAll(bridge(random, genre, scale, LEADING, chords - half - 2));
        path.add(1);
        return path.stream().map(chord -> chord - 1).toList();
    }

    /** A walk from the home chord to another in a fixed number of moves. */
    private static List<Integer> bridge(
            Random random, Genre genre, Scale scale, int end, int moves) {
        final List<double[]> reach = new ArrayList<>();
        final double[] arrived = new double[Scale.SEVEN + 1];
        arrived[end] = 1;
        reach.add(arrived);
        for (int i = 0; i < moves; ++i) {
            final double[] before = new double[Scale.SEVEN + 1];
            for (int chord = 1; chord <= Scale.SEVEN; ++chord) {
                for (Map.Entry<Integer, Double> next : next(genre, scale, chord).entrySet()) {
                    before[chord] += next.getValue() * reach.getLast()[next.getKey()];
                }
            }
            reach.add(before);
        }
        final List<Integer> path = new ArrayList<>(List.of(1));
        for (int left = moves - 1; left >= 0; --left) {
            final double[] odds = reach.get(left);
            final Map<Integer, Double> next = next(genre, scale, path.getLast());
            final List<Integer> open =
                    next.keySet().stream().sorted().filter(chord -> odds[chord] > 0).toList();
            path.add(
                    open.isEmpty()
                            ? end
                            : Rand.weighted(random, open, chord -> next.get(chord) * odds[chord]));
        }
        return path;
    }

    /**
     * Make a theme's chord, borrowing notes as its genre does.
     *
     * @param chords The theme's roots.
     * @param at The chord's place among them.
     * @param size How many notes chords have.
     * @param genre The genre.
     * @param scale The scale.
     * @param random The random stream for chords that only sometimes borrow.
     * @return The chord.
     */
    static Chord chord(
            List<Integer> chords, int at, int size, Genre genre, Scale scale, Random random) {
        final int root = chords.get(at);
        if (scale.size() != Scale.SEVEN) {
            return new Chord(root, size);
        }
        final int next = chords.get((at + 1) % chords.size());
        final boolean fifth = root == LEADING - 1;
        return switch (genre.borrowing()) {
            case NONE -> new Chord(root, size);
            case BLUES -> {
                final boolean minor = scale.pitch(0, 2) < 3.5 && (root == 0 || root == 3);
                yield new Chord(root, size, !minor);
            }
            case CLASSICAL -> {
                if (fifth) {
                    // Halfway it only pauses, and at the end it has to pull
                    yield new Chord(root, at == chords.size() - 2 ? size + 1 : size, true);
                }
                final boolean leads =
                        root != 0
                                && Math.floorMod(next - root, Scale.SEVEN) == 3
                                && stability(scale, next + 1) == 1;
                final boolean borrows = leads && random.nextDouble() < BORROWS;
                yield new Chord(root, borrows ? size + 1 : size, borrows);
            }
        };
    }

    /**
     * Spread a chord over a range, moving as little as possible from the last one.
     *
     * @param last The last chord's pitches, or none.
     * @param chord The chord.
     * @param scale The scale.
     * @param home The home note's pitch.
     * @param low The lowest pitch allowed.
     * @param high The highest pitch allowed.
     * @return The pitches, rising.
     */
    static double[] voice(double[] last, Chord chord, Scale scale, double home, int low, int high) {
        final int[] degrees = chord.degrees(scale);
        final double[] base =
                Arrays.stream(degrees).mapToDouble(d -> scale.pitch(home, d)).toArray();
        double[] best = null;
        double bestCost = Double.MAX_VALUE;
        for (int turn = 0; turn < base.length; ++turn) {
            for (int octave = -3; octave <= 3; ++octave) {
                final double[] tried = new double[base.length];
                for (int i = 0; i < base.length; ++i) {
                    tried[i] = base[i] + Scale.OCTAVE * (octave + (i < turn ? 1 : 0));
                }
                Arrays.sort(tried);
                final double cost = cost(last, tried, low, high);
                if (cost < bestCost) {
                    bestCost = cost;
                    best = tried;
                }
            }
        }
        return best;
    }

    private static double cost(double[] last, double[] tried, int low, int high) {
        double cost =
                10 * Math.max(0, low - tried[0]) + 10 * Math.max(0, tried[tried.length - 1] - high);
        if (last == null || last.length != tried.length) {
            return cost + Math.abs(Arrays.stream(tried).average().orElse(0) - (low + high) / 2.0);
        }
        for (int i = 0; i < tried.length; ++i) {
            cost += Math.abs(tried[i] - last[i]);
        }
        return cost;
    }
}
