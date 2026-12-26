package com.ikalagaming.music.compose;

import com.ikalagaming.music.theory.Chord;
import com.ikalagaming.music.theory.Scale;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * A short musical idea: when its notes start, and how its line rises and falls. It has no key,
 * chord or instrument until it is played.
 *
 * @param starts When each note starts, in half beats from 0, rising.
 * @param contour Each note's height in scale steps, counted from the first note.
 * @param slots Half beats it lasts.
 */
record Motif(List<Integer> starts, List<Integer> contour, int slots) {
    /** Half beats in a beat. */
    static final int PER_BEAT = 2;

    /** Fewest notes. */
    private static final int FEWEST = 3;

    /** Most notes. */
    private static final int MOST = 7;

    /** Moves between notes, in scale steps. */
    private static final List<Integer> MOVES = List.of(-4, -3, -2, -1, 0, 1, 2, 3, 4);

    /** How likely each move is. */
    private static final double[] MOVE_WEIGHTS = {1, 2, 5, 12, 3, 12, 5, 2, 1};

    /** How far a fitted line may go past its range. */
    private static final int WIDEST = 12;

    /** Passes over the weak notes: fixing one can break its neighbor. */
    private static final int PASSES = 4;

    /**
     * Make one up.
     *
     * @param random The random stream.
     * @param slots Half beats to fill.
     * @return A motif, good or bad.
     */
    static Motif invent(Random random, int slots) {
        final int count = Math.min(slots, FEWEST + random.nextInt(MOST - FEWEST + 1));
        final List<Integer> rest = new ArrayList<>();
        for (int i = 1; i < slots; ++i) {
            rest.add(i);
        }
        java.util.Collections.shuffle(rest, random);
        final List<Integer> starts = new ArrayList<>(List.of(0));
        starts.addAll(rest.subList(0, count - 1));
        java.util.Collections.sort(starts);
        return new Motif(List.copyOf(starts), contour(random, count), slots);
    }

    private static List<Integer> contour(Random random, int count) {
        final List<Integer> contour = new ArrayList<>(List.of(0));
        while (contour.size() < count) {
            final int move = Rand.weighted(random, MOVES, value -> MOVE_WEIGHTS[value + 4]);
            contour.add(contour.getLast() + move);
        }
        return List.copyOf(contour);
    }

    /**
     * How memorable it looks, before it meets any chords.
     *
     * @return The score, higher being better.
     */
    double score() {
        int leaps = 0;
        int still = 0;
        for (int i = 1; i < contour.size(); ++i) {
            final int move = Math.abs(contour.get(i) - contour.get(i - 1));
            leaps += move >= 2 ? 1 : 0;
            still += move == 0 ? 1 : 0;
        }
        final int highest = java.util.Collections.max(contour);
        final int range = highest - java.util.Collections.min(contour);
        final long lengths = lengths().stream().distinct().count();
        final long offbeats = starts.stream().filter(start -> start % PER_BEAT == 1).count();
        double score = leaps == 1 ? 2 : 0;
        score += lengths > 1 ? 1 : -2;
        score += java.util.Collections.frequency(contour, highest) == 1 ? 1 : 0;
        score += range >= 2 && range <= 5 ? 1 : -2;
        return score - 0.5 * Math.abs(offbeats - 1) - 0.5 * still;
    }

    /**
     * How long each note lasts, up to the next.
     *
     * @return The lengths in half beats.
     */
    List<Integer> lengths() {
        final List<Integer> lengths = new ArrayList<>();
        for (int i = 0; i < starts.size(); ++i) {
            lengths.add((i + 1 == starts.size() ? slots : starts.get(i + 1)) - starts.get(i));
        }
        return lengths;
    }

    /** The same rhythm with a new line. */
    Motif sameRhythm(Random random) {
        return new Motif(starts, contour(random, starts.size()), slots);
    }

    /** A new line in nearly the same rhythm, with one note moved. */
    Motif nearbyRhythm(Random random) {
        final List<Integer> free = new ArrayList<>();
        for (int i = 1; i < slots; ++i) {
            if (!starts.contains(i)) {
                free.add(i);
            }
        }
        if (free.isEmpty() || starts.size() < 2) {
            return sameRhythm(random);
        }
        final List<Integer> moved = new ArrayList<>(starts);
        moved.set(1 + random.nextInt(starts.size() - 1), free.get(random.nextInt(free.size())));
        java.util.Collections.sort(moved);
        return new Motif(List.copyOf(moved), contour(random, moved.size()), slots);
    }

    /** The line turned upside down. */
    Motif inverted() {
        return new Motif(starts, contour.stream().map(step -> -step).toList(), slots);
    }

    /** Only the notes on beats, and the first. */
    Motif thinned() {
        return keep(start -> start % PER_BEAT == 0);
    }

    /** The first half, played twice. */
    Motif fragment() {
        final int half = slots / 2;
        final Motif first = keep(start -> start < half);
        final List<Integer> twice = new ArrayList<>(first.starts);
        first.starts.forEach(start -> twice.add(start + half));
        final List<Integer> lines = new ArrayList<>(first.contour);
        lines.addAll(first.contour);
        return new Motif(List.copyOf(twice), List.copyOf(lines), slots);
    }

    /** Notes added between those a jump apart, where there is time. */
    Motif ornamented() {
        final List<Integer> newStarts = new ArrayList<>();
        final List<Integer> newContour = new ArrayList<>();
        for (int i = 0; i < starts.size(); ++i) {
            newStarts.add(starts.get(i));
            newContour.add(contour.get(i));
            if (i + 1 < starts.size()) {
                final int gap = starts.get(i + 1) - starts.get(i);
                final int move = contour.get(i + 1) - contour.get(i);
                if (gap >= 2 && Math.abs(move) >= 2) {
                    newStarts.add(starts.get(i + 1) - 1);
                    newContour.add(contour.get(i + 1) - Integer.signum(move));
                }
            }
        }
        return new Motif(List.copyOf(newStarts), List.copyOf(newContour), slots);
    }

    /**
     * Fit it into another length of bar.
     *
     * @param newSlots Half beats to fill.
     * @return This, or a copy without the notes past the end.
     */
    Motif within(int newSlots) {
        if (newSlots == slots) {
            return this;
        }
        final Motif cut = keep(start -> start < newSlots);
        return new Motif(cut.starts, cut.contour, newSlots);
    }

    private Motif keep(java.util.function.IntPredicate wanted) {
        final List<Integer> newStarts = new ArrayList<>();
        final List<Integer> newContour = new ArrayList<>();
        for (int i = 0; i < starts.size(); ++i) {
            if (i == 0 || wanted.test(starts.get(i))) {
                newStarts.add(starts.get(i));
                newContour.add(contour.get(i));
            }
        }
        return new Motif(List.copyOf(newStarts), List.copyOf(newContour), slots);
    }

    /**
     * A motif placed over chords.
     *
     * @param degrees Each note's degree.
     * @param cost How badly it fits, lower being better.
     */
    record Fitted(int[] degrees, double cost) {}

    /**
     * What a motif is placed over.
     *
     * @param scale The scale.
     * @param first The chord under its first half.
     * @param second The chord under its second half.
     * @param last The degree of the note before it.
     * @param low The lowest degree allowed.
     * @param high The highest degree allowed.
     * @param bass Which way the bass moves into it, to move against: -1, 0 or 1.
     */
    record Place(Scale scale, Chord first, Chord second, int last, int low, int high, int bass) {}

    /**
     * Find where it sits best: every starting note is tried, then notes on strong beats move to the
     * chord, and weak notes outside the chord stay only with a step on each side.
     *
     * @param place What it goes over.
     * @return The best fit.
     */
    Fitted fit(Place place) {
        Fitted best = null;
        for (int start = place.low; start <= place.high; ++start) {
            final Fitted fitted = fitFrom(place, start);
            if (best == null || fitted.cost < best.cost) {
                best = fitted;
            }
        }
        return best;
    }

    private Chord under(Place place, int note) {
        return starts.get(note) * 2 < slots ? place.first : place.second;
    }

    private Fitted fitFrom(Place place, int start) {
        final int[] degrees = new int[starts.size()];
        for (int i = 0; i < degrees.length; ++i) {
            degrees[i] = start + contour.get(i);
            if (strong(starts.get(i))) {
                degrees[i] =
                        under(place, i)
                                .nearest(
                                        place.scale,
                                        degrees[i],
                                        i > 0 && contour.get(i) > contour.get(i - 1));
            }
        }
        fixWeakNotes(place, degrees);
        double cost = 0;
        boolean kept = true;
        for (int i = 0; i < degrees.length; ++i) {
            cost += degrees[i] == start + contour.get(i) ? 0 : 3;
            if (i > 0) {
                kept &=
                        Integer.signum(degrees[i] - degrees[i - 1])
                                == Integer.signum(contour.get(i) - contour.get(i - 1));
            }
            final int past = Math.max(place.low - degrees[i], degrees[i] - place.high);
            cost += past > 0 ? past * 4 : 0;
        }
        cost += kept ? 0 : 6;
        cost += 0.7 * Math.abs(degrees[0] - place.last);
        cost +=
                0.4
                        * Math.abs(
                                Arrays.stream(degrees).average().orElse(0)
                                        - (place.low + place.high) / 2.0);
        if (place.bass != 0 && Integer.signum(degrees[0] - place.last) == place.bass) {
            cost += 1.5;
        }
        return new Fitted(degrees, cost);
    }

    private void fixWeakNotes(Place place, int[] degrees) {
        for (int pass = 0; pass < PASSES; ++pass) {
            boolean changed = false;
            for (int i = 1; i < degrees.length; ++i) {
                final Chord chord = under(place, i);
                if (chord.holds(place.scale, degrees[i])
                        || (i + 1 < degrees.length
                                && Math.abs(degrees[i] - degrees[i - 1]) == 1
                                && Math.abs(degrees[i + 1] - degrees[i]) == 1)) {
                    continue;
                }
                degrees[i] =
                        chord.nearest(place.scale, degrees[i], contour.get(i) > contour.get(i - 1));
                changed = true;
            }
            if (!changed) {
                return;
            }
        }
    }

    /**
     * Whether a time is a strong beat: the first and middle of a bar of four, or just the first of
     * other bars.
     *
     * @param start The time in half beats.
     * @return True if chord notes belong there.
     */
    private boolean strong(int start) {
        return slots % (PER_BEAT * 4) == 0 ? start % (PER_BEAT * 2) == 0 : start == 0;
    }

    /**
     * How far a tune in a range of pitches can reach.
     *
     * @param degrees Degrees in the range.
     * @return The same, or fewer if the range is wider than a tune should be.
     */
    static int reach(int degrees) {
        return Math.min(degrees, WIDEST);
    }
}
